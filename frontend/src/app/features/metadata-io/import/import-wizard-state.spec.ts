import { countsOf, csvFile, job, planRow } from '../testing/metadata-fixtures';
import {
  WizardState,
  applyBlockedReason,
  canApply,
  canDryRun,
  chooseArtifact,
  chooseFile,
  clearFile,
  dryRunAgain,
  failed,
  finished,
  initialState,
  percent,
  progressed,
  setConnection,
  setOption,
  started,
  stepOf,
} from './import-wizard-state';

describe('import wizard state', () => {
  const ready = (): WizardState => chooseFile(initialState('GLOSSARY'), csvFile());

  it('walks artifact → file → options → review → result', () => {
    let s = initialState();
    expect(stepOf(s)).toBe('artifact');
    s = chooseArtifact(s, 'GLOSSARY');
    expect(stepOf(s)).toBe('file');
    s = chooseFile(s, csvFile());
    expect(stepOf(s)).toBe('options');
    expect(canDryRun(s)).toBeTrue();
    s = started(s, 'DRY_RUN');
    expect(canDryRun(s)).toBeFalse();
    expect(s.progress).toBe(0);
    s = progressed(s, 40);
    expect(s.progress).toBe(40);
    s = finished(s, job());
    expect(stepOf(s)).toBe('review');
    expect(s.running).toBeNull();
    expect(canApply(s)).toBeTrue();
    expect(applyBlockedReason(s)).toBeNull();
    s = finished(started(s, 'APPLY'), job({ mode: 'APPLY', applied: true }));
    expect(stepOf(s)).toBe('result');
    expect(canApply(s)).toBeFalse();
    s = dryRunAgain(s);
    expect(stepOf(s)).toBe('options');
    expect(s.file).not.toBeNull();
  });

  it('refuses a file of the wrong kind and stays on the file step', () => {
    const s = chooseFile(initialState('RELATIONSHIPS'), csvFile('rel.xlsx'));
    expect(stepOf(s)).toBe('file');
    expect(s.fileError).toContain('CSV');
    expect(canDryRun(s)).toBeFalse();
    expect(chooseFile(initialState(), csvFile('x.txt')).fileError).toBeNull();
  });

  it('starts over on another artifact and drops the plan on a new file or option', () => {
    const reviewed = finished(ready(), job());
    expect(chooseArtifact(reviewed, 'CATALOG')).toEqual(initialState('CATALOG'));
    expect(chooseFile(reviewed, csvFile()).plan).toBeNull();
    expect(clearFile(reviewed).file).toBeNull();
    expect(stepOf(clearFile(reviewed))).toBe('file');
    expect(setOption(reviewed, 'asApproved', true).plan).toBeNull();
    expect(setOption(reviewed, 'includeMembers', true).plan).toBeNull();
    const skipping = setOption(reviewed, 'skipErrors', true);
    expect(skipping.plan).not.toBeNull();
    expect(skipping.options).toEqual({ asApproved: false, includeMembers: false, skipErrors: true, connection: '' });
  });

  it('drops the plan when a knowledge pack is pointed at another connection', () => {
    const reviewed = finished(chooseFile(initialState('KNOWLEDGE'), csvFile('pack.json')), job({ artifact: 'KNOWLEDGE' }));
    expect(stepOf(reviewed)).toBe('review');
    const moved = setConnection(reviewed, 'copy_db');
    expect(moved.options.connection).toBe('copy_db');
    expect(moved.plan).toBeNull();
    expect(setConnection(reviewed, '')).toBe(reviewed);
  });

  it('blocks Apply on conflicts and errors unless skipped, and when nothing would change', () => {
    const blocking = [planRow(), planRow({ action: 'CONFLICT' }), planRow({ action: 'ERROR' })];
    let s = finished(ready(), job({ plan: blocking, counts: countsOf(blocking) }));
    expect(canApply(s)).toBeFalse();
    expect(applyBlockedReason(s)).toBe('2 rows have a conflict or error. Fix the file, or skip those rows.');
    s = setOption(s, 'skipErrors', true);
    expect(canApply(s)).toBeTrue();
    expect(applyBlockedReason(s)).toBeNull();

    const one = [planRow(), planRow({ action: 'ERROR' })];
    expect(applyBlockedReason(finished(ready(), job({ plan: one, counts: countsOf(one) })))).toContain('1 row has');

    const same = [planRow({ action: 'UNCHANGED' }), planRow({ action: 'UNCHANGED' })];
    s = finished(ready(), job({ plan: same, counts: countsOf(same) }));
    expect(canApply(s)).toBeFalse();
    expect(applyBlockedReason(s)).toContain('Nothing to change');
    s = finished(ready(), job({ plan: [], counts: countsOf([]) }));
    expect(applyBlockedReason(s)).toBe('The file has no rows to import.');
    expect(applyBlockedReason(ready())).toBeNull();
    expect(applyBlockedReason(started(finished(ready(), job()), 'APPLY'))).toBeNull();
    expect(canApply(started(finished(ready(), job()), 'APPLY'))).toBeFalse();
  });

  it('keeps the request error until the next request', () => {
    let s = failed(started(ready(), 'DRY_RUN'), 'The file is too large');
    expect(s.error).toBe('The file is too large');
    expect(s.running).toBeNull();
    expect(stepOf(s)).toBe('options');
    s = started(s, 'DRY_RUN');
    expect(s.error).toBeNull();
  });

  it('computes upload percentages', () => {
    expect(percent(5, 10)).toBe(50);
    expect(percent(5, null)).toBeNull();
    expect(percent(5, 0)).toBeNull();
    expect(percent(20, 10)).toBe(100);
  });
});
