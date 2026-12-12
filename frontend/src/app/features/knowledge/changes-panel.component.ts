import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { ChangeStatus, ChangedTableRef, KnowledgeChange } from '@core/api/knowledge-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { SchemaPrepareService } from './schema-prepare.service';

/** "3 new tables, 1 changed table" for a change's counts. */
export function changeHeadline(c: Pick<KnowledgeChange, 'newTables' | 'changedTables' | 'removedTables'>): string {
  const parts: string[] = [];
  const add = (n: number, one: string, many: string) => n > 0 && parts.push(`${n} ${n === 1 ? one : many}`);
  add(c.newTables, 'new table', 'new tables');
  add(c.changedTables, 'changed table', 'changed tables');
  add(c.removedTables, 'removed table', 'removed tables');
  return parts.join(', ') || 'No change';
}

/** "+region −old_code" for a changed table. */
export function columnDelta(t: ChangedTableRef): string {
  return [...(t.addedColumns ?? []).map((c) => `+${c}`), ...(t.removedColumns ?? []).map((c) => `−${c}`)].join(' ');
}

/**
 * What each scan changed in the schemas in scope: new tables (a new business area arrives as a new schema, or as
 * new tables), changed columns, removed tables, and glossary terms that pointed to removed tables. Administrators
 * prepare the schema (describe and check joins); stewards mark a change handled once they have looked.
 */
@Component({
  selector: 'eb-changes-panel',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './changes-panel.component.html',
  styleUrl: './changes-panel.component.scss',
})
export class ChangesPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly preparer = inject(SchemaPrepareService);

  readonly schemaId = input<number | null>(null);
  readonly canPrepare = input(false);
  /** Something was prepared or handled: the page refreshes readiness. */
  readonly changed = output<void>();

  protected readonly status = signal<ChangeStatus | null>('OPEN');
  protected readonly changes = rxResource({
    request: () => ({ schemaId: this.schemaId(), status: this.status() }),
    loader: ({ request }) => this.api.changes(request.schemaId, request.status),
  });
  protected readonly busy = signal<number | null>(null);
  protected readonly headline = changeHeadline;
  protected readonly delta = columnDelta;

  protected setStatus(value: string): void {
    this.status.set(value === 'OPEN' || value === 'HANDLED' ? value : null);
  }

  protected async prepare(c: KnowledgeChange): Promise<void> {
    this.busy.set(c.id);
    const started = await this.preparer.prepare(c.schemaId, c.schema);
    this.busy.set(null);
    if (started) {
      this.changes.reload();
      this.changed.emit();
    }
  }

  protected handled(c: KnowledgeChange): void {
    this.busy.set(c.id);
    this.api.markChangeHandled(c.id).subscribe({
      next: () => {
        this.busy.set(null);
        this.changes.reload();
        this.changed.emit();
      },
      error: () => this.busy.set(null),
    });
  }
}
