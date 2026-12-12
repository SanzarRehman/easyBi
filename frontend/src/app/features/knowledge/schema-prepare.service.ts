import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { PrepareResult } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';

/** One sentence for what preparing started, then the notes on what did not. */
export function prepareSummary(schema: string, r: PrepareResult): { started: boolean; message: string } {
  const parts: string[] = [];
  if (r.descriptionJobId !== null) parts.push(`describing ${r.tablesToDescribe} ${r.tablesToDescribe === 1 ? 'table' : 'tables'}`);
  if (r.joinCheckId !== null) parts.push('checking its joins against the data');
  const started = parts.length > 0;
  const head = started ? `Preparing ${schema}: ${parts.join(' and ')}.` : `Nothing started for ${schema}.`;
  const notes = r.notes.length ? ` ${r.notes.map((n) => (n.endsWith('.') ? n : n + '.')).join(' ')}` : '';
  return { started, message: head + notes };
}

/**
 * Preparing a schema (administrators): describe the tables without a description, profiling them first, and check
 * the joins against the data. It costs model calls, so it asks first. Resolves true when something started.
 */
@Injectable({ providedIn: 'root' })
export class SchemaPrepareService {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);

  async prepare(schemaId: number, schema: string): Promise<boolean> {
    const ok = await this.dialogs.confirm({
      title: `Prepare ${schema}?`,
      message:
        'The metadata AI describes every table that has no description yet (after profiling it), and the joins are ' +
        'checked against the data. Describing costs model calls. The drafts then wait in the review inbox.',
      confirmLabel: 'Prepare',
    });
    if (!ok) return false;
    try {
      const result = await firstValueFrom(this.api.prepare(schemaId));
      const summary = prepareSummary(schema, result);
      if (summary.started) this.toast.success(summary.message);
      else this.toast.warning(summary.message);
      return summary.started;
    } catch {
      return false; // the HTTP layer already showed the error
    }
  }
}
