import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { UnverifiedJoin } from '@core/api/graph-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { STATE_LABELS } from '../graph-labels';

export interface UnverifiedJoinsData {
  datasetName: string;
  joins: UnverifiedJoin[];
}

/**
 * Publishing a dataset whose joins no verified relationship backs: lists them and asks for an acknowledgement
 * (which records them as human-defined relationships). A join a reviewer rejected cannot be acknowledged.
 */
@Component({
  selector: 'eb-unverified-joins-dialog',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog">
    <div class="eb-dialog__header"><h2 id="uj-title">{{ blocked() ? 'This dataset cannot be published yet' : 'Publish with unverified joins?' }}</h2></div>
    <div class="eb-dialog__body eb-stack">
      @if (blocked()) {
        <div class="eb-banner eb-banner--danger" role="alert" data-test="uj-blocked">
          <eb-icon name="x-circle" />
          <div class="eb-banner__body">A data steward rejected {{ rejectedCount() === 1 ? 'one of these joins' : 'some of these joins' }}. Change the dataset to join differently, or ask a steward to review the relationship again.</div>
        </div>
      } @else {
        <p>
          {{ data.joins.length === 1 ? 'One join' : data.joins.length + ' joins' }} of “{{ data.datasetName }}” {{ data.joins.length === 1 ? 'is' : 'are' }} not backed by a verified relationship.
          If you publish anyway, {{ data.joins.length === 1 ? 'it is' : 'they are' }} recorded as relationships defined by you.
        </p>
      }
      <ul role="list" class="joins" data-test="uj-list">
        @for (j of data.joins; track j.alias) {
          <li [class.rejected]="j.relationshipState === 'REJECTED'">
            <span class="eb-mono">{{ j.parentTable }}({{ j.parentColumns.join(', ') }})</span>
            <eb-icon name="arrow-right" [size]="12" />
            <span class="eb-mono">{{ j.table }}({{ j.columns.join(', ') }})</span>
            @if (j.kind === 'RANGE' || j.kind === 'CROSS') {
              <span class="eb-badge eb-badge--warning">{{ j.kind === 'RANGE' ? 'Range join' : 'Cross join' }}</span>
              @if (j.conditions?.length) {
                <span class="eb-mono eb-subtle">{{ j.conditions!.join('; ') }}</span>
              }
            } @else if (j.relationshipState) {
              <span class="eb-badge" [class.eb-badge--danger]="j.relationshipState === 'REJECTED'" [class.eb-badge--warning]="j.relationshipState !== 'REJECTED'">
                {{ stateLabels[j.relationshipState] || j.relationshipState }}
              </span>
            } @else {
              <span class="eb-badge">Not in the registry</span>
            }
          </li>
        }
      </ul>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close(false)">{{ blocked() ? 'Close' : 'Cancel' }}</button>
      @if (!blocked()) {
        <button type="button" class="eb-btn eb-btn--primary" (click)="ref.close(true)" data-test="uj-confirm">Publish anyway</button>
      }
    </div>
  </div>`,
  styles: `
    .joins {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      margin: 0;
      padding: 0;
      list-style: none;
      li {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--eb-space-2);
        padding: var(--eb-space-2);
        border: 1px solid var(--eb-border-subtle);
        border-radius: var(--eb-radius);
        font-size: var(--eb-fs-sm);
      }
      .rejected {
        border-color: var(--eb-danger);
      }
    }
  `,
  host: { 'aria-labelledby': 'uj-title' },
})
export class UnverifiedJoinsDialogComponent {
  readonly data = inject<UnverifiedJoinsData>(DIALOG_DATA);
  readonly ref = inject<DialogRef<boolean>>(DialogRef);
  protected readonly stateLabels = STATE_LABELS;
  protected readonly rejectedCount = computed(() => this.data.joins.filter((j) => j.relationshipState === 'REJECTED').length);
  protected readonly blocked = computed(() => this.rejectedCount() > 0);
}
