import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { ReportListItem } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { VISUAL_LABELS } from '@shared/charts/visual-options';

export interface ReportPickerData {
  workspaceId: number;
}

/** Choose a report of the dashboard's workspace. Closes with the chosen report. */
@Component({
  selector: 'eb-report-picker-dialog',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog" aria-labelledby="picker-title">
    <div class="eb-dialog__header"><eb-icon name="chart" /><h2 id="picker-title">Add a report tile</h2></div>
    <div class="eb-dialog__body eb-stack">
      <div class="eb-field">
        <label for="report-search">Find a report</label>
        <input id="report-search" class="eb-input" type="search" placeholder="Report name" [value]="q()" (input)="q.set($any($event.target).value)" />
      </div>
      @if (reports.error()) {
        <eb-error-state [error]="reports.error()" title="Could not load reports" (retry)="reports.reload()" />
      } @else if (!reports.value()) {
        <eb-skeleton [rows]="4" />
      } @else if (!shown().length) {
        <eb-empty-state [compact]="true" icon="chart" title="No reports" message="Create a report in this workspace first." />
      } @else {
        <ul class="list" role="list" aria-label="Reports">
          @for (r of shown(); track r.id) {
            <li>
              <button type="button" class="pick" (click)="ref.close(r)">
                <eb-icon name="chart" />
                <span class="eb-truncate name">{{ r.name }}</span>
                <span class="eb-badge">{{ labels[r.visualType] }}</span>
                @if (r.publishedVersionNo === null) {
                  <span class="eb-badge eb-badge--warning">Draft</span>
                }
              </button>
            </li>
          }
        </ul>
      }
    </div>
    <div class="eb-dialog__footer"><button type="button" class="eb-btn" (click)="ref.close()">Cancel</button></div>
  </div>`,
  styles: `
    .list {
      margin: 0;
      padding: 0;
      list-style: none;
      max-height: 340px;
      overflow: auto;
    }
    .pick {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      width: 100%;
      min-height: var(--eb-row-h);
      padding: var(--eb-space-1) var(--eb-space-2);
      border: 0;
      border-radius: var(--eb-radius-sm);
      background: none;
      color: var(--eb-text);
      text-align: left;
      &:hover,
      &:focus-visible {
        background: var(--eb-accent-subtle);
      }
    }
    .name {
      flex: 1;
    }
  `,
})
export class ReportPickerDialogComponent {
  protected readonly ref = inject<DialogRef<ReportListItem>>(DialogRef);
  protected readonly data = inject<ReportPickerData>(DIALOG_DATA);
  private readonly api = inject(ReportApi);
  protected readonly labels = VISUAL_LABELS;
  protected readonly q = signal('');
  protected readonly reports = rxResource({ loader: () => this.api.list({ workspaceId: this.data.workspaceId }) });
  protected readonly shown = computed(() => {
    const q = this.q().trim().toLowerCase();
    return (this.reports.value() ?? []).filter((r) => !q || r.name.toLowerCase().includes(q));
  });
}
