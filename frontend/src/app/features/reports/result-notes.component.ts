import { ChangeDetectionStrategy, Component, computed, input, signal } from '@angular/core';
import { QueryResult } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { CountPipe } from '@shared/pipes/format.pipes';

/**
 * What the user should know about a query result: row-security filters and masked fields that applied (like the
 * catalog preview), the "no rows for you" reason, warnings, the truncation notice, row count and timing, and —
 * for administrators, who are the only ones the server sends it to — the generated SQL (collapsible).
 */
@Component({
  selector: 'eb-result-notes',
  imports: [IconComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (result(); as r) {
    <div class="notes">
      @if (r.appliedSecurity.noRows) {
        <div class="eb-banner eb-banner--warning" role="status" data-test="no-rows-banner">
          <eb-icon name="lock" />
          <div class="eb-banner__body">
            <div class="eb-banner__title">No rows are shown to you</div>
            <div>{{ r.appliedSecurity.noRowsReason || 'Access rules hide every row of this data from you.' }}</div>
          </div>
        </div>
      }
      @if (r.appliedSecurity.rowFilters.length) {
        <div class="eb-banner" role="status" data-test="row-filter-banner">
          <eb-icon name="filter" />
          <div class="eb-banner__body">
            <div class="eb-banner__title">Row filter{{ r.appliedSecurity.rowFilters.length === 1 ? '' : 's' }} applied — you only see rows you are allowed to see</div>
            <ul>
              @for (f of r.appliedSecurity.rowFilters; track $index) {
                <li>
                  <code>{{ f.table }}.{{ f.column }}</code> must match one of your <strong>{{ f.attribute }}</strong> values
                  <span class="eb-badge eb-badge--info eb-num">{{ f.allowedValueCount }} allowed value{{ f.allowedValueCount === 1 ? '' : 's' }}</span>
                </li>
              }
            </ul>
          </div>
        </div>
      }
      @if (r.appliedSecurity.maskedFields.length) {
        <div class="eb-banner eb-banner--warning" role="status" data-test="masked-banner">
          <eb-icon name="mask" />
          <div class="eb-banner__body">
            <strong>{{ r.appliedSecurity.maskedFields.length }} masked field{{ r.appliedSecurity.maskedFields.length === 1 ? '' : 's' }}</strong> — values are
            hidden or partly replaced, and can only be counted:
            @for (f of r.appliedSecurity.maskedFields; track f; let last = $last) {
              <code>{{ f }}</code>{{ last ? '' : ', ' }}
            }
          </div>
        </div>
      }
      @for (w of r.warnings; track $index) {
        <div class="eb-banner eb-banner--warning" role="status" data-test="warning-banner">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ w }}</div>
        </div>
      }
      <div class="meta eb-subtle eb-num" role="status" data-test="result-meta">
        <span>{{ r.rowCount | ebCount }} row{{ r.rowCount === 1 ? '' : 's' }}</span>
        @if (r.truncated) {
          <span class="eb-badge eb-badge--warning" data-test="truncated"><eb-icon name="alert" [size]="11" /> Truncated — more rows exist; raise the limit or filter</span>
        }
        <span>· {{ r.elapsedMillis }} ms</span>
        @if (r.sql) {
          <span class="eb-spacer"></span>
          <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" [attr.aria-expanded]="showSql()" aria-controls="eb-result-sql" (click)="showSql.set(!showSql())">
            <eb-icon name="code" [size]="14" /> {{ showSql() ? 'Hide SQL' : 'Show SQL' }}
          </button>
        }
      </div>
      @if (r.sql && showSql()) {
        <pre class="eb-code sql" id="eb-result-sql" tabindex="0" aria-label="Generated SQL">{{ r.sql }}</pre>
      }
    </div>
  }`,
  styles: `
    .notes {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
    }
    .meta {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-2);
      font-size: var(--eb-fs-sm);
    }
    ul {
      margin: var(--eb-space-1) 0 0;
      padding-left: var(--eb-space-4);
    }
    .sql {
      max-height: 220px;
      overflow: auto;
      white-space: pre-wrap;
      margin: 0;
    }
  `,
})
export class ResultNotesComponent {
  readonly result = input<QueryResult | null>(null);
  protected readonly showSql = signal(false);
  readonly hasNotes = computed(() => {
    const r = this.result();
    return !!r && (r.appliedSecurity.noRows || r.appliedSecurity.rowFilters.length > 0 || r.warnings.length > 0);
  });
}
