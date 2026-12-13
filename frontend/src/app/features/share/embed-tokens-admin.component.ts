import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ShareApi } from '@core/api/share-api.service';
import { EmbedToken, itemPath } from '@core/api/share-models';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';

/** Admin → Public embeds: every public embed token on the server, with its use, and revoke (platform administrators). */
@Component({
  selector: 'eb-embed-tokens-admin',
  imports: [RouterLink, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-page-header title="Public embeds" subtitle="Dashboards and reports published to the web. Anonymous viewers see them with the data access of the person who created the embed." />
    <label class="only eb-check"><input type="checkbox" [checked]="activeOnly()" (change)="activeOnly.set($any($event.target).checked)" /> Active only</label>
    @if (tokens.error()) {
      <eb-error-state [error]="tokens.error()" title="Could not load the public embeds" (retry)="tokens.reload()" />
    } @else if (!tokens.value()) {
      <eb-skeleton [rows]="5" />
    } @else if (!shown().length) {
      <eb-empty-state icon="globe" title="No public embeds" message="Workspace administrators create them from the Share dialog of a published dashboard or report." />
    } @else {
      <div class="eb-table-wrap">
        <table class="eb-table">
          <thead>
            <tr><th scope="col">Item</th><th scope="col">Label</th><th scope="col">Created</th><th scope="col">Expires</th><th scope="col" class="eb-num">Requests</th><th scope="col">Sites</th><th scope="col">Status</th><th scope="col"><span class="eb-visually-hidden">Actions</span></th></tr>
          </thead>
          <tbody>
            @for (t of shown(); track t.id) {
              <tr>
                <td><a [routerLink]="'/' + path(t)">{{ t.itemName || t.itemType + ' ' + t.itemId }}</a> <span class="eb-subtle">{{ t.itemType === 'DASHBOARD' ? 'Dashboard' : 'Report' }}</span></td>
                <td>{{ t.label || '—' }}</td>
                <td><span [title]="t.createdAt | ebDateTime">{{ t.createdAt | ebAgo }}</span> by {{ t.createdBy }}</td>
                <td><span [title]="t.expiresAt | ebDateTime">{{ t.expiresAt | ebAgo }}</span></td>
                <td class="eb-num">{{ t.useCount }}</td>
                <td>{{ t.allowedOrigins.length ? t.allowedOrigins.join(', ') : 'any site' }}</td>
                <td><span class="eb-badge" [class.eb-badge--success]="t.status === 'ACTIVE'">{{ t.status === 'ACTIVE' ? 'Active' : t.status === 'EXPIRED' ? 'Expired' : 'Revoked' }}</span></td>
                <td>
                  @if (t.status === 'ACTIVE') {
                    <button type="button" class="eb-btn eb-btn--sm eb-btn--danger-ghost" [disabled]="busy()" (click)="revoke(t)">Revoke</button>
                  }
                </td>
              </tr>
            }
          </tbody>
        </table>
      </div>
    }
  </div>`,
  styles: `
    .only {
      margin-bottom: var(--eb-space-3);
    }
  `,
})
export class EmbedTokensAdminComponent {
  private readonly api = inject(ShareApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);

  protected readonly tokens = rxResource({ loader: () => this.api.embedTokens() });
  protected readonly activeOnly = signal(true);
  protected readonly shown = computed(() => (this.tokens.value() ?? []).filter((t) => !this.activeOnly() || t.status === 'ACTIVE'));
  protected readonly busy = signal(false);

  protected path(t: EmbedToken): string {
    return itemPath(t.itemType, t.itemId);
  }

  async revoke(t: EmbedToken): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Revoke this public embed?',
      message: `Every site that shows “${t.itemName ?? 'this item'}” with it stops showing data at once.`,
      confirmLabel: 'Revoke',
      danger: true,
    });
    if (!ok) return;
    this.busy.set(true);
    this.api.revokeEmbedToken(t.id).subscribe({
      next: () => {
        this.busy.set(false);
        this.toast.success('Public embed revoked.');
        this.tokens.reload();
      },
      error: () => this.busy.set(false),
    });
  }
}
