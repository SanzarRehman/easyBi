import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { CellFormat, IconGlyph } from './conditional-format';

const GLYPHS: Record<IconGlyph, string> = { up: '▲', down: '▼', flat: '▶', dot: '●' };

/**
 * The data bar and icon of a conditionally formatted cell (TABLE and MATRIX). Place it first inside a
 * `position: relative` cell; background and font colours are set on the cell itself.
 */
@Component({
  selector: 'eb-cf-marks',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (format()?.bar; as b) {
      <span class="databar" aria-hidden="true" [style.left.%]="b.left" [style.width.%]="b.width" [style.background]="b.color"></span>
    }
    @if (format()?.icon; as i) {
      <span class="icon" [style.color]="i.color" role="img" [attr.aria-label]="i.label" [title]="i.label">{{ glyph(i.glyph) }}</span>
    }
  `,
  styles: `
    :host {
      display: contents;
    }
    .databar {
      position: absolute;
      top: 20%;
      bottom: 20%;
      border-radius: 2px;
      opacity: 0.55;
      pointer-events: none;
    }
    .icon {
      position: relative;
      margin-right: var(--eb-space-1);
      font-size: 0.75em;
    }
  `,
})
export class CfMarksComponent {
  readonly format = input<CellFormat | null | undefined>(null);

  protected glyph(name: IconGlyph): string {
    return GLYPHS[name];
  }
}
