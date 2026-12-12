// Business glossary (/api/glossary). Mirrors com.easybi.glossary.GlossaryApi. Dates are ISO-8601 strings.

export type TermStatus = 'DRAFT' | 'IN_REVIEW' | 'APPROVED' | 'DEPRECATED';
export type RevisionStatus = 'DRAFT' | 'IN_REVIEW';
export type TargetType = 'TABLE' | 'COLUMN' | 'DATASET' | 'DATASET_FIELD';
/** ACTIVE: the object exists; REMOVED: the catalog marked it removed; MISSING: it no longer exists at all. */
export type TargetStatus = 'ACTIVE' | 'REMOVED' | 'MISSING';
export type ChangeType =
  | 'CREATED'
  | 'UPDATED'
  | 'REVISION_SAVED'
  | 'REVISION_SUBMITTED'
  | 'REVISION_APPROVED'
  | 'REVISION_REJECTED'
  | 'REVISION_DISCARDED'
  | 'SUBMITTED'
  | 'APPROVED'
  | 'REJECTED'
  | 'DEPRECATED'
  | 'RESTORED'
  | 'SYNONYM_ADDED'
  | 'SYNONYM_REMOVED'
  | 'MAPPING_ADDED'
  | 'MAPPING_REMOVED';

export interface UserRef {
  id: number;
  username: string;
  displayName: string | null;
}

export interface DomainRef {
  id: number;
  key: string;
  name: string;
}

export interface TermRef {
  id: number;
  key: string;
  name: string;
  status: TermStatus;
}

// ---- Domains ----------------------------------------------------------------------------------------------------

/** `termCount` counts the domain's own terms (not those of sub-domains). */
export interface DomainView {
  id: number;
  key: string;
  name: string;
  description: string | null;
  owner: UserRef | null;
  parent: DomainRef | null;
  termCount: number;
  childCount: number;
  createdBy: string;
  createdAt: string;
  updatedBy: string | null;
  updatedAt: string | null;
}

/** POST and PUT. `key` is derived from the name when left out and never changes. */
export interface DomainRequest {
  key?: string | null;
  name: string;
  description?: string | null;
  ownerId?: number | null;
  parentId?: number | null;
}

// ---- Terms ------------------------------------------------------------------------------------------------------

export interface TermSummary {
  id: number;
  key: string;
  name: string;
  definition: string;
  status: TermStatus;
  domain: DomainRef | null;
  owner: UserRef | null;
  certified: boolean;
  version: number;
  synonyms: string[];
  mappingCount: number;
  hasPendingRevision: boolean;
  replacement: TermRef | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface SynonymView {
  id: number;
  synonym: string;
}

/** `targetId` is null when the object no longer exists; `label` reads like schema.table or dataset.field. */
export interface MappingView {
  id: number;
  targetType: TargetType;
  targetId: number | null;
  tableId: number | null;
  canonicalId: string | null;
  datasetId: number | null;
  field: string | null;
  label: string;
  targetStatus: TargetStatus;
  connectionId: number | null;
  createdBy: string;
  createdAt: string;
}

/** Edits waiting for review on an APPROVED term; not live until approved. */
export interface PendingRevision {
  name: string;
  definition: string;
  domain: DomainRef | null;
  owner: UserRef | null;
  certified: boolean;
  status: RevisionStatus;
  updatedBy: string | null;
  updatedAt: string | null;
}

/** `certified` is what users see (true only while APPROVED); `certificationRequested` is the stored flag. */
export interface TermView {
  id: number;
  key: string;
  name: string;
  definition: string;
  status: TermStatus;
  domain: DomainRef | null;
  owner: UserRef | null;
  certified: boolean;
  certificationRequested: boolean;
  version: number;
  synonyms: SynonymView[];
  mappings: MappingView[];
  replacement: TermRef | null;
  replaces: TermRef[];
  pendingRevision: PendingRevision | null;
  reviewComment: string | null;
  submittedBy: string | null;
  submittedAt: string | null;
  createdBy: string;
  createdAt: string;
  updatedBy: string | null;
  updatedAt: string | null;
  approvedBy: string | null;
  approvedAt: string | null;
}

export interface TermCreateRequest {
  key?: string | null;
  name: string;
  definition: string;
  domainId?: number | null;
  ownerId?: number | null;
  certified?: boolean;
  synonyms?: string[];
  comment?: string | null;
}

/** On an APPROVED term this only saves a pending revision. A stale `expectedVersion` answers 409. */
export interface TermUpdateRequest {
  name: string;
  definition: string;
  domainId?: number | null;
  ownerId?: number | null;
  certified?: boolean;
  expectedVersion?: number | null;
  comment?: string | null;
}

export interface TermQuery {
  status?: TermStatus | null;
  domainId?: number | null;
  q?: string | null;
  mappedType?: TargetType | null;
  mappedId?: number | null;
  mappedField?: string | null;
  page?: number;
  size?: number;
}

export interface MappingRequest {
  targetType: TargetType;
  targetId: number;
  field?: string | null;
}

export interface TermVersion {
  version: number;
  changeType: ChangeType;
  status: TermStatus;
  comment: string | null;
  author: string;
  createdAt: string;
  snapshot: unknown;
}

/** A suggestion only: nothing is saved. */
export interface AiTermDraft {
  termId: number;
  definition: string;
  synonyms: string[];
  model: string;
}

/** Reverse lookup (GET /api/glossary/mappings): a term mapped to an object or, for tables and datasets, its parts. */
export interface TermForObject {
  termId: number;
  key: string;
  name: string;
  definition: string;
  status: TermStatus;
  certified: boolean;
  replacement: TermRef | null;
  mapping: MappingView;
}

/** Catalog search additions: the approved term a hit was found through, and the terms named in the query. */
export interface MatchedTerm {
  id: number;
  key: string;
  name: string;
}

/** What a term is in the ontology: a thing, a property of one, a number (metric) or a row condition (filter). */
export type TermKind = 'CONCEPT' | 'ATTRIBUTE' | 'METRIC' | 'FILTER';
export type TermRelationKind = 'HAS' | 'PART_OF' | 'IS_A' | 'ATTRIBUTE_OF' | 'MEASURES' | 'RELATED_TO';

/** How Ask computes a term: its table, plus a formula for metrics (aggregate) and filters (row condition). */
export interface TermRule {
  termId: number;
  kind: TermKind;
  tableId: number | null;
  /** "schema.table" */
  table: string | null;
  expression: string | null;
  /** Metrics only: count only rows where this holds. */
  filter: string | null;
  unit: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface TermRuleRequest {
  kind: TermKind;
  tableId: number | null;
  expression: string | null;
  filter: string | null;
  unit: string | null;
}

export interface TermRuleCheck {
  ok: boolean;
  message: string | null;
  type: string | null;
}

/** A relation seen from one term: OUT ("this HAS Task") or IN ("Task PART_OF this"). */
export interface TermRelation {
  id: number;
  relation: TermRelationKind;
  direction: 'OUT' | 'IN';
  termId: number;
  termKey: string;
  termName: string;
  termStatus: TermStatus;
}

export interface TermOntology {
  termId: number;
  rule: TermRule | null;
  relations: TermRelation[];
}
