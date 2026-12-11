import { fakeAsync, tick } from '@angular/core/testing';
import { DescriptionJob } from '@core/api/models';
import { Observable, of } from 'rxjs';
import { descriptionView, job } from '../testing/ai-fixtures';
import { jobPercent, pollJob } from './job-poller';
import { columnReview, editedText, pendingCount, reviewAll, tableReview } from './review-state';

describe('review-state', () => {
  const view = descriptionView();

  it('sends an edit only when the text changed', () => {
    expect(editedText('A', ' A ')).toBeNull();
    expect(editedText('A', '')).toBeNull();
    expect(editedText('A', 'B ')).toBe('B');
    expect(editedText(null, 'B')).toBe('B');
  });

  it('reviews one column without touching the table', () => {
    expect(columnReview(view, 'id_', 'APPROVED', 'Task id.')).toEqual({ status: null, columns: [{ name: 'id_', status: 'APPROVED' }] });
    expect(columnReview(view, 'id_', 'APPROVED', 'The task id')).toEqual({ status: null, columns: [{ name: 'id_', status: 'APPROVED', description: 'The task id' }] });
    expect(columnReview(view, 'id_', 'REJECTED', 'ignored')).toEqual({ status: null, columns: [{ name: 'id_', status: 'REJECTED' }] });
  });

  it('reviews the table only (empty column list)', () => {
    expect(tableReview(view, 'APPROVED', 'Open user tasks of running processes.')).toEqual({ status: 'APPROVED', columns: [] });
    expect(tableReview(view, 'APPROVED', 'Edited')).toEqual({ status: 'APPROVED', description: 'Edited', columns: [] });
    expect(tableReview(view, 'REJECTED', 'Edited')).toEqual({ status: 'REJECTED', columns: [] });
  });

  it('reviews everything pending with the edits', () => {
    expect(reviewAll(view, 'APPROVED', 'New table text', { id_: 'Task id.', name_: 'The name' })).toEqual({
      status: 'APPROVED',
      description: 'New table text',
      columns: [
        { name: 'id_', status: 'APPROVED' },
        { name: 'name_', status: 'APPROVED', description: 'The name' },
      ],
    });
    const columnsOnly = descriptionView({ aiStatus: 'APPROVED' });
    expect(reviewAll(columnsOnly, 'REJECTED', 'x', {})?.status).toBeNull();
    const nothing = descriptionView({ aiStatus: 'APPROVED', columns: [] });
    expect(reviewAll(nothing, 'APPROVED', null, {})).toBeNull();
    expect(pendingCount(view)).toBe(3);
    expect(pendingCount(nothing)).toBe(0);
  });
});

describe('job-poller', () => {
  it('polls until the job is no longer running, emitting the final state', fakeAsync(() => {
    const states: DescriptionJob[] = [job(), job({ processed: 6 }), job({ status: 'SUCCEEDED', processed: 10 })];
    let i = 0;
    const load = (): Observable<DescriptionJob> => of(states[Math.min(i++, states.length - 1)]);
    const seen: string[] = [];
    pollJob(load, 4, 100).subscribe((j) => seen.push(`${j.status}:${j.processed}`));
    tick(500);
    expect(seen).toEqual(['RUNNING:3', 'RUNNING:6', 'SUCCEEDED:10']);
  }));

  it('computes a bounded percentage', () => {
    expect(jobPercent({ processed: 3, totalTables: 10 })).toBe(30);
    expect(jobPercent({ processed: 3, totalTables: 0 })).toBe(0);
    expect(jobPercent({ processed: 30, totalTables: 10 })).toBe(100);
  });
});
