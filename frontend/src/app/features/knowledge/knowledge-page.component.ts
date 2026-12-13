import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { Readiness } from '@core/api/knowledge-models';
import { AuthService } from '@core/auth/auth.service';
import { AI_DESCRIPTION_ADMINS } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { TabItem, TabsComponent } from '@shared/components/tabs/tabs.component';
import { MetadataIoMenuComponent } from '../metadata-io/shortcut/metadata-io-menu.component';
import { ChangesPanelComponent } from './changes-panel.component';
import { ColumnNamesPanelComponent } from './column-names-panel.component';
import { DocumentsPanelComponent } from './documents-panel.component';
import { ExamplesPanelComponent } from './examples-panel.component';
import { FeedbackPanelComponent } from './feedback-panel.component';
import { InboxPanelComponent } from './inbox-panel.component';
import { ReadinessPanelComponent } from './readiness-panel.component';
import { TypedJoinPanelComponent } from './typed-join-panel.component';

export type KnowledgeTab = 'readiness' | 'inbox' | 'names' | 'joins' | 'documents' | 'changes' | 'feedback' | 'examples';
const TABS: readonly KnowledgeTab[] = ['readiness', 'inbox', 'names', 'joins', 'documents', 'changes', 'feedback', 'examples'];

/**
 * /knowledge (stewards): prepare the data for questions. Readiness per schema, the review inbox, shared column
 * names, typed joins, documents (specs and change requests read into facts), the changes scans found, and what
 * Ask learns from use (ratings of its answers, verified examples). Tab and
 * schema live in the URL (?tab=inbox&schema=3) so a link (a Feed item, say) opens the same view.
 */
@Component({
  selector: 'eb-knowledge-page',
  imports: [
    RouterLink,
    MetadataIoMenuComponent,
    IconComponent,
    PageHeaderComponent,
    ErrorStateComponent,
    SkeletonComponent,
    TabsComponent,
    ReadinessPanelComponent,
    InboxPanelComponent,
    ColumnNamesPanelComponent,
    TypedJoinPanelComponent,
    DocumentsPanelComponent,
    ChangesPanelComponent,
    FeedbackPanelComponent,
    ExamplesPanelComponent,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './knowledge-page.component.html',
  styleUrl: './knowledge-page.component.scss',
})
export class KnowledgePageComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly canManage = computed(() => this.auth.hasAnyRole(AI_DESCRIPTION_ADMINS));
  protected readonly tab = signal<KnowledgeTab>(initialTab(this.route.snapshot.queryParamMap.get('tab')));
  protected readonly schemaId = signal<number | null>(numberOrNull(this.route.snapshot.queryParamMap.get('schema')));

  protected readonly readiness = rxResource({ loader: () => this.api.readiness() });
  protected readonly schemas = computed(() => this.readiness.value() ?? []);
  protected readonly shown = computed(() => {
    const id = this.schemaId();
    return id === null ? this.schemas() : this.schemas().filter((r) => r.schemaId === id);
  });
  /** Column names need one schema: the chosen one, else the first. */
  protected readonly namesSchema = computed(() => this.schemaId() ?? this.schemas()[0]?.schemaId ?? null);
  protected readonly schemaName = computed(() => this.schemas().find((r) => r.schemaId === this.schemaId())?.schema ?? null);

  protected readonly tabs = computed<TabItem[]>(() => {
    const pending = this.shown().reduce((n, r) => n + (r.described - r.reviewed) + r.joinsPending, 0);
    return [
      { id: 'readiness', label: 'Readiness' },
      { id: 'inbox', label: 'Review inbox', count: this.readiness.value() ? Math.max(0, pending) : null },
      { id: 'names', label: 'Column names' },
      { id: 'joins', label: 'Joins' },
      { id: 'documents', label: 'Documents' },
      { id: 'changes', label: 'Changes' },
      { id: 'feedback', label: 'Answer feedback' },
      { id: 'examples', label: 'Verified examples' },
    ];
  });

  protected selectTab(id: string): void {
    this.tab.set(initialTab(id));
    this.syncUrl();
  }

  protected selectSchema(value: string): void {
    this.schemaId.set(numberOrNull(value));
    this.syncUrl();
  }

  protected openInbox(schemaId: number): void {
    this.schemaId.set(schemaId);
    this.selectTab('inbox');
  }

  /** A schema's AI use changed: swap in its new readiness without reloading the rest. */
  protected replace(updated: Readiness): void {
    this.readiness.update((list) => list?.map((r) => (r.schemaId === updated.schemaId ? updated : r)));
  }

  protected refresh(): void {
    this.readiness.reload();
  }

  private syncUrl(): void {
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { tab: this.tab() === 'readiness' ? null : this.tab(), schema: this.schemaId() },
      replaceUrl: true,
    });
  }
}

function initialTab(value: string | null): KnowledgeTab {
  return TABS.includes(value as KnowledgeTab) ? (value as KnowledgeTab) : 'readiness';
}

function numberOrNull(value: string | null): number | null {
  const n = value ? Number(value) : NaN;
  return Number.isInteger(n) && n > 0 ? n : null;
}
