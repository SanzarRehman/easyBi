import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ImportedTable, ScheduleRequest, ScheduleView } from '@core/api/connection-models';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { MANUAL_SCHEDULE, ScheduleEditorComponent, normalizeSchedule, scheduleError } from '../import/schedule-editor.component';

export interface ScheduleDialogData {
  connectionId: number;
  table: Pick<ImportedTable, 'tableName' | 'schedule'>;
}

/** Refresh schedule of one imported API table or copied table. Closes with the saved schedule. */
@Component({
  selector: 'eb-schedule-dialog',
  imports: [IconComponent, SpinnerComponent, ScheduleEditorComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); save()" aria-labelledby="schedule-dialog-title" novalidate>
    <div class="eb-dialog__header"><h2 id="schedule-dialog-title">Refresh “{{ data.table.tableName }}”</h2></div>
    <div class="eb-dialog__body eb-stack">
      <eb-schedule-editor [(value)]="value" [timeZone]="data.table.schedule?.timeZone ?? null" [nextRunAt]="data.table.schedule?.nextRunAt ?? null" legend="When it refreshes" idPrefix="table-schedule" />
      @if (error(); as message) {
        <div class="eb-banner eb-banner--danger" role="alert">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ message }}</div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="saving()">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        Save schedule
      </button>
    </div>
  </form>`,
})
export class ScheduleDialogComponent {
  protected readonly ref = inject<DialogRef<ScheduleView>>(DialogRef);
  protected readonly data = inject<ScheduleDialogData>(DIALOG_DATA);
  private readonly api = inject(ConnectionApi);

  protected readonly value = signal<ScheduleRequest>(this.initial());
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);

  private initial(): ScheduleRequest {
    const s = this.data.table.schedule;
    return s ? { frequency: s.frequency, time: s.time, day: s.day } : MANUAL_SCHEDULE;
  }

  save(): void {
    const problem = scheduleError(this.value());
    if (problem) {
      this.error.set(problem);
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    this.api.setSchedule(this.data.connectionId, this.data.table.tableName, normalizeSchedule(this.value()), { silent: true }).subscribe({
      next: (saved) => this.ref.close(saved),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
