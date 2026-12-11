import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { ImportPreview } from '@core/api/connection-models';
import { TYPE_LABELS } from './column-editor.component';
import { ColumnEdit } from './import-state';

/** The first rows as read, under the column names and types they will be imported with. */
@Component({
  selector: 'eb-preview-table',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-table-wrap wrap" tabindex="0" role="region" [attr.aria-label]="label()">
    <table class="eb-table eb-table--compact">
      <thead>
        <tr>
          @for (c of heads(); track c.sourceName) {
            <th scope="col" [class.skipped]="c.skip">
              <span class="name eb-mono">{{ c.name }}</span>
              <span class="type">{{ c.skip ? 'Skipped' : c.typeLabel }}</span>
            </th>
          }
        </tr>
      </thead>
      <tbody>
        @for (row of preview().rows; track $index) {
          <tr>
            @for (c of heads(); track c.sourceName; let i = $index) {
              <td [class.skipped]="c.skip" [class.null]="row[i] === null || row[i] === ''">{{ row[i] === null || row[i] === '' ? '∅' : row[i] }}</td>
            }
          </tr>
        } @empty {
          <tr>
            <td [attr.colspan]="heads().length || 1" class="eb-subtle">No rows in the preview.</td>
          </tr>
        }
      </tbody>
    </table>
  </div>
  <p class="eb-subtle note">First {{ preview().rows.length }} rows as read; values are converted when the table is loaded.</p>`,
  styles: `
    .wrap {
      max-height: 360px;
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
    }
    thead th {
      position: sticky;
      top: 0;
      z-index: 1;
      background: var(--eb-surface-2);
      vertical-align: bottom;
    }
    th .name,
    th .type {
      display: block;
      white-space: nowrap;
    }
    th .type {
      font-size: var(--eb-fs-2xs);
      font-weight: var(--eb-fw-regular);
      color: var(--eb-text-3);
      text-transform: uppercase;
      letter-spacing: 0.04em;
    }
    td {
      max-width: 260px;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
      font-variant-numeric: tabular-nums;
    }
    .null {
      color: var(--eb-text-3);
    }
    .skipped {
      opacity: 0.45;
      text-decoration: line-through;
    }
    .note {
      margin: var(--eb-space-1) 0 0;
      font-size: var(--eb-fs-xs);
    }
  `,
})
export class PreviewTableComponent {
  readonly preview = input.required<ImportPreview>();
  readonly edits = input<readonly ColumnEdit[]>([]);
  readonly label = input('Preview of the first rows');

  protected readonly heads = computed(() =>
    this.preview().columns.map((c) => {
      const edit = this.edits().find((e) => e.sourceName === c.sourceName);
      const type = edit?.type ?? c.type;
      return { sourceName: c.sourceName, name: edit?.name || c.name, typeLabel: TYPE_LABELS[type] ?? type, skip: !!edit?.skip };
    }),
  );
}
