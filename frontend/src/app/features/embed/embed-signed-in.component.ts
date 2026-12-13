import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { LogoComponent } from '@shared/components/logo/logo.component';
import { EmbedBrowser } from './embed-browser';

/** The sign-in window of a SECURE embed lands here once signed in: it tells the embed and closes itself. */
@Component({
  selector: 'eb-embed-signed-in',
  imports: [LogoComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="done" role="status">
    <eb-logo />
    <h1>You are signed in</h1>
    <p class="eb-muted">{{ notified() ? 'Going back to the page that asked…' : 'You can close this window and reload the page that asked.' }}</p>
  </div>`,
  styles: `
    .done {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--eb-space-3);
      padding: var(--eb-space-12) var(--eb-space-6);
      text-align: center;
      h1 {
        margin: 0;
        font-size: var(--eb-fs-xl);
      }
    }
  `,
})
export class EmbedSignedInComponent implements OnInit {
  private readonly browser = inject(EmbedBrowser);
  protected readonly notified = signal(false);

  ngOnInit(): void {
    this.notified.set(this.browser.notifyOpener());
  }
}
