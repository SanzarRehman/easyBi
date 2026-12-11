import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

let nextId = 0;

/**
 * The EasyBI logo: the gradient mark (rising bars + AI sparkle) and, for `variant="wordmark"`, the name with
 * "BI" in the brand gradient. The gradient ids are unique per instance so several logos can share a page.
 * The mark is the same drawing as public/favicon.svg. Pass `decorative` when a visible text label is next to it.
 */
@Component({
  selector: 'eb-logo',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '[attr.role]': 'decorative() ? null : "img"',
    '[attr.aria-label]': 'decorative() ? null : "EasyBI"',
    '[attr.aria-hidden]': 'decorative() ? "true" : null',
    '[class.is-wordmark]': 'variant() === "wordmark"',
    '[style.--eb-logo-size.px]': 'size()',
  },
  template: `<svg class="mark" viewBox="0 0 64 64" [attr.width]="size()" [attr.height]="size()" aria-hidden="true" focusable="false">
      <defs>
        <linearGradient [attr.id]="ids.fill" x1="6" y1="58" x2="58" y2="6" gradientUnits="userSpaceOnUse">
          <stop offset="0" stop-color="#4f46e5" />
          <stop offset="0.55" stop-color="#7c3aed" />
          <stop offset="1" stop-color="#db2777" />
        </linearGradient>
        <linearGradient [attr.id]="ids.shine" x1="32" y1="4" x2="32" y2="40" gradientUnits="userSpaceOnUse">
          <stop offset="0" stop-color="#fff" stop-opacity=".28" />
          <stop offset="1" stop-color="#fff" stop-opacity="0" />
        </linearGradient>
      </defs>
      <rect x="4" y="4" width="56" height="56" rx="16" [attr.fill]="fillUrl" />
      <rect x="4" y="4" width="56" height="56" rx="16" [attr.fill]="shineUrl" />
      <rect x="16" y="34" width="7" height="14" rx="3.5" fill="#fff" opacity=".7" />
      <rect x="28.5" y="26" width="7" height="22" rx="3.5" fill="#fff" opacity=".85" />
      <rect x="41" y="31" width="7" height="17" rx="3.5" fill="#fff" />
      <path d="M44.5 11.5c.6 3.6 2.4 5.4 6 6-3.6.6-5.4 2.4-6 6-.6-3.6-2.4-5.4-6-6 3.6-.6 5.4-2.4 6-6z" fill="#fff" />
    </svg>
    @if (variant() === 'wordmark') {
      <span class="word" aria-hidden="true" [style.font-size.px]="wordSize()">Easy<span class="bi">BI</span></span>
    }`,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      gap: calc(var(--eb-logo-size) * 0.3);
      line-height: 1;
      flex: none;
    }
    .mark {
      flex: none;
    }
    .word {
      color: var(--eb-text);
      font-weight: var(--eb-fw-display);
      letter-spacing: -0.02em;
      white-space: nowrap;
    }
    .bi {
      background: var(--eb-wordmark-gradient);
      -webkit-background-clip: text;
      background-clip: text;
      color: transparent;
      padding-right: 0.04em;
    }
    @media (forced-colors: active) {
      .bi {
        color: CanvasText;
        background: none;
      }
    }
  `,
})
export class LogoComponent {
  readonly size = input(32);
  readonly variant = input<'mark' | 'wordmark'>('mark');
  readonly decorative = input(false);

  private readonly uid = ++nextId;
  protected readonly ids = { fill: `eb-logo-fill-${this.uid}`, shine: `eb-logo-shine-${this.uid}` };
  protected readonly fillUrl = `url(#${this.ids.fill})`;
  protected readonly shineUrl = `url(#${this.ids.shine})`;
  protected readonly wordSize = computed(() => Math.round(this.size() * 0.62));
}
