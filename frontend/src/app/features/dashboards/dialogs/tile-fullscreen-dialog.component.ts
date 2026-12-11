import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { QueryResult, VisualSpec } from '@core/api/models';
import { ChartComponent } from '@shared/charts/chart.component';
import { IconComponent } from '@shared/components/icon/icon.component';

export interface TileFullscreenData {
  title: string;
  visual: VisualSpec;
  result: QueryResult | null;
}

/** A report tile enlarged to (almost) the full window. */
@Component({
  selector: 'eb-tile-fullscreen-dialog',
  imports: [ChartComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog full" aria-labelledby="full-title">
    <div class="eb-dialog__header">
      <h2 id="full-title" class="eb-truncate">{{ data.title }}</h2>
      <span class="eb-spacer"></span>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--icon" (click)="ref.close()" aria-label="Close full screen"><eb-icon name="x" /></button>
    </div>
    <div class="eb-dialog__body body"><eb-chart [visual]="data.visual" [result]="data.result" /></div>
  </div>`,
  styles: `
    .full {
      height: calc(100vh - 64px);
    }
    .body {
      flex: 1;
      min-height: 0;
    }
  `,
})
export class TileFullscreenDialogComponent {
  protected readonly ref = inject<DialogRef<void>>(DialogRef);
  protected readonly data = inject<TileFullscreenData>(DIALOG_DATA);
}
