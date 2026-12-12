import { ChangeDetectionStrategy, Component, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Title } from '@angular/platform-browser';
import { Router, RouterLink } from '@angular/router';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { DomainView, MappingView, SynonymView, TermView } from '@core/api/glossary-models';
import { AuthService } from '@core/auth/auth.service';
import { GLOSSARY_STEWARDS } from '@core/auth/roles';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { Observable } from 'rxjs';
import {
  REVISION_LABELS,
  TARGET_META,
  TARGET_STATUS_LABELS,
  TermAction,
  actionLabel,
  allowedActions,
  canChangeParts,
  mappingLink,
  revisionRows,
  wordDiff,
} from '../glossary-meta';
import { TermStatusComponent } from '../term-status.component';
import { MappingDialogComponent, MappingDialogData } from '../terms/mapping-dialog.component';
import { TermActionData, TermActionDialogComponent, WorkflowAction } from '../terms/term-action-dialog.component';
import { TermDialogComponent, TermDialogData } from '../terms/term-dialog.component';
import { TermHistoryComponent } from './term-history.component';
import { TermOntologyComponent } from './term-ontology.component';

export type TermTab = 'overview' | 'meaning' | 'mappings' | 'history';
const TABS: readonly TermTab[] = ['overview', 'meaning', 'mappings', 'history'];

/**
 * One term (/glossary/terms/:id): definition, status, domain, owner, synonyms, mappings, replacement links, review
 * comment, a pending revision next to the live text, its meaning for Ask (kind, table, formula, related terms), and the
 * history. Stewards get the actions the status allows.
 */
@Component({
  selector: 'eb-term-detail',
  imports: [
    RouterLink,
    IconComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    TabsComponent,
    TermStatusComponent,
    TermHistoryComponent,
    TermOntologyComponent,
    AgoPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './term-detail.component.html',
  styleUrl: './term-detail.component.scss',
})
export class TermDetailComponent {
  private readonly api = inject(GlossaryApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly title = inject(Title);

  /** Route parameter and ?tab=. */
  readonly id = input.required<number, unknown>({ transform: numberAttribute });
  readonly tab = input<string | undefined>();

  protected readonly canManage = computed(() => this.auth.hasAnyRole(GLOSSARY_STEWARDS));
  protected readonly term = rxResource({ request: () => this.id(), loader: ({ request }) => this.api.term(request) });
  private readonly domains = rxResource({
    request: () => (this.canManage() ? true : undefined),
    loader: () => this.api.domains(),
  });

  protected readonly activeTab = computed<TermTab>(() => {
    const tab = this.tab() as TermTab | undefined;
    return tab && TABS.includes(tab) ? tab : 'overview';
  });
  protected readonly tabs = computed<TabItem[]>(() => [
    { id: 'overview', label: 'Overview' },
    { id: 'meaning', label: 'Meaning' },
    { id: 'mappings', label: 'Mappings', count: this.term.value()?.mappings.length ?? null },
    { id: 'history', label: 'History' },
  ]);

  protected readonly revision = computed(() => this.term.value()?.pendingRevision?.status ?? null);
  protected readonly actions = computed<TermAction[]>(() => {
    const t = this.term.value();
    return t && this.canManage() ? allowedActions(t.status, this.revision()) : [];
  });
  protected readonly primaryAction = computed(() => this.actions().find((a) => a === 'submit' || a === 'approve' || a === 'restore') ?? null);
  protected readonly editParts = computed(() => {
    const t = this.term.value();
    return !!t && this.canManage() && canChangeParts(t.status);
  });
  protected readonly rows = computed(() => {
    const t = this.term.value();
    return t ? revisionRows(t) : [];
  });
  protected readonly definitionDiff = computed(() => {
    const t = this.term.value();
    return t?.pendingRevision ? wordDiff(t.definition, t.pendingRevision.definition) : [];
  });

  protected readonly busy = signal(false);
  protected readonly synonym = signal('');
  /** Bumped after every change, so the history tab reloads. */
  protected readonly changes = signal(0);

  protected readonly actionLabel = actionLabel;
  protected readonly revisionLabels = REVISION_LABELS;
  protected readonly targetMeta = TARGET_META;
  protected readonly targetStatusLabel = (m: MappingView) => (m.targetStatus === 'ACTIVE' ? null : TARGET_STATUS_LABELS[m.targetStatus]);
  protected readonly link = mappingLink;

  constructor() {
    effect(() => {
      const t = this.term.value();
      untracked(() => {
        if (!t) return;
        this.breadcrumbs.set([
          { label: 'Glossary', url: '/glossary' },
          ...(t.domain ? [{ label: t.domain.name, url: `/glossary?domainId=${t.domain.id}` }] : []),
          { label: t.name, url: null },
        ]);
        this.title.setTitle(`${t.name} · Glossary · EasyBI`);
      });
    });
  }

  selectTab(tab: string): void {
    void this.router.navigate([], { queryParams: { tab: tab === 'overview' ? null : tab }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.isNotFound;
  }

  protected isForbidden(error: unknown): boolean {
    return error instanceof ApiError && error.isForbidden;
  }

  run(action: TermAction): void {
    const term = this.term.value();
    if (!term || this.busy()) return;
    switch (action) {
      case 'edit':
        return this.edit(term);
      case 'delete':
        return void this.remove(term);
      case 'discard':
        return void this.discard(term);
      default:
        return this.workflow(term, action);
    }
  }

  addSynonym(): void {
    const term = this.term.value();
    const synonym = this.synonym().trim();
    if (!term || !synonym) return;
    this.apply(this.api.addSynonym(term.id, synonym), () => this.synonym.set(''));
  }

  removeSynonym(s: SynonymView): void {
    const term = this.term.value();
    if (term) this.apply(this.api.removeSynonym(term.id, s.id));
  }

  addMapping(): void {
    const term = this.term.value();
    if (!term) return;
    this.dialogs
      .open<TermView, MappingDialogData, MappingDialogComponent>(MappingDialogComponent, { term }, { width: '560px' })
      .closed.subscribe((updated) => updated && this.updated(updated, 'Mapping added.'));
  }

  removeMapping(m: MappingView): void {
    const term = this.term.value();
    if (term) this.apply(this.api.removeMapping(term.id, m.id), () => this.toast.success(`Mapping to ${m.label} removed.`));
  }

  private edit(term: TermView): void {
    const data: TermDialogData = { term, domains: this.domains.value() ?? (term.domain ? [toDomainView(term)] : []) };
    this.dialogs.open<TermView, TermDialogData, TermDialogComponent>(TermDialogComponent, data, { width: '600px' }).closed.subscribe((updated) => {
      if (updated) {
        this.updated(updated, term.status === 'APPROVED' ? 'Revision saved. The approved text stays live until the revision is approved.' : 'Term saved.');
      } else {
        // Cancelled, or closed after a stale-version conflict: show what is stored now.
        this.term.reload();
      }
    });
  }

  private workflow(term: TermView, action: WorkflowAction): void {
    this.dialogs
      .open<TermView, TermActionData, TermActionDialogComponent>(TermActionDialogComponent, { term, action }, { width: '520px' })
      .closed.subscribe((updated) => updated && this.updated(updated));
  }

  private async remove(term: TermView): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: `Delete “${term.name}”?`,
      message: 'The draft, its synonyms and mappings are deleted. This cannot be undone.',
      confirmLabel: 'Delete draft',
      danger: true,
    });
    if (!ok) return;
    this.busy.set(true);
    this.api.deleteTerm(term.id).subscribe({
      next: () => {
        this.toast.success(`“${term.name}” was deleted.`);
        void this.router.navigate(['/glossary']);
      },
      error: () => this.busy.set(false),
    });
  }

  private async discard(term: TermView): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Discard the pending revision?',
      message: 'The edits waiting for review are dropped. The approved text does not change.',
      confirmLabel: 'Discard revision',
      danger: true,
    });
    if (ok) this.apply(this.api.discardRevision(term.id), () => this.toast.success('Revision discarded.'));
  }

  /** Runs a write that answers the updated term; errors toast (409 messages come from the server). */
  private apply(call: Observable<TermView>, after?: () => void): void {
    this.busy.set(true);
    call.subscribe({
      next: (t) => {
        this.updated(t);
        after?.();
      },
      error: () => this.busy.set(false),
    });
  }

  private updated(term: TermView, message?: string): void {
    this.busy.set(false);
    this.term.set(term);
    this.changes.update((n) => n + 1);
    if (message) this.toast.success(message);
  }
}

/** The term's own domain as a one-item list, when the domain list could not be loaded. */
function toDomainView(term: TermView): DomainView {
  const d = term.domain!;
  return { id: d.id, key: d.key, name: d.name, description: null, owner: null, parent: null, termCount: 0, childCount: 0, createdBy: '', createdAt: '', updatedBy: null, updatedAt: null };
}
