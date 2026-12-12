import { ImportJob, ImportMode, MetadataArtifact } from '@core/api/metadata-io-models';
import { blockingRows, changingRows, fileProblem } from '../metadata-meta';

/** artifact → file → options (dry run) → review (apply) → result. */
export type WizardStep = 'artifact' | 'file' | 'options' | 'review' | 'result';
export const WIZARD_STEPS: readonly { id: WizardStep; label: string }[] = [
  { id: 'artifact', label: 'What to import' },
  { id: 'file', label: 'File' },
  { id: 'options', label: 'Options' },
  { id: 'review', label: 'Review the plan' },
  { id: 'result', label: 'Result' },
];

export interface WizardOptions {
  asApproved: boolean;
  includeMembers: boolean;
  skipErrors: boolean;
  /** Knowledge pack: the connection key to apply it to; blank for the one it came from. */
  connection: string;
}

export interface WizardState {
  artifact: MetadataArtifact | null;
  file: File | null;
  /** Why the chosen file cannot be imported (checked before uploading). */
  fileError: string | null;
  options: WizardOptions;
  /** The request in flight. */
  running: ImportMode | null;
  /** Upload progress in percent while running. */
  progress: number | null;
  /** The latest dry run. */
  plan: ImportJob | null;
  /** The apply (committed or not). */
  result: ImportJob | null;
  /** Why the latest request failed (400, 403, 413, network). */
  error: string | null;
}

export const DEFAULT_OPTIONS: WizardOptions = { asApproved: false, includeMembers: false, skipErrors: false, connection: '' };

export function initialState(artifact: MetadataArtifact | null = null): WizardState {
  return { artifact, file: null, fileError: null, options: { ...DEFAULT_OPTIONS }, running: null, progress: null, plan: null, result: null, error: null };
}

export function stepOf(s: WizardState): WizardStep {
  if (!s.artifact) return 'artifact';
  if (!s.file || s.fileError) return 'file';
  if (s.result) return 'result';
  if (s.plan) return 'review';
  return 'options';
}

/** Another artifact starts over. */
export function chooseArtifact(_s: WizardState, artifact: MetadataArtifact): WizardState {
  return initialState(artifact);
}

/** A new file needs a new dry run; it is checked against the artifact's formats first. */
export function chooseFile(s: WizardState, file: File): WizardState {
  return { ...s, file, fileError: s.artifact ? fileProblem(file, s.artifact) : null, plan: null, result: null, error: null, running: null, progress: null };
}

/** Back to the drop zone, keeping the artifact and options. */
export function clearFile(s: WizardState): WizardState {
  return { ...s, file: null, fileError: null, plan: null, result: null, error: null, running: null, progress: null };
}

/** Options that change what the import does need a new dry run; `skipErrors` only decides whether Apply may run. */
export function setOption(s: WizardState, key: Exclude<keyof WizardOptions, 'connection'>, value: boolean): WizardState {
  const options = { ...s.options, [key]: value };
  return key === 'skipErrors' ? { ...s, options } : { ...s, options, plan: null, result: null };
}

/** Another target connection changes the plan. */
export function setConnection(s: WizardState, connection: string): WizardState {
  if (connection === s.options.connection) return s;
  return { ...s, options: { ...s.options, connection }, plan: null, result: null };
}

export function started(s: WizardState, mode: ImportMode): WizardState {
  return { ...s, running: mode, progress: 0, error: null };
}

export function progressed(s: WizardState, percent: number): WizardState {
  return { ...s, progress: percent };
}

export function finished(s: WizardState, job: ImportJob): WizardState {
  const done = { ...s, running: null, progress: null, error: null };
  return job.mode === 'DRY_RUN' ? { ...done, plan: job, result: null } : { ...done, result: job };
}

export function failed(s: WizardState, message: string): WizardState {
  return { ...s, running: null, progress: null, error: message };
}

/** From the result: the same file again, as a fresh dry run. */
export function dryRunAgain(s: WizardState): WizardState {
  return { ...s, plan: null, result: null, error: null };
}

export function canDryRun(s: WizardState): boolean {
  const step = stepOf(s);
  return (step === 'options' || step === 'review') && !s.running;
}

/**
 * Apply needs a dry run with something to change, and no conflicts or errors unless they are skipped. A plan where
 * every row is unchanged has nothing to apply.
 */
export function canApply(s: WizardState): boolean {
  if (stepOf(s) !== 'review' || s.running || !s.plan) return false;
  if (!changingRows(s.plan.counts)) return false;
  return blockingRows(s.plan.counts) === 0 || s.options.skipErrors;
}

/** Why Apply is disabled, for the hint next to it (null when it is enabled or there is no plan). */
export function applyBlockedReason(s: WizardState): string | null {
  if (!s.plan || s.running) return null;
  const counts = s.plan.counts;
  if (!changingRows(counts)) return counts.total ? 'Nothing to change: every row matches what is already there.' : 'The file has no rows to import.';
  const blocking = blockingRows(counts);
  if (blocking && !s.options.skipErrors) return `${blocking} ${blocking === 1 ? 'row has' : 'rows have'} a conflict or error. Fix the file, or skip those rows.`;
  return null;
}

/** Upload progress in percent (null when the total is unknown). */
export function percent(loaded: number, total: number | null): number | null {
  if (!total) return null;
  return Math.max(0, Math.min(100, Math.round((loaded / total) * 100)));
}
