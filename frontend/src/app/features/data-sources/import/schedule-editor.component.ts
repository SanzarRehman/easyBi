import { ChangeDetectionStrategy, Component, computed, input, model } from '@angular/core';
import { RefreshFrequency, ScheduleRequest, WeekDay } from '@core/api/connection-models';
import { DateTimePipe } from '@shared/pipes/format.pipes';

export const FREQUENCY_OPTIONS: readonly { value: RefreshFrequency; label: string }[] = [
  { value: 'MANUAL', label: 'Only when I refresh' },
  { value: 'HOURLY', label: 'Every hour' },
  { value: 'DAILY', label: 'Every day' },
  { value: 'WEEKLY', label: 'Every week' },
];

export const WEEK_DAYS: readonly { value: WeekDay; label: string }[] = [
  { value: 'MONDAY', label: 'Monday' },
  { value: 'TUESDAY', label: 'Tuesday' },
  { value: 'WEDNESDAY', label: 'Wednesday' },
  { value: 'THURSDAY', label: 'Thursday' },
  { value: 'FRIDAY', label: 'Friday' },
  { value: 'SATURDAY', label: 'Saturday' },
  { value: 'SUNDAY', label: 'Sunday' },
];

const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

export const MANUAL_SCHEDULE: ScheduleRequest = { frequency: 'MANUAL', time: null, day: null };

/** The schedule as the API wants it: time only for HOURLY/DAILY/WEEKLY (hourly as 00:mm), day only for WEEKLY. */
export function normalizeSchedule(s: ScheduleRequest): ScheduleRequest {
  if (s.frequency === 'MANUAL') return MANUAL_SCHEDULE;
  const time = s.time && TIME.test(s.time) ? s.time : '06:00';
  return {
    frequency: s.frequency,
    time: s.frequency === 'HOURLY' ? `00:${time.slice(3)}` : time,
    day: s.frequency === 'WEEKLY' ? (s.day ?? 'MONDAY') : null,
  };
}

export function scheduleError(s: ScheduleRequest): string | null {
  if (s.frequency === 'MANUAL') return null;
  return s.time && TIME.test(s.time) ? null : 'Enter a time as HH:mm, for example 06:30.';
}

/** "Every day at 06:00", "Every Monday at 07:30", "Every hour at :15", "Manual refresh only". */
export function describeRefresh(s: Pick<ScheduleRequest, 'frequency' | 'time' | 'day'> | null | undefined): string {
  if (!s || s.frequency === 'MANUAL') return 'Manual refresh only';
  const time = s.time ?? '00:00';
  if (s.frequency === 'HOURLY') return `Every hour at :${time.slice(3)}`;
  if (s.frequency === 'WEEKLY') return `Every ${WEEK_DAYS.find((d) => d.value === s.day)?.label ?? 'week'} at ${time}`;
  return `Every day at ${time}`;
}

/** Refresh schedule of an API table: manual, hourly at a minute, daily or weekly at a time, in the server's zone. */
@Component({
  selector: 'eb-schedule-editor',
  imports: [DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<fieldset class="schedule" [disabled]="disabled()">
    <legend>{{ legend() }}</legend>
    <div class="row">
      <div class="eb-field">
        <label [for]="idPrefix() + '-frequency'">Refresh</label>
        <select class="eb-select" [id]="idPrefix() + '-frequency'" (change)="patch({ frequency: $any($event.target).value })">
          @for (f of frequencies; track f.value) {
            <option [value]="f.value" [selected]="f.value === value().frequency">{{ f.label }}</option>
          }
        </select>
      </div>
      @if (value().frequency === 'WEEKLY') {
        <div class="eb-field">
          <label [for]="idPrefix() + '-day'">On</label>
          <select class="eb-select" [id]="idPrefix() + '-day'" (change)="patch({ day: $any($event.target).value })">
            @for (d of days; track d.value) {
              <option [value]="d.value" [selected]="d.value === (value().day ?? 'MONDAY')">{{ d.label }}</option>
            }
          </select>
        </div>
      }
      @if (value().frequency === 'HOURLY') {
        <div class="eb-field">
          <label [for]="idPrefix() + '-minute'">Minutes past the hour</label>
          <input class="eb-input" type="number" min="0" max="59" step="1" inputmode="numeric" [id]="idPrefix() + '-minute'" [value]="minute()" (input)="setMinute($any($event.target).value)" />
        </div>
      } @else if (value().frequency !== 'MANUAL') {
        <div class="eb-field">
          <label [for]="idPrefix() + '-time'">At</label>
          <input
            class="eb-input"
            type="time"
            [id]="idPrefix() + '-time'"
            [value]="value().time ?? ''"
            [attr.aria-invalid]="!!error()"
            [attr.aria-describedby]="error() ? idPrefix() + '-time-error' : null"
            (input)="patch({ time: $any($event.target).value })"
          />
          @if (error(); as message) {
            <span class="eb-field__error" [id]="idPrefix() + '-time-error'">{{ message }}</span>
          }
        </div>
      }
    </div>
    <p class="eb-subtle note">
      @if (timeZone()) {
        Times are in {{ timeZone() }}.
      }
      @if (nextRunAt() && value().frequency !== 'MANUAL') {
        Next refresh {{ nextRunAt() | ebDateTime }}.
      } @else if (value().frequency === 'MANUAL') {
        Refresh it yourself from the connection page.
      }
    </p>
  </fieldset>`,
  styles: `
    .schedule {
      margin: 0;
      padding: 0;
      border: 0;
      min-width: 0;
    }
    legend {
      padding: 0;
      margin-bottom: var(--eb-space-2);
      font-weight: var(--eb-fw-semibold);
    }
    .row {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(170px, 1fr));
      gap: var(--eb-space-3);
    }
    .note {
      margin: var(--eb-space-2) 0 0;
      font-size: var(--eb-fs-xs);
    }
  `,
})
export class ScheduleEditorComponent {
  readonly value = model<ScheduleRequest>(MANUAL_SCHEDULE);
  readonly timeZone = input<string | null>(null);
  readonly nextRunAt = input<string | null>(null);
  readonly legend = input('Refresh schedule');
  readonly idPrefix = input('schedule');
  readonly disabled = input(false);

  protected readonly frequencies = FREQUENCY_OPTIONS;
  protected readonly days = WEEK_DAYS;
  protected readonly error = computed(() => scheduleError(this.value()));
  protected readonly minute = computed(() => Number((this.value().time ?? '00:00').slice(3)) || 0);

  patch(change: Partial<ScheduleRequest>): void {
    this.value.update((v) => {
      const next = { ...v, ...change };
      if (change.frequency && change.frequency !== 'MANUAL' && !next.time) next.time = '06:00';
      if (change.frequency === 'WEEKLY' && !next.day) next.day = 'MONDAY';
      return next;
    });
  }

  setMinute(raw: string): void {
    const minute = Math.min(59, Math.max(0, Math.trunc(Number(raw) || 0)));
    this.patch({ time: `00:${String(minute).padStart(2, '0')}` });
  }
}
