import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { CatalogApi } from '@core/api/catalog-api.service';
import { CellValue, Preview, PreviewColumn } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { CountPipe } from '@shared/pipes/format.pipes';

export const PREVIEW_ROW_OPTIONS = [50, 100, 200] as const;

const NUMERIC_TYPE = /^(smallint|integer|bigint|int|numeric|decimal|real|double|float|money|serial)/i;

/**
 * Governed data preview of one table (GET /api/catalog/tables/{id}/preview): the caller's row filters and column
 * policies are applied by the server; this view makes them visible — a banner for row filters or "no rows"
 * reasons, masked columns marked in the header, hidden columns listed.
 */
@Component({
  selector: 'eb-preview-panel',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './preview-panel.component.html',
  styleUrl: './preview-panel.component.scss',
})
export class PreviewPanelComponent {
  private readonly api = inject(CatalogApi);
  readonly tableId = input.required<number>();

  protected readonly rowOptions = PREVIEW_ROW_OPTIONS;
  protected readonly rowLimit = signal<number>(50);
  protected readonly preview = rxResource({
    request: () => ({ id: this.tableId(), rows: this.rowLimit() }),
    loader: ({ request }) => this.api.preview(request.id, request.rows),
  });

  protected readonly maskedCount = computed(() => this.preview.value()?.columns.filter((c) => c.masked).length ?? 0);
  protected readonly maskedFlags = computed(() => (this.preview.value()?.columns ?? []).map((c) => c.masked));
  protected readonly numeric = computed(() => (this.preview.value()?.columns ?? []).map((c) => isNumeric(c)));

  protected setRows(value: string): void {
    const rows = Number(value);
    if (PREVIEW_ROW_OPTIONS.includes(rows as (typeof PREVIEW_ROW_OPTIONS)[number])) {
      this.rowLimit.set(rows);
    }
  }

  protected display(value: CellValue): string {
    if (value === null) return 'null';
    if (typeof value === 'boolean') return value ? 'true' : 'false';
    return String(value);
  }

  protected filtersSummary(preview: Preview): string {
    return preview.rowFilters
      .map((f) => `${f.column} limited to your ${f.attribute} value${f.allowedValues === 1 ? '' : 's'} (${f.allowedValues} allowed)`)
      .join('; ');
  }
}

function isNumeric(column: PreviewColumn): boolean {
  return !column.masked && NUMERIC_TYPE.test(column.dataType);
}
