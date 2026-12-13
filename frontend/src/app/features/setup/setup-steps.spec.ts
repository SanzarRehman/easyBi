import { SetupStatus, SetupStepId, SetupStepState } from '@core/api/setup-models';
import { status, steps } from './setup-fixtures';
import { STATE_META, STEP_META, SetupAction, isRunning, progressPercent, stepActions, stepCounts } from './setup-steps';

function actions(s: SetupStatus, id: SetupStepId, state?: SetupStepState): SetupAction[] {
  const step = s.steps.find((x) => x.id === id)!;
  return stepActions(state ? { ...step, state } : step, s);
}

const labels = (a: SetupAction[]) => a.map((x) => x.label);
const main = (a: SetupAction[]) => a.find((x) => x.main);

describe('setup steps', () => {
  it('describes every step and state', () => {
    expect(Object.keys(STEP_META).length).toBe(7);
    expect(STEP_META.DESCRIBE.title).toBe('Describe with AI');
    expect(STATE_META.ATTENTION.label).toBe('Needs attention');
    expect(STATE_META.DONE.tone).toBe('success');
  });

  it('connect: test in place for live databases, nothing to test for imports', () => {
    const s = status({ steps: steps({ CONNECT: 'ATTENTION' }) });
    expect(main(actions(s, 'CONNECT'))?.kind).toBe('test');
    expect(labels(actions(s, 'CONNECT'))).toContain('Open connection');
    const imported = status({ connection: { ...s.connection, imported: true } });
    expect(actions(imported, 'CONNECT').map((a) => a.kind)).toEqual(['link']);
    const steward = status({ permissions: { canManage: false, canConfigureAi: false }, steps: steps({ CONNECT: 'NOT_STARTED' }) });
    const test = actions(steward, 'CONNECT');
    expect(test.length).toBe(1);
    expect(test[0].disabled).toBeTrue();
    expect(test[0].hint).toContain('administrator');
  });

  it('scan: run in place, or import for empty import connections', () => {
    const s = status({ steps: steps({ SCAN: 'NOT_STARTED' }) });
    const scan = actions(s, 'SCAN');
    expect(main(scan)?.kind).toBe('scan');
    expect(main(scan)?.label).toBe('Run scan');
    expect(labels(scan)).toEqual(['Run scan', 'Scan history', 'Browse tables']);
    expect(actions(status(), 'SCAN')[0].label).toBe('Scan again');
    const running = actions(s, 'SCAN', 'IN_PROGRESS')[0];
    expect(running.disabled).toBeTrue();
    expect(running.label).toBe('Scanning…');
    const disabled = status({ connection: { ...s.connection, status: 'DISABLED' } });
    expect(actions(disabled, 'SCAN')[0].hint).toContain('Turn the connection on');

    const file = status({ connection: { ...s.connection, imported: true, category: 'FILE', tables: 0 }, schema: null, detail: null });
    const upload = actions(file, 'SCAN', 'NOT_STARTED');
    expect(upload[0].label).toBe('Upload a file');
    expect(upload[0].link).toEqual(['/data/connections', 4, 'upload']);
    const api = status({ connection: { ...s.connection, imported: true, category: 'ONLINE', tables: 0 } });
    expect(actions(api, 'SCAN', 'NOT_STARTED')[0].link).toEqual(['/data/connections', 4, 'api-import']);

    const steward = status({ permissions: { canManage: false, canConfigureAi: false } });
    expect(labels(actions(steward, 'SCAN'))).toEqual(['Scan again', 'Browse tables']);
  });

  it('describe: prepare in place, or point at the AI settings when the channel is off', () => {
    const s = status();
    const describe = actions(s, 'DESCRIBE');
    expect(main(describe)?.kind).toBe('prepare');
    expect(main(describe)?.disabled).toBeFalse();
    expect(labels(describe)).toContain('Description jobs');

    const busy = actions(status({ otherDescribeJobRunning: true }), 'DESCRIBE');
    expect(main(busy)?.disabled).toBeTrue();
    expect(main(busy)?.hint).toContain('Another description job');

    const steward = actions(status({ permissions: { canManage: false, canConfigureAi: false } }), 'DESCRIBE');
    expect(main(steward)?.disabled).toBeTrue();
    expect(main(steward)?.hint).toContain('model calls');

    const off = actions(s, 'DESCRIBE', 'UNAVAILABLE');
    expect(main(off)?.link).toEqual(['/admin/ai-settings']);
    expect(main(off)?.disabled).toBeFalsy();
    const offSteward = actions(status({ permissions: { canManage: false, canConfigureAi: false } }), 'DESCRIBE', 'UNAVAILABLE');
    expect(main(offSteward)?.disabled).toBeTrue();
    expect(main(offSteward)?.hint).toContain('Admin → AI settings');

    expect(actions(s, 'DESCRIBE', 'IN_PROGRESS').map((a) => a.kind)).toEqual(['link']);
    expect(actions(status({ schema: null, detail: null }), 'DESCRIBE', 'NOT_STARTED')).toEqual([]);
  });

  it('review: the inbox filtered to the schema', () => {
    const review = actions(status(), 'REVIEW');
    expect(main(review)?.link).toEqual(['/knowledge']);
    expect(main(review)?.queryParams).toEqual({ tab: 'inbox', schema: 9 });
    expect(labels(actions(status(), 'REVIEW', 'DONE'))).toEqual(['Column meanings']);
    expect(actions(status(), 'REVIEW', 'NOT_STARTED')).toEqual([]);
  });

  it('relationships: review joins first, then preferred paths, then checks', () => {
    const s = status();
    const rel = actions(s, 'RELATIONSHIPS');
    expect(labels(rel)).toEqual(['Review suggested joins', 'Set preferred paths', 'Check joins against the data', 'Type a join']);
    expect(main(rel)?.label).toBe('Review suggested joins');

    const onlyAmbiguous = status({ detail: { ...s.detail!, joinsPending: 0 } });
    expect(main(actions(onlyAmbiguous, 'RELATIONSHIPS'))?.label).toBe('Set preferred paths');

    const none = status({ detail: { ...s.detail!, joinsPending: 0, ambiguitiesOpen: 0, joinsVerified: 0 } });
    expect(main(actions(none, 'RELATIONSHIPS', 'NOT_STARTED'))?.kind).toBe('check-joins');
    expect(labels(actions(none, 'RELATIONSHIPS', 'IN_PROGRESS'))).toEqual(['Type a join']);
    expect(actions(s, 'RELATIONSHIPS', 'UNAVAILABLE')).toEqual([]);
  });

  it('terms and ready', () => {
    const s = status();
    expect(main(actions(s, 'TERMS'))?.label).toBe('Add business terms and metrics');
    expect(main(actions(s, 'TERMS', 'ATTENTION'))?.queryParams).toEqual({ status: 'IN_REVIEW' });
    expect(labels(actions(s, 'TERMS', 'DONE'))).toEqual(['Open the glossary']);

    const ready = actions(s, 'READY');
    expect(ready.map((a) => a.kind)).toEqual(['ask', 'create-report', 'create-dashboard']);
    expect(ready[0].disabled).toBeFalse();
    const askOff = actions(status({ ai: { describe: true, ask: false } }), 'READY');
    expect(askOff[0].disabled).toBeTrue();
    expect(askOff[0].hint).toContain('switched off');
    const empty = actions(status({ schema: null, detail: null }), 'READY');
    expect(empty.every((a) => a.disabled)).toBeTrue();
  });

  it('counts per step', () => {
    const s = status();
    const count = (id: SetupStepId) => stepCounts(s.steps.find((x) => x.id === id)!, s);
    expect(count('CONNECT').map((c) => c.value)).toEqual(['PostgreSQL', 'Active', 'Passed']);
    expect(count('SCAN').map((c) => c.value)).toEqual(['12', '90', '7']);
    expect(count('DESCRIBE')[0].value).toBe('4 of 12');
    expect(count('REVIEW').find((c) => c.label === 'Readiness')?.value).toBe('41 / 100');
    expect(count('RELATIONSHIPS').map((c) => c.value)).toEqual(['7', '3', '1', '0']);
    expect(count('TERMS').length).toBe(3);
    expect(count('READY')).toEqual([]);

    const bare = status({ detail: null, schema: null, connection: { ...s.connection, lastTestOk: null, status: 'ERROR', imported: false } });
    const bareCount = (id: SetupStepId) => stepCounts(bare.steps.find((x) => x.id === id)!, bare);
    expect(bareCount('CONNECT').map((c) => c.value)).toEqual(['PostgreSQL', 'Error', 'Never']);
    expect(bareCount('SCAN')).toEqual([{ label: 'Tables in connection', value: '40' }]);
    expect(bareCount('DESCRIBE')).toEqual([]);
    expect(bareCount('REVIEW')).toEqual([]);
    expect(bareCount('RELATIONSHIPS')).toEqual([]);
    expect(bareCount('TERMS')).toEqual([]);
    const disabled = status({ connection: { ...s.connection, status: 'DISABLED', imported: true } });
    expect(stepCounts(disabled.steps[0], disabled).map((c) => c.value)).toEqual(['PostgreSQL', 'Disabled']);
    const failed = status({ connection: { ...s.connection, lastTestOk: false } });
    expect(stepCounts(failed.steps[0], failed)[2].value).toBe('Failed');
  });

  it('progress and running', () => {
    expect(progressPercent(2, 5)).toBe(40);
    expect(progressPercent(0, 0)).toBe(0);
    expect(isRunning(status())).toBeFalse();
    expect(isRunning(status({ steps: steps({ SCAN: 'IN_PROGRESS' }) }))).toBeTrue();
    expect(isRunning(null)).toBeFalse();
  });
});
