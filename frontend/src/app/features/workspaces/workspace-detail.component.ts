import { TitleCasePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, linkedSignal, numberAttribute, signal, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { LibraryItem, LibraryQuery, MEMBER_ROLES, MemberRole, MemberView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { FavoriteButtonComponent } from '@features/library/favorite-button.component';
import { FavoriteService } from '@features/library/favorite.service';
import { LibraryCardComponent } from '@features/library/library-card.component';
import { itemKey } from '@features/library/library-items';
import { libraryList } from '@features/library/library-list';
import { UserPickerComponent } from '@shared/catalog/user-picker.component';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { TabsComponent } from '@shared/components/tabs/tabs.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { spaceCover, spaceIcon } from '@shared/spaces/space-style';
import { ROLE_LABELS, spaceInk } from './space-format';
import { CONTENT_EMPTY, SpaceTab, isContentTab, parseSpaceTab, sameQuery, spaceQuery, spaceTabs } from './space-tabs';
import { WorkspaceEditDialogComponent } from './workspace-edit-dialog.component';

const ROLE_HELP: Record<MemberRole, string> = {
  ADMIN: 'Manages members and everything in the workspace',
  CONTRIBUTOR: 'Creates and edits content',
  VIEWER: 'Views published content',
};

/**
 * A space: cover (colour, icon, name, star, edit, archive) and tabs Overview / Dashboards / Reports / Datasets /
 * Members (`?tab=`). Content comes from the Library filtered to this space; only space admins change things.
 */
@Component({
  selector: 'eb-workspace-detail',
  imports: [
    RouterLink,
    TitleCasePipe,
    IconComponent,
    TabsComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SkeletonComponent,
    SpinnerComponent,
    UserPickerComponent,
    FavoriteButtonComponent,
    LibraryCardComponent,
    AgoPipe,
    DateTimePipe,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './workspace-detail.component.html',
  styleUrl: './workspace-detail.component.scss',
})
export class WorkspaceDetailComponent {
  private readonly api = inject(WorkspaceApi);
  private readonly auth = inject(AuthService);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly breadcrumbs = inject(BreadcrumbService);
  private readonly favorites = inject(FavoriteService);

  readonly workspaceId = input.required<number, unknown>({ transform: numberAttribute });
  /** Query param `?tab=`, bound by the router. */
  readonly tab = input<string | undefined>();

  protected readonly roles = MEMBER_ROLES;
  protected readonly roleHelp = ROLE_HELP;
  protected readonly roleLabels = ROLE_LABELS;
  protected readonly key = itemKey;
  protected readonly detail = rxResource({
    request: () => this.workspaceId(),
    loader: ({ request }) => this.api.get(request),
  });
  protected readonly space = computed(() => this.detail.value()?.workspace ?? null);
  protected readonly canAdmin = computed(() => {
    const ws = this.space();
    return !!ws && (ws.myRole === 'ADMIN' || this.auth.hasAnyRole(['PLATFORM_ADMIN']));
  });
  protected readonly memberIds = computed(() => (this.detail.value()?.members ?? []).map((m) => m.userId));
  protected readonly me = computed(() => this.auth.user()?.id ?? null);

  // Cover
  protected readonly cover = computed(() => spaceCover({ color: this.space()?.color ?? null }));
  protected readonly ink = computed(() => spaceInk({ color: this.space()?.color ?? null }));
  protected readonly icon = computed(() => spaceIcon({ icon: this.space()?.icon ?? null }));
  /** Star state; follows the loaded space, changed optimistically here. */
  protected readonly favorite = linkedSignal(() => !!this.space()?.favorite);

  // Tabs and content
  protected readonly activeTab = computed(() => parseSpaceTab(this.tab()));
  protected readonly tabs = computed(() => {
    const ws = this.space();
    return ws ? spaceTabs(ws, this.detail.value()!.members.length) : [];
  });
  protected readonly contentTab = computed(() => {
    const tab = this.activeTab();
    return isContentTab(tab) ? tab : null;
  });
  protected readonly contentEmpty = CONTENT_EMPTY;
  private readonly query = computed<LibraryQuery>(() => spaceQuery(this.activeTab(), this.workspaceId()), { equal: sameQuery });
  protected readonly content = libraryList(this.query);
  /** Overview: the latest changes in this space (the space itself is not content). */
  protected readonly recent = computed(() => this.content.items().filter((i) => i.type !== 'SPACE'));

  // Members
  protected readonly newUserId = signal<number | null>(null);
  protected readonly newRole = signal<MemberRole>('VIEWER');
  protected readonly pending = signal<number | 'add' | 'archive' | null>(null);

  constructor() {
    effect(() => {
      const ws = this.space();
      untracked(() =>
        this.breadcrumbs.set([
          { label: 'Spaces', url: '/workspaces' },
          { label: ws?.name ?? 'Workspace', url: null },
        ]),
      );
    });
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.isNotFound;
  }

  selectTab(tab: string): void {
    const value = parseSpaceTab(tab);
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { tab: value === 'overview' ? null : value },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }

  protected toggleFavorite(favorite: boolean): void {
    const ws = this.space();
    if (!ws) return;
    this.favorite.set(favorite);
    this.favorites.set('SPACE', ws.id, ws.name, favorite).subscribe((ok) => {
      if (!ok) this.favorite.set(!favorite);
    });
  }

  protected favoriteItem(item: LibraryItem, favorite: boolean): void {
    this.content.setFavorite(item, favorite);
  }

  edit(): void {
    const ws = this.space();
    if (!ws) return;
    this.dialogs.open<boolean>(WorkspaceEditDialogComponent, ws, { width: '560px' }).closed.subscribe((saved) => {
      if (saved) {
        this.toast.success('Space updated.');
        this.detail.reload();
      }
    });
  }

  add(): void {
    const userId = this.newUserId();
    if (userId === null) return;
    this.pending.set('add');
    this.api.setMember(this.workspaceId(), userId, this.newRole()).subscribe({
      next: () => {
        this.pending.set(null);
        this.newUserId.set(null);
        this.toast.success('Member added.');
        this.detail.reload();
      },
      error: () => this.pending.set(null),
    });
  }

  changeRole(member: MemberView, role: string): void {
    if (role === member.role || !MEMBER_ROLES.includes(role as MemberRole)) return;
    this.pending.set(member.userId);
    this.api.setMember(this.workspaceId(), member.userId, role as MemberRole).subscribe({
      next: () => {
        this.pending.set(null);
        this.toast.success(`${member.displayName || member.username} is now ${role.toLowerCase()}.`);
        this.detail.reload();
      },
      // The select shows the old role again after reload (e.g. "needs at least one administrator").
      error: () => {
        this.pending.set(null);
        this.detail.reload();
      },
    });
  }

  async remove(member: MemberView): Promise<void> {
    const name = member.displayName || member.username;
    const ok = await this.dialogs.confirm({
      title: 'Remove member?',
      message: `${name} will lose access to this workspace and its content.`,
      confirmLabel: 'Remove',
      danger: true,
    });
    if (!ok) return;
    this.pending.set(member.userId);
    this.api.removeMember(this.workspaceId(), member.userId).subscribe({
      next: () => {
        this.pending.set(null);
        this.toast.success(`${name} removed.`);
        this.detail.reload();
      },
      error: () => this.pending.set(null),
    });
  }

  async archive(): Promise<void> {
    const ws = this.space();
    if (!ws) return;
    const ok = await this.dialogs.confirm({
      title: `Archive “${ws.name}”?`,
      message: 'The workspace disappears for all members. Its content is kept and can be restored by an administrator.',
      confirmLabel: 'Archive workspace',
      danger: true,
    });
    if (!ok) return;
    this.pending.set('archive');
    this.api.archive(ws.id).subscribe({
      next: () => {
        this.toast.success(`“${ws.name}” archived.`);
        void this.router.navigate(['/workspaces']);
      },
      error: () => this.pending.set(null),
    });
  }
}
