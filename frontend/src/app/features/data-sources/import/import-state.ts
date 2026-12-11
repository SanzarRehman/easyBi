import { ColumnRequest, ImportColumn, ImportColumnType, ImportRun } from '@core/api/connection-models';
import { ApiError, errorMessage } from '@core/http/api-error';
import { Observable, switchMap, takeWhile, timer } from 'rxjs';
import { TABLE_NAME_PATTERN, sanitizeName } from '../connector-meta';

export const RUN_POLL_MS = 1500;

/** Emits the run every `intervalMs` until it is no longer RUNNING (the final state is emitted too). */
export function pollRun(load: () => Observable<ImportRun>, intervalMs = RUN_POLL_MS): Observable<ImportRun> {
  return timer(0, intervalMs).pipe(
    switchMap(() => load()),
    takeWhile((run) => run.status === 'RUNNING', true),
  );
}

/** The user's edits of one inferred column (matched by `sourceName`). */
export interface ColumnEdit {
  sourceName: string;
  name: string;
  type: ImportColumnType;
  format: string;
  skip: boolean;
}

export function editsFrom(columns: readonly ImportColumn[], previous: readonly ColumnEdit[] = []): ColumnEdit[] {
  return columns.map((c) => {
    const kept = previous.find((p) => p.sourceName === c.sourceName);
    return kept ?? { sourceName: c.sourceName, name: c.name, type: c.type, format: c.format ?? '', skip: false };
  });
}

/** Overrides only where the user changed something; skipped columns are sent with `skip: true` only. */
export function columnRequests(columns: readonly ImportColumn[], edits: readonly ColumnEdit[]): ColumnRequest[] {
  const requests: ColumnRequest[] = [];
  for (const edit of edits) {
    const inferred = columns.find((c) => c.sourceName === edit.sourceName);
    if (!inferred) continue;
    if (edit.skip) {
      requests.push({ sourceName: edit.sourceName, skip: true });
      continue;
    }
    const request: ColumnRequest = { sourceName: edit.sourceName };
    if (edit.name.trim() && edit.name.trim() !== inferred.name) request.name = edit.name.trim();
    if (edit.type !== inferred.type) request.type = edit.type;
    if (edit.format.trim() !== (inferred.format ?? '')) request.format = edit.format.trim() || null;
    if (Object.keys(request).length > 1) requests.push(request);
  }
  return requests;
}

/** Problems with the column edits by source name: invalid or duplicate names, nothing left to import. */
export function columnErrors(edits: readonly ColumnEdit[]): { byColumn: Record<string, string>; general: string | null } {
  const byColumn: Record<string, string> = {};
  const kept = edits.filter((e) => !e.skip);
  const seen = new Map<string, number>();
  for (const e of kept) seen.set(e.name.trim(), (seen.get(e.name.trim()) ?? 0) + 1);
  for (const e of kept) {
    const name = e.name.trim();
    if (!TABLE_NAME_PATTERN.test(name)) byColumn[e.sourceName] = `Use a-z, 0-9 and _, starting with a letter${sanitizeName(name) && sanitizeName(name) !== name ? ` (e.g. ${sanitizeName(name)})` : ''}.`;
    else if ((seen.get(name) ?? 0) > 1) byColumn[e.sourceName] = 'Another column has this name.';
  }
  return { byColumn, general: edits.length && !kept.length ? 'Keep at least one column.' : null };
}

export function tableNameError(name: string): string | null {
  if (!name.trim()) return 'Give the table a name.';
  return TABLE_NAME_PATTERN.test(name.trim()) ? null : 'Use lower-case letters, digits and _, starting with a letter (max 63).';
}

export const MAX_UPLOAD_HINT = '100 MB';

/** Plain words for upload failures: too large (413), old Excel files, and the server's message otherwise. */
export function uploadErrorMessage(error: unknown, fileName: string): string {
  const status = error instanceof ApiError ? error.status : null;
  if (status === 413) {
    return `“${fileName}” is larger than the upload limit (${MAX_UPLOAD_HINT} unless your administrator changed it). Split the file or remove columns you don't need, then try again.`;
  }
  if (isLegacyExcel(fileName) || (status === 400 && /\.xls\b/i.test(errorMessage(error)))) {
    return `“${fileName}” is an Excel 97–2003 workbook (.xls), which EasyBI can't read. Open it in Excel and save it as .xlsx (Excel Workbook) or .csv, then upload that file.`;
  }
  if (status === 0) return 'The upload was interrupted. Check your connection and try again.';
  return errorMessage(error);
}

export function isLegacyExcel(fileName: string): boolean {
  return /\.xls$/i.test(fileName.trim());
}

/** Percent of an upload, or null when the size is unknown. */
export function percent(loaded: number, total: number | null): number | null {
  if (!total) return null;
  return Math.max(0, Math.min(100, Math.round((loaded / total) * 100)));
}
