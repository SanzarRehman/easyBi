import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmbedBrowser } from './embed-browser';

/**
 * Shown by a SECURE embed to a viewer who is not signed in. Sign-in happens in a top-level window (identity providers
 * refuse to be framed); when it reports back the embed reloads. If the browser still does not send the sign-in to the
 * frame (third-party cookies blocked, or a site on another domain), the viewer can open the item in EasyBI instead.
 */
@Component({
  selector: 'eb-embed-sign-in',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="gate" role="region" aria-label="Sign in">
    <eb-icon name="lock" [size]="28" />
    @if (blocked()) {
      <h2>Your browser did not share your sign-in with this page</h2>
      <p class="eb-muted">This happens when the page is on another site or third-party cookies are blocked. Open it in EasyBI instead.</p>
    } @else {
      <h2>Sign in to see this {{ noun() }}</h2>
      <p class="eb-muted">You see the data your EasyBI access allows.</p>
      <button type="button" class="eb-btn eb-btn--primary" (click)="signIn()">Sign in</button>
      @if (popupBlocked()) {
        <p class="eb-subtle">The sign-in window was blocked. Allow pop-ups for this page, or open it in EasyBI.</p>
      }
    }
    <a class="eb-btn eb-btn--sm eb-btn--ghost" [href]="openUrl()" target="_blank" rel="noopener"><eb-icon name="external" [size]="14" /> Open in EasyBI</a>
  </div>`,
  styles: `
    .gate {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: var(--eb-space-3);
      min-height: 60vh;
      padding: var(--eb-space-6);
      text-align: center;
      color: var(--eb-text);
      h2 {
        margin: 0;
        font-size: var(--eb-fs-lg);
      }
      p {
        margin: 0;
        max-width: 420px;
      }
    }
  `,
})
export class EmbedSignInComponent {
  private readonly browser = inject(EmbedBrowser);

  readonly noun = input('dashboard');
  /** The path of the item in the app, opened in a new tab. */
  readonly openUrl = input.required<string>();
  /** A sign-in was tried and the frame still is not signed in. */
  readonly blocked = input(false);

  protected readonly popupBlocked = signal(false);

  signIn(): void {
    this.browser.markSignInAttempt();
    const opened = this.browser.openSignIn(() => this.browser.reload());
    this.popupBlocked.set(!opened);
  }
}
