import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { ShareApi } from '@core/api/share-api.service';
import { itemPath } from '@core/api/share-models';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';

/**
 * Opens an organisation share link (`/share#<token>`; the token is in the fragment, so it never reaches a server log):
 * the signed-in user gets VIEW on the item and lands on it (replacing this page in the history).
 */
@Component({
  selector: 'eb-share-redeem',
  imports: [RouterLink, EmptyStateComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    @if (failed()) {
      <eb-empty-state icon="link" title="This link does not work" message="It may have been revoked, or it was not copied completely. Ask the person who shared it for a new link.">
        <a routerLink="/library" [queryParams]="{ tab: 'shared' }" class="eb-btn">Shared with me</a>
      </eb-empty-state>
    } @else {
      <p class="eb-muted opening" role="status"><eb-spinner [size]="14" /> Opening the shared item…</p>
    }
  </div>`,
  styles: `
    .opening {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
    }
  `,
})
export class ShareRedeemComponent implements OnInit {
  private readonly api = inject(ShareApi);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  protected readonly failed = signal(false);

  ngOnInit(): void {
    const token = this.route.snapshot.fragment;
    if (!token) {
      this.failed.set(true);
      return;
    }
    this.api.redeem(token).subscribe({
      next: (item) => void this.router.navigateByUrl(`/${itemPath(item.itemType, item.itemId)}`, { replaceUrl: true }),
      error: () => this.failed.set(true),
    });
  }
}
