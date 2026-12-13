// The dataset builder's working copy and the pure functions that edit it. A draft holds every table of the join
// tree and every column of those tables (included or not); only included fields are sent to the API. Field names
// are made unique on the client (the API rejects duplicates): a clashing name gets the table alias as prefix.

import {
  Aggregation,
  ApiFieldError,
  CalculatedFieldRequest,
  CalculationKind,
  Cardinality,
  Dataset,
  DatasetField,
  DatasetHierarchy,
  DatasetFieldRequest,
  DatasetRequest,
  DatasetSuggestion,
  DatasetValidation,
  FieldAccess,
  FieldDataType,
  FieldFormat,
  FieldRole,
  JoinColumn,
  JoinType,
  RangeCondition,
  Relationship,
  SuggestedField,
  SuggestedJoin,
} from '@core/api/models';

export interface DraftTable {
  alias: string;
  tableId: number;
  schema: string;
  table: string;
  parentAlias: string | null;
  joinType: JoinType | null;
  cardinality: Cardinality | null;
  relationship: Relationship | null;
  constraintName: string | null;
  joinColumns: JoinColumn[];
  /** Non-equality conditions of a hand-declared join (absent or empty for key joins). */
  rangeConditions?: RangeCondition[];
}

export interface DraftField {
  name: string;
  tableAlias: string;
  column: string;
  label: string;
  description: string | null;
  role: FieldRole;
  aggregation: Aggregation;
  format: FieldFormat;
  dataType: FieldDataType;
  sourceType: string;
  included: boolean;
  access: FieldAccess | null;
  columnExists: boolean;
}

/** A calculated field of the draft: what is sent, plus what the server last said about it. */
export interface DraftFormula {
  name: string;
  label: string;
  description: string | null;
  expression: string;
  /** null = automatic (the server decides from the formula). */
  role: FieldRole | null;
  aggregation: Aggregation | null;
  format: FieldFormat | null;
  dataType: FieldDataType | null;
  kind: CalculationKind | null;
  access: FieldAccess | null;
  error: ApiFieldError | null;
}

export interface Draft {
  workspaceId: number | null;
  name: string;
  description: string;
  tables: DraftTable[];
  fields: DraftField[];
  /** Always sent (also when empty): the draft holds the dataset's complete list. */
  calculatedFields: DraftFormula[];
  /** Drill paths of dimension fields; always sent (also when empty), like calculated fields. */
  hierarchies?: DatasetHierarchy[];
}

export interface TreeNode {
  table: DraftTable;
  depth: number;
}

export function emptyDraft(workspaceId: number | null): Draft {
  return { workspaceId, name: '', description: '', tables: [], fields: [], calculatedFields: [], hierarchies: [] };
}

export function fieldKey(f: Pick<DraftField, 'tableAlias' | 'column'>): string {
  return `${f.tableAlias}.${f.column}`;
}

/** `base`, else `base_2`, `base_3`, … */
export function uniqueAlias(base: string, taken: readonly string[]): string {
  const clean = base.replace(/[^A-Za-z0-9_]/g, '_') || 't';
  if (!taken.includes(clean)) return clean;
  for (let i = 2; ; i++) {
    const candidate = `${clean}_${i}`;
    if (!taken.includes(candidate)) return candidate;
  }
}

/** `name`, else `alias_name`, else `alias_name_2`, … */
export function uniqueFieldName(name: string, alias: string, taken: ReadonlySet<string>): string {
  if (!taken.has(name)) return name;
  const prefixed = `${alias}_${name}`;
  if (!taken.has(prefixed)) return prefixed;
  for (let i = 2; ; i++) {
    const candidate = `${prefixed}_${i}`;
    if (!taken.has(candidate)) return candidate;
  }
}

/** Draft fields for a table's suggested columns, named uniquely against `taken` (which is not modified). */
export function fieldsFromSuggested(alias: string, suggested: readonly SuggestedField[], taken: ReadonlySet<string>, included = true): DraftField[] {
  const names = new Set(taken);
  return suggested.map((s) => {
    const name = uniqueFieldName(s.name, alias, names);
    names.add(name);
    return {
      name,
      tableAlias: alias,
      column: s.column,
      label: s.label,
      description: null,
      role: s.role,
      aggregation: s.aggregation,
      format: s.format,
      dataType: s.dataType,
      sourceType: s.sourceType,
      included,
      access: null,
      columnExists: true,
    };
  });
}

/** A new draft with the base table of a suggestion and all of its columns. */
export function withBaseTable(draft: Draft, suggestion: DatasetSuggestion): Draft {
  const alias = uniqueAlias(suggestion.alias || suggestion.table, []);
  return {
    ...draft,
    tables: [
      {
        alias,
        tableId: suggestion.tableId,
        schema: suggestion.schema,
        table: suggestion.table,
        parentAlias: null,
        joinType: null,
        cardinality: null,
        relationship: null,
        constraintName: null,
        joinColumns: [],
      },
    ],
    fields: fieldsFromSuggested(alias, suggestion.fields, new Set()),
  };
}

function takenNames(fields: readonly DraftField[]): Set<string> {
  return new Set(fields.map((f) => f.name));
}

/** Adds a suggested join under `parentAlias` (with its columns, all included). */
export function addSuggestedJoin(draft: Draft, parentAlias: string, join: SuggestedJoin): Draft {
  const alias = uniqueAlias(join.alias || join.table, draft.tables.map((t) => t.alias));
  const table: DraftTable = {
    alias,
    tableId: join.tableId,
    schema: join.schema,
    table: join.table,
    parentAlias,
    joinType: join.joinType,
    cardinality: join.cardinality,
    relationship: 'FOREIGN_KEY',
    constraintName: join.constraintName,
    joinColumns: join.joinColumns.map((c) => ({ ...c })),
  };
  return {
    ...draft,
    tables: [...draft.tables, table],
    fields: [...draft.fields, ...fieldsFromSuggested(alias, join.fields, takenNames(draft.fields))],
  };
}

export interface ManualJoin {
  parentAlias: string;
  child: DatasetSuggestion;
  joinColumns: JoinColumn[];
  joinType: JoinType;
  cardinality: Cardinality;
  /** INNER and LEFT joins only. */
  rangeConditions?: RangeCondition[];
}

/** Adds a hand-declared join (no foreign key). */
export function addManualJoin(draft: Draft, join: ManualJoin): Draft {
  const alias = uniqueAlias(join.child.alias || join.child.table, draft.tables.map((t) => t.alias));
  const table: DraftTable = {
    alias,
    tableId: join.child.tableId,
    schema: join.child.schema,
    table: join.child.table,
    parentAlias: join.parentAlias,
    joinType: join.joinType,
    cardinality: join.cardinality,
    relationship: 'MANUAL',
    constraintName: null,
    joinColumns: join.joinType === 'CROSS' ? [] : join.joinColumns.map((c) => ({ ...c })),
    rangeConditions: join.joinType === 'CROSS' ? [] : (join.rangeConditions ?? []).map((r) => ({ ...r })),
  };
  return {
    ...draft,
    tables: [...draft.tables, table],
    fields: [...draft.fields, ...fieldsFromSuggested(alias, join.child.fields, takenNames(draft.fields))],
  };
}

/** `alias` and every table joined below it. */
export function subtreeAliases(tables: readonly DraftTable[], alias: string): string[] {
  const out = [alias];
  for (let i = 0; i < out.length; i++) {
    for (const t of tables) {
      if (t.parentAlias === out[i] && !out.includes(t.alias)) out.push(t.alias);
    }
  }
  return out;
}

/** Removes a table, the tables joined below it, and their fields. */
export function removeTable(draft: Draft, alias: string): Draft {
  const gone = new Set(subtreeAliases(draft.tables, alias));
  return {
    ...draft,
    tables: draft.tables.filter((t) => !gone.has(t.alias)),
    fields: draft.fields.filter((f) => !gone.has(f.tableAlias)),
  };
}

export function updateTable(draft: Draft, alias: string, patch: Partial<Pick<DraftTable, 'joinType' | 'cardinality'>>): Draft {
  return { ...draft, tables: draft.tables.map((t) => (t.alias === alias ? { ...t, ...patch } : t)) };
}

export type FieldPatch = Partial<Pick<DraftField, 'label' | 'description' | 'role' | 'aggregation' | 'format' | 'included'>>;

export function updateField(draft: Draft, key: string, patch: FieldPatch): Draft {
  return { ...draft, fields: draft.fields.map((f) => (fieldKey(f) === key ? { ...f, ...patch } : f)) };
}

export function setTableIncluded(draft: Draft, alias: string, included: boolean): Draft {
  return { ...draft, fields: draft.fields.map((f) => (f.tableAlias === alias ? { ...f, included } : f)) };
}

/** Depth-first order of the join tree (parents first), with nesting depth. Orphans are listed at depth 0. */
export function tableTree(tables: readonly DraftTable[]): TreeNode[] {
  const out: TreeNode[] = [];
  const seen = new Set<string>();
  const visit = (table: DraftTable, depth: number) => {
    if (seen.has(table.alias)) return;
    seen.add(table.alias);
    out.push({ table, depth });
    for (const child of tables.filter((t) => t.parentAlias === table.alias)) visit(child, depth + 1);
  };
  for (const root of tables.filter((t) => t.parentAlias === null)) visit(root, 0);
  for (const t of tables) visit(t, 0);
  return out;
}

/**
 * Suggested joins of a table that are not in the draft yet (same parent, table and columns), without the join
 * back to the table's own parent (the same foreign key seen from the other side).
 */
export function openSuggestions(draft: Draft, parentAlias: string, joins: readonly SuggestedJoin[]): SuggestedJoin[] {
  const sameColumns = (a: JoinColumn[], b: JoinColumn[]) =>
    a.length === b.length && a.every((c, i) => c.parentColumn === b[i].parentColumn && c.childColumn === b[i].childColumn);
  const node = draft.tables.find((t) => t.alias === parentAlias);
  const parent = node?.parentAlias ? draft.tables.find((t) => t.alias === node.parentAlias) : undefined;
  const back = node?.joinColumns.map((c) => ({ parentColumn: c.childColumn, childColumn: c.parentColumn })) ?? [];
  return joins.filter(
    (j) =>
      !draft.tables.some((t) => t.parentAlias === parentAlias && t.tableId === j.tableId && sameColumns(t.joinColumns, j.joinColumns)) &&
      !(parent && j.tableId === parent.tableId && sameColumns(back, j.joinColumns)),
  );
}

/** The API request: tables parents first, included fields only. Blank name is sent as given. */
export function buildRequest(draft: Draft): DatasetRequest {
  const fields: DatasetFieldRequest[] = draft.fields
    .filter((f) => f.included)
    .map((f) => ({
      name: f.name,
      tableAlias: f.tableAlias,
      column: f.column,
      label: f.label.trim() || f.name,
      description: f.description?.trim() || null,
      role: f.role,
      aggregation: f.aggregation,
      format: f.format,
    }));
  return {
    workspaceId: draft.workspaceId ?? 0,
    name: draft.name.trim(),
    description: draft.description.trim() || null,
    tables: tableTree(draft.tables).map(({ table: t }) =>
      t.parentAlias === null
        ? { alias: t.alias, tableId: t.tableId }
        : {
            alias: t.alias,
            tableId: t.tableId,
            parentAlias: t.parentAlias,
            joinType: t.joinType,
            cardinality: t.cardinality,
            joinColumns: t.joinColumns.map((c) => ({ ...c })),
            ...(t.rangeConditions?.length ? { rangeConditions: t.rangeConditions.map((r) => ({ ...r })) } : {}),
          },
    ),
    fields,
    calculatedFields: draft.calculatedFields.map(formulaRequest),
    hierarchies: (draft.hierarchies ?? []).map((h) => ({ name: h.name.trim(), levels: [...h.levels] })),
  };
}

export function formulaRequest(c: DraftFormula): CalculatedFieldRequest {
  return {
    name: c.name,
    label: c.label.trim() || c.name,
    description: c.description?.trim() || null,
    expression: c.expression,
    role: c.role,
    aggregation: c.aggregation,
    format: c.format,
  };
}

/** Adds a formula (`at` null) or replaces the one named `at`; what the server knew about it is reset. */
export function putFormula(draft: Draft, at: string | null, f: Pick<DraftFormula, 'name' | 'label' | 'description' | 'expression' | 'role' | 'aggregation' | 'format'>): Draft {
  const formula: DraftFormula = { ...f, dataType: null, kind: null, access: null, error: null };
  const list = draft.calculatedFields;
  const index = at === null ? -1 : list.findIndex((c) => c.name === at);
  return { ...draft, calculatedFields: index < 0 ? [...list, formula] : list.map((c, i) => (i === index ? formula : c)) };
}

export function removeFormula(draft: Draft, name: string): Draft {
  return { ...draft, calculatedFields: draft.calculatedFields.filter((c) => c.name !== name) };
}

export function requestKey(request: DatasetRequest): string {
  return JSON.stringify(request);
}

function fieldFromDataset(f: DatasetField): DraftField {
  return {
    name: f.name,
    tableAlias: f.tableAlias,
    column: f.column,
    label: f.label,
    description: f.description,
    role: f.role,
    aggregation: f.aggregation,
    format: f.format,
    dataType: f.dataType,
    sourceType: f.sourceType,
    included: true,
    access: f.access,
    columnExists: f.columnExists,
  };
}

export function draftFromDataset(dataset: Dataset): Draft {
  return {
    workspaceId: dataset.workspaceId,
    name: dataset.name,
    description: dataset.description ?? '',
    tables: dataset.tables.map((t) => ({
      alias: t.alias,
      tableId: t.tableId,
      schema: t.schema,
      table: t.table,
      parentAlias: t.parentAlias,
      joinType: t.joinType,
      cardinality: t.cardinality,
      relationship: t.relationship,
      constraintName: t.constraintName,
      joinColumns: t.joinColumns.map((c) => ({ ...c })),
      ...(t.rangeConditions?.length ? { rangeConditions: t.rangeConditions.map((r) => ({ ...r })) } : {}),
    })),
    fields: dataset.fields.map(fieldFromDataset),
    calculatedFields: (dataset.calculatedFields ?? []).map((c) => ({
      name: c.name,
      label: c.label,
      description: c.description,
      expression: c.expression,
      role: c.role,
      aggregation: c.aggregation,
      format: c.format,
      dataType: c.dataType,
      kind: c.kind,
      access: c.access,
      error: c.error,
    })),
    hierarchies: (dataset.hierarchies ?? []).map((h) => ({ name: h.name, levels: [...h.levels] })),
  };
}

/**
 * Adds the columns of every table with `tableId` that the draft does not have yet, as excluded fields (so they can
 * be switched on). Returns the same draft object when nothing changes.
 */
export function withAvailableColumns(draft: Draft, tableId: number, columns: readonly SuggestedField[]): Draft {
  let fields = draft.fields;
  for (const table of draft.tables.filter((t) => t.tableId === tableId)) {
    const have = new Set(fields.filter((f) => f.tableAlias === table.alias).map((f) => f.column));
    const missing = columns.filter((c) => !have.has(c.column));
    if (missing.length) {
      fields = [...fields, ...fieldsFromSuggested(table.alias, missing, takenNames(fields), false)];
    }
  }
  return fields === draft.fields ? draft : { ...draft, fields };
}

/** Copies what the server knows (data type, access, column existence) onto the draft's fields. */
export function applyValidation(draft: Draft, validation: Pick<DatasetValidation, 'fields' | 'calculatedFields'>): Draft {
  const byKey = new Map(validation.fields.map((f) => [`${f.tableAlias}.${f.column}`, f]));
  let changed = false;
  const fields = draft.fields.map((f) => {
    const v = byKey.get(fieldKey(f));
    if (!v || (v.access === f.access && v.columnExists === f.columnExists && v.dataType === f.dataType)) return f;
    changed = true;
    return { ...f, access: v.access, columnExists: v.columnExists, dataType: v.dataType };
  });
  const views = new Map((validation.calculatedFields ?? []).map((c) => [c.name, c]));
  const calculatedFields = draft.calculatedFields.map((c) => {
    const v = views.get(c.name);
    if (!v) return c;
    const same = v.dataType === c.dataType && v.kind === c.kind && v.access === c.access && JSON.stringify(v.error) === JSON.stringify(c.error);
    if (same) return c;
    changed = true;
    return { ...c, dataType: v.dataType, kind: v.kind, access: v.access, error: v.error };
  });
  return changed ? { ...draft, fields, calculatedFields } : draft;
}

const CARDINALITY_LABEL: Record<Cardinality, string> = {
  MANY_TO_ONE: 'many → one',
  ONE_TO_MANY: 'one → many',
  ONE_TO_ONE: 'one → one',
};

export function cardinalityLabel(c: Cardinality | null): string {
  return c ? CARDINALITY_LABEL[c] : '';
}

export function joinColumnsText(columns: readonly JoinColumn[]): string {
  return columns.map((c) => `${c.parentColumn} = ${c.childColumn}`).join(', ');
}

const JOIN_TYPE_LABEL: Record<JoinType, string> = { LEFT: 'Left', INNER: 'Inner', FULL: 'Full outer', CROSS: 'Cross' };

export function joinTypeLabel(t: JoinType | null): string {
  return t ? JOIN_TYPE_LABEL[t] : '';
}

const RANGE_SYMBOL: Record<Exclude<RangeCondition['operator'], 'BETWEEN'>, string> = { LT: '<', LTE: '<=', GT: '>', GTE: '>=' };

/** `parent.col BETWEEN child.from AND child.to (end exclusive)`, `parent.col < child.col`, … */
export function rangeConditionText(parentAlias: string, childAlias: string, r: RangeCondition): string {
  const p = `${parentAlias}.${r.parentColumn}`;
  const c = `${childAlias}.${r.childColumn}`;
  if (r.operator === 'BETWEEN') {
    return `${p} between ${c} and ${childAlias}.${r.childEndColumn} (end ${r.endInclusive ? 'inclusive' : 'exclusive'}, open when empty)`;
  }
  return `${p} ${RANGE_SYMBOL[r.operator]} ${c}`;
}

/** The ON clause of a joined table in words: key columns, then range conditions; CROSS has none. */
export function joinText(t: Pick<DraftTable, 'alias' | 'parentAlias' | 'joinType' | 'joinColumns' | 'rangeConditions'>): string {
  if (t.joinType === 'CROSS') return 'every row (cross join)';
  const parts = t.joinColumns.map((c) => `${t.parentAlias}.${c.parentColumn} = ${t.alias}.${c.childColumn}`);
  for (const r of t.rangeConditions ?? []) parts.push(rangeConditionText(t.parentAlias ?? '', t.alias, r));
  return parts.join(' and ');
}

/** The join types a table of the tree can switch to: CROSS stays CROSS, range joins are INNER or LEFT. */
export function joinTypeChoices(t: Pick<DraftTable, 'joinType' | 'rangeConditions'>): JoinType[] {
  if (t.joinType === 'CROSS') return ['CROSS'];
  return t.rangeConditions?.length ? ['LEFT', 'INNER'] : ['LEFT', 'INNER', 'FULL'];
}
