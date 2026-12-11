import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { DatasetStatus } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';

/** Draft / Published badge (icon + colour + text). */
@Component({
  selector: 'eb-dataset-status',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (status() === 'PUBLISHED') {
      <span class="eb-badge eb-badge--success"><eb-icon name="check-circle" [size]="11" [stroke]="2.4" /> Published</span>
    } @else {
      <span class="eb-badge"><eb-icon name="edit" [size]="11" [stroke]="2.4" /> Draft</span>
    }`,
})
export class DatasetStatusComponent {
  readonly status = input.required<DatasetStatus>();
}
