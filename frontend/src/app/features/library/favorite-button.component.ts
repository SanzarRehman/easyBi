import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { favoriteLabel } from './library-items';

/** Star toggle (aria-pressed). Emits the wanted state; the parent saves it. Safe inside a clickable card. */
@Component({
  selector: 'eb-favorite-button',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<button
    type="button"
    class="star"
    [class.on-cover]="onCover()"
    [attr.aria-pressed]="favorite()"
    [attr.aria-label]="label()"
    [title]="favorite() ? 'Remove from favorites' : 'Add to favorites'"
    (click)="toggle($event)"
  >
    <svg viewBox="0 0 24 24" [attr.width]="size()" [attr.height]="size()" [attr.fill]="favorite() ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true" focusable="false">
      <path
        d="M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z"
      />
    </svg>
  </button>`,
  styles: `
    :host {
      display: inline-flex;
    }
    .star {
      display: inline-grid;
      place-items: center;
      width: 32px;
      height: 32px;
      padding: 0;
      border: 0;
      border-radius: var(--eb-radius);
      background: transparent;
      color: var(--eb-text-3);
      cursor: pointer;
      transition:
        color var(--eb-duration) var(--eb-ease),
        background var(--eb-duration) var(--eb-ease);
    }
    .star:hover {
      background: var(--eb-surface-3);
      color: var(--eb-text);
    }
    .star[aria-pressed='true'] {
      color: var(--eb-warning);
    }
    .on-cover {
      background: rgba(255, 255, 255, 0.2);
      color: #fff;
    }
    .on-cover:hover {
      background: rgba(255, 255, 255, 0.32);
      color: #fff;
    }
    .on-cover[aria-pressed='true'] {
      color: #fff;
    }
  `,
})
export class FavoriteButtonComponent {
  readonly name = input.required<string>();
  readonly favorite = input.required<boolean>();
  /** White style for use on a coloured space cover. */
  readonly onCover = input(false);
  readonly size = input(18);
  readonly toggled = output<boolean>();
  protected readonly label = computed(() => favoriteLabel(this.name(), this.favorite()));

  protected toggle(event: Event): void {
    event.preventDefault();
    event.stopPropagation();
    this.toggled.emit(!this.favorite());
  }
}
