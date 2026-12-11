import { fakeAsync, tick } from '@angular/core/testing';
import { of } from 'rxjs';
import { ScanJob } from '@core/api/models';
import { pollScan } from './scan-poller';

describe('pollScan', () => {
  const job = (status: string) => ({ id: 1, status }) as ScanJob;

  it('polls until the job leaves RUNNING and emits the final state', fakeAsync(() => {
    const states = ['RUNNING', 'RUNNING', 'SUCCEEDED', 'SUCCEEDED'];
    let calls = 0;
    const load = jasmine.createSpy('load').and.callFake(() => of(job(states[calls++])));
    const seen: string[] = [];
    let completed = false;
    pollScan(load, 1, 1000).subscribe({ next: (j) => seen.push(j.status), complete: () => (completed = true) });
    tick(0);
    tick(1000);
    tick(1000);
    tick(5000);
    expect(seen).toEqual(['RUNNING', 'RUNNING', 'SUCCEEDED']);
    expect(completed).toBeTrue();
    expect(load).toHaveBeenCalledTimes(3);
    expect(load).toHaveBeenCalledWith(1);
  }));
});
