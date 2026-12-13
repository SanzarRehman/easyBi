import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { QueryResult } from '@core/api/models';
import { IconComponent } from '../components/icon/icon.component';
import { ChartComponent, PointMenuChoice, PointMenuItem } from './chart.component';
import { ChartPoint } from './chart-points';

export interface PointsDialogData {
  title: string;
  result: QueryResult;
  /** The actions offered for a row's point (the same as the chart's right-click menu). */
  items: (point: ChartPoint) => PointMenuItem[];
}

/**
 * The keyboard way to act on data points of a canvas chart: the visual's result as a table whose dimension cells
 * open the point menu (filter other tiles, drill down, show details). Closes with the chosen action.
 */
@Component({
  selector: 'eb-points-dialog',
  imports: [ChartComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog points" aria-labelledby="points-title">
    <div class="eb-dialog__header">
      <h2 id="points-title" class="eb-truncate">Data points: {{ data.title }}</h2>
      <span class="eb-spacer"></span>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--icon" (click)="ref.close()" aria-label="Close data points"><eb-icon name="x" /></button>
    </div>
    <div class="eb-dialog__body body">
      <p class="eb-subtle hint">Choose a value to filter, drill or see the rows behind it.</p>
      <div class="table">
        <eb-chart
          [visual]="visual"
          [result]="data.result"
          [interactive]="true"
          tablePoints="row"
          [clickOpensMenu]="true"
          [menuFor]="data.items"
          (pointMenu)="ref.close($event)"
        />
      </div>
    </div>
  </div>`,
  styles: `
    .points {
      height: min(80vh, 680px);
    }
    .body {
      display: flex;
      flex-direction: column;
      flex: 1;
      min-height: 0;
    }
    .hint {
      margin: 0 0 var(--eb-space-2);
    }
    .table {
      flex: 1;
      min-height: 0;
    }
  `,
})
export class PointsDialogComponent {
  protected readonly ref = inject<DialogRef<PointMenuChoice>>(DialogRef);
  protected readonly data = inject<PointsDialogData>(DIALOG_DATA);
  protected readonly visual = { type: 'TABLE' as const, options: {} };
}
