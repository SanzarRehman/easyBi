import { CalculatedFieldView, Dataset, DatasetSuggestion } from '@core/api/models';
import { PROC_JOIN, TASK, sf } from './dataset-fixtures.spec-helper';
import {
  addManualJoin,
  addSuggestedJoin,
  applyValidation,
  buildRequest,
  cardinalityLabel,
  draftFromDataset,
  emptyDraft,
  fieldKey,
  fieldsFromSuggested,
  formulaRequest,
  putFormula,
  removeFormula,
  joinColumnsText,
  joinText,
  joinTypeChoices,
  joinTypeLabel,
  rangeConditionText,
  openSuggestions,
  removeTable,
  requestKey,
  setTableIncluded,
  subtreeAliases,
  tableTree,
  uniqueAlias,
  uniqueFieldName,
  updateField,
  updateTable,
  withAvailableColumns,
  withBaseTable,
} from './dataset-draft';

describe('dataset draft', () => {
  it('makes unique aliases and field names', () => {
    expect(uniqueAlias('task', [])).toBe('task');
    expect(uniqueAlias('task', ['task', 'task_2'])).toBe('task_3');
    expect(uniqueAlias('a-b c', [])).toBe('a_b_c');
    expect(uniqueAlias('', [])).toBe('t');
    expect(uniqueFieldName('name', 'proc', new Set())).toBe('name');
    expect(uniqueFieldName('name', 'proc', new Set(['name']))).toBe('proc_name');
    expect(uniqueFieldName('name', 'proc', new Set(['name', 'proc_name']))).toBe('proc_name_2');
  });

  it('names suggested fields without clashes, also among themselves', () => {
    const fields = fieldsFromSuggested('p', [sf('id'), sf('id', 'id2')], new Set(['id']));
    expect(fields.map((f) => f.name)).toEqual(['p_id', 'p_id_2']);
    expect(fields.every((f) => f.included)).toBeTrue();
    expect(fieldsFromSuggested('p', [sf('x')], new Set(), false)[0].included).toBeFalse();
  });

  it('starts from a base table with all its columns', () => {
    const d = withBaseTable(emptyDraft(5), TASK);
    expect(d.tables).toEqual([jasmine.objectContaining({ alias: 'task', tableId: 94, parentAlias: null })]);
    expect(d.fields.map((f) => f.name)).toEqual(['id', 'name', 'proc_def_id', 'priority']);
    expect(d.workspaceId).toBe(5);
  });

  it('adds a suggested join with its join columns and prefixed clashing names', () => {
    const d = addSuggestedJoin(withBaseTable(emptyDraft(5), TASK), 'task', PROC_JOIN);
    const t = d.tables[1];
    expect(t).toEqual(jasmine.objectContaining({ alias: 'procdef', parentAlias: 'task', relationship: 'FOREIGN_KEY', joinType: 'LEFT', cardinality: 'MANY_TO_ONE' }));
    expect(t.joinColumns).toEqual(PROC_JOIN.joinColumns);
    expect(t.joinColumns).not.toBe(PROC_JOIN.joinColumns);
    expect(d.fields.filter((f) => f.tableAlias === 'procdef').map((f) => f.name)).toEqual(['procdef_id', 'procdef_name', 'version']);
    // The same table again (second FK) gets another alias.
    const twice = addSuggestedJoin(d, 'task', { ...PROC_JOIN, joinColumns: [{ parentColumn: 'x_', childColumn: 'id_' }] });
    expect(twice.tables[2].alias).toBe('procdef_2');
  });

  it('adds a manual join', () => {
    const child: DatasetSuggestion = { ...TASK, tableId: 21, table: 'calendar', alias: 'calendar', fields: [sf('day')] };
    const d = addManualJoin(withBaseTable(emptyDraft(5), TASK), {
      parentAlias: 'task',
      child,
      joinColumns: [{ parentColumn: 'name_', childColumn: 'day_' }],
      joinType: 'INNER',
      cardinality: 'ONE_TO_ONE',
    });
    expect(d.tables[1]).toEqual(jasmine.objectContaining({ alias: 'calendar', relationship: 'MANUAL', joinType: 'INNER', constraintName: null }));
    expect(d.fields.some((f) => f.tableAlias === 'calendar' && f.name === 'day')).toBeTrue();
  });

  it('removes a table with its subtree and fields', () => {
    let d = addSuggestedJoin(withBaseTable(emptyDraft(5), TASK), 'task', PROC_JOIN);
    d = addSuggestedJoin(d, 'procdef', { ...PROC_JOIN, tableId: 70, alias: 'deploy', table: 'deploy', fields: [sf('when')] });
    expect(subtreeAliases(d.tables, 'procdef')).toEqual(['procdef', 'deploy']);
    expect(tableTree(d.tables).map((n) => [n.table.alias, n.depth])).toEqual([
      ['task', 0],
      ['procdef', 1],
      ['deploy', 2],
    ]);
    const r = removeTable(d, 'procdef');
    expect(r.tables.map((t) => t.alias)).toEqual(['task']);
    expect(r.fields.every((f) => f.tableAlias === 'task')).toBeTrue();
  });

  it('lists orphans in the tree too', () => {
    const d = withBaseTable(emptyDraft(1), TASK);
    const orphan = { ...d.tables[0], alias: 'o', parentAlias: 'missing' };
    expect(tableTree([...d.tables, orphan]).map((n) => n.table.alias)).toEqual(['task', 'o']);
  });

  it('hides suggestions already added', () => {
    const base = withBaseTable(emptyDraft(5), TASK);
    expect(openSuggestions(base, 'task', [PROC_JOIN]).length).toBe(1);
    const d = addSuggestedJoin(base, 'task', PROC_JOIN);
    expect(openSuggestions(d, 'task', [PROC_JOIN])).toEqual([]);
    expect(openSuggestions(d, 'procdef', [PROC_JOIN]).length).toBe(1);
    // The foreign key seen from the joined table, pointing back at its parent, is not offered again.
    const back = { ...PROC_JOIN, tableId: 94, direction: 'INCOMING' as const, joinColumns: [{ parentColumn: 'id_', childColumn: 'proc_def_id_' }] };
    expect(openSuggestions(d, 'procdef', [back])).toEqual([]);
  });

  it('edits tables and fields immutably', () => {
    const d = addSuggestedJoin(withBaseTable(emptyDraft(5), TASK), 'task', PROC_JOIN);
    const t = updateTable(d, 'procdef', { joinType: 'INNER' });
    expect(t.tables[1].joinType).toBe('INNER');
    expect(d.tables[1].joinType).toBe('LEFT');
    const f = updateField(d, 'task.name_', { label: 'Task name', included: false });
    expect(f.fields.find((x) => fieldKey(x) === 'task.name_')).toEqual(jasmine.objectContaining({ label: 'Task name', included: false }));
    const off = setTableIncluded(d, 'procdef', false);
    expect(off.fields.filter((x) => x.tableAlias === 'procdef').every((x) => !x.included)).toBeTrue();
  });

  describe('join kinds', () => {
    const rates: DatasetSuggestion = { ...TASK, tableId: 31, table: 'fx_rate', alias: 'rate', fields: [sf('valid_from'), sf('valid_to')] };
    const period = { parentColumn: 'due_', operator: 'BETWEEN' as const, childColumn: 'valid_from_', childEndColumn: 'valid_to_', endInclusive: false };

    it('keeps range conditions of a manual join and sends them', () => {
      const d = addManualJoin(withBaseTable(emptyDraft(5), TASK), {
        parentAlias: 'task',
        child: rates,
        joinColumns: [],
        joinType: 'LEFT',
        cardinality: 'MANY_TO_ONE',
        rangeConditions: [period],
      });
      expect(d.tables[1].rangeConditions).toEqual([period]);
      expect(buildRequest(d).tables[1]).toEqual({
        alias: 'rate',
        tableId: 31,
        parentAlias: 'task',
        joinType: 'LEFT',
        cardinality: 'MANY_TO_ONE',
        joinColumns: [],
        rangeConditions: [period],
      });
      expect(joinText(d.tables[1])).toBe('task.due_ between rate.valid_from_ and rate.valid_to_ (end exclusive, open when empty)');
      expect(joinTypeChoices(d.tables[1])).toEqual(['LEFT', 'INNER']);
    });

    it('drops conditions of a CROSS join and describes it', () => {
      const d = addManualJoin(withBaseTable(emptyDraft(5), TASK), {
        parentAlias: 'task',
        child: rates,
        joinColumns: [{ parentColumn: 'name_', childColumn: 'valid_from_' }],
        joinType: 'CROSS',
        cardinality: 'ONE_TO_MANY',
        rangeConditions: [period],
      });
      expect(d.tables[1].joinColumns).toEqual([]);
      expect(buildRequest(d).tables[1].rangeConditions).toBeUndefined();
      expect(joinText(d.tables[1])).toBe('every row (cross join)');
      expect(joinTypeChoices(d.tables[1])).toEqual(['CROSS']);
    });

    it('labels join types and comparisons', () => {
      expect(joinTypeLabel('FULL')).toBe('Full outer');
      expect(joinTypeLabel('CROSS')).toBe('Cross');
      expect(joinTypeLabel(null)).toBe('');
      expect(rangeConditionText('a', 'b', { parentColumn: 'x', operator: 'GTE', childColumn: 'y' })).toBe('a.x >= b.y');
      expect(rangeConditionText('a', 'b', { ...period, endInclusive: true })).toContain('end inclusive');
      expect(joinTypeChoices({ joinType: 'FULL' })).toEqual(['LEFT', 'INNER', 'FULL']);
      expect(joinText({ alias: 'p', parentAlias: 't', joinType: 'FULL', joinColumns: [{ parentColumn: 'a', childColumn: 'b' }] })).toBe('t.a = p.b');
    });

    it('reads range conditions of a saved dataset', () => {
      const d = draftFromDataset({
        ...dataset,
        tables: [
          ...dataset.tables,
          { alias: 'rate', tableId: 31, schema: 's', table: 'fx_rate', active: true, parentAlias: 'task', joinType: 'INNER', cardinality: 'MANY_TO_ONE', relationship: 'MANUAL', constraintName: null, joinColumns: [], rangeConditions: [period] },
        ],
      });
      expect(d.tables[1].rangeConditions).toEqual([period]);
      expect(d.tables[0].rangeConditions).toBeUndefined();
    });
  });

  it('builds the request: parents first, included fields only, join details for joins', () => {
    let d = addSuggestedJoin(withBaseTable({ ...emptyDraft(5), name: ' Tasks ', description: ' ' }, TASK), 'task', PROC_JOIN);
    d = updateField(d, 'task.id_', { included: false });
    d = updateField(d, 'task.name_', { label: '  ', description: ' about ' });
    const r = buildRequest(d);
    expect(r.workspaceId).toBe(5);
    expect(r.name).toBe('Tasks');
    expect(r.description).toBeNull();
    expect(r.tables).toEqual([
      { alias: 'task', tableId: 94 },
      { alias: 'procdef', tableId: 78, parentAlias: 'task', joinType: 'LEFT', cardinality: 'MANY_TO_ONE', joinColumns: [{ parentColumn: 'proc_def_id_', childColumn: 'id_' }] },
    ]);
    expect(r.fields!.some((f) => f.column === 'id_' && f.tableAlias === 'task')).toBeFalse();
    expect(r.fields!.find((f) => f.column === 'name_' && f.tableAlias === 'task')).toEqual(
      jasmine.objectContaining({ name: 'name', label: 'name', description: 'about' }),
    );
    expect(requestKey(r)).toBe(JSON.stringify(r));
    expect(buildRequest(emptyDraft(null)).workspaceId).toBe(0);
  });

  const dataset: Dataset = {
    id: 2,
    workspaceId: 5,
    name: 'Tasks',
    description: null,
    status: 'DRAFT',
    revision: 1,
    myRole: 'ADMIN',
    tables: [{ alias: 'task', tableId: 94, schema: 's', table: 'task', active: true, parentAlias: null, joinType: null, cardinality: null, relationship: null, constraintName: null, joinColumns: [] }],
    fields: [
      { name: 'name', tableAlias: 'task', column: 'name_', label: 'Name', description: null, role: 'DIMENSION', aggregation: 'NONE', format: 'TEXT', dataType: 'TEXT', sourceType: 'text', columnExists: true, access: 'MASKED' },
    ],
    warnings: [],
    createdBy: 'a',
    createdAt: '',
    updatedBy: 'a',
    updatedAt: '',
    publishedBy: null,
    publishedAt: null,
  };

  it('loads a saved dataset and offers the other columns as excluded', () => {
    const d = draftFromDataset(dataset);
    expect(d.description).toBe('');
    expect(d.fields[0]).toEqual(jasmine.objectContaining({ included: true, access: 'MASKED' }));
    const more = withAvailableColumns(d, 94, TASK.fields);
    expect(more.fields.length).toBe(4);
    expect(more.fields.filter((f) => !f.included).map((f) => f.column)).toEqual(['id_', 'proc_def_id_', 'priority_']);
    expect(withAvailableColumns(more, 94, TASK.fields)).toBe(more);
    expect(withAvailableColumns(d, 999, TASK.fields)).toBe(d);
    // The request is unchanged by excluded columns.
    expect(requestKey(buildRequest(more))).toBe(requestKey(buildRequest(d)));
  });

  it('applies validation details and keeps the object when nothing changes', () => {
    const d = draftFromDataset(dataset);
    const v = applyValidation(d, { fields: [{ ...dataset.fields[0], access: 'HIDDEN', columnExists: false }] });
    expect(v.fields[0]).toEqual(jasmine.objectContaining({ access: 'HIDDEN', columnExists: false }));
    expect(applyValidation(d, { fields: dataset.fields })).toBe(d);
  });

  it('labels cardinality and join columns', () => {
    expect(cardinalityLabel('ONE_TO_MANY')).toBe('one → many');
    expect(cardinalityLabel(null)).toBe('');
    expect(joinColumnsText([{ parentColumn: 'a', childColumn: 'b' }])).toBe('a = b');
  });
  describe('calculated fields', () => {
    const view: CalculatedFieldView = {
      name: 'ratio',
      label: 'Ratio',
      description: 'Share',
      expression: 'SUM([priority]) / COUNT()',
      role: 'MEASURE',
      aggregation: 'NONE',
      format: 'PERCENT',
      dataType: 'NUMBER',
      kind: 'AGGREGATE',
      references: ['priority'],
      access: 'VISIBLE',
      error: null,
    };
    const saved: Dataset = { ...dataset, calculatedFields: [view] };

    it('loads them and always sends the whole list', () => {
      expect(emptyDraft(5).calculatedFields).toEqual([]);
      expect(buildRequest(draftFromDataset(dataset)).calculatedFields).toEqual([]);
      const d = draftFromDataset(saved);
      expect(d.calculatedFields[0]).toEqual(jasmine.objectContaining({ name: 'ratio', kind: 'AGGREGATE', dataType: 'NUMBER', error: null }));
      expect(buildRequest(d).calculatedFields).toEqual([
        { name: 'ratio', label: 'Ratio', description: 'Share', expression: 'SUM([priority]) / COUNT()', role: 'MEASURE', aggregation: 'NONE', format: 'PERCENT' },
      ]);
    });

    it('sends a blank label as the name and a blank description as null', () => {
      const d = draftFromDataset(saved);
      expect(formulaRequest({ ...d.calculatedFields[0], label: ' ', description: '  ' })).toEqual(jasmine.objectContaining({ label: 'ratio', description: null }));
    });

    it('adds, replaces and removes formulas, resetting what the server knew', () => {
      const d = draftFromDataset(saved);
      const f = { name: 'big', label: 'Big', description: null, expression: '[priority] > 5', role: null, aggregation: null, format: null };
      const added = putFormula(d, null, f);
      expect(added.calculatedFields.map((c) => c.name)).toEqual(['ratio', 'big']);
      expect(added.calculatedFields[1]).toEqual({ ...f, dataType: null, kind: null, access: null, error: null });
      const replaced = putFormula(added, 'ratio', { ...f, name: 'ratio', expression: 'COUNT()' });
      expect(replaced.calculatedFields[0]).toEqual(jasmine.objectContaining({ name: 'ratio', expression: 'COUNT()', kind: null }));
      expect(removeFormula(replaced, 'ratio').calculatedFields.map((c) => c.name)).toEqual(['big']);
    });

    it('takes type, kind and errors from validation', () => {
      const d = putFormula(draftFromDataset(saved), null, { name: 'big', label: 'Big', description: null, expression: '[x]', role: null, aggregation: null, format: null });
      const error = { code: 'UNKNOWN_FIELD', message: 'Unknown field x', path: null, field: 'x', position: 0, length: 3 };
      const v = applyValidation(d, { fields: dataset.fields, calculatedFields: [view, { ...view, name: 'big', kind: null, dataType: null, access: 'VISIBLE', error }] });
      expect(v.calculatedFields[0]).toBe(d.calculatedFields[0]);
      expect(v.calculatedFields[1]).toEqual(jasmine.objectContaining({ access: 'VISIBLE', error }));
      expect(applyValidation(v, { fields: dataset.fields, calculatedFields: [{ ...view, name: 'big', kind: null, dataType: null, error }] })).toBe(v);
    });
  });
});
