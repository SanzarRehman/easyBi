import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { rxResource, takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { ConditionOperator, DayOfWeek, ReportListItem, RoutineFrequency, RoutineRequest, RoutineView } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { RoutineApi } from '@core/api/routine-api.service';
import { errorMessage } from '@core/http/api-error';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { MailApi } from '@core/api/mail-api.service';
import { AuthService } from '@core/auth/auth.service';
import { RecipientChip, RecipientsFieldComponent, toChip } from '@features/delivery/recipients-field.component';
import { Observable, catchError, map, of, switchMap } from 'rxjs';
import { DAYS, FREQUENCIES, OPERATORS, browserTimeZone, describeSchedule, measureLabel, timeZones } from './routine-text';

export interface RoutineDialogData {
  /** null = new routine. */
  routine: RoutineView | null;
  /** Preselected report for a new routine. */
  reportId?: number | null;
}

export interface MeasureOption {
  name: string;
  label: string;
}

const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

function wholeMinute(control: AbstractControl): ValidationErrors | null {
  const v = control.value;
  return v === null || v === '' || !Number.isInteger(Number(v)) || v < 0 || v > 59 ? { minute: true } : null;
}

/**
 * New / edit routine: name, report, schedule (hourly at a minute, daily or weekly at a time, in a time zone) and an
 * optional condition on one of the report's measures. The measures come from running the report's query once.
 * Closes with the saved routine.
 */
@Component({
  selector: 'eb-routine-dialog',
  imports: [ReactiveFormsModule, SpinnerComponent, RecipientsFieldComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './routine-dialog.component.html',
  styleUrl: './routine-dialog.component.scss',
})
export class RoutineDialogComponent {
  protected readonly ref = inject<DialogRef<RoutineView>>(DialogRef);
  protected readonly data = inject<RoutineDialogData>(DIALOG_DATA);
  private readonly api = inject(RoutineApi);
  private readonly reportApi = inject(ReportApi);
  private readonly queryApi = inject(QueryApi);

  protected readonly frequencies = FREQUENCIES;
  protected readonly days = DAYS;
  protected readonly operators = OPERATORS;
  protected readonly zones = timeZones();
  protected readonly editing = !!this.data.routine;
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly submitted = signal(false);

  protected readonly form = this.buildForm();
  /** Who gets the alert email (the owner by default); each is checked on their own data. */
  protected readonly recipients = signal<RecipientChip[]>(this.initialRecipients());

  private readonly value = toSignal(this.form.valueChanges, { initialValue: this.form.getRawValue() });
  protected readonly frequency = computed(() => this.value().frequency ?? 'DAILY');
  protected readonly hasCondition = computed(() => !!this.value().hasCondition);
  protected readonly emailOn = computed(() => !!this.value().email && !!this.value().hasCondition);
  private readonly mailApi = inject(MailApi);
  /** Asked only once email is turned on. */
  private readonly mailStatus = rxResource({
    request: () => (this.emailOn() ? true : undefined),
    loader: () => this.mailApi.status().pipe(map((st) => st.enabled), catchError(() => of(true))),
  });
  protected readonly mailOff = computed(() => this.mailStatus.value() === false);
  protected readonly isChange = computed(() => (this.value().operator ?? '').startsWith('CHANGE_PCT'));
  protected readonly preview = computed(() => {
    this.value(); // re-read the form on every change
    const v = this.form.getRawValue();
    return describeSchedule({ frequency: v.frequency, time: this.scheduleTime(), dayOfWeek: v.dayOfWeek, timezone: v.timezone.trim() || null });
  });

  private readonly reportId = computed(() => this.value().reportId ?? null);
  protected readonly reportPicked = computed(() => this.reportId() !== null);
  protected readonly isReport = (id: number) => (r: ReportListItem) => r.id === id;
  protected readonly reports = rxResource({ loader: () => this.reportApi.list() });
  protected readonly measures = rxResource<MeasureOption[], number | null>({
    request: () => this.reportId(),
    loader: ({ request }) => (request ? this.loadMeasures(request) : of([])),
  });
  /** Loaded measures, plus the saved one while they load (or when the report no longer has it). */
  protected readonly measureOptions = computed<MeasureOption[]>(() => {
    const loaded = this.measures.value() ?? [];
    const current = this.value().measure ?? '';
    return current && !loaded.some((m) => m.name === current) ? [{ name: current, label: measureLabel(current) }, ...loaded] : loaded;
  });

  constructor() {
    const destroyRef = inject(DestroyRef);
    this.form.controls.frequency.valueChanges.pipe(takeUntilDestroyed(destroyRef)).subscribe(() => this.applyRules());
    this.form.controls.hasCondition.valueChanges.pipe(takeUntilDestroyed(destroyRef)).subscribe(() => this.applyRules());
    // A different report has different measures; suggest a name from the report while the name is untouched.
    this.form.controls.reportId.valueChanges.pipe(takeUntilDestroyed(destroyRef)).subscribe((id) => {
      this.form.controls.measure.setValue('');
      const report = this.reports.value()?.find((r) => r.id === id);
      if (report && !this.editing && !this.form.controls.name.dirty) {
        this.form.controls.name.setValue(`${report.name} check`);
      }
    });
    // Once measures are known, pick the first one for a condition that has none.
    effect(() => {
      const loaded = this.measures.value();
      if (!loaded?.length) return;
      untracked(() => {
        if (!this.form.controls.measure.value) this.form.controls.measure.setValue(loaded[0].name);
      });
    });
    this.applyRules();
  }

  private buildForm() {
    const r = this.data.routine;
    const s = r?.schedule;
    const hourly = s?.frequency === 'HOURLY';
    return inject(FormBuilder).nonNullable.group({
      name: [r?.name ?? '', [Validators.required, Validators.maxLength(200), Validators.pattern(/\S/)]],
      reportId: [r?.reportId ?? this.data.reportId ?? (null as number | null), Validators.required],
      frequency: [(s?.frequency ?? 'DAILY') as RoutineFrequency],
      time: [hourly ? '09:00' : (s?.time ?? '09:00')],
      minute: [hourly ? Number((s?.time ?? '00:00').slice(-2)) : 0],
      dayOfWeek: [(s?.dayOfWeek ?? 'MONDAY') as DayOfWeek],
      timezone: [s?.timezone ?? browserTimeZone(), [Validators.required, Validators.pattern(/\S/), Validators.maxLength(64)]],
      hasCondition: [!!r?.condition],
      measure: [r?.condition?.measure ?? ''],
      operator: [(r?.condition?.operator ?? 'GT') as ConditionOperator],
      threshold: [r?.condition ? r.condition.threshold : (null as number | null)],
      enabled: [r?.enabled ?? true],
      email: [r?.email ?? false],
    });
  }

  private initialRecipients(): RecipientChip[] {
    const saved = this.data.routine?.recipients;
    if (saved?.length) return saved.map(toChip);
    const me = inject(AuthService).user();
    return me ? [{ userId: me.id, label: me.displayName || me.username }] : [];
  }

  /** Validators that depend on the frequency and on whether a condition is used. */
  private applyRules(): void {
    const c = this.form.controls;
    const hourly = c.frequency.value === 'HOURLY';
    c.time.setValidators(hourly ? [] : [Validators.required, Validators.pattern(TIME)]);
    c.minute.setValidators(hourly ? [Validators.required, wholeMinute] : []);
    const condition = c.hasCondition.value;
    c.measure.setValidators(condition ? [Validators.required] : []);
    c.threshold.setValidators(condition ? [Validators.required] : []);
    for (const control of [c.time, c.minute, c.measure, c.threshold]) control.updateValueAndValidity({ emitEvent: false });
  }

  private scheduleTime(): string {
    const v = this.form.getRawValue();
    if (v.frequency !== 'HOURLY') return v.time;
    const minute = Math.min(59, Math.max(0, Math.trunc(Number(v.minute) || 0)));
    return `00:${String(minute).padStart(2, '0')}`;
  }

  private loadMeasures(reportId: number): Observable<MeasureOption[]> {
    return this.reportApi.get(reportId).pipe(
      switchMap((report) => this.queryApi.run({ ...report.version.query, limit: 1 })),
      // Readers who may not run ad-hoc queries can still run the report itself.
      catchError(() => this.reportApi.run(reportId)),
      map((result) => result.columns.filter((c) => c.role === 'MEASURE').map((c) => ({ name: c.name, label: c.label }))),
    );
  }

  protected invalid(name: string): boolean {
    const control = this.form.get(name);
    return !!control && control.invalid && (control.touched || this.submitted());
  }

  toRequest(): RoutineRequest {
    const v = this.form.getRawValue();
    return {
      name: v.name.trim(),
      reportId: v.reportId!,
      schedule: {
        frequency: v.frequency,
        time: this.scheduleTime(),
        dayOfWeek: v.frequency === 'WEEKLY' ? v.dayOfWeek : null,
        timezone: v.timezone.trim(),
      },
      condition: v.hasCondition ? { measure: v.measure, operator: v.operator, threshold: Number(v.threshold) } : null,
      enabled: v.enabled,
      email: v.hasCondition && v.email,
      recipientIds: v.hasCondition && v.email ? this.recipients().map((r) => r.userId) : null,
    };
  }

  save(): void {
    this.submitted.set(true);
    this.applyRules();
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const request = this.toRequest();
    this.saving.set(true);
    this.error.set(null);
    const id = this.data.routine?.id;
    const call = id ? this.api.update(id, request, { silent: true }) : this.api.create(request, { silent: true });
    call.subscribe({
      next: (saved) => this.ref.close(saved),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
