import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ShareApi } from '@core/api/share-api.service';
import { EmbedToken, ShareItemType, embedUrl, iframeSnippet } from '@core/api/share-models';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { of } from 'rxjs';
import { APP_ORIGIN, copyText, parseOrigins } from './share-common';

/**
 * The iframe snippets: SECURE (viewers sign in and see their own data) for everyone who may share, and PUBLIC
 * ("publish to web": anonymous viewers see the data as the token's creator) for workspace administrators.
 */
@Component({
  selector: 'eb-share-embed',
  imports: [IconComponent, ErrorStateComponent, SkeletonComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section aria-labelledby="embed-secure-title">
      <h3 id="embed-secure-title" class="h"><eb-icon name="lock" [size]="14" /> Secure embed</h3>
      <p class="eb-subtle">Viewers sign in to EasyBI and see their own data. It can be framed by EasyBI{{ secureSites() }}.</p>
      <pre class="eb-code snippet" aria-label="Secure embed code">{{ secureSnippet() }}</pre>
      <button type="button" class="eb-btn eb-btn--sm" (click)="copy(secureSnippet(), 'secure')"><eb-icon name="copy" [size]="14" /> {{ copied() === 'secure' ? 'Copied' : 'Copy code' }}</button>
    </section>

    <section aria-labelledby="embed-public-title" class="public">
      <h3 id="embed-public-title" class="h"><eb-icon name="globe" [size]="14" /> Public embed</h3>
      @if (config.value(); as cfg) {
        @if (!cfg.publicEnabled) {
          <p class="eb-muted">Public embedding is turned off on this server.</p>
        } @else if (!canAdmin()) {
          <p class="eb-muted">Only administrators of this space can publish it to the web.</p>
        } @else {
          <div class="eb-banner eb-banner--warning">
            <eb-icon name="alert" />
            <div class="eb-banner__body">Anyone with the code sees the published version with <strong>your</strong> data access, without signing in. It stops when it expires, is revoked, or you lose administrator rights here.</div>
          </div>
          @if (created(); as c) {
            <div class="eb-banner eb-banner--success" role="status">
              <eb-icon name="check" />
              <div class="eb-banner__body grow">
                <div class="eb-banner__title">Copy the code now: the token is not shown again.</div>
                <pre class="eb-code snippet" aria-label="Public embed code">{{ c }}</pre>
                <button type="button" class="eb-btn eb-btn--sm" (click)="copy(c, 'public')"><eb-icon name="copy" [size]="14" /> {{ copied() === 'public' ? 'Copied' : 'Copy code' }}</button>
              </div>
            </div>
          }
          <form class="create" (submit)="$event.preventDefault(); create(cfg.maxExpiryDays)" aria-label="Create a public embed">
            <div class="eb-field">
              <label for="embed-label">Label</label>
              <input id="embed-label" class="eb-input" maxlength="200" placeholder="e.g. Intranet home page" [value]="label()" (input)="label.set($any($event.target).value)" />
            </div>
            <div class="eb-field days">
              <label for="embed-days">Expires after (days)</label>
              <input id="embed-days" class="eb-input" type="number" min="1" [max]="cfg.maxExpiryDays" [value]="days() ?? cfg.defaultExpiryDays" (input)="days.set(+$any($event.target).value)" />
            </div>
            <div class="eb-field origins">
              <label for="embed-origins">Sites allowed to frame it</label>
              <textarea id="embed-origins" class="eb-textarea" rows="2" placeholder="https://intranet.example.com (one per line; empty: any site)" [value]="origins()" (input)="origins.set($any($event.target).value)"></textarea>
            </div>
            <button type="submit" class="eb-btn eb-btn--primary" [disabled]="busy()">Create public embed</button>
          </form>
          @if (tokens.error()) {
            <eb-error-state [error]="tokens.error()" title="Could not load the public embeds" (retry)="tokens.reload()" />
          } @else if (tokens.value()) {
            @let list = tokens.value()!;
            @if (list.length) {
              <ul class="tokens" role="list" aria-label="Public embeds">
                @for (t of list; track t.id) {
                  <li class="token">
                    <div class="grow">
                      <strong>{{ t.label || 'Public embed ' + t.id }}</strong>
                      <span class="eb-badge" [class.eb-badge--success]="t.status === 'ACTIVE'">{{ statusLabel(t) }}</span>
                      <div class="eb-subtle">
                        {{ t.status === 'ACTIVE' ? 'Expires' : 'Expired' }} <span [title]="t.expiresAt | ebDateTime">{{ t.expiresAt | ebAgo }}</span> ·
                        {{ t.useCount }} {{ t.useCount === 1 ? 'request' : 'requests' }} · {{ t.allowedOrigins.length ? t.allowedOrigins.join(', ') : 'any site' }}
                      </div>
                    </div>
                    @if (t.status === 'ACTIVE') {
                      <button type="button" class="eb-btn eb-btn--sm eb-btn--danger-ghost" [disabled]="busy()" (click)="revoke(t)">Revoke</button>
                    }
                  </li>
                }
              </ul>
            }
          } @else {
            <eb-skeleton [rows]="2" />
          }
        }
      } @else if (config.error()) {
        <eb-error-state [error]="config.error()" title="Could not load the embed settings" (retry)="config.reload()" />
      } @else {
        <eb-skeleton [rows]="2" />
      }
    </section>
  `,
  styles: `
    .h {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin: 0 0 var(--eb-space-2);
      font-size: var(--eb-fs-base);
    }
    .snippet {
      margin: var(--eb-space-2) 0;
      word-break: break-all;
    }
    .public {
      margin-top: var(--eb-space-5);
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-3);
    }
    .grow {
      flex: 1;
      min-width: 0;
    }
    .create {
      display: grid;
      grid-template-columns: 1fr 160px;
      gap: var(--eb-space-2) var(--eb-space-3);
      align-items: end;
      .origins {
        grid-column: 1 / -1;
      }
      button {
        justify-self: start;
      }
    }
    .tokens {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .token {
      display: flex;
      align-items: center;
      gap: var(--eb-space-3);
      padding: var(--eb-space-2) 0;
      border-bottom: 1px solid var(--eb-border-subtle);
    }
  `,
})
export class ShareEmbedComponent {
  private readonly api = inject(ShareApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);
  private readonly origin = inject(APP_ORIGIN);

  readonly type = input.required<ShareItemType>();
  readonly itemId = input.required<number>();
  readonly name = input.required<string>();
  readonly canAdmin = input(false);

  protected readonly config = rxResource({ loader: () => this.api.embedConfig() });
  protected readonly tokens = rxResource({
    request: () => ({ type: this.type(), id: this.itemId(), allowed: this.canAdmin() && !!this.config.value()?.publicEnabled }),
    loader: ({ request }) => (request.allowed ? this.api.embedTokens(request.type, request.id) : of([] as EmbedToken[])),
  });
  protected readonly secureSnippet = computed(() => iframeSnippet(embedUrl(this.origin, this.type(), this.itemId()), this.name()));
  protected readonly secureSites = computed(() => {
    const sites = this.config.value()?.allowedOrigins ?? [];
    return sites.length ? ` and ${sites.join(', ')}` : ' pages only (an administrator can allow other sites)';
  });

  protected readonly label = signal('');
  protected readonly days = signal<number | null>(null);
  protected readonly origins = signal('');
  protected readonly busy = signal(false);
  protected readonly created = signal<string | null>(null);
  protected readonly copied = signal<'secure' | 'public' | null>(null);

  create(maxDays: number): void {
    const days = this.days();
    if (days !== null && (!Number.isInteger(days) || days < 1 || days > maxDays)) {
      this.toast.warning(`Choose an expiry of 1 to ${maxDays} days.`);
      return;
    }
    this.busy.set(true);
    this.api
      .createEmbedToken({
        itemType: this.type(),
        itemId: this.itemId(),
        label: this.label().trim() || null,
        expiresInDays: days,
        allowedOrigins: parseOrigins(this.origins()),
      })
      .subscribe({
        next: (c) => {
          this.busy.set(false);
          this.copied.set(null);
          this.created.set(iframeSnippet(embedUrl(this.origin, this.type(), this.itemId(), c.token), this.name()));
          this.label.set('');
          this.origins.set('');
          this.tokens.reload();
        },
        error: () => this.busy.set(false),
      });
  }

  async revoke(t: EmbedToken): Promise<void> {
    const ok = await this.dialogs.confirm({
      title: 'Revoke this public embed?',
      message: 'Every site that shows it stops showing data at once. This cannot be undone.',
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

  protected statusLabel(t: EmbedToken): string {
    return t.status === 'ACTIVE' ? 'Active' : t.status === 'EXPIRED' ? 'Expired' : 'Revoked';
  }

  async copy(text: string, which: 'secure' | 'public'): Promise<void> {
    if (await copyText(text)) {
      this.copied.set(which);
    } else {
      this.toast.warning('Copying is blocked by the browser. Select the code and copy it by hand.');
    }
  }
}
