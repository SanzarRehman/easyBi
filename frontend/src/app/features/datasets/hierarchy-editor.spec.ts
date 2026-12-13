import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Draft, buildRequest, emptyDraft, putFormula, withBaseTable } from './dataset-draft';
import { TASK, sf } from './dataset-fixtures.spec-helper';
import { HierarchyEditorComponent } from './hierarchy-editor.component';
import {
  MAX_LEVELS,
  addHierarchy,
  addLevel,
  hierarchyProblem,
  levelOptions,
  moveLevel,
  newHierarchyName,
  removeHierarchy,
  removeLevel,
  renameHierarchy,
  setLevel,
} from './hierarchy-draft';

/** Task with three dimensions (id, name, proc_def_id) and a measure (priority). */
function draft(): Draft {
  return withBaseTable(emptyDraft(5), TASK);
}

describe('dataset hierarchies', () => {
  it('offers included dimensions and dimension formulas as levels', () => {
    let d = draft();
    expect(levelOptions(d).map((o) => o.name)).toEqual(['id', 'name', 'proc_def_id']);
    d = putFormula(d, null, { name: 'band', label: 'Band', description: null, expression: "IF([priority] > 5, 'hi', 'lo')", role: 'DIMENSION', aggregation: null, format: null });
    expect(levelOptions(d).map((o) => o.name)).toContain('band');
  });

  it('adds, renames and edits hierarchies, and sends them with the dataset', () => {
    let d = addHierarchy(draft());
    expect(d.hierarchies).toEqual([{ name: 'Hierarchy 1', levels: ['id', 'name'] }]);
    d = renameHierarchy(d, 0, 'Process');
    d = addLevel(d, 0);
    expect(d.hierarchies![0].levels).toEqual(['id', 'name', 'proc_def_id']);
    expect(addLevel(d, 0).hierarchies![0].levels.length).withContext('no option left').toBe(3);
    d = moveLevel(d, 0, 2, -1);
    expect(d.hierarchies![0].levels).toEqual(['id', 'proc_def_id', 'name']);
    expect(moveLevel(d, 0, 0, -1)).toEqual(d);
    d = setLevel(d, 0, 0, 'name');
    expect(hierarchyProblem(d.hierarchies![0], d.hierarchies!, levelOptions(d))).toBe('A field is used twice.');
    d = removeLevel(d, 0, 0);
    expect(d.hierarchies![0].levels).toEqual(['proc_def_id', 'name']);
    expect(removeLevel(d, 0, 0).hierarchies![0].levels.length).withContext('two levels at least').toBe(2);
    expect(buildRequest(d).hierarchies).toEqual([{ name: 'Process', levels: ['proc_def_id', 'name'] }]);
    expect(removeHierarchy(d, 0).hierarchies).toEqual([]);
    expect(MAX_LEVELS).toBe(6);
  });

  it('names new hierarchies, needs two dimensions and reports problems', () => {
    expect(newHierarchyName([{ name: 'Hierarchy 1', levels: [] }])).toBe('Hierarchy 2');
    const one = withBaseTable(emptyDraft(5), { ...TASK, fields: [sf('id'), sf('priority', 'p', { role: 'MEASURE' })] });
    expect(addHierarchy(one)).toBe(one);
    const options = levelOptions(draft());
    const a = { name: 'A', levels: ['id', 'name'] };
    expect(hierarchyProblem({ name: ' ', levels: ['id', 'name'] }, [], options)).toBe('Give the hierarchy a name.');
    expect(hierarchyProblem(a, [a, { name: 'a', levels: [] }], options)).toContain('Another hierarchy');
    expect(hierarchyProblem({ name: 'B', levels: ['id', 'gone'] }, [], options)).toContain('“gone” is not an included dimension');
    expect(hierarchyProblem(a, [a], options)).toBeNull();
  });
});

@Component({
  imports: [HierarchyEditorComponent],
  template: `<eb-hierarchy-editor [draft]="draft()" [editable]="editable()" (draftChange)="draft.set($event)" />`,
})
class HostComponent {
  draft = signal<Draft>(draft());
  editable = signal(true);
}

describe('HierarchyEditorComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let el: HTMLElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
  });

  it('adds a hierarchy, edits its name and levels, and removes it', () => {
    expect(el.textContent).toContain('No hierarchies yet');
    el.querySelector<HTMLButtonElement>('[data-test="add-hierarchy"]')!.click();
    fixture.detectChanges();
    const host = fixture.componentInstance;
    expect(host.draft().hierarchies!.length).toBe(1);

    const name = el.querySelector<HTMLInputElement>('#h-name-0')!;
    name.value = 'Process';
    name.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(host.draft().hierarchies![0].name).toBe('Process');

    el.querySelector<HTMLButtonElement>('[data-test="add-level"]')!.click();
    fixture.detectChanges();
    expect(host.draft().hierarchies![0].levels).toEqual(['id', 'name', 'proc_def_id']);

    const select = el.querySelector<HTMLSelectElement>('#h-0-0')!;
    select.value = 'name';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('A field is used twice');

    el.querySelector<HTMLButtonElement>('[aria-label="Move Name down"]')?.click();
    el.querySelector<HTMLButtonElement>('[aria-label^="Remove level"]')!.click();
    fixture.detectChanges();
    expect(host.draft().hierarchies![0].levels.length).toBe(2);
    el.querySelector<HTMLButtonElement>('[aria-label="Remove hierarchy Process"]')!.click();
    fixture.detectChanges();
    expect(host.draft().hierarchies).toEqual([]);
  });

  it('is read-only for viewers', () => {
    fixture.componentInstance.draft.set(addHierarchy(draft()));
    fixture.componentInstance.editable.set(false);
    fixture.detectChanges();
    expect(el.querySelector('[data-test="add-hierarchy"]')).toBeNull();
    expect(el.querySelector<HTMLSelectElement>('#h-0-0')!.disabled).toBeTrue();
  });
});
