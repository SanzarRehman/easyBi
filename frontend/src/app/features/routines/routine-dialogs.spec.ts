import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { Type } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { QueryResult } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { RoutineApi } from '@core/api/routine-api.service';
import { MailApi } from '@core/api/mail-api.service';
import { UsersApi } from '@core/api/users-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { Subject, of, throwError } from 'rxjs';
import { routine, run } from '../feed/testing/feed-fixtures';
import { RESULT, listItem, report } from '../reports/testing/report-fixtures';
import { RoutineDialogComponent } from './routine-dialog.component';
import { RoutineHistoryComponent } from './routine-history.component';

const MEASURES: QueryResult = {
  ...RESULT,
  columns: [
    ...RESULT.columns,
    { name: 'priority__sum', label: 'Sum of priority', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'priority', aggregation: 'SUM', timeGrain: null },
  ],
};

describe('routine dialogs', () => {
  let ref: jasmine.SpyObj<DialogRef<unknown>>;
  let routines: jasmine.SpyObj<RoutineApi>;
  let reports: jasmine.SpyObj<ReportApi>;
  let queries: jasmine.SpyObj<QueryApi>;
  let mail: jasmine.SpyObj<MailApi>;
  let users: jasmine.SpyObj<UsersApi>;

  beforeEach(() => {
    ref = jasmine.createSpyObj<DialogRef<unknown>>('DialogRef', ['close']);
    routines = jasmine.createSpyObj<RoutineApi>('RoutineApi', ['create', 'update', 'runs']);
    routines.create.and.callFake((request) => of(routine({ id: 9, ...request, condition: request.condition ?? null })));
    routines.update.and.callFake((id, request) => of(routine({ id, ...request, condition: request.condition ?? null })));
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['list', 'get', 'run']);
    reports.list.and.returnValue(of([listItem({ id: 7, name: 'Tasks by process' }), listItem({ id: 16, name: 'Total open tasks', workspaceName: 'Demo' })]));
    reports.get.and.returnValue(of(report()));
    reports.run.and.returnValue(of(RESULT));
    queries = jasmine.createSpyObj<QueryApi>('QueryApi', ['run']);
    queries.run.and.returnValue(of(MEASURES));
    mail = jasmine.createSpyObj<MailApi>('MailApi', ['status']);
    mail.status.and.returnValue(of({ enabled: false }));
    users = jasmine.createSpyObj<UsersApi>('UsersApi', ['list', 'directory']);
    users.directory.and.returnValue(of([]));
  });

  async function open<T>(component: Type<T>, data: unknown, stable = true): Promise<{ fixture: ComponentFixture<T>; el: HTMLElement }> {
    TestBed.configureTestingModule({
      providers: [
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
        { provide: RoutineApi, useValue: routines },
        { provide: ReportApi, useValue: reports },
        { provide: QueryApi, useValue: queries },
        { provide: AuthService, useValue: { user: () => ({ id: 1, username: 'admin', displayName: 'Admin', roles: [] }), hasAnyRole: () => false } },
        { provide: MailApi, useValue: mail },
        { provide: UsersApi, useValue: users },
      ],
    });
    const fixture = TestBed.createComponent(component);
    if (stable) {
      await settle(fixture);
    } else {
      await tick(fixture);
    }
    return { fixture, el: fixture.nativeElement as HTMLElement };
  }

  async function settle(fixture: ComponentFixture<unknown>): Promise<void> {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  /** For screens with a request still pending (whenStable would wait for it). */
  async function tick(fixture: ComponentFixture<unknown>): Promise<void> {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      await new Promise((resolve) => setTimeout(resolve));
    }
    fixture.detectChanges();
  }

  function type(el: HTMLElement, selector: string, value: string): void {
    const input = el.querySelector(selector) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  function choose(el: HTMLElement, selector: string, index: number): void {
    const select = el.querySelector(selector) as HTMLSelectElement;
    select.selectedIndex = index;
    select.dispatchEvent(new Event('change'));
  }

  function check(el: HTMLElement, selector: string): void {
    (el.querySelector(selector) as HTMLInputElement).click();
  }

  function submit(el: HTMLElement): void {
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
  }

  it('validates, then creates a daily routine without a condition', async () => {
    const { fixture, el } = await open(RoutineDialogComponent, { routine: null });
    expect(el.querySelector('h2')!.textContent).toContain('New routine');
    submit(el);
    fixture.detectChanges();
    expect(el.textContent).toContain('Give the routine a name.');
    expect(el.textContent).toContain('Choose the report to check.');
    expect(routines.create).not.toHaveBeenCalled();

    choose(el, '#routine-report', 2); // Total open tasks
    await settle(fixture);
    expect((el.querySelector('#routine-name') as HTMLInputElement).value).toBe('Total open tasks check');
    type(el, '#routine-timezone', 'Europe/Berlin');
    fixture.detectChanges();
    expect(el.querySelector('[data-test="schedule-preview"]')!.textContent).toContain('Daily at 09:00 (Europe/Berlin)');
    submit(el);
    expect(routines.create).toHaveBeenCalledWith(
      {
        name: 'Total open tasks check',
        reportId: 16,
        schedule: { frequency: 'DAILY', time: '09:00', dayOfWeek: null, timezone: 'Europe/Berlin' },
        condition: null,
        enabled: true,
        email: false,
        recipientIds: null,
      },
      { silent: true },
    );
    expect(ref.close).toHaveBeenCalledWith(jasmine.objectContaining({ id: 9 }));
  });

  it('creates a weekly routine with a condition on a measure of the report', async () => {
    const { fixture, el } = await open(RoutineDialogComponent, { routine: null, reportId: 7 });
    type(el, '#routine-name', 'Busy week');
    choose(el, '#routine-frequency', 2); // weekly
    fixture.detectChanges();
    choose(el, '#routine-day', 4); // Friday
    type(el, '#routine-time', '17:30');
    check(el, 'input[formcontrolname="hasCondition"]');
    await settle(fixture);
    expect(reports.get).toHaveBeenCalledWith(7);
    expect(queries.run).toHaveBeenCalledWith(jasmine.objectContaining({ datasetId: 2, limit: 1 }));
    const options = Array.from((el.querySelector('#routine-measure') as HTMLSelectElement).options).map((o) => o.textContent!.trim());
    expect(options).toEqual(['Choose a measure', 'Row Count', 'Sum of priority']);
    choose(el, '#routine-measure', 2);
    choose(el, '#routine-operator', 4); // change % is above
    fixture.detectChanges();
    expect(el.textContent).toContain('Compared with the last successful run');
    expect(el.querySelector('label[for="routine-threshold"]')!.textContent).toContain('Percent');
    submit(el);
    fixture.detectChanges();
    expect(el.textContent).toContain('Enter a number.');
    type(el, '#routine-threshold', '10');
    check(el, 'input[role="switch"]');
    submit(el);
    expect(routines.create).toHaveBeenCalledWith(
      {
        name: 'Busy week',
        reportId: 7,
        schedule: { frequency: 'WEEKLY', time: '17:30', dayOfWeek: 'FRIDAY', timezone: jasmine.any(String) as unknown as string },
        condition: { measure: 'priority__sum', operator: 'CHANGE_PCT_GT', threshold: 10 },
        enabled: false,
        email: false,
        recipientIds: null,
      },
      { silent: true },
    );
  });

  it('emails the alert to recipients, and warns when email is off', async () => {
    const { fixture, el } = await open(RoutineDialogComponent, { routine: null, reportId: 7 });
    type(el, '#routine-name', 'Busy week');
    expect(el.querySelector('[data-test=routine-email]')).toBeNull();
    check(el, 'input[formcontrolname="hasCondition"]');
    await settle(fixture);
    type(el, '#routine-threshold', '10');
    check(el, '[data-test=routine-email]');
    await settle(fixture);
    expect(mail.status).toHaveBeenCalled();
    expect(el.querySelector('[data-test=routine-mail-off]')).toBeTruthy();
    expect(el.querySelector('[data-test=recipients]')!.textContent).toContain('Admin');
    submit(el);
    expect(routines.create).toHaveBeenCalledWith(jasmine.objectContaining({ email: true, recipientIds: [1] }), { silent: true });
  });

  it('opens a routine with alert emails and its recipients', async () => {
    const existing = routine({ email: true, recipients: [{ userId: 3, username: 'ana', displayName: 'Ana', hasEmail: false }] });
    const { fixture, el } = await open(RoutineDialogComponent, { routine: existing });
    await settle(fixture);
    expect(el.querySelector('[data-test=recipients]')!.textContent).toContain('Ana');
    expect(el.querySelector('[data-test=missing-email]')).toBeTruthy();
    submit(el);
    expect(routines.update).toHaveBeenCalledWith(1, jasmine.objectContaining({ email: true, recipientIds: [3] }), { silent: true });
  });

  it('edits an hourly routine and keeps its measure while measures load', async () => {
    const pending = new Subject<QueryResult>();
    queries.run.and.returnValue(pending);
    const existing = routine({ schedule: { frequency: 'HOURLY', time: '00:15', dayOfWeek: null, timezone: 'UTC' } });
    const { fixture, el } = await open(RoutineDialogComponent, { routine: existing }, false);
    expect(el.querySelector('h2')!.textContent).toContain('Edit routine');
    expect((el.querySelector('#routine-minute') as HTMLInputElement).value).toBe('15');
    expect(el.querySelector('#routine-time')).toBeNull();
    expect(el.textContent).toContain('Running the report to find its measures');
    expect((el.querySelector('#routine-measure') as HTMLSelectElement).value).toBe('row_count');
    type(el, '#routine-minute', '75');
    submit(el);
    fixture.detectChanges();
    expect(el.textContent).toContain('Enter a minute from 0 to 59.');
    type(el, '#routine-minute', '5');
    pending.next(RESULT);
    pending.complete();
    await settle(fixture);
    submit(el);
    expect(routines.update).toHaveBeenCalledWith(
      1,
      {
        name: 'Open tasks check',
        reportId: 16,
        schedule: { frequency: 'HOURLY', time: '00:05', dayOfWeek: null, timezone: 'UTC' },
        condition: { measure: 'row_count', operator: 'GT', threshold: 40 },
        enabled: true,
        email: false,
        recipientIds: null,
      },
      { silent: true },
    );
  });

  it('falls back to running the report when the query cannot run, and says when there are no measures', async () => {
    queries.run.and.returnValue(throwError(() => new ApiError(403, 'No')));
    reports.run.and.returnValue(of({ ...RESULT, columns: RESULT.columns.filter((c) => c.role !== 'MEASURE') }));
    const { fixture, el } = await open(RoutineDialogComponent, { routine: null, reportId: 7 });
    check(el, 'input[formcontrolname="hasCondition"]');
    await settle(fixture);
    expect(reports.run).toHaveBeenCalledWith(7);
    expect(el.textContent).toContain('This report has no measures to check.');
    submit(el);
    fixture.detectChanges();
    expect(routines.create).not.toHaveBeenCalled();
  });

  it('shows when the report cannot run at all', async () => {
    queries.run.and.returnValue(throwError(() => new ApiError(403, 'No')));
    reports.run.and.returnValue(throwError(() => new ApiError(502, 'Source down')));
    const { fixture, el } = await open(RoutineDialogComponent, { routine: null, reportId: 7 });
    check(el, 'input[formcontrolname="hasCondition"]');
    await settle(fixture);
    expect(el.textContent).toContain('The report could not run');
  });

  it('shows the server refusal in the dialog', async () => {
    routines.create.and.returnValue(throwError(() => new ApiError(409, 'You can have at most 20 routines')));
    const { fixture, el } = await open(RoutineDialogComponent, { routine: null, reportId: 7 });
    type(el, '#routine-name', 'One more');
    submit(el);
    await settle(fixture);
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('You can have at most 20 routines');
    expect(ref.close).not.toHaveBeenCalled();
    expect((el.querySelector('button[type="submit"]') as HTMLButtonElement).disabled).toBeFalse();
  });

  it('keeps a report the list no longer has and reports a failed list', async () => {
    reports.list.and.returnValue(of([]));
    const { el } = await open(RoutineDialogComponent, { routine: routine() });
    expect((el.querySelector('#routine-report') as HTMLSelectElement).textContent).toContain('Total open tasks');
    TestBed.resetTestingModule();
    reports.list.and.returnValue(throwError(() => new ApiError(500, 'x')));
    const second = await open(RoutineDialogComponent, { routine: null });
    expect(second.el.textContent).toContain('Could not load your reports');
  });

  it('lists runs in the history drawer', async () => {
    routines.runs.and.returnValue(of([run(), run({ id: 2, trigger: 'SCHEDULED', status: 'FAILED', conditionMet: null, value: null, rowCount: null, millis: 1500, error: 'Source down' }), run({ id: 3, conditionMet: false })]));
    const { el } = await open(RoutineHistoryComponent, { routine: routine() });
    expect(routines.runs).toHaveBeenCalledWith(1);
    expect(el.querySelector('h2')!.id).toBe('routine-history-title');
    expect(el.textContent).toContain('Daily at 09:00 (Asia/Dhaka) · Row count above 40');
    const runs = el.querySelectorAll('[data-test="routine-run"]');
    expect(runs.length).toBe(3);
    expect(runs[0].textContent).toContain('Run now');
    expect(runs[0].textContent).toContain('Condition met');
    expect(runs[0].textContent).toContain('55 ms');
    expect(runs[1].textContent).toContain('Scheduled');
    expect(runs[1].textContent).toContain('Failed');
    expect(runs[1].textContent).toContain('Source down');
    expect(runs[1].textContent).toContain('1.5 s');
    expect(runs[2].textContent).toContain('Condition not met');
    (el.querySelector('button[aria-label="Close"]') as HTMLButtonElement).click();
    expect(ref.close).toHaveBeenCalled();
  });

  it('shows an empty history and a load error', async () => {
    routines.runs.and.returnValue(of([]));
    const { el } = await open(RoutineHistoryComponent, { routine: routine() });
    expect(el.textContent).toContain('No runs yet');
    TestBed.resetTestingModule();
    routines.runs.and.returnValue(throwError(() => new ApiError(500, 'Broken')));
    const second = await open(RoutineHistoryComponent, { routine: routine() });
    expect(second.el.querySelector('[role="alert"]')!.textContent).toContain('Broken');
  });
});
