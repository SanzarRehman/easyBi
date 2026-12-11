import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** Indeterminate spinner. Inside buttons use size 14; announces `label` to screen readers. */
@Component({
  selector: 'eb-spinner',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="ring" [style.width.px]="size()" [style.height.px]="size()" aria-hidden="true"></span>
    @if (label()) {
      <span class="eb-visually-hidden" role="status">{{ label() }}</span>
    }`,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
    }
    .ring {
      display: inline-block;
      border: 2px solid currentColor;
      border-right-color: transparent;
      border-radius: 50%;
      opacity: 0.7;
      animation: spin 0.7s linear infinite;
    }
    @keyframes spin {
      to {
        transform: rotate(360deg);
      }
    }
  `,
})
export class SpinnerComponent {
  readonly size = input(16);
  readonly label = input<string | null>(null);
}
