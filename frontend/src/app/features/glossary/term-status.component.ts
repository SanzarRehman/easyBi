import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { TermStatus } from '@core/api/glossary-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { STATUS_META } from './glossary-meta';

/** A term's status (icon, label and colour) and, when set, the certified mark. */
@Component({
  selector: 'eb-term-status',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span [class]="'eb-badge eb-badge--' + meta().tone" data-test="term-status">
      <eb-icon [name]="meta().icon" [size]="11" [stroke]="2.2" /> {{ meta().label }}
    </span>
    @if (certified()) {
      <span class="eb-badge eb-badge--accent" title="Certified: the approved, trusted definition" data-test="certified">
        <eb-icon name="badge" [size]="11" [stroke]="2.2" /> Certified
      </span>
    }`,
  styles: `
    :host {
      display: inline-flex;
      gap: var(--eb-space-1);
      flex-wrap: wrap;
    }
  `,
})
export class TermStatusComponent {
  readonly status = input.required<TermStatus>();
  readonly certified = input(false);
  protected readonly meta = computed(() => STATUS_META[this.status()]);
}
