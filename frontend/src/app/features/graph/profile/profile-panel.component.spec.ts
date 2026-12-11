import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { ProfileApi } from '@core/api/graph-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { profileJob, tableProfile } from '../testing/graph-fixtures';
import { PROFILE_POLL_MS, ProfilePanelComponent, startProblem, valueShare } from './profile-panel.component';

describe('profile helpers', () => {
  it('computes value shares and start problems', () => {
    expect(valueShare(3, { sampleRows: 5 }, { topValues: [] })).toBe(60);
    expect(valueShare(3, { sampleRows: 0 }, { topValues: [{ value: 'a', count: 3 }] })).toBe(100);
    expect(valueShare(3, { sampleRows: 0 }, { topValues: null })).toBe(100);
    expect(startProblem(new ApiError(400, 'Schema x is outside the profiling scope')).title).toContain('outside the profiling scope');
    expect(startProblem(new ApiError(400, 'Schema x is outside')).message).toContain('Schema x is outside');
    expect(startProblem(new ApiError(409, 'busy')).title).toBe('A profile is already running');
    expect(startProblem(new ApiError(500, 'Boom'))).toEqual({ title: 'Could not start the profile', message: 'Boom' });
  });
});

describe('ProfilePanelComponent', () => {
  let fixture: ComponentFixture<ProfilePanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ProfileApi>;

  beforeEach(() => {
    api = jasmine.createSpyObj<ProfileApi>('ProfileApi', ['table', 'jobs', 'job', 'start']);
    api.table.and.returnValue(of(tableProfile()));
    api.jobs.and.returnValue(of([]));
    api.start.and.returnValue(of(1));
    TestBed.configureTestingModule({ providers: [{ provide: ProfileApi, useValue: api }] });
  });

  function render(tableId = 21): void {
    fixture = TestBed.createComponent(ProfilePanelComponent);
    fixture.componentRef.setInput('tableId', tableId);
    el = fixture.nativeElement;
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  const row = (column: string) => el.querySelector(`[data-profile-column="${column}"]`)!;

  it('shows per-column statistics, top values as bars and notes', fakeAsync(() => {
    render();
    expect(el.querySelector('[data-test="profile-summary"]')!.textContent).toContain('5 rows');
    expect(el.querySelector('[data-test="profile-summary"]')!.textContent).toContain('3 of 3 columns');
    expect(row('timezone').textContent).toContain('UTC');
    expect(row('timezone').querySelectorAll('li').length).toBe(2);
    expect(row('timezone').querySelector<HTMLElement>('.bar-fill')!.style.width).toBe('60%');
    expect(row('timezone').textContent).toContain('No min/max');
    expect(row('branch').textContent).toContain('100%');
    expect(row('branch').textContent).toContain('Policy');
    expect(row('branch').querySelector('.nulls.high')).not.toBeNull();
    expect(row('updated_at').textContent).toContain('0.4%');
    expect(row('updated_at').textContent).toContain('≈');
    expect(row('updated_at').textContent).toContain('2026-10-13');
    expect(row('updated_at').textContent).toContain('null');
    expect(el.querySelector('[data-test="profile-run"]')!.textContent).toContain('Profile again');
  }));

  it('runs a profile on a table never profiled and follows the job', fakeAsync(() => {
    api.table.and.returnValue(throwError(() => new ApiError(404, 'This table has not been profiled yet')));
    render();
    expect(el.querySelector('[data-test="profile-empty"]')).not.toBeNull();
    expect(el.querySelector('[data-test="profile-run"]')!.textContent).toContain('Run profile');
    api.job.and.returnValues(of(profileJob({ totalTables: 2, processed: 1 })), of(profileJob({ status: 'SUCCEEDED', processed: 1 })));
    el.querySelector<HTMLButtonElement>('[data-test="profile-run"]')!.click();
    tick();
    fixture.detectChanges();
    expect(api.start).toHaveBeenCalledWith({ tableId: 21 }, { silent: true });
    expect(el.querySelector('[data-test="profile-running"]')!.textContent).toContain('50%');
    api.table.and.returnValue(of(tableProfile()));
    tick(PROFILE_POLL_MS);
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
    expect(el.querySelector('[data-test="profile-running"]')).toBeNull();
    expect(el.querySelector('[data-test="profile-summary"]')).not.toBeNull();
    discardPeriodicTasks();
  }));

  it('explains an out-of-scope table and a busy connection', fakeAsync(() => {
    api.table.and.returnValue(throwError(() => new ApiError(404, 'x')));
    api.start.and.returnValue(throwError(() => new ApiError(400, 'Schema bpa_final_2 is outside the profiling scope (easybi.graph.scope.schemas)')));
    render(146);
    el.querySelector<HTMLButtonElement>('[data-test="profile-run"]')!.click();
    fixture.detectChanges();
    const problem = el.querySelector('[data-test="profile-problem"]')!.textContent!;
    expect(problem).toContain('outside the profiling scope');
    expect(problem).toContain('bpa_final_2');
    api.start.and.returnValue(throwError(() => new ApiError(409, 'busy')));
    el.querySelector<HTMLButtonElement>('[data-test="profile-run"]')!.click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="profile-problem"]')!.textContent).toContain('already running');
  }));

  it('follows a job that is already running, and reports failed jobs and lost polls', fakeAsync(() => {
    api.jobs.and.returnValue(of([profileJob({ id: 5, tableId: 99 }), profileJob({ id: 6, tableId: 21 })]));
    api.job.and.returnValue(of(profileJob({ id: 6, status: 'FAILED', failed: 1, lastError: 'canceling statement due to statement timeout' })));
    render();
    tick();
    fixture.detectChanges();
    expect(api.jobs).toHaveBeenCalledWith(5, 21);
    expect(api.job).toHaveBeenCalledWith(6);
    expect(el.querySelector('[data-test="profile-problem"]')!.textContent).toContain('statement timeout');
    api.job.and.returnValue(of(profileJob({ status: 'SUCCEEDED', failed: 1, lastError: null })));
    el.querySelector<HTMLButtonElement>('[data-test="profile-run"]')!.click();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="profile-problem"]')!.textContent).toContain('could not be read');
    api.job.and.returnValue(throwError(() => new ApiError(500, 'gone')));
    el.querySelector<HTMLButtonElement>('[data-test="profile-run"]')!.click();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="profile-problem"]')!.textContent).toContain('Lost track');
    discardPeriodicTasks();
  }));

  it('shows load errors with a retry, and survives a failing job list', fakeAsync(() => {
    api.jobs.and.returnValue(throwError(() => new ApiError(403, 'x')));
    api.table.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    render();
    expect(el.textContent).toContain('Could not load the profile');
  }));
});
