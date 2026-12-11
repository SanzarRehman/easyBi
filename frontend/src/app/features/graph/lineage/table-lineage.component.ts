import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { ImpactPanelComponent } from './impact-panel.component';
import { LineagePanelComponent } from './lineage-panel.component';

/** The "Lineage" tab of a catalog table: the lineage graph, then the impact list. */
@Component({
  selector: 'eb-table-lineage',
  imports: [LineagePanelComponent, ImpactPanelComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="stack">
    <eb-lineage-panel type="TABLE" [id]="tableId()" />
    <eb-impact-panel [tableId]="tableId()" [columns]="columns()" />
  </div>`,
  styles: `
    .stack {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-6);
    }
  `,
})
export class TableLineageComponent {
  readonly tableId = input.required<number>();
  readonly columns = input<readonly { id: number; name: string }[]>([]);
}
