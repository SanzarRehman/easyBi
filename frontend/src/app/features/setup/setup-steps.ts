import { SetupStatus, SetupStep, SetupStepId, SetupStepState } from '@core/api/setup-models';
import { IconName } from '@shared/components/icon/icons';

/** What each step is about, in the order of the flow. */
export interface StepMeta {
  title: string;
  icon: IconName;
  description: string;
}

export const STEP_META: Readonly<Record<SetupStepId, StepMeta>> = {
  CONNECT: { title: 'Connect', icon: 'plug', description: 'The connection is saved and its test passes.' },
  SCAN: { title: 'Scan', icon: 'scan', description: 'Read the schemas, tables, columns and foreign keys into the catalog.' },
  DESCRIBE: { title: 'Describe with AI', icon: 'sparkles', description: 'The metadata AI drafts table and column descriptions from the data.' },
  REVIEW: { title: 'Review', icon: 'check-check', description: 'Approve, edit or reject what the AI drafted, so Ask reads text you trust.' },
  RELATIONSHIPS: { title: 'Relationships', icon: 'link', description: 'Ask joins tables only along verified joins.' },
  TERMS: { title: 'Business terms', icon: 'book', description: 'Your words and metrics, mapped to this data.' },
  READY: { title: 'Ready', icon: 'rocket', description: 'Ask questions, build reports and dashboards.' },
};

export type StateTone = 'success' | 'info' | 'warning' | 'neutral';

export const STATE_META: Readonly<Record<SetupStepState, { label: string; tone: StateTone; icon: IconName }>> = {
  DONE: { label: 'Done', tone: 'success', icon: 'check' },
  IN_PROGRESS: { label: 'In progress', tone: 'info', icon: 'clock' },
  ATTENTION: { label: 'Needs attention', tone: 'warning', icon: 'alert' },
  NOT_STARTED: { label: 'Not started', tone: 'neutral', icon: 'play' },
  UNAVAILABLE: { label: 'Unavailable', tone: 'neutral', icon: 'lock' },
};

/**
 * What a step's button does: open another page (`link`), or run something in place through an API that already
 * exists (test the connection, scan it, prepare the schema, check joins), or open the Create dialogs.
 */
export type SetupActionKind = 'link' | 'test' | 'scan' | 'prepare' | 'check-joins' | 'ask' | 'create-report' | 'create-dashboard';

export interface SetupAction {
  kind: SetupActionKind;
  label: string;
  icon: IconName;
  link?: (string | number)[];
  queryParams?: Record<string, string | number>;
  /** The step's main action (shown as the primary button when the step is the next one). */
  main?: boolean;
  disabled?: boolean;
  /** Why it is disabled. */
  hint?: string;
}

const ADMINS_ONLY = 'An administrator (platform or data admin) does this.';

/** The buttons of one step, main action first. */
export function stepActions(step: SetupStep, s: SetupStatus): SetupAction[] {
  const manage = s.permissions.canManage;
  const c = s.connection;
  const schema = s.schema;
  const knowledge = (tab: string): SetupAction['queryParams'] => (schema ? { tab, schema: schema.id } : { tab });
  const hasTables = !!schema && schema.tables > 0;
  const out: SetupAction[] = [];
  switch (step.id) {
    case 'CONNECT':
      if (!c.imported) {
        out.push({ kind: 'test', label: 'Test connection', icon: 'refresh', main: step.state !== 'DONE', disabled: !manage, hint: manage ? undefined : ADMINS_ONLY });
      }
      if (manage) out.push({ kind: 'link', label: 'Open connection', icon: 'server', link: ['/data/connections', c.id] });
      break;
    case 'SCAN':
      if (c.imported && c.tables === 0 && step.state !== 'IN_PROGRESS') {
        out.push({
          kind: 'link',
          label: c.category === 'FILE' ? 'Upload a file' : 'Import data',
          icon: 'upload',
          link: ['/data/connections', c.id, c.category === 'FILE' ? 'upload' : 'api-import'],
          main: true,
          disabled: !manage,
          hint: manage ? undefined : ADMINS_ONLY,
        });
      } else {
        const running = step.state === 'IN_PROGRESS';
        out.push({
          kind: 'scan',
          label: running ? 'Scanning…' : step.state === 'DONE' ? 'Scan again' : 'Run scan',
          icon: 'scan',
          main: step.state !== 'DONE',
          disabled: running || !manage || c.status === 'DISABLED',
          hint: !manage ? ADMINS_ONLY : c.status === 'DISABLED' ? 'Turn the connection on first.' : undefined,
        });
      }
      if (manage) out.push({ kind: 'link', label: 'Scan history', icon: 'history', link: ['/scans'], queryParams: { connectionId: c.id } });
      if (hasTables) out.push({ kind: 'link', label: 'Browse tables', icon: 'table', link: ['/catalog/schemas', schema!.id] });
      break;
    case 'DESCRIBE':
      if (step.state === 'UNAVAILABLE') {
        if (s.permissions.canConfigureAi) {
          out.push({ kind: 'link', label: 'Open AI settings', icon: 'settings', link: ['/admin/ai-settings'], main: true });
        } else {
          out.push({
            kind: 'link',
            label: 'Open AI settings',
            icon: 'settings',
            link: ['/admin/ai-settings'],
            main: true,
            disabled: true,
            hint: 'A platform administrator turns on the metadata AI channel under Admin → AI settings.',
          });
        }
      } else if (hasTables && (step.state === 'NOT_STARTED' || step.state === 'ATTENTION')) {
        out.push({
          kind: 'prepare',
          label: 'Describe with AI',
          icon: 'sparkles',
          main: true,
          disabled: !manage || s.otherDescribeJobRunning,
          hint: !manage
            ? 'An administrator starts AI descriptions, because they cost model calls.'
            : s.otherDescribeJobRunning
              ? 'Another description job is running. Start this one when it ends.'
              : undefined,
        });
      }
      if (manage && hasTables) out.push({ kind: 'link', label: 'Description jobs', icon: 'activity', link: ['/admin/ai-descriptions'] });
      break;
    case 'REVIEW':
      if (step.state === 'ATTENTION') {
        out.push({ kind: 'link', label: 'Open review inbox', icon: 'check-check', link: ['/knowledge'], queryParams: knowledge('inbox'), main: true });
      }
      if (hasTables && step.state !== 'NOT_STARTED') {
        out.push({ kind: 'link', label: 'Column meanings', icon: 'columns', link: ['/knowledge'], queryParams: knowledge('names') });
      }
      break;
    case 'RELATIONSHIPS': {
      if (step.state === 'UNAVAILABLE' || !hasTables) break;
      const d = s.detail;
      if (d && d.joinsPending > 0) {
        out.push({ kind: 'link', label: 'Review suggested joins', icon: 'check-check', link: ['/knowledge'], queryParams: knowledge('inbox'), main: true });
      }
      if (d && d.ambiguitiesOpen > 0) {
        out.push({ kind: 'link', label: 'Set preferred paths', icon: 'route', link: ['/knowledge'], queryParams: knowledge('joins'), main: !d.joinsPending });
      }
      if (step.state !== 'IN_PROGRESS') {
        out.push({
          kind: 'check-joins',
          label: 'Check joins against the data',
          icon: 'refresh',
          main: step.state === 'NOT_STARTED',
          disabled: !manage,
          hint: manage ? undefined : ADMINS_ONLY,
        });
      }
      out.push({ kind: 'link', label: 'Type a join', icon: 'edit', link: ['/knowledge'], queryParams: knowledge('joins') });
      break;
    }
    case 'TERMS':
      if (step.state === 'ATTENTION') {
        out.push({ kind: 'link', label: 'Review terms', icon: 'book', link: ['/glossary'], queryParams: { status: 'IN_REVIEW' }, main: true });
      }
      out.push({ kind: 'link', label: step.state === 'NOT_STARTED' ? 'Add business terms and metrics' : 'Open the glossary', icon: 'tag', link: ['/glossary'], main: step.state === 'NOT_STARTED' });
      break;
    case 'READY':
      out.push({
        kind: 'ask',
        label: 'Ask a question',
        icon: 'sparkles',
        main: hasTables,
        disabled: !s.ai.ask || !hasTables,
        hint: !s.ai.ask ? 'Ask is switched off on this server.' : !hasTables ? 'Scan the connection first.' : undefined,
      });
      out.push({ kind: 'create-report', label: 'Build a report', icon: 'chart', disabled: !hasTables });
      out.push({ kind: 'create-dashboard', label: 'Build a dashboard', icon: 'dashboard', disabled: !hasTables });
      break;
  }
  return out;
}

/** The numbers shown under a step. */
export interface StepCount {
  label: string;
  value: string;
}

export function stepCounts(step: SetupStep, s: SetupStatus): StepCount[] {
  const d = s.detail;
  const n = (v: number) => v.toLocaleString('en-US');
  switch (step.id) {
    case 'CONNECT':
      return [
        { label: 'Type', value: s.connection.typeDisplayName },
        { label: 'Status', value: s.connection.status === 'ACTIVE' ? 'Active' : s.connection.status === 'DISABLED' ? 'Disabled' : 'Error' },
        ...(s.connection.imported ? [] : [{ label: 'Last test', value: s.connection.lastTestOk === null ? 'Never' : s.connection.lastTestOk ? 'Passed' : 'Failed' }]),
      ];
    case 'SCAN':
      return d ? [
        { label: 'Tables', value: n(d.tables) },
        { label: 'Columns', value: n(d.columns) },
        { label: 'Foreign keys', value: n(d.foreignKeys) },
      ] : [{ label: 'Tables in connection', value: n(s.connection.tables) }];
    case 'DESCRIBE':
      return d ? [
        { label: 'Described', value: `${n(d.described)} of ${n(d.tables)}` },
        { label: 'Columns described', value: `${n(d.columnsDescribed)} of ${n(d.columns)}` },
        { label: 'Profiled', value: `${n(d.profiled)} of ${n(d.tables)}` },
      ] : [];
    case 'REVIEW':
      return d ? [
        { label: 'Approved', value: n(d.reviewed) },
        { label: 'Drafts', value: n(d.tableDrafts) },
        { label: 'Missing', value: n(d.missing) },
        { label: 'Column drafts', value: n(d.columnDrafts) },
        { label: 'Readiness', value: `${d.score} / 100` },
      ] : [];
    case 'RELATIONSHIPS':
      return d && s.schema?.inScope ? [
        { label: 'Verified', value: n(d.joinsVerified) },
        { label: 'Suggested', value: n(d.joinsPending) },
        { label: 'Open ambiguities', value: n(d.ambiguitiesOpen) },
        { label: 'Preferred paths', value: n(d.preferredPaths) },
      ] : [];
    case 'TERMS':
      return d ? [
        { label: 'Approved terms', value: n(d.termsApproved) },
        { label: 'In review', value: n(d.termsInReview) },
        { label: 'Metrics', value: n(d.metrics) },
      ] : [];
    default:
      return [];
  }
}

/** 0–100 for a progress bar of required steps. */
export function progressPercent(done: number, total: number): number {
  return total > 0 ? Math.round((100 * done) / total) : 0;
}

/** Whether something is running that the page should follow (it polls while true). */
export function isRunning(s: SetupStatus | null | undefined): boolean {
  return !!s && s.steps.some((step) => step.state === 'IN_PROGRESS');
}
