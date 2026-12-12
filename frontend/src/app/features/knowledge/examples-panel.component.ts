import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { AskExample, ExampleStatus, ExampleUpdate } from '@core/api/knowledge-models';
import { errorMessage } from '@core/http/api-error';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { answerSource, parseQuery, querySummary, queryText } from './learning';

interface Edit {
  id: number;
  question: string;
  note: string;
  query: string;
  error: string | null;
}

const PAGE_SIZE = 20;

/**
 * Verified examples: questions with the answer a steward confirmed or corrected. Ask shows the closest ones to its
 * model, only to users who may read everything an example uses. Stewards reword, correct, retire or delete them.
 */
@Component({
  selector: 'eb-examples-panel',
  imports: [FormsModule, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './examples-panel.component.html',
  styleUrl: './feedback-panel.component.scss',
})
export class ExamplesPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly dialogs = inject(DialogService);

  protected readonly status = signal<ExampleStatus | null>('ACTIVE');
  protected readonly search = signal('');
  protected readonly page = signal(0);
  protected readonly examples = rxResource({
    request: () => ({ status: this.status(), q: this.search(), page: this.page() }),
    loader: ({ request }) => this.api.examples({ ...request, size: PAGE_SIZE }),
  });
  protected readonly busy = signal<number | null>(null);
  protected readonly edit = signal<Edit | null>(null);
  protected readonly cardError = signal<{ id: number; message: string } | null>(null);
  protected readonly pageSize = PAGE_SIZE;

  protected readonly source = answerSource;
  protected readonly summary = querySummary;
  protected readonly queryText = queryText;

  protected setStatus(value: string): void {
    this.status.set(value === 'ACTIVE' || value === 'RETIRED' ? value : null);
    this.page.set(0);
  }

  protected setSearch(value: string): void {
    this.search.set(value);
    this.page.set(0);
  }

  protected startEdit(e: AskExample): void {
    this.edit.set({ id: e.id, question: e.question, note: e.note ?? '', query: queryText(e.answer.query), error: null });
  }

  protected patchEdit(patch: Partial<Edit>): void {
    this.edit.update((d) => (d ? { ...d, ...patch } : d));
  }

  protected saveEdit(e: AskExample): void {
    const d = this.edit();
    if (!d) return;
    const update: ExampleUpdate = {};
    if (d.question.trim() !== e.question) update.question = d.question.trim();
    if (d.note.trim() !== (e.note ?? '')) update.note = d.note.trim();
    if (d.query.trim() !== queryText(e.answer.query).trim()) {
      const parsed = parseQuery(d.query);
      if ('error' in parsed) {
        this.patchEdit({ error: parsed.error });
        return;
      }
      update.query = parsed.query;
    }
    if (!Object.keys(update).length) {
      this.edit.set(null);
      return;
    }
    this.busy.set(e.id);
    this.api.updateExample(e.id, update).subscribe({
      next: () => {
        this.busy.set(null);
        this.edit.set(null);
        this.examples.reload();
      },
      error: (err: unknown) => {
        this.busy.set(null);
        this.patchEdit({ error: errorMessage(err) });
      },
    });
  }

  protected setActive(e: AskExample, active: boolean): void {
    this.busy.set(e.id);
    this.cardError.set(null);
    this.api.updateExample(e.id, { status: active ? 'ACTIVE' : 'RETIRED' }).subscribe({
      next: () => {
        this.busy.set(null);
        this.examples.reload();
      },
      error: (err: unknown) => {
        this.busy.set(null);
        this.cardError.set({ id: e.id, message: errorMessage(err) });
      },
    });
  }

  protected async remove(e: AskExample): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Delete this example?',
      message: `“${e.question}” is no longer shown to Ask. Retire it instead to keep it for later.`,
      confirmLabel: 'Delete',
      danger: true,
    });
    if (!ok) return;
    this.busy.set(e.id);
    this.api.deleteExample(e.id).subscribe({
      next: () => {
        this.busy.set(null);
        this.examples.reload();
      },
      error: () => this.busy.set(null),
    });
  }

  protected go(page: number): void {
    this.page.set(Math.max(0, page));
  }
}
