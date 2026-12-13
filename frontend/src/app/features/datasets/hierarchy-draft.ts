// Dataset hierarchies in the builder, as pure functions: the dimensions a level can be, and the edits (add, rename,
// add / change / move / remove a level, remove). The server checks the same rules on save (2 to 6 distinct dimension
// levels, unique names, at most 20 hierarchies).

import { DatasetHierarchy } from '@core/api/models';
import { Draft } from './dataset-draft';

export const MAX_HIERARCHIES = 20;
export const MIN_LEVELS = 2;
export const MAX_LEVELS = 6;
export const MAX_HIERARCHY_NAME = 60;

/** A field a level can be: an included dimension field or a dimension calculated field. */
export interface LevelOption {
  name: string;
  label: string;
}

export function levelOptions(draft: Draft): LevelOption[] {
  const fields = draft.fields.filter((f) => f.included && f.role === 'DIMENSION').map((f) => ({ name: f.name, label: f.label || f.name }));
  const calcs = draft.calculatedFields
    .filter((c) => c.role === 'DIMENSION' || (c.role === null && c.kind === 'ROW'))
    .map((c) => ({ name: c.name, label: c.label || c.name }));
  return [...fields, ...calcs];
}

function hierarchies(draft: Draft): DatasetHierarchy[] {
  return draft.hierarchies ?? [];
}

function withList(draft: Draft, list: DatasetHierarchy[]): Draft {
  return { ...draft, hierarchies: list };
}

function update(draft: Draft, index: number, change: (h: DatasetHierarchy) => DatasetHierarchy): Draft {
  return withList(draft, hierarchies(draft).map((h, i) => (i === index ? change(h) : h)));
}

/** "Hierarchy N" with the first N not taken. */
export function newHierarchyName(list: readonly DatasetHierarchy[]): string {
  const names = new Set(list.map((h) => h.name.trim().toLowerCase()));
  let n = list.length + 1;
  while (names.has(`hierarchy ${n}`)) n++;
  return `Hierarchy ${n}`;
}

/** A new hierarchy on the first two level options (unchanged when there are fewer than two, or 20 already). */
export function addHierarchy(draft: Draft): Draft {
  const list = hierarchies(draft);
  const options = levelOptions(draft);
  if (list.length >= MAX_HIERARCHIES || options.length < MIN_LEVELS) return draft;
  return withList(draft, [...list, { name: newHierarchyName(list), levels: options.slice(0, MIN_LEVELS).map((o) => o.name) }]);
}

export function removeHierarchy(draft: Draft, index: number): Draft {
  return withList(draft, hierarchies(draft).filter((_, i) => i !== index));
}

export function renameHierarchy(draft: Draft, index: number, name: string): Draft {
  return update(draft, index, (h) => ({ ...h, name: name.slice(0, MAX_HIERARCHY_NAME) }));
}

export function setLevel(draft: Draft, index: number, level: number, field: string): Draft {
  return update(draft, index, (h) => ({ ...h, levels: h.levels.map((l, i) => (i === level ? field : l)) }));
}

/** Adds the first option not used yet as the finest level. */
export function addLevel(draft: Draft, index: number): Draft {
  const options = levelOptions(draft);
  return update(draft, index, (h) => {
    const next = options.find((o) => !h.levels.includes(o.name));
    return h.levels.length >= MAX_LEVELS || !next ? h : { ...h, levels: [...h.levels, next.name] };
  });
}

export function removeLevel(draft: Draft, index: number, level: number): Draft {
  return update(draft, index, (h) => (h.levels.length <= MIN_LEVELS ? h : { ...h, levels: h.levels.filter((_, i) => i !== level) }));
}

/** Moves a level one place coarser (-1) or finer (+1). */
export function moveLevel(draft: Draft, index: number, level: number, delta: -1 | 1): Draft {
  return update(draft, index, (h) => {
    const to = level + delta;
    if (to < 0 || to >= h.levels.length) return h;
    const levels = [...h.levels];
    [levels[level], levels[to]] = [levels[to], levels[level]];
    return { ...h, levels };
  });
}

/** What is wrong with a hierarchy before the server says so (null: nothing). */
export function hierarchyProblem(h: DatasetHierarchy, all: readonly DatasetHierarchy[], options: readonly LevelOption[]): string | null {
  if (!h.name.trim()) return 'Give the hierarchy a name.';
  if (all.filter((x) => x.name.trim().toLowerCase() === h.name.trim().toLowerCase()).length > 1) return `Another hierarchy is named “${h.name.trim()}”.`;
  const names = new Set(options.map((o) => o.name));
  const missing = h.levels.find((l) => !names.has(l));
  if (missing) return `“${missing}” is not an included dimension.`;
  if (new Set(h.levels).size !== h.levels.length) return 'A field is used twice.';
  return null;
}
