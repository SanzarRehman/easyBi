import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { DomainView, TermStatus, TermView } from '@core/api/glossary-models';
import { AuthService } from '@core/auth/auth.service';
import { GLOSSARY_STEWARDS } from '@core/auth/roles';
import { ApiError, errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { MetadataIoMenuComponent } from '@features/metadata-io/shortcut/metadata-io-menu.component';
import { Subject, debounceTime } from 'rxjs';
import { DomainDialogComponent, DomainDialogData, DomainDialogMode } from '../domains/domain-dialog.component';
import { DomainTreeComponent } from '../domains/domain-tree.component';
import { STATUS_META, TERM_STATUSES, domainPath } from '../glossary-meta';
import { TermStatusComponent } from '../term-status.component';
import { TermDialogComponent, TermDialogData } from '../terms/term-dialog.component';

export const PAGE_SIZE = 20;
export const SEARCH_DEBOUNCE_MS = 300;
const SYNONYMS_SHOWN = 3;

function optionalId(value: unknown): number | null {
  const n = Number(value);
  return value === null || value === undefined || value === '' || !Number.isInteger(n) || n <= 0 ? null : n;
}

function pageNumber(value: unknown): number {
  const n = Number(value);
  return Number.isInteger(n) && n > 0 ? n : 0;
}

function termStatus(value: unknown): TermStatus | null {
  return TERM_STATUSES.includes(value as TermStatus) ? (value as TermStatus) : null;
}

/**
 * Glossary home (/glossary): domain tree with term counts on the left, the term list on the right with search,
 * status chips, the domain filter and paging; the filters live in the URL (?q=&status=&domainId=&page=). Stewards
 * create terms and manage domains here.
 */
@Component({
  selector: 'eb-glossary-home',
  imports: [
    RouterLink,
    IconComponent,
    PageHeaderComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    DomainTreeComponent,
    TermStatusComponent,
    AgoPipe,
    DateTimePipe,
    MetadataIoMenuComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './glossary-home.component.html',
  styleUrl: './glossary-home.component.scss',
})
export class GlossaryHomeComponent {
  private readonly api = inject(GlossaryApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);

  /** Query parameters. */
  readonly q = input<string | undefined>();
  readonly status = input<TermStatus | null, unknown>(null, { transform: termStatus });
  readonly domainId = input<number | null, unknown>(null, { transform: optionalId });
  readonly page = input<number, unknown>(0, { transform: pageNumber });

  protected readonly statuses = TERM_STATUSES;
  protected readonly statusMeta = STATUS_META;
  protected readonly synonymsShown = SYNONYMS_SHOWN;
  protected readonly canManage = computed(() => this.auth.hasAnyRole(GLOSSARY_STEWARDS));
  protected readonly text = signal('');

  protected readonly domains = rxResource({ loader: () => this.api.domains() });
  protected readonly terms = rxResource({
    request: () => ({ q: (this.q() ?? '').trim(), status: this.status(), domainId: this.domainId(), page: this.page() }),
    loader: ({ request }) => this.api.terms({ ...request, size: PAGE_SIZE }),
  });

  protected readonly domainList = computed(() => this.domains.value() ?? []);
  protected readonly selectedDomain = computed(() => this.domainList().find((d) => d.id === this.domainId()) ?? null);
  protected readonly filtered = computed(() => !!(this.q() ?? '').trim() || !!this.status() || this.domainId() !== null);
  protected readonly range = computed(() => {
    const p = this.terms.value();
    if (!p || !p.total) return null;
    const from = p.page * p.size + 1;
    return { from, to: Math.min(p.total, from + p.items.length - 1), total: p.total, hasPrev: p.page > 0, hasNext: (p.page + 1) * p.size < p.total };
  });

  private readonly typed$ = new Subject<string>();

  constructor() {
    // Follow the URL (back button, links), but never rewrite what is being typed ("net " stays "net ").
    effect(() => {
      const q = this.q() ?? '';
      untracked(() => {
        if (q.trim() !== this.text().trim()) this.text.set(q);
      });
    });
    this.typed$.pipe(debounceTime(SEARCH_DEBOUNCE_MS), takeUntilDestroyed(inject(DestroyRef))).subscribe((q) => this.go({ q: q.trim() || null, page: null }));
  }

  protected isForbidden(error: unknown): boolean {
    return error instanceof ApiError && error.isForbidden;
  }

  protected domainLabel(id: number | null | undefined): string {
    return domainPath(this.domainList(), id);
  }

  onSearch(text: string): void {
    this.text.set(text);
    this.typed$.next(text);
  }

  setStatus(status: TermStatus | null): void {
    this.go({ status, page: null });
  }

  setDomain(id: number | null): void {
    this.go({ domainId: id, page: null });
  }

  setPage(page: number): void {
    this.go({ page: page > 0 ? page : null });
  }

  clearFilters(): void {
    this.text.set('');
    this.go({ q: null, status: null, domainId: null, page: null });
  }

  newTerm(): void {
    const data: TermDialogData = { domains: this.domainList(), domainId: this.domainId() };
    this.dialogs
      .open<TermView, TermDialogData, TermDialogComponent>(TermDialogComponent, data, { width: '600px' })
      .closed.subscribe((term) => {
        if (term) {
          this.toast.success(`“${term.name}” was created as a draft.`);
          void this.router.navigate(['/glossary/terms', term.id]);
        }
      });
  }

  openDomain(mode: DomainDialogMode, domain?: DomainView, parentId?: number | null): void {
    const data: DomainDialogData = { mode, domains: this.domainList(), domain, parentId };
    this.dialogs.open<DomainView, DomainDialogData, DomainDialogComponent>(DomainDialogComponent, data).closed.subscribe((saved) => {
      if (saved) {
        this.domains.reload();
        if (mode !== 'create') this.terms.reload();
      }
    });
  }

  async deleteDomain(domain: DomainView): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete domain “${domain.name}”?`,
      message: 'Only an empty domain can be deleted: move or delete its terms and sub-domains first.',
      confirmLabel: 'Delete domain',
      danger: true,
    });
    if (!ok) return;
    this.api.deleteDomain(domain.id, { silent: true }).subscribe({
      next: () => {
        this.toast.success(`Domain “${domain.name}” was deleted.`);
        if (this.domainId() === domain.id) this.setDomain(null);
        this.domains.reload();
      },
      error: (e: unknown) => {
        const conflict = e instanceof ApiError && e.isConflict;
        this.toast.error(
          conflict ? `“${domain.name}” still has terms or sub-domains. Move or delete them first, then delete the domain.` : errorMessage(e),
          'Domain not deleted',
        );
      },
    });
  }

  private go(params: Record<string, string | number | null>): void {
    void this.router.navigate([], { queryParams: params, queryParamsHandling: 'merge' });
  }
}
