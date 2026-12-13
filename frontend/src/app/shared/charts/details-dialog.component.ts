import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { QueryFilter, VersionSelector } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { IconComponent } from '../components/icon/icon.component';
import { ErrorStateComponent } from '../components/states/error-state.component';
import { ChartComponent } from './chart.component';

/** Most rows "Show details" lists (the backend's cap). */
export const DETAIL_ROWS = 500;

export interface DetailsDialogData {
  /** The visual the point was clicked on. */
  title: string;
  /** The point, e.g. "TX · Toys". */
  pointLabel: string;
  reportId: number;
  version: VersionSelector;
  /** The point's values plus every filter active where it was clicked (not the report's own: the server adds those). */
  filters: QueryFilter[];
}

/**
 * "Show details": the rows behind one data point (POST /api/reports/{id}/details), as a table of every dataset field
 * the user may see. Goes through the normal secured query path, so row filters apply and masked fields stay masked.
 */
@Component({
  selector: 'eb-details-dialog',
  imports: [ChartComponent, IconComponent, ErrorStateComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog details" aria-labelledby="details-title">
    <div class="eb-dialog__header">
      <div class="titles">
        <h2 id="details-title" class="eb-truncate">Details: {{ data.pointLabel }}</h2>
        <p class="eb-subtle eb-truncate">{{ data.title }}</p>
      </div>
      <span class="eb-spacer"></span>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--icon" (click)="ref.close()" aria-label="Close details"><eb-icon name="x" /></button>
    </div>
    <div class="eb-dialog__body body">
      @if (rows.error(); as error) {
        <eb-error-state [error]="error" title="Could not load the details" (retry)="rows.reload()" />
      } @else {
        <div class="table"><eb-chart [visual]="visual" [result]="rows.value() ?? null" [loading]="rows.isLoading()" placeholder="Loading…" /></div>
        @if (notes().length) {
          <ul class="notes eb-subtle" data-test="details-notes">
            @for (n of notes(); track n) {
              <li><eb-icon name="info" [size]="12" /> {{ n }}</li>
            }
          </ul>
        }
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Close</button>
    </div>
  </div>`,
  styles: `
    .details {
      height: min(80vh, 760px);
    }
    .titles {
      min-width: 0;
      h2 {
        margin: 0;
      }
      p {
        margin: 0;
      }
    }
    .body {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      flex: 1;
      min-height: 0;
    }
    .table {
      flex: 1;
      min-height: 0;
    }
    .notes {
      margin: 0;
      padding: 0;
      list-style: none;
      font-size: var(--eb-fs-sm);
      li {
        display: flex;
        align-items: center;
        gap: var(--eb-space-1);
      }
    }
  `,
})
export class DetailsDialogComponent {
  protected readonly ref = inject<DialogRef<void>>(DialogRef);
  protected readonly data = inject<DetailsDialogData>(DIALOG_DATA);
  private readonly api = inject(ReportApi);

  protected readonly visual = { type: 'TABLE' as const, options: {} };
  protected readonly rows = rxResource({
    loader: () => this.api.details(this.data.reportId, { filters: this.data.filters, version: this.data.version, limit: DETAIL_ROWS }),
  });
  protected readonly notes = computed(() => {
    const r = this.rows.value();
    if (!r) return [];
    const notes = ['Identical rows are shown once.'];
    if (r.truncated) notes.unshift(`Showing the first ${r.rowCount} rows; more rows exist.`);
    if (r.appliedSecurity.rowFilters.length) notes.push('Row filters for your access are applied.');
    if (r.appliedSecurity.maskedFields.length) notes.push('Masked fields show their masked values; fields hidden from you are left out.');
    return [...notes, ...r.warnings];
  });
}
