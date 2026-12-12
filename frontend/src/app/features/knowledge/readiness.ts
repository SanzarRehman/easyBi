import { Readiness } from '@core/api/knowledge-models';

/** One line of a readiness card: what is done out of what could be. */
export interface ReadinessMeter {
  label: string;
  done: number;
  of: number;
  hint: string;
}

export function pct(done: number, of: number): number {
  return of > 0 ? Math.round((100 * done) / of) : 0;
}

export function meters(r: Readiness): ReadinessMeter[] {
  return [
    { label: 'Tables described', done: r.described, of: r.tables, hint: 'Includes AI drafts nobody reviewed yet' },
    { label: 'Tables reviewed', done: r.reviewed, of: r.tables, hint: 'Database comments and approved AI text' },
    { label: 'Columns described', done: r.columnsDescribed, of: r.columns, hint: 'Includes AI drafts' },
    { label: 'Columns reviewed', done: r.columnsReviewed, of: r.columns, hint: 'Database comments and approved AI text' },
    { label: 'Tables profiled', done: r.profiled, of: r.tables, hint: 'Row counts, value ranges and frequent values' },
    { label: 'Tables with rows that have a verified join', done: r.linkedTables, of: r.tablesWithRows, hint: 'Ask can only join along verified joins' },
  ];
}

export type ScoreTone = 'success' | 'warning' | 'danger';

export function scoreTone(score: number): ScoreTone {
  return score >= 75 ? 'success' : score >= 40 ? 'warning' : 'danger';
}

/** What to do next, most useful first (at most three). */
export function nextSteps(r: Readiness): string[] {
  const steps: string[] = [];
  if (r.described < r.tables) steps.push(`Generate descriptions for ${r.tables - r.described} tables`);
  if (r.joinsPending > 0) steps.push(`Review ${r.joinsPending} suggested joins`);
  if (r.reviewed < r.described) steps.push(`Review ${r.described - r.reviewed} drafted table descriptions`);
  if (r.linkedTables < r.tablesWithRows) steps.push(`Add joins for ${r.tablesWithRows - r.linkedTables} tables that have none`);
  if (r.profiled < r.tables) steps.push(`Profile ${r.tables - r.profiled} tables`);
  return steps.slice(0, 3);
}
