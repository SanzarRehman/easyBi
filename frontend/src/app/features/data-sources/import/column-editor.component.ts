import { ChangeDetectionStrategy, Component, input, model } from '@angular/core';
import { IMPORT_COLUMN_TYPES, ImportColumnType } from '@core/api/connection-models';
import { ColumnEdit } from './import-state';

export const TYPE_LABELS: Readonly<Record<ImportColumnType, string>> = {
  TEXT: 'Text',
  INTEGER: 'Whole number',
  NUMBER: 'Decimal number',
  DATE: 'Date',
  TIMESTAMP: 'Date and time',
  BOOLEAN: 'True/false',
};

/** One row per inferred column: import it or skip it, its table column name, type and (for dates) the format. */
@Component({
  selector: 'eb-column-editor',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-table-wrap wrap">
    <table class="eb-table eb-table--compact">
      <caption class="eb-visually-hidden">Columns to import</caption>
      <thead>
        <tr>
          <th scope="col" class="col-keep">Import</th>
          <th scope="col">Source</th>
          <th scope="col">Column name</th>
          <th scope="col">Type</th>
          <th scope="col">Date format</th>
        </tr>
      </thead>
      <tbody>
        @for (e of edits(); track e.sourceName; let i = $index) {
          <tr [class.skipped]="e.skip" [attr.data-column]="e.sourceName">
            <td class="col-keep">
              <input type="checkbox" class="check" [id]="idPrefix() + '-keep-' + i" [checked]="!e.skip" [disabled]="disabled()" [attr.aria-label]="'Import ' + e.sourceName" (change)="patch(i, { skip: !$any($event.target).checked })" />
            </td>
            <td class="source eb-mono"><label [for]="idPrefix() + '-name-' + i">{{ e.sourceName || '(no header)' }}</label></td>
            <td>
              <input
                class="eb-input eb-input--sm eb-mono"
                [id]="idPrefix() + '-name-' + i"
                [value]="e.name"
                [disabled]="disabled() || e.skip"
                maxlength="63"
                spellcheck="false"
                autocomplete="off"
                [attr.aria-invalid]="!!error(e)"
                [attr.aria-describedby]="error(e) ? idPrefix() + '-err-' + i : null"
                (input)="patch(i, { name: $any($event.target).value })"
              />
              @if (error(e); as message) {
                <span class="eb-field__error" [id]="idPrefix() + '-err-' + i">{{ message }}</span>
              }
            </td>
            <td>
              <select class="eb-select eb-select--sm" [disabled]="disabled() || e.skip" [attr.aria-label]="'Type of ' + e.sourceName" (change)="patch(i, { type: $any($event.target).value })">
                @for (t of types; track t) {
                  <option [value]="t" [selected]="t === e.type">{{ typeLabels[t] }}</option>
                }
              </select>
            </td>
            <td>
              @if (e.type === 'DATE' || e.type === 'TIMESTAMP') {
                <input
                  class="eb-input eb-input--sm eb-mono"
                  [value]="e.format"
                  [disabled]="disabled() || e.skip"
                  [placeholder]="e.type === 'DATE' ? 'dd.MM.yyyy' : 'yyyy-MM-dd HH:mm'"
                  spellcheck="false"
                  autocomplete="off"
                  [attr.aria-label]="'Date format of ' + e.sourceName"
                  (input)="patch(i, { format: $any($event.target).value })"
                />
              } @else {
                <span class="eb-subtle" aria-hidden="true">—</span>
              }
            </td>
          </tr>
        }
      </tbody>
    </table>
  </div>`,
  styles: `
    .wrap {
      max-height: 420px;
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
    }
    thead th {
      position: sticky;
      top: 0;
      z-index: 1;
      background: var(--eb-surface-2);
    }
    td {
      vertical-align: top;
    }
    .col-keep {
      width: 64px;
      text-align: center;
    }
    .check {
      width: 15px;
      height: 15px;
      margin-top: 6px;
      accent-color: var(--eb-accent);
    }
    .source label {
      display: inline-block;
      padding-top: 5px;
      max-width: 220px;
      overflow-wrap: anywhere;
      color: var(--eb-text-2);
    }
    input.eb-input,
    select {
      min-width: 140px;
      width: 100%;
    }
    .skipped td:not(.col-keep) {
      opacity: 0.55;
    }
  `,
})
export class ColumnEditorComponent {
  readonly edits = model<ColumnEdit[]>([]);
  readonly errors = input<Readonly<Record<string, string>>>({});
  readonly showErrors = input(false);
  readonly disabled = input(false);
  readonly idPrefix = input('col');

  protected readonly types = IMPORT_COLUMN_TYPES;
  protected readonly typeLabels = TYPE_LABELS;

  protected error(e: ColumnEdit): string | null {
    return (this.showErrors() || e.name !== '') && !e.skip ? (this.errors()[e.sourceName] ?? null) : null;
  }

  patch(index: number, change: Partial<ColumnEdit>): void {
    this.edits.update((list) => list.map((e, i) => (i === index ? { ...e, ...change } : e)));
  }
}
