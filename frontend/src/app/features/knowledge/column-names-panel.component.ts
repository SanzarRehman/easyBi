import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { ColumnName } from '@core/api/knowledge-models';
import { ColumnRole } from '@core/api/models';
import { ToastService } from '@core/notify/toast.service';
import { COLUMN_ROLES, hasCodes, parseCodes } from '@features/ai/descriptions/review-state';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { CountPipe } from '@shared/pipes/format.pipes';

export const NAMES_PAGE_SIZE = 30;

/** What the editor of one column name holds. */
interface NameDraft {
  name: string;
  description: string;
  role: ColumnRole | '';
  unit: string;
  codes: string;
  overwriteReviewed: boolean;
}

/**
 * Column names that repeat across a schema's tables (tenant_id, status…), with the meanings given so far.
 * Admins give one meaning to every column of a name at once; reviewed columns are kept unless they choose otherwise.
 */
@Component({
  selector: 'eb-column-names-panel',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './column-names-panel.component.html',
  styleUrl: './column-names-panel.component.scss',
})
export class ColumnNamesPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);

  readonly schemaId = input.required<number>();
  readonly canApply = input(false);
  readonly changed = output<void>();

  protected readonly roles = COLUMN_ROLES;
  protected readonly hasCodes = hasCodes;
  protected readonly query = signal('');
  protected readonly page = signal(0);
  protected readonly draft = signal<NameDraft | null>(null);
  protected readonly applying = signal(false);

  protected readonly names = rxResource({
    request: () => ({ schemaId: this.schemaId(), q: this.query(), page: this.page() }),
    loader: ({ request }) => this.api.columnNames({ ...request, size: NAMES_PAGE_SIZE }),
  });

  protected readonly items = computed(() => this.names.value()?.items ?? []);
  protected readonly pages = computed(() => Math.max(1, Math.ceil((this.names.value()?.total ?? 0) / NAMES_PAGE_SIZE)));

  constructor() {
    effect(() => {
      this.schemaId();
      this.query();
      untracked(() => {
        this.page.set(0);
        this.draft.set(null);
      });
    });
  }

  protected search(text: string): void {
    this.query.set(text.trim());
  }

  protected go(page: number): void {
    this.page.set(Math.min(Math.max(0, page), this.pages() - 1));
  }

  /** Opens the editor, starting from the most common meaning. */
  protected edit(name: ColumnName): void {
    if (this.draft()?.name === name.name) {
      this.draft.set(null);
      return;
    }
    const top = name.meanings[0];
    this.draft.set({ name: name.name, description: top?.description ?? '', role: top?.role ?? '', unit: '', codes: '', overwriteReviewed: false });
  }

  protected use(description: string | null, role: ColumnRole | null): void {
    const d = this.draft();
    if (d) this.draft.set({ ...d, description: description ?? '', role: role ?? d.role });
  }

  protected patch(change: Partial<NameDraft>): void {
    const d = this.draft();
    if (d) this.draft.set({ ...d, ...change });
  }

  protected apply(): void {
    const d = this.draft();
    if (!d || !d.description.trim()) return;
    this.applying.set(true);
    this.api
      .applyName({
        schemaId: this.schemaId(),
        name: d.name,
        description: d.description.trim(),
        role: d.role || null,
        unit: d.role === 'MEASURE' ? d.unit.trim() || null : null,
        values: hasCodes(d.role) ? parseCodes(d.codes) : null,
        overwriteReviewed: d.overwriteReviewed,
      })
      .subscribe({
        next: (result) => {
          this.applying.set(false);
          this.draft.set(null);
          this.toast.success(
            result.columns
              ? `${d.name}: ${result.columns} ${result.columns === 1 ? 'column now carries' : 'columns now carry'} this meaning.`
              : `${d.name}: every column already had a reviewed meaning; nothing changed.`,
          );
          this.names.reload();
          this.changed.emit();
        },
        error: () => this.applying.set(false),
      });
  }

  protected roleLabel(role: ColumnRole | null): string | null {
    return role ? (COLUMN_ROLES.find((r) => r.value === role)?.label ?? role) : null;
  }
}
