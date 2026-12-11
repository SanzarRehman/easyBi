import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { importRun } from '../testing/connection-fixtures';
import { RunHistoryComponent } from './run-history.component';

describe('RunHistoryComponent', () => {
  let fixture: ComponentFixture<RunHistoryComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;

  beforeEach(() => {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['runs']);
    TestBed.configureTestingModule({ providers: [{ provide: ConnectionApi, useValue: api }] });
  });

  function render(): void {
    fixture = TestBed.createComponent(RunHistoryComponent);
    fixture.componentRef.setInput('connectionId', 8);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  it('lists the runs with trigger, rows, duration and errors', fakeAsync(() => {
    api.runs.and.returnValue(
      of([
        importRun({ id: 3, status: 'FAILED', trigger: 'SCHEDULED', error: 'HTTP 500 from the API', millis: 340 }),
        importRun({ id: 2, status: 'SUCCEEDED', trigger: 'UPLOAD', rowsLoaded: 1200, millis: 2300 }),
        importRun({ id: 1, trigger: 'OTHER' as never }),
      ]),
    );
    render();
    expect(api.runs).toHaveBeenCalledWith(8, { limit: 50 });
    const rows = Array.from(el.querySelectorAll<HTMLElement>('[data-test="run-row"]'));
    expect(rows.length).toBe(3);
    expect(rows[0].textContent).toContain('Scheduled');
    expect(rows[0].textContent).toContain('340 ms');
    expect(el.querySelector('.error-row')!.textContent).toContain('HTTP 500 from the API');
    expect(rows[1].textContent).toContain('Upload');
    expect(rows[1].textContent).toContain('1,200');
    expect(rows[1].textContent).toContain('2.3 s');
    expect(rows[2].textContent).toContain('OTHER');
    expect(rows[2].textContent).toContain('…');
    el.querySelector<HTMLButtonElement>('.head button')!.click();
    fixture.detectChanges();
    flush();
    expect(api.runs).toHaveBeenCalledTimes(2);
  }));

  it('shows empty and error states', fakeAsync(() => {
    api.runs.and.returnValue(of([]));
    render();
    expect(el.textContent).toContain('No loads yet');
    api.runs.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render();
    expect(el.textContent).toContain('Could not load the run history');
  }));
});
