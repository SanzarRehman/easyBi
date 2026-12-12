import { HttpClient, HttpEvent, HttpEventType, HttpParams, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, filter, map } from 'rxjs';
import { params, readContext, writeContext } from './http-options';
import {
  BundleExportRequest,
  DownloadedFile,
  ImportEvent,
  ImportJob,
  ImportJobSummary,
  ImportLimits,
  ImportOptions,
  MetadataArtifact,
  RelationshipExportState,
} from './metadata-io-models';
import { Page } from './models';

const BASE = '/api/metadata';

/** The path segment of each artifact in `/api/metadata/{artifact}/import|export`. */
export const ARTIFACT_PATHS: Record<MetadataArtifact, string> = {
  GLOSSARY: 'glossary',
  CATALOG: 'catalog',
  RELATIONSHIPS: 'relationships',
  KNOWLEDGE: 'knowledge',
  BUNDLE: 'bundle',
};

/**
 * The file name from a Content-Disposition header (`filename*=UTF-8''…` preferred, then `filename="…"`), else the
 * fallback. Path separators are dropped so a name can never point elsewhere.
 */
export function fileNameFrom(header: string | null | undefined, fallback: string): string {
  if (!header) return fallback;
  let name: string | null = null;
  const extended = /filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)/.exec(header);
  if (extended) {
    try {
      name = decodeURIComponent(extended[1].trim().replace(/^"|"$/g, ''));
    } catch {
      name = null;
    }
  }
  if (!name) {
    const plain = /filename\s*=\s*("([^"]*)"|[^;]+)/.exec(header);
    name = plain ? (plain[2] ?? plain[1]).trim() : null;
  }
  const safe = name?.replace(/[\\/]/g, '_').trim();
  return safe || fallback;
}

/**
 * Metadata import and export. Exports are downloads (blob + the server's file name); imports are multipart uploads
 * with progress whose errors are left to the caller (400, 403, 413 are shown in the wizard).
 */
@Injectable({ providedIn: 'root' })
export class MetadataIoApi {
  private readonly http = inject(HttpClient);

  exportGlossary(format: 'xlsx' | 'csv'): Observable<DownloadedFile> {
    return this.download('glossary', params({ format }), `glossary.${format}`);
  }

  exportCatalog(connection: string, schema: string | null = null): Observable<DownloadedFile> {
    return this.download('catalog', params({ connection, schema }), 'catalog.xlsx');
  }

  exportRelationships(filters: { connection?: string | null; schema?: string | null; state?: RelationshipExportState | null } = {}): Observable<DownloadedFile> {
    return this.download('relationships', params({ connection: filters.connection, schema: filters.schema, state: filters.state }), 'relationships.csv');
  }

  /** The reviewed knowledge of one connection (or one schema of it), as a knowledge pack (stewards). */
  exportKnowledge(connection: string, schema: string | null = null): Observable<DownloadedFile> {
    return this.download('knowledge', params({ connection, schema }), 'easybi-knowledge.json');
  }

  exportBundle(request: BundleExportRequest): Observable<DownloadedFile> {
    return this.download(
      'bundle',
      params({
        sections: request.sections.join(','),
        workspaces: request.workspaces.join(','),
        includeMembers: request.includeMembers,
      }),
      'easybi-bundle.json',
    );
  }

  /** Multipart upload (part `file`) with progress; the answer is the job (a dry run's plan, or the applied result). */
  import(artifact: MetadataArtifact, file: File, options: ImportOptions): Observable<ImportEvent> {
    const body = new FormData();
    body.append('file', file, file.name);
    const query = params({
      mode: options.mode,
      skipErrors: options.skipErrors ?? false,
      asApproved: artifact === 'GLOSSARY' || artifact === 'BUNDLE' ? (options.asApproved ?? false) : null,
      includeMembers: artifact === 'BUNDLE' ? (options.includeMembers ?? false) : null,
      connection: artifact === 'KNOWLEDGE' ? options.connection?.trim() || null : null,
    });
    return this.http
      .post<ImportJob>(`${BASE}/${ARTIFACT_PATHS[artifact]}/import`, body, {
        params: query,
        context: writeContext({ silent: true }),
        reportProgress: true,
        observe: 'events',
      })
      .pipe(
        map((event: HttpEvent<ImportJob>): ImportEvent | null => {
          if (event.type === HttpEventType.UploadProgress) {
            return { kind: 'progress', loaded: event.loaded, total: event.total ?? null };
          }
          if (event.type === HttpEventType.Response && event.body) {
            return { kind: 'done', job: event.body };
          }
          return null;
        }),
        filter((event): event is ImportEvent => event !== null),
      );
  }

  /** Newest first; platform administrators see every job, others their own. */
  imports(query: { artifact?: MetadataArtifact | null; page?: number; size?: number } = {}): Observable<Page<ImportJobSummary>> {
    return this.http.get<Page<ImportJobSummary>>(`${BASE}/imports`, {
      params: params({ artifact: query.artifact, page: query.page ?? 0, size: query.size ?? 20 }),
      context: readContext(),
    });
  }

  /** The configured limits (importers only). */
  limits(): Observable<ImportLimits> {
    return this.http.get<ImportLimits>(`${BASE}/imports/limits`, { context: readContext() });
  }

  importJob(id: number): Observable<ImportJob> {
    return this.http.get<ImportJob>(`${BASE}/imports/${id}`, { context: readContext() });
  }

  private download(artifact: string, query: HttpParams, fallback: string): Observable<DownloadedFile> {
    return this.http
      .get(`${BASE}/${artifact}/export`, { params: query, responseType: 'blob', observe: 'response', context: readContext() })
      .pipe(
        map((response: HttpResponse<Blob>) => ({
          blob: response.body ?? new Blob([]),
          fileName: fileNameFrom(response.headers.get('Content-Disposition'), fallback),
        })),
      );
  }
}
