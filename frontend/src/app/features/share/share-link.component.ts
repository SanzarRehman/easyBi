import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { ShareApi } from '@core/api/share-api.service';
import { ShareItemType, SharesView, shareLinkUrl } from '@core/api/share-models';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { APP_ORIGIN, copyText } from './share-common';

/**
 * The organisation link: anyone signed in to EasyBI who opens it can view the item. Only a hash of the token is kept,
 * so the link is shown once, right after it is created; revoking it removes the access it gave.
 */
@Component({
  selector: 'eb-share-link',
  imports: [IconComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="eb-subtle intro">Anyone signed in to EasyBI who opens the link can view the published version.</p>
    @if (createdUrl(); as url) {
      <div class="eb-banner eb-banner--success" role="status">
        <eb-icon name="link" />
        <div class="eb-banner__body grow">
          <div class="eb-banner__title">Copy the link now: it is not shown again.</div>
          <div class="copy-row">
            <label class="eb-visually-hidden" for="share-link-url">Share link</label>
            <input id="share-link-url" class="eb-input eb-input--sm eb-mono" readonly [value]="url" (focus)="$any($event.target).select()" />
            <button type="button" class="eb-btn eb-btn--sm" (click)="copy(url)"><eb-icon name="copy" [size]="14" /> {{ copied() ? 'Copied' : 'Copy link' }}</button>
          </div>
        </div>
      </div>
    }
    @if (view().link; as link) {
      <div class="active">
        <div class="grow">
          <strong>A link is active.</strong>
          <div class="eb-subtle">
            Created <span [title]="link.createdAt | ebDateTime">{{ link.createdAt | ebAgo }}</span> by {{ link.createdBy }} ·
            opened by {{ link.usedBy }} {{ link.usedBy === 1 ? 'person' : 'people' }}
          </div>
        </div>
        <button type="button" class="eb-btn eb-btn--sm eb-btn--danger-ghost" [disabled]="busy()" (click)="revoke()">Revoke link</button>
      </div>
    } @else {
      <button type="button" class="eb-btn eb-btn--primary" [disabled]="busy()" (click)="create()"><eb-icon name="link" [size]="14" /> Create link</button>
    }
  `,
  styles: `
    .intro {
      margin: 0 0 var(--eb-space-3);
    }
    .eb-banner {
      margin-bottom: var(--eb-space-3);
    }
    .grow {
      flex: 1;
      min-width: 0;
    }
    .copy-row {
      display: flex;
      gap: var(--eb-space-2);
      margin-top: var(--eb-space-2);
    }
    .active {
      display: flex;
      align-items: center;
      gap: var(--eb-space-3);
    }
  `,
})
export class ShareLinkComponent {
  private readonly api = inject(ShareApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);
  private readonly origin = inject(APP_ORIGIN);

  readonly type = input.required<ShareItemType>();
  readonly itemId = input.required<number>();
  readonly view = input.required<SharesView>();
  readonly changed = output<void>();

  private readonly token = signal<string | null>(null);
  protected readonly createdUrl = computed(() => {
    const token = this.token();
    return token ? shareLinkUrl(this.origin, token) : null;
  });
  protected readonly busy = signal(false);
  protected readonly copied = signal(false);

  create(): void {
    this.busy.set(true);
    this.api.createLink(this.type(), this.itemId()).subscribe({
      next: (created) => {
        this.busy.set(false);
        this.copied.set(false);
        this.token.set(created.token);
        this.changed.emit();
      },
      error: () => this.busy.set(false),
    });
  }

  async revoke(): Promise<void> {
    const n = this.view().link?.usedBy ?? 0;
    const ok = await this.dialogs.confirm({
      title: 'Revoke the link?',
      message: n ? `The link stops working and the ${n} ${n === 1 ? 'person' : 'people'} who opened it lose access (people you shared with directly keep it).` : 'The link stops working.',
      confirmLabel: 'Revoke link',
      danger: true,
    });
    if (!ok) return;
    this.busy.set(true);
    this.api.revokeLink(this.type(), this.itemId()).subscribe({
      next: () => {
        this.busy.set(false);
        this.token.set(null);
        this.toast.success('Link revoked.');
        this.changed.emit();
      },
      error: () => this.busy.set(false),
    });
  }

  async copy(text: string): Promise<void> {
    if (await copyText(text)) {
      this.copied.set(true);
    } else {
      this.toast.warning('Copying is blocked by the browser. Select the link and copy it by hand.');
    }
  }
}
