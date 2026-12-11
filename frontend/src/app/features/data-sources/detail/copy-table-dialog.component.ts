import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ConnectionApi } from '@core/api/connection-api.service';
import { CopiedTable, CopyLimits, ImportRun, ScheduleRequest } from '@core/api/connection-models';
import { VIRTUAL_OBJECT_TYPE } from '@core/api/virtual-table-models';
import { errorMessage } from '@core/http/api-error';
import { PickedTable, TablePickerComponent } from '@shared/catalog/table-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { CountPipe } from '@shared/pipes/format.pipes';
import { TABLE_NAME_PATTERN, sanitizeName } from '../connector-meta';
import { MANUAL_SCHEDULE, ScheduleEditorComponent, normalizeSchedule, scheduleError } from '../import/schedule-editor.component';

export interface CopyTableDialogData {
  /** The live connection. */
  connectionId: number;
  connectionName: string;
  limits: CopyLimits;
  /** Copy again with other settings (same source and name). */
  existing?: CopiedTable | null;
}

/** Why a row limit cannot be used, or null. */
export function rowLimitError(value: number | null, limits: Pick<CopyLimits, 'maxRowLimit'>): string | null {
  if (value === null || !Number.isFinite(value)) return 'Enter a row limit.';
  if (!Number.isInteger(value) || value < 1) return 'Use a whole number of 1 or more.';
  if (value > limits.maxRowLimit) return `At most ${limits.maxRowLimit.toLocaleString('en-US')} rows.`;
  return null;
}

/**
 * "Copy a table": a catalogued table of this live connection (custom SQL tables cannot be copied), the copy's name,
 * a row limit within the server's limits and a refresh schedule. Closes with the load's run (on the copy connection).
 */
@Component({
  selector: 'eb-copy-table-dialog',
  imports: [IconComponent, SpinnerComponent, TablePickerComponent, ScheduleEditorComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); submit()" aria-labelledby="copy-dialog-title" novalidate>
    <div class="eb-dialog__header">
      <h2 id="copy-dialog-title">{{ data.existing ? 'Copy “' + data.existing.tableName + '” again' : 'Copy a table' }}</h2>
    </div>
    <div class="eb-dialog__body eb-stack">
      <p class="eb-subtle intro">Rows are read from {{ data.connectionName }} (read-only) into EasyBI's data store. The source's row and column policies apply to the copy.</p>
      <div class="eb-field">
        <label for="copy-source" class="eb-field__label">Table</label>
        <eb-table-picker inputId="copy-source" placeholder="Search this connection's tables…" [connectionId]="data.connectionId" [excludeTypes]="excluded" [value]="source()" (valueChange)="pick($event)" [disabled]="!!data.existing" />
      </div>
      <div class="eb-field">
        <label for="copy-name" class="eb-field__label">Name of the copy</label>
        <input id="copy-name" class="eb-input eb-mono" autocomplete="off" spellcheck="false" [value]="name()" (input)="name.set($any($event.target).value.trim())" [readOnly]="!!data.existing" [attr.aria-invalid]="touched() && !!nameProblem()" aria-describedby="copy-name-hint" data-test="copy-name" />
        @if (touched() && nameProblem(); as p) {
          <span class="eb-field__error" id="copy-name-hint">{{ p }}</span>
        } @else {
          <span class="eb-field__hint" id="copy-name-hint">The table name in the copy connection (defaults to the source table's name).</span>
        }
      </div>
      <div class="eb-field">
        <label for="copy-limit" class="eb-field__label">Row limit</label>
        <input id="copy-limit" class="eb-input" type="number" min="1" [attr.max]="data.limits.maxRowLimit" step="1" inputmode="numeric" [value]="rowLimit() ?? ''" (input)="setLimit($any($event.target).value)" [attr.aria-invalid]="touched() && !!limitProblem()" aria-describedby="copy-limit-hint" data-test="copy-limit" />
        @if (touched() && limitProblem(); as p) {
          <span class="eb-field__error" id="copy-limit-hint">{{ p }}</span>
        } @else {
          <span class="eb-field__hint" id="copy-limit-hint">Up to {{ data.limits.maxRowLimit | ebCount }} rows. A table with more rows is copied in part (an arbitrary subset) and marked truncated.</span>
        }
      </div>
      <eb-schedule-editor [(value)]="schedule" legend="Refresh" idPrefix="copy-schedule" />
      @if (error(); as message) {
        <div class="eb-banner eb-banner--danger" role="alert" data-test="copy-error">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ message }}</div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="saving()" data-test="copy-submit">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        {{ data.existing ? 'Copy again' : 'Copy table' }}
      </button>
    </div>
  </form>`,
  styles: `
    .intro {
      margin: 0;
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class CopyTableDialogComponent {
  protected readonly ref = inject<DialogRef<ImportRun>>(DialogRef);
  protected readonly data = inject<CopyTableDialogData>(DIALOG_DATA);
  private readonly api = inject(ConnectionApi);

  protected readonly excluded = [VIRTUAL_OBJECT_TYPE];
  protected readonly source = signal<PickedTable | null>(
    this.data.existing ? { id: this.data.existing.sourceTableId, schema: this.data.existing.sourceSchema, name: this.data.existing.sourceTable } : null,
  );
  protected readonly name = signal(this.data.existing?.tableName ?? '');
  protected readonly rowLimit = signal<number | null>(this.data.existing?.rowLimit ?? this.data.limits.defaultRowLimit);
  protected readonly schedule = signal<ScheduleRequest>(this.initialSchedule());
  protected readonly touched = signal(false);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  protected readonly nameProblem = computed(() => {
    const n = this.name();
    if (!n) return 'Enter a name.';
    return TABLE_NAME_PATTERN.test(n) ? null : 'Use lower-case letters, digits and _ (start with a letter).';
  });
  protected readonly limitProblem = computed(() => rowLimitError(this.rowLimit(), this.data.limits));

  private initialSchedule(): ScheduleRequest {
    const s = this.data.existing?.schedule;
    return s ? { frequency: s.frequency, time: s.time, day: s.day } : MANUAL_SCHEDULE;
  }

  pick(table: PickedTable | null): void {
    const before = this.source();
    this.source.set(table);
    // The name follows the table until the user types their own.
    if (table && (!this.name() || (before && this.name() === sanitizeName(before.name)))) this.name.set(sanitizeName(table.name));
  }

  protected setLimit(value: string): void {
    this.rowLimit.set(value === '' ? null : Number(value));
  }

  submit(): void {
    this.touched.set(true);
    const source = this.source();
    if (!source) {
      this.error.set('Choose a table to copy.');
      return;
    }
    const problem = this.nameProblem() ?? this.limitProblem() ?? scheduleError(this.schedule());
    if (problem) {
      this.error.set(problem);
      return;
    }
    this.error.set(null);
    this.saving.set(true);
    this.api
      .copyTable(this.data.connectionId, {
        sourceTableId: source.id,
        tableName: this.name(),
        rowLimit: this.rowLimit(),
        schedule: normalizeSchedule(this.schedule()),
      })
      .subscribe({
        next: (run) => this.ref.close(run),
        error: (e: unknown) => {
          this.saving.set(false);
          this.error.set(errorMessage(e));
        },
      });
  }
}
