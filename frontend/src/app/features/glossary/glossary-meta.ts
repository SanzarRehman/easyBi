import {
  ChangeType,
  DomainView,
  MappingView,
  RevisionStatus,
  TargetStatus,
  TargetType,
  TermStatus,
  TermView,
} from '@core/api/glossary-models';
import { IconName } from '@shared/components/icon/icons';

export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

export const TERM_STATUSES: readonly TermStatus[] = ['DRAFT', 'IN_REVIEW', 'APPROVED', 'DEPRECATED'];

export const STATUS_META: Record<TermStatus, { label: string; tone: Tone; icon: IconName }> = {
  DRAFT: { label: 'Draft', tone: 'neutral', icon: 'edit' },
  IN_REVIEW: { label: 'In review', tone: 'warning', icon: 'clock' },
  APPROVED: { label: 'Approved', tone: 'success', icon: 'check-circle' },
  DEPRECATED: { label: 'Deprecated', tone: 'danger', icon: 'archive' },
};

export const REVISION_LABELS: Record<RevisionStatus, string> = {
  DRAFT: 'Draft revision',
  IN_REVIEW: 'Revision in review',
};

export const CHANGE_LABELS: Record<ChangeType, string> = {
  CREATED: 'Created',
  UPDATED: 'Edited',
  REVISION_SAVED: 'Revision saved',
  REVISION_SUBMITTED: 'Revision submitted',
  REVISION_APPROVED: 'Revision approved',
  REVISION_REJECTED: 'Revision rejected',
  REVISION_DISCARDED: 'Revision discarded',
  SUBMITTED: 'Submitted for review',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
  DEPRECATED: 'Deprecated',
  RESTORED: 'Restored',
  SYNONYM_ADDED: 'Synonym added',
  SYNONYM_REMOVED: 'Synonym removed',
  MAPPING_ADDED: 'Mapping added',
  MAPPING_REMOVED: 'Mapping removed',
};

export const TARGET_META: Record<TargetType, { label: string; icon: IconName }> = {
  TABLE: { label: 'Table', icon: 'table' },
  COLUMN: { label: 'Column', icon: 'columns' },
  DATASET: { label: 'Dataset', icon: 'layers' },
  DATASET_FIELD: { label: 'Dataset field', icon: 'hash' },
};

export const TARGET_STATUS_LABELS: Record<Exclude<TargetStatus, 'ACTIVE'>, string> = {
  REMOVED: 'Removed from source',
  MISSING: 'Missing',
};

/** Where a mapping's object lives in the app, or null when it is gone. */
export function mappingLink(m: MappingView): { path: (string | number)[]; query: Record<string, string> | null } | null {
  if (m.targetStatus === 'MISSING') return null;
  switch (m.targetType) {
    case 'TABLE':
      return m.targetId ? { path: ['/catalog/tables', m.targetId], query: null } : null;
    case 'COLUMN': {
      const column = m.label.split('.').pop() ?? '';
      return m.tableId ? { path: ['/catalog/tables', m.tableId], query: column ? { column } : null } : null;
    }
    default:
      return m.datasetId ? { path: ['/datasets', m.datasetId], query: null } : null;
  }
}

// ---- workflow -----------------------------------------------------------------------------------------------------

export type TermAction = 'edit' | 'submit' | 'approve' | 'reject' | 'deprecate' | 'restore' | 'delete' | 'discard';

/**
 * What a steward may do with a term (mirrors the backend state machine; the server still decides):
 * DRAFT: edit, submit, delete · IN_REVIEW: approve, reject · APPROVED: edit (saves a revision), deprecate, plus the
 * revision's own review (submit a draft revision; approve or reject one in review; discard either) · DEPRECATED:
 * restore.
 */
export function allowedActions(status: TermStatus, revision: RevisionStatus | null = null): TermAction[] {
  switch (status) {
    case 'DRAFT':
      return ['edit', 'submit', 'delete'];
    case 'IN_REVIEW':
      return ['approve', 'reject'];
    case 'APPROVED':
      if (revision === 'DRAFT') return ['edit', 'submit', 'discard', 'deprecate'];
      if (revision === 'IN_REVIEW') return ['approve', 'reject', 'edit', 'discard', 'deprecate'];
      return ['edit', 'deprecate'];
    case 'DEPRECATED':
      return ['restore'];
  }
}

/** Synonyms and mappings change directly, in every status except DEPRECATED. */
export function canChangeParts(status: TermStatus): boolean {
  return status !== 'DEPRECATED';
}

export function actionLabel(action: TermAction, revision: RevisionStatus | null): string {
  const onRevision = revision !== null;
  switch (action) {
    case 'edit':
      return onRevision ? 'Edit revision' : 'Edit';
    case 'submit':
      return onRevision ? 'Submit revision' : 'Submit for review';
    case 'approve':
      return onRevision ? 'Approve revision' : 'Approve';
    case 'reject':
      return onRevision ? 'Reject revision' : 'Reject';
    case 'deprecate':
      return 'Deprecate…';
    case 'restore':
      return 'Restore';
    case 'delete':
      return 'Delete draft';
    case 'discard':
      return 'Discard revision';
  }
}

// ---- pending revision ------------------------------------------------------------------------------------------

export interface RevisionRow {
  label: string;
  live: string;
  pending: string;
  changed: boolean;
}

/** Live text next to the pending revision, field by field. */
export function revisionRows(term: TermView): RevisionRow[] {
  const r = term.pendingRevision;
  if (!r) return [];
  const person = (u: { displayName: string | null; username: string } | null) => (u ? u.displayName || u.username : '—');
  const rows: Omit<RevisionRow, 'changed'>[] = [
    { label: 'Name', live: term.name, pending: r.name },
    { label: 'Definition', live: term.definition, pending: r.definition },
    { label: 'Domain', live: term.domain?.name ?? '—', pending: r.domain?.name ?? '—' },
    { label: 'Owner', live: person(term.owner), pending: person(r.owner) },
    { label: 'Certified', live: term.certificationRequested ? 'Yes' : 'No', pending: r.certified ? 'Yes' : 'No' },
  ];
  return rows.map((row) => ({ ...row, changed: row.live !== row.pending }));
}

export interface DiffPart {
  text: string;
  kind: 'same' | 'added' | 'removed';
}

/** Word-level difference between two texts (longest common subsequence; texts are short definitions). */
export function wordDiff(before: string, after: string): DiffPart[] {
  const a = before.split(/(\s+)/).filter((w) => w !== '');
  const b = after.split(/(\s+)/).filter((w) => w !== '');
  if (a.length * b.length > 250_000) {
    return [
      { text: before, kind: 'removed' },
      { text: after, kind: 'added' },
    ];
  }
  const lcs: number[][] = Array.from({ length: a.length + 1 }, () => new Array<number>(b.length + 1).fill(0));
  for (let i = a.length - 1; i >= 0; i--) {
    for (let j = b.length - 1; j >= 0; j--) {
      lcs[i][j] = a[i] === b[j] ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
    }
  }
  const parts: DiffPart[] = [];
  const push = (text: string, kind: DiffPart['kind']) => {
    const last = parts[parts.length - 1];
    if (last && last.kind === kind) last.text += text;
    else parts.push({ text, kind });
  };
  let i = 0;
  let j = 0;
  while (i < a.length && j < b.length) {
    if (a[i] === b[j]) {
      push(a[i], 'same');
      i++;
      j++;
    } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
      push(a[i++], 'removed');
    } else {
      push(b[j++], 'added');
    }
  }
  while (i < a.length) push(a[i++], 'removed');
  while (j < b.length) push(b[j++], 'added');
  return parts;
}

// ---- domains -----------------------------------------------------------------------------------------------------

export interface DomainNode {
  domain: DomainView;
  depth: number;
  /** Terms in this domain and every sub-domain (the term list filter includes sub-domains too). */
  total: number;
  children: DomainNode[];
}

/** Nested domains sorted by name; a domain whose parent is unknown becomes a root. */
export function domainTree(domains: readonly DomainView[]): DomainNode[] {
  const byId = new Map(domains.map((d) => [d.id, d]));
  const children = new Map<number | null, DomainView[]>();
  for (const d of domains) {
    const parent = d.parent && byId.has(d.parent.id) ? d.parent.id : null;
    children.set(parent, [...(children.get(parent) ?? []), d]);
  }
  const build = (parent: number | null, depth: number, seen: Set<number>): DomainNode[] =>
    (children.get(parent) ?? [])
      .filter((d) => !seen.has(d.id))
      .sort((x, y) => x.name.localeCompare(y.name))
      .map((d) => {
        const kids = build(d.id, depth + 1, new Set(seen).add(d.id));
        return { domain: d, depth, children: kids, total: d.termCount + kids.reduce((n, k) => n + k.total, 0) };
      });
  return build(null, 0, new Set());
}

/** Depth-first list of the tree (for selects and keyboard order). */
export function flattenTree(nodes: readonly DomainNode[]): DomainNode[] {
  return nodes.flatMap((n) => [n, ...flattenTree(n.children)]);
}

/** Domains for a <select>, depth-first, indented with em spaces; `exclude` leaves some out. */
export function domainOptions(domains: readonly DomainView[], exclude: ReadonlySet<number> = new Set()): { id: number; label: string }[] {
  return flattenTree(domainTree(domains))
    .filter((n) => !exclude.has(n.domain.id))
    .map((n) => ({ id: n.domain.id, label: ' '.repeat(n.depth) + n.domain.name }));
}

/** Ids of a domain and all its descendants (a domain cannot move under one of them). */
export function descendantIds(domains: readonly DomainView[], id: number): Set<number> {
  const result = new Set<number>([id]);
  let grew = true;
  while (grew) {
    grew = false;
    for (const d of domains) {
      if (d.parent && result.has(d.parent.id) && !result.has(d.id)) {
        result.add(d.id);
        grew = true;
      }
    }
  }
  return result;
}

/** "Finance › Revenue" for a domain, walking up its parents. */
export function domainPath(domains: readonly DomainView[], id: number | null | undefined): string {
  const byId = new Map(domains.map((d) => [d.id, d]));
  const names: string[] = [];
  let current = id != null ? byId.get(id) : undefined;
  const seen = new Set<number>();
  while (current && !seen.has(current.id)) {
    seen.add(current.id);
    names.unshift(current.name);
    current = current.parent ? byId.get(current.parent.id) : undefined;
  }
  return names.join(' › ');
}
