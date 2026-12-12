import { fakeAsync, tick } from '@angular/core/testing';
import { DescriptionJob } from '@core/api/models';
import { Observable, of } from 'rxjs';
import { descriptionView, job } from '../testing/ai-fixtures';
import { jobPercent, pollJob } from './job-poller';
import { columnChanges, columnReview, editedText, formatCodes, hasCodes, parseCodes, pendingCount, reviewAll, tableReview } from './review-state';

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

describe('review-state: kinds, roles, units and codes', () => {
  const coded = descriptionView({
    kind: 'FACT',
    grain: 'One row per task',
    columns: [
      { name: 'state_', dataType: 'text', comment: null, aiDescription: 'State', aiStatus: 'SUGGESTED', role: 'CODE', unit: null, values: [{ value: 'a', meaning: 'Active' }] },
      { name: 'took_', dataType: 'bigint', comment: null, aiDescription: 'Duration', aiStatus: 'SUGGESTED', role: 'MEASURE', unit: 'ms', values: [] },
    ],
  });

  it('reads and writes code meanings as "value = meaning" lines', () => {
    expect(formatCodes([{ value: 'a', meaning: 'Active' }, { value: 'b', meaning: 'x = y' }])).toBe('a = Active\nb = x = y');
    expect(formatCodes(undefined)).toBe('');
    expect(parseCodes(' a = Active \nno equals\n = no value\nb = x = y\nc =  ')).toEqual([
      { value: 'a', meaning: 'Active' },
      { value: 'b', meaning: 'x = y' },
    ]);
    expect(hasCodes('CODE')).toBeTrue();
    expect(hasCodes('FLAG')).toBeTrue();
    expect(hasCodes('NAME')).toBeFalse();
    expect(hasCodes(null)).toBeFalse();
  });

  it('sends only what the reviewer changed on a column', () => {
    const state = coded.columns[0];
    expect(columnChanges(state, { role: 'CODE', unit: '', codes: 'a = Active' })).toEqual({});
    expect(columnChanges(state, { role: 'FLAG', codes: 'a = Active\nb = Blocked' })).toEqual({
      role: 'FLAG',
      values: [{ value: 'a', meaning: 'Active' }, { value: 'b', meaning: 'Blocked' }],
    });
    expect(columnChanges(state, { codes: '' })).toEqual({ values: [] });
    expect(columnChanges(coded.columns[1], { unit: ' seconds ' })).toEqual({ unit: 'seconds' });
    expect(columnChanges(undefined, { role: 'CODE' })).toEqual({});
    expect(columnChanges(state, undefined)).toEqual({});
    expect(columnReview(coded, 'state_', 'APPROVED', 'State', { role: 'NAME' })).toEqual({ status: null, columns: [{ name: 'state_', status: 'APPROVED', role: 'NAME' }] });
    expect(columnReview(coded, 'state_', 'REJECTED', 'State', { role: 'NAME' })).toEqual({ status: null, columns: [{ name: 'state_', status: 'REJECTED' }] });
  });

  it('sends the table kind and grain when changed', () => {
    expect(tableReview(coded, 'APPROVED', null, { kind: 'FACT', grain: 'One row per task' })).toEqual({ status: 'APPROVED', columns: [] });
    expect(tableReview(coded, 'APPROVED', null, { kind: 'HISTORY', grain: ' One row per finished task ' })).toEqual({
      status: 'APPROVED',
      kind: 'HISTORY',
      grain: 'One row per finished task',
      columns: [],
    });
    expect(tableReview(coded, 'APPROVED', null, { kind: '' })).toEqual({ status: 'APPROVED', columns: [] });
    expect(tableReview(coded, 'REJECTED', null, { kind: 'HISTORY' })).toEqual({ status: 'REJECTED', columns: [] });
    const all = reviewAll(coded, 'APPROVED', null, {}, { took_: { unit: 's' } }, { kind: 'ENTITY' });
    expect(all?.kind).toBe('ENTITY');
    expect(all?.columns).toEqual([{ name: 'state_', status: 'APPROVED' }, { name: 'took_', status: 'APPROVED', unit: 's' }]);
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
