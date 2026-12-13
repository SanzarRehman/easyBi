import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { CF_AMBER, CF_GREEN, CF_RED, hexColor } from '@shared/charts/conditional-format';

/** A colour choice for conditional formatting: the theme's chart colours, traffic-light colours, white, or custom. */
@Component({
  selector: 'eb-cf-color',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="cc" role="radiogroup" [attr.aria-label]="label()">
    @if (allowNone()) {
      <button type="button" role="radio" class="swatch none" [attr.aria-checked]="!value()" aria-label="No colour" title="No colour" (click)="valueChange.emit(null)"></button>
    }
    @for (c of swatches(); track c) {
      <button
        type="button"
        role="radio"
        class="swatch"
        [style.background]="c"
        [attr.aria-checked]="c === value()"
        [attr.aria-label]="'Colour ' + c"
        [title]="c"
        (click)="valueChange.emit(c)"
      ></button>
    }
    <input type="color" class="custom" [value]="value() ?? '#ffffff'" [attr.aria-label]="label() + ': custom colour'" (change)="custom($any($event.target).value)" />
  </div>`,
  styles: `
    .cc {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 3px;
    }
    .swatch {
      width: 16px;
      height: 16px;
      padding: 0;
      border: 1px solid var(--eb-border-strong);
      border-radius: var(--eb-radius-sm);
      cursor: pointer;
      &[aria-checked='true'] {
        box-shadow: var(--eb-focus-ring);
      }
    }
    .none {
      background: linear-gradient(135deg, transparent 45%, var(--eb-danger) 45%, var(--eb-danger) 55%, transparent 55%);
    }
    .custom {
      width: 22px;
      height: 18px;
      padding: 0;
      border: 0;
      background: none;
      cursor: pointer;
    }
  `,
})
export class CfColorComponent {
  readonly value = input<string | null>(null);
  readonly label = input('Colour');
  readonly allowNone = input(false);
  /** The theme's categorical colours (any CSS colour; non-hex ones are skipped). */
  readonly palette = input<readonly string[]>([]);
  readonly valueChange = output<string | null>();

  protected readonly swatches = computed(() => {
    const out: string[] = [];
    for (const c of [...this.palette(), CF_GREEN, CF_AMBER, CF_RED, '#ffffff']) {
      const hex = hexColor(c);
      if (hex && !out.includes(hex)) out.push(hex);
    }
    return out;
  });

  custom(value: string): void {
    const hex = hexColor(value);
    if (hex) this.valueChange.emit(hex);
  }
}
