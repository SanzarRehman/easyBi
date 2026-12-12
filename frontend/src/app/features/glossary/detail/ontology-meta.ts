import { TermKind, TermRelation, TermRelationKind } from '@core/api/glossary-models';

export const KINDS: readonly TermKind[] = ['CONCEPT', 'ATTRIBUTE', 'METRIC', 'FILTER'];

/** Label, hint and formula example for each kind of term. */
export const KIND_META: Record<TermKind, { label: string; hint: string; example: string | null }> = {
  CONCEPT: { label: 'Concept', hint: 'A thing the business talks about, such as Customer or Order. Point it at its main table.', example: null },
  ATTRIBUTE: { label: 'Attribute', hint: 'A property of a thing, such as Region or Status.', example: null },
  METRIC: { label: 'Metric', hint: 'A number computed over many rows.', example: "SUM([total_amount]) or AVG(DATEDIFF('minute', [start_time], [end_time]))" },
  FILTER: { label: 'Filter', hint: 'A condition on each row that picks the rows the term means.', example: "[status] = 'OPEN'" },
};

export const RELATIONS: readonly TermRelationKind[] = ['HAS', 'PART_OF', 'IS_A', 'ATTRIBUTE_OF', 'MEASURES', 'RELATED_TO'];

export const RELATION_LABELS: Record<TermRelationKind, string> = {
  HAS: 'has',
  PART_OF: 'is part of',
  IS_A: 'is a kind of',
  ATTRIBUTE_OF: 'is an attribute of',
  MEASURES: 'measures',
  RELATED_TO: 'is related to',
};

export function needsFormula(kind: TermKind): boolean {
  return kind === 'METRIC' || kind === 'FILTER';
}

/** "Order has Line" from the term's side, whichever way the relation points. */
export function relationPhrase(r: TermRelation, self: string): { from: string; verb: string; to: string } {
  const verb = RELATION_LABELS[r.relation];
  return r.direction === 'OUT' ? { from: self, verb, to: r.termName } : { from: r.termName, verb, to: self };
}
