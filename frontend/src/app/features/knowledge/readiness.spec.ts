import { readiness } from './knowledge-fixtures';
import { meters, nextSteps, pct, scoreTone } from './readiness';

describe('readiness helpers', () => {
  it('computes percentages without dividing by zero', () => {
    expect(pct(1, 3)).toBe(33);
    expect(pct(0, 0)).toBe(0);
  });

  it('lists the meters of a schema', () => {
    const m = meters(readiness());
    expect(m.length).toBe(6);
    expect(m[0]).toEqual(jasmine.objectContaining({ label: 'Tables described', done: 6, of: 10 }));
    expect(m[5]).toEqual(jasmine.objectContaining({ done: 5, of: 8 }));
  });

  it('colours the score', () => {
    expect(scoreTone(80)).toBe('success');
    expect(scoreTone(40)).toBe('warning');
    expect(scoreTone(39)).toBe('danger');
  });

  it('suggests at most three next steps, most useful first', () => {
    expect(nextSteps(readiness())).toEqual(['Generate descriptions for 4 tables', 'Review 3 suggested joins', 'Review 4 drafted table descriptions']);
    const done = readiness({ described: 10, reviewed: 10, joinsPending: 0, linkedTables: 6, profiled: 9 });
    expect(nextSteps(done)).toEqual(['Add joins for 2 tables that have none', 'Profile 1 tables']);
    expect(nextSteps(readiness({ described: 10, reviewed: 10, joinsPending: 0, linkedTables: 8, profiled: 10 }))).toEqual([]);
  });
});
