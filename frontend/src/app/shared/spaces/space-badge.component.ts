import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { WorkspaceView } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { spaceCover, spaceIcon } from './space-style';

/** A space's colour + icon tile (decorative). */
@Component({
  selector: 'eb-space-badge',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { 'aria-hidden': 'true', '[style.background]': 'cover()', '[style.--eb-sb-size.px]': 'size()' },
  template: `<eb-icon [name]="icon()" [size]="iconSize()" [stroke]="2" />`,
  styles: `
    :host {
      display: inline-grid;
      place-items: center;
      flex: none;
      width: var(--eb-sb-size);
      height: var(--eb-sb-size);
      border-radius: calc(var(--eb-sb-size) * 0.3);
      color: #fff;
    }
  `,
})
export class SpaceBadgeComponent {
  readonly space = input.required<Pick<WorkspaceView, 'color' | 'icon'>>();
  readonly size = input(28);
  protected readonly cover = computed(() => spaceCover(this.space()));
  protected readonly icon = computed(() => spaceIcon(this.space()));
  protected readonly iconSize = computed(() => Math.round(this.size() * 0.55));
}
