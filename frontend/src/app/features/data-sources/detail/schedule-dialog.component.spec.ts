import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ImportedTable } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { importedTable } from '../testing/connection-fixtures';
import { ScheduleDialogComponent } from './schedule-dialog.component';

describe('ScheduleDialogComponent', () => {
  let fixture: ComponentFixture<ScheduleDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let ref: { close: jasmine.Spy };

  function render(table: ImportedTable): void {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['setSchedule']);
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: ConnectionApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { connectionId: 9, table } },
      ],
    });
    fixture = TestBed.createComponent(ScheduleDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  function set(selector: string, value: string, event: string): void {
    const input = el.querySelector<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }
  const submit = () => {
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };

  it('starts from the current schedule and saves the normalized one', () => {
    const saved = { frequency: 'HOURLY', time: '00:15', day: null, nextRunAt: null, schedulable: true, timeZone: 'UTC' } as const;
    render(importedTable({ tableName: 'orders', schedule: { frequency: 'DAILY', time: '08:00', day: null, nextRunAt: '2026-12-12T08:00:00Z', schedulable: true, timeZone: 'UTC' } }));
    expect(el.textContent).toContain('Refresh “orders”');
    expect(el.textContent).toContain('Times are in UTC');
    expect(el.querySelector<HTMLSelectElement>('#table-schedule-frequency')!.value).toBe('DAILY');
    api.setSchedule.and.returnValue(of(saved));
    set('#table-schedule-frequency', 'HOURLY', 'change');
    set('#table-schedule-minute', '15', 'input');
    submit();
    expect(api.setSchedule).toHaveBeenCalledWith(9, 'orders', { frequency: 'HOURLY', time: '00:15', day: null }, { silent: true });
    expect(ref.close).toHaveBeenCalledWith(saved);
  });

  it('weekly needs a day; a bad time and a server error are shown', () => {
    render(importedTable({ tableName: 'orders', schedule: null }));
    expect(el.querySelector<HTMLSelectElement>('#table-schedule-frequency')!.value).toBe('MANUAL');
    set('#table-schedule-frequency', 'WEEKLY', 'change');
    expect(el.querySelector<HTMLSelectElement>('#table-schedule-day')!.value).toBe('MONDAY');
    set('#table-schedule-day', 'FRIDAY', 'change');
    set('#table-schedule-time', '9', 'input');
    submit();
    expect(api.setSchedule).not.toHaveBeenCalled();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Enter a time as HH:mm');
    set('#table-schedule-time', '09:00', 'input');
    api.setSchedule.and.returnValue(throwError(() => new ApiError(400, 'Not schedulable')));
    submit();
    expect(api.setSchedule).toHaveBeenCalledWith(9, 'orders', { frequency: 'WEEKLY', time: '09:00', day: 'FRIDAY' }, { silent: true });
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Not schedulable');
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Cancel')!.click();
    expect(ref.close).toHaveBeenCalledWith();
  });
});
