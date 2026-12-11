// Test fixtures shared by the dataset specs (not part of the app bundle).
import { DatasetSuggestion, SuggestedField, SuggestedJoin } from '@core/api/models';

export function sf(name: string, column = `${name}_`, patch: Partial<SuggestedField> = {}): SuggestedField {
  return { name, column, label: name.toUpperCase(), role: 'DIMENSION', aggregation: 'NONE', format: 'TEXT', dataType: 'TEXT', sourceType: 'text', ...patch };
}

export const TASK: DatasetSuggestion = {
  tableId: 94,
  schema: 's',
  table: 'task',
  objectType: 'TABLE',
  rowEstimate: 45,
  alias: 'task',
  fields: [sf('id'), sf('name'), sf('proc_def_id'), sf('priority', 'priority_', { role: 'MEASURE', aggregation: 'SUM', dataType: 'NUMBER', format: 'NUMBER' })],
  joins: [],
};

export const PROC_JOIN: SuggestedJoin = {
  tableId: 78,
  schema: 's',
  table: 'procdef',
  alias: 'procdef',
  direction: 'OUTGOING',
  constraintName: 'fk_task_procdef',
  joinColumns: [{ parentColumn: 'proc_def_id_', childColumn: 'id_' }],
  cardinality: 'MANY_TO_ONE',
  joinType: 'LEFT',
  fields: [sf('id'), sf('name'), sf('version')],
};

