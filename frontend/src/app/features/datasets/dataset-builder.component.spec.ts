import { signal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { CalculatedFieldView, Dataset, DatasetRequest, DatasetSuggestion, DatasetValidation, Role, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { hasAnyRole } from '@core/auth/roles';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { FormulaDialogComponent, FormulaDialogData } from '@shared/formula/formula-dialog.component';
import { Observable, of, throwError } from 'rxjs';
import { DatasetBuilderComponent } from './dataset-builder.component';
import { ManualJoin } from './dataset-draft';
import { PROC_JOIN, TASK, sf } from './dataset-fixtures.spec-helper';

function calc(patch: Partial<CalculatedFieldView> = {}): CalculatedFieldView {
  return {
    name: 'big',
    label: 'Big',
    description: null,
    expression: "IF([priority] > 50, 'yes', 'no')",
    role: 'DIMENSION',
    aggregation: 'NONE',
    format: 'TEXT',
    dataType: 'TEXT',
    kind: 'ROW',
    references: ['priority'],
    access: 'VISIBLE',
    error: null,
    ...patch,
  };
}

const TASK_WITH_JOINS: DatasetSuggestion = { ...TASK, joins: [PROC_JOIN] };
const PROC: DatasetSuggestion = { ...TASK, tableId: 78, table: 'procdef', alias: 'procdef', fields: PROC_JOIN.fields, joins: [] };

function dataset(patch: Partial<Dataset> = {}): Dataset {
  return {
    id: 2,
    workspaceId: 5,
    name: 'Tasks',
    description: null,
    status: 'DRAFT',
    revision: 3,
    myRole: 'ADMIN',
    tables: [{ alias: 'task', tableId: 94, schema: 's', table: 'task', active: true, parentAlias: null, joinType: null, cardinality: null, relationship: null, constraintName: null, joinColumns: [] }],
    fields: [
      { name: 'name', tableAlias: 'task', column: 'name_', label: 'Name', description: null, role: 'DIMENSION', aggregation: 'NONE', format: 'TEXT', dataType: 'TEXT', sourceType: 'text', columnExists: true, access: 'VISIBLE' },
      { name: 'priority', tableAlias: 'task', column: 'priority_', label: 'Priority', description: null, role: 'MEASURE', aggregation: 'SUM', format: 'NUMBER', dataType: 'NUMBER', sourceType: 'integer', columnExists: true, access: 'MASKED' },
    ],
    warnings: [],
    createdBy: 'a',
    createdAt: '2026-01-01T00:00:00Z',
    updatedBy: 'a',
    updatedAt: '2026-01-01T00:00:00Z',
    publishedBy: null,
    publishedAt: null,
    ...patch,
  };
}

function ws(id: number, myRole: WorkspaceView['myRole']): WorkspaceView {
  return { id, name: `WS ${id}`, description: null, createdBy: 'a', createdAt: '', myRole, memberCount: 1 };
}

describe('DatasetBuilderComponent', () => {
  let fixture: ComponentFixture<DatasetBuilderComponent>;
  let api: jasmine.SpyObj<DatasetApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let router: Router;
  let getResponse: () => Observable<Dataset>;
  let validateResponse: (r: DatasetRequest) => Observable<DatasetValidation>;
  let el: HTMLElement;

  function lastValidated(): DatasetRequest {
    return api.validate.calls.mostRecent().args[0];
  }

  function settle(): void {
    fixture.detectChanges();
    tick(600);
    fixture.detectChanges();
    tick(600);
    fixture.detectChanges();
  }

  function setup(options: { roles?: Role[]; datasetId?: number | null; workspaceId?: number | null; workspaces?: WorkspaceView[] } = {}): void {
    const roles = signal<readonly Role[]>(options.roles ?? ['PLATFORM_ADMIN']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DatasetApi, useValue: api },
        { provide: GlossaryApi, useValue: { termsFor: () => of([]) } },
        { provide: WorkspaceApi, useValue: { list: () => of(options.workspaces ?? [ws(5, 'ADMIN')]) } },
        { provide: CatalogApi, useValue: { search: () => of({ query: '', tables: [], columns: [] }) } },
        { provide: AuthService, useValue: { roles, hasAnyRole: (r: readonly Role[]) => hasAnyRole(roles(), r) } },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: PERSISTENT_STORAGE, useValue: { getItem: () => null, setItem: () => undefined, removeItem: () => undefined } },
      ],
    });
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(DatasetBuilderComponent);
    if (options.datasetId !== null) fixture.componentRef.setInput('datasetId', String(options.datasetId ?? 2));
    if (options.workspaceId) fixture.componentRef.setInput('workspaceId', String(options.workspaceId));
    el = fixture.nativeElement as HTMLElement;
    settle();
  }

  function button(label: string | RegExp): HTMLButtonElement {
    const all = Array.from(el.querySelectorAll('button'));
    const found = all.find((b) => (typeof label === 'string' ? b.textContent!.trim() === label || b.getAttribute('aria-label') === label : label.test(b.textContent! + ' ' + (b.getAttribute('aria-label') ?? ''))));
    if (!found) throw new Error(`No button ${label}`);
    return found;
  }

  beforeEach(() => {
    api = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'suggest', 'validate', 'create', 'update', 'publish', 'unpublish', 'delete']);
    getResponse = () => of(dataset());
    validateResponse = () => of({ tables: [], fields: [], warnings: [] });
    api.get.and.callFake(() => getResponse());
    api.suggest.and.callFake((id: number) => of(id === 94 ? TASK_WITH_JOINS : PROC));
    api.validate.and.callFake((r) => validateResponse(r));
    api.create.and.returnValue(of(9));
    api.update.and.returnValue(of(undefined));
    api.publish.and.returnValue(of(undefined));
    api.unpublish.and.returnValue(of(undefined));
    api.delete.and.returnValue(of(undefined));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['open', 'confirm']);
    dialogs.confirm.and.resolveTo(true);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
  });

  it('loads a dataset: join tree, fields with access badges, other columns offered but excluded', fakeAsync(() => {
    setup();
    expect(api.get).toHaveBeenCalledWith(2);
    expect(api.suggest).toHaveBeenCalledWith(94);
    expect(el.querySelector('h1')!.textContent).toContain('Tasks');
    expect(el.querySelector('[data-alias="task"]')!.textContent).toContain('Base');
    expect(el.textContent).toContain('Masked');
    const include = el.querySelector('input[aria-label="Include id_"]') as HTMLInputElement;
    expect(include.checked).toBeFalse();
    expect(el.textContent).toContain('2 of 4');
    // Nothing changed yet: the validated request is the saved one, Save is disabled.
    expect(lastValidated().fields!.map((f) => f.column)).toEqual(['name_', 'priority_']);
    expect(button(/Save/).disabled).toBeTrue();
  }));

  it('adds a suggested join with its join columns', fakeAsync(() => {
    setup();
    button(/Add join to procdef/).click();
    settle();
    const r = lastValidated();
    expect(r.tables[1]).toEqual({
      alias: 'procdef',
      tableId: 78,
      parentAlias: 'task',
      joinType: 'LEFT',
      cardinality: 'MANY_TO_ONE',
      joinColumns: [{ parentColumn: 'proc_def_id_', childColumn: 'id_' }],
    });
    expect(r.fields!.some((f) => f.tableAlias === 'procdef' && f.name === 'procdef_name')).toBeTrue();
    expect(api.suggest).toHaveBeenCalledWith(78);
    expect(el.querySelector('[data-alias="procdef"]')!.textContent).toContain('fk_task_procdef');
    // Changing the join type and removing the join.
    const jt = el.querySelector('#jt-procdef') as HTMLSelectElement;
    jt.value = 'INNER';
    jt.dispatchEvent(new Event('change'));
    settle();
    expect(lastValidated().tables[1].joinType).toBe('INNER');
    button('Remove join procdef').click();
    settle();
    expect(lastValidated().tables.length).toBe(1);
  }));

  it('includes and excludes fields, edits them, and validates what is sent', fakeAsync(() => {
    setup();
    const include = el.querySelector('input[aria-label="Include name_"]') as HTMLInputElement;
    include.checked = false;
    include.dispatchEvent(new Event('change'));
    settle();
    expect(lastValidated().fields!.map((f) => f.column)).toEqual(['priority_']);
    button('Include all fields of task').click();
    settle();
    expect(lastValidated().fields!.length).toBe(4);
    const role = el.querySelector('select[aria-label="Role of id_"]') as HTMLSelectElement;
    role.value = 'MEASURE';
    role.dispatchEvent(new Event('change'));
    const label = el.querySelector('input[aria-label="Label of id_"]') as HTMLInputElement;
    label.value = 'Task id';
    label.dispatchEvent(new Event('change'));
    settle();
    expect(lastValidated().fields!.find((f) => f.column === 'id_')).toEqual(jasmine.objectContaining({ role: 'MEASURE', aggregation: 'COUNT', label: 'Task id' }));
    button('Exclude all fields of task').click();
    settle();
    expect(button(/Save/).disabled).toBeTrue();
    // Filter the field list.
    const search = el.querySelector('#ds-field-search') as HTMLInputElement;
    search.value = 'zzz';
    search.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(el.textContent).toContain('No fields match.');
  }));

  it('shows validation warnings and the reason a dataset is invalid', fakeAsync(() => {
    validateResponse = () => of({ tables: [], fields: [{ ...dataset().fields[0], columnExists: false }], warnings: ["'il' joins one-to-many"] });
    setup();
    expect(el.querySelector('[data-test="validation-warnings"]')!.textContent).toContain('one-to-many');
    expect(el.textContent).toContain('Missing');
    validateResponse = () => throwError(() => new ApiError(400, "Two fields are named 'name'"));
    (el.querySelector('#ds-name') as HTMLInputElement).value = 'Other';
    el.querySelector('#ds-name')!.dispatchEvent(new Event('input'));
    settle();
    expect(el.querySelector('[data-test="validation-error"]')!.textContent).toContain("Two fields are named 'name'");
    expect(button(/Save/).disabled).toBeTrue();
  }));

  it('saves changes to an existing dataset', fakeAsync(() => {
    setup();
    const name = el.querySelector('#ds-name') as HTMLInputElement;
    name.value = 'Open tasks';
    name.dispatchEvent(new Event('input'));
    (el.querySelector('#ds-description') as HTMLTextAreaElement).value = 'About';
    el.querySelector('#ds-description')!.dispatchEvent(new Event('input'));
    settle();
    expect(el.textContent).toContain('unsaved changes');
    button(/Save/).click();
    settle();
    expect(api.update).toHaveBeenCalledWith(2, jasmine.objectContaining({ name: 'Open tasks', description: 'About', workspaceId: 5 }));
    expect(toast.success).toHaveBeenCalledWith('Dataset saved.');
    expect(api.get).toHaveBeenCalledTimes(2);
  }));

  it('creates a dataset from a base table', fakeAsync(() => {
    setup({ datasetId: null, workspaceId: 5, workspaces: [ws(4, 'VIEWER'), ws(5, 'CONTRIBUTOR')], roles: ['ANALYST'] });
    expect(el.querySelector('h1')!.textContent).toContain('New dataset');
    expect(el.querySelector('#ds-base')).not.toBeNull();
    const options = Array.from((el.querySelector('#ds-workspace') as HTMLSelectElement).options).map((o) => o.textContent!.trim());
    expect(options).toEqual(['WS 5']);
    fixture.componentInstance.pickBase({ id: 94, schema: 's', name: 'task' });
    settle();
    expect(el.querySelector('[data-alias="task"]')).not.toBeNull();
    expect(lastValidated().fields!.length).toBe(4);
    expect(api.validate.calls.mostRecent().args[0].name).toBe('Untitled');
    expect(button(/Create dataset/).disabled).toBeTrue();
    const name = el.querySelector('#ds-name') as HTMLInputElement;
    name.value = 'e2e tasks';
    name.dispatchEvent(new Event('input'));
    settle();
    button(/Create dataset/).click();
    settle();
    expect(api.create).toHaveBeenCalledWith(jasmine.objectContaining({ workspaceId: 5, name: 'e2e tasks', tables: [{ alias: 'task', tableId: 94 }] }));
    expect(router.navigate).toHaveBeenCalledWith(['/datasets', 9], { replaceUrl: true });
    // No publish / delete on a new dataset.
    expect(el.textContent).not.toContain('Publish');
  }));

  it('explains why a new dataset cannot be created', fakeAsync(() => {
    setup({ datasetId: null, workspaces: [ws(5, 'VIEWER')], roles: ['ANALYST'] });
    expect(el.querySelector('[data-test="read-only"]')!.textContent).toContain('Contributor or Admin');
    expect(api.validate).not.toHaveBeenCalled();
  }));

  it('joins a table by hand', fakeAsync(() => {
    const child: DatasetSuggestion = { ...TASK, tableId: 21, table: 'calendar', alias: 'calendar', fields: [sf('day')] };
    const join: ManualJoin = { parentAlias: 'task', child, joinColumns: [{ parentColumn: 'name_', childColumn: 'day_' }], joinType: 'INNER', cardinality: 'ONE_TO_ONE' };
    dialogs.open.and.returnValue({ closed: of(join) } as never);
    setup();
    button(/Join by hand/).click();
    settle();
    const data = dialogs.open.calls.mostRecent().args[1] as { parents: { alias: string; columns: string[] }[] };
    expect(data.parents[0].alias).toBe('task');
    expect(data.parents[0].columns).toContain('name_');
    expect(lastValidated().tables[1]).toEqual(jasmine.objectContaining({ alias: 'calendar', joinType: 'INNER', cardinality: 'ONE_TO_ONE' }));
    expect(el.querySelector('[data-alias="calendar"]')!.textContent).toContain('Manual');
  }));

  it('joins a range join by hand, shows its conditions and keeps FULL tables out of the parents', fakeAsync(() => {
    const child: DatasetSuggestion = { ...TASK, tableId: 31, table: 'fx_rate', alias: 'rate', fields: [sf('valid_from'), sf('valid_to')] };
    const range = { parentColumn: 'priority_', operator: 'BETWEEN' as const, childColumn: 'valid_from_', childEndColumn: 'valid_to_', endInclusive: false };
    const join: ManualJoin = { parentAlias: 'task', child, joinColumns: [], joinType: 'LEFT', cardinality: 'MANY_TO_ONE', rangeConditions: [range] };
    dialogs.open.and.returnValue({ closed: of(join) } as never);
    setup();
    button(/Join by hand/).click();
    settle();
    expect(lastValidated().tables[1]).toEqual(jasmine.objectContaining({ alias: 'rate', joinType: 'LEFT', rangeConditions: [range] }));
    expect(el.querySelector('[data-test="on-rate"]')!.textContent).toContain('task.priority_ between rate.valid_from_ and rate.valid_to_');
    const types = Array.from((el.querySelector('#jt-rate') as HTMLSelectElement).options).map((o) => o.value);
    expect(types).toEqual(['LEFT', 'INNER']);

    const full: ManualJoin = { parentAlias: 'task', child: { ...child, tableId: 32, table: 'goal', alias: 'goal' }, joinColumns: [{ parentColumn: 'name_', childColumn: 'valid_from_' }], joinType: 'FULL', cardinality: 'MANY_TO_ONE' };
    dialogs.open.and.returnValue({ closed: of(full) } as never);
    button(/Join by hand/).click();
    settle();
    expect(el.querySelector('#jt-goal option:checked')!.textContent).toContain('Full outer');
    button(/Join by hand/).click();
    settle();
    const parents = (dialogs.open.calls.mostRecent().args[1] as { parents: { alias: string }[] }).parents.map((p) => p.alias);
    expect(parents).toContain('rate');
    expect(parents).not.toContain('goal');
  }));

  it('publishes and unpublishes for workspace admins', fakeAsync(() => {
    setup();
    button(/Publish/).click();
    settle();
    expect(api.publish).toHaveBeenCalledWith(2, { silent: true });
    getResponse = () => of(dataset({ status: 'PUBLISHED', publishedAt: '2026-01-02T00:00:00Z', publishedBy: 'bi.admin' }));
    fixture.componentInstance.publish(false);
    settle();
    expect(api.unpublish).toHaveBeenCalledWith(2);
    expect(el.textContent).toContain('Published');
    expect(button('Unpublish')).toBeTruthy();
  }));

  it('asks before publishing over unverified joins, then sends the acknowledgement', fakeAsync(() => {
    const joins = [{ alias: 'proc', parentAlias: 'task', relationshipId: 4, relationshipState: 'PENDING_REVIEW', relationship: 'task -> proc' }];
    api.publish.and.returnValues(
      throwError(() => new ApiError(409, 'Unverified joins', { status: 409, title: 'Unverified joins', unverifiedJoins: joins } as never)),
      of(undefined),
    );
    dialogs.open.and.returnValue({ closed: of(true) } as never);
    setup();
    button(/Publish/).click();
    settle();
    expect((dialogs.open.calls.mostRecent().args[1] as { joins: unknown[] }).joins).toEqual(joins);
    expect(api.publish).toHaveBeenCalledWith(2, { silent: true }, true);
    expect(toast.success).toHaveBeenCalled();
  }));

  it('keeps the page and shows the reason when delete is refused', fakeAsync(() => {
    api.delete.and.returnValue(throwError(() => new ApiError(409, 'This dataset is used by 1 report; delete or move them first')));
    setup();
    button(/Delete/).click();
    tick();
    settle();
    expect(api.delete).toHaveBeenCalledWith(2, { silent: true });
    expect(el.querySelector('[data-test="action-error"]')!.textContent).toContain('used by 1 report');
    expect(toast.error).toHaveBeenCalled();
    expect(router.navigate).not.toHaveBeenCalled();
  }));

  it('deletes after confirmation', fakeAsync(() => {
    setup();
    button(/Delete/).click();
    tick();
    settle();
    expect(router.navigate).toHaveBeenCalledWith(['/datasets']);
  }));

  it('is read-only for viewers', fakeAsync(() => {
    getResponse = () => of(dataset({ myRole: 'VIEWER', status: 'PUBLISHED' }));
    setup({ roles: ['VIEWER'], workspaces: [ws(5, 'VIEWER')] });
    expect(el.querySelector('[data-test="read-only"]')!.textContent).toContain('You can view this dataset');
    expect(el.textContent).not.toContain('Delete');
    expect(el.textContent).not.toContain('New report');
    expect(() => button(/Save/)).toThrow();
    expect(api.validate).not.toHaveBeenCalled();
    expect(api.suggest).not.toHaveBeenCalled();
  }));

  it('lets contributors edit drafts but not published datasets', fakeAsync(() => {
    getResponse = () => of(dataset({ myRole: 'CONTRIBUTOR', status: 'PUBLISHED' }));
    setup({ roles: ['ANALYST'], workspaces: [ws(5, 'CONTRIBUTOR')] });
    expect(el.querySelector('[data-test="read-only"]')!.textContent).toContain('only a workspace admin');
    expect(el.textContent).toContain('New report');
    expect(el.textContent).not.toContain('Unpublish');
  }));

  it('says when the dataset does not exist', fakeAsync(() => {
    getResponse = () => throwError(() => new ApiError(404, 'Not found'));
    setup();
    expect(el.textContent).toContain('Dataset not found');
  }));
  describe('calculated fields', () => {
    const rows = () => [...el.querySelectorAll('[data-test="calculated-fields"] tbody tr[data-calc]')];

    it('lists formulas with kind, type, role and the error the server stored', fakeAsync(() => {
      getResponse = () =>
        of(
          dataset({
            calculatedFields: [
              calc(),
              calc({ name: 'ratio', label: 'Ratio', expression: 'SUM([priority]) / COUNT()', kind: 'AGGREGATE', dataType: 'NUMBER', role: 'MEASURE', format: 'PERCENT' }),
              calc({ name: 'gone', label: 'Gone', expression: '[x]', kind: null, dataType: null, error: { code: 'UNKNOWN_FIELD', message: 'Unknown field x', path: null, field: 'x', position: 0, length: 3 } }),
            ],
          }),
        );
      setup();
      expect(rows().map((r) => r.getAttribute('data-calc'))).toEqual(['big', 'ratio', 'gone']);
      expect(rows()[0].textContent).toContain('Row');
      expect(rows()[0].textContent).toContain('TEXT');
      expect(rows()[1].textContent).toContain('Aggregate');
      expect(rows()[1].textContent).toContain('Measure');
      expect(el.querySelector('[data-test="calc-error"]')!.textContent).toContain('Unknown field x');
      expect(lastValidated().calculatedFields!.map((c) => c.name)).toEqual(['big', 'ratio', 'gone']);
    }));

    it('adds a formula through the dialog and saves it with the dataset', fakeAsync(() => {
      setup();
      expect(el.querySelector('[data-test="calculated-fields"]')!.textContent).toContain('No calculated fields yet.');
      dialogs.open.and.returnValue({ closed: of({ name: 'double', label: 'Double', description: null, expression: '[priority] * 2', role: null, aggregation: null, format: null }) } as never);
      el.querySelector<HTMLButtonElement>('[data-test="add-calculated-field"]')!.click();
      settle();
      const [component, data] = dialogs.open.calls.mostRecent().args as [unknown, FormulaDialogData];
      expect(component).toBe(FormulaDialogComponent);
      expect(data.mode).toBe('dataset');
      expect(data.formula).toBeNull();
      expect(data.takenNames).toEqual(['name', 'priority']);
      expect(data.fields.map((f) => f.name)).toEqual(['name', 'priority']);
      expect(lastValidated().calculatedFields).toEqual([{ name: 'double', label: 'Double', description: null, expression: '[priority] * 2', role: null, aggregation: null, format: null }]);
      button(/Save/).click();
      settle();
      expect(api.update).toHaveBeenCalledWith(2, jasmine.objectContaining({ calculatedFields: [jasmine.objectContaining({ name: 'double' })] }));
    }));

    it('edits and removes a formula, checking it against the others', fakeAsync(() => {
      getResponse = () => of(dataset({ calculatedFields: [calc(), calc({ name: 'other', label: 'Other', expression: '[big]' })] }));
      setup();
      dialogs.open.and.returnValue({ closed: of({ name: 'big', label: 'Big one', description: 'Large', expression: '[priority] > 90', role: 'DIMENSION', aggregation: null, format: null }) } as never);
      button('Edit Big').click();
      settle();
      const data = dialogs.open.calls.mostRecent().args[1] as FormulaDialogData;
      expect(data.formula).toEqual(jasmine.objectContaining({ name: 'big', expression: "IF([priority] > 50, 'yes', 'no')" }));
      expect(data.takenNames).toEqual(['name', 'priority', 'other']);
      expect(data.fields.at(-1)).toEqual({ name: 'other', label: 'Other', dataType: 'TEXT', calculated: true });
      expect(lastValidated().calculatedFields![0]).toEqual(jasmine.objectContaining({ label: 'Big one', description: 'Large', expression: '[priority] > 90' }));
      button('Remove Other').click();
      settle();
      expect(lastValidated().calculatedFields!.map((c) => c.name)).toEqual(['big']);
      fixture.componentInstance.editCalc('missing');
      expect(dialogs.open).toHaveBeenCalledTimes(1);
    }));

    it('keeps the formula unchanged when the dialog is cancelled', fakeAsync(() => {
      getResponse = () => of(dataset({ calculatedFields: [calc()] }));
      setup();
      dialogs.open.and.returnValue({ closed: of(undefined) } as never);
      button('Edit Big').click();
      settle();
      expect(button(/Save/).disabled).toBeTrue();
    }));

    it('shows a validation error on the formula it is about', fakeAsync(() => {
      getResponse = () => of(dataset({ calculatedFields: [calc(), calc({ name: 'other', label: 'Other', expression: '[nope]' })] }));
      validateResponse = (r) =>
        r.name === 'Changed'
          ? throwError(() => new ApiError(400, 'Unknown field nope', { title: 'Bad', errors: [{ code: 'UNKNOWN_FIELD', message: 'Unknown field nope', path: 'calculatedFields[1].expression', field: 'nope', position: 0, length: 6 }] }))
          : of({ tables: [], fields: [], warnings: [], calculatedFields: [calc()] });
      setup();
      expect(el.querySelector('[data-test="calc-error"]')).toBeNull();
      (el.querySelector('#ds-name') as HTMLInputElement).value = 'Changed';
      el.querySelector('#ds-name')!.dispatchEvent(new Event('input'));
      settle();
      const errorRow = el.querySelector('[data-test="calc-error"]')!;
      expect(errorRow.previousElementSibling!.getAttribute('data-calc')).toBe('other');
      expect(errorRow.textContent).toContain('Unknown field nope');
    }));

    it('hides the editor from viewers', fakeAsync(() => {
      getResponse = () => of(dataset({ myRole: 'VIEWER', status: 'PUBLISHED', calculatedFields: [calc()] }));
      setup({ roles: ['VIEWER'], workspaces: [ws(5, 'VIEWER')] });
      expect(rows().length).toBe(1);
      expect(el.querySelector('[data-test="add-calculated-field"]')).toBeNull();
      expect(() => button('Edit Big')).toThrow();
      fixture.componentInstance.editCalc(null);
      expect(dialogs.open).not.toHaveBeenCalled();
    }));
  });
});
