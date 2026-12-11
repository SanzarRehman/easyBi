import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { ApiFieldError, QueryDefinition, QueryValidation, Role } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { FormulaDialogComponent, FormulaDialogData } from '@shared/formula/formula-dialog.component';
import { FormulaDraft } from '@shared/formula/formula-checks';
import { Observable, of, throwError } from 'rxjs';
import { ModifierDialogComponent, ModifierDialogData } from './designer/modifier-dialog.component';
import { SaveDialogComponent } from './dialogs/save-dialog.component';
import { SqlDialogComponent } from './dialogs/sql-dialog.component';
import { ReportDesignerComponent } from './report-designer.component';
import { ECHARTS, RESULT, analyticReport, dataset, fakeAi, fakeAuth, fakeDialogs, report } from './testing/report-fixtures';

@Component({
  imports: [ReportDesignerComponent],
  template: `<eb-report-designer [reportId]="reportId()" [datasetId]="datasetId()" />`,
})
class HostComponent {
  reportId = signal<number | null>(null);
  datasetId = signal<number | null>(2);
}

const SECURITY = { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null };

/** /api/query/validate for the formula probes: COUNT() is an aggregate, anything else a NUMBER row formula. */
function fakeValidate(definition: QueryDefinition): Observable<QueryValidation> {
  const formula = definition.calculatedFields?.at(-1);
  if (definition.dimensions.length && formula?.expression.startsWith('COUNT')) {
    const errors: ApiFieldError[] = [{ code: 'AGGREGATE_AS_DIMENSION', message: 'Aggregate', path: 'dimensions[0]', field: formula.name, position: null, length: null }];
    return throwError(() => new ApiError(400, 'Aggregate', { title: 'Bad query', errors }));
  }
  return of({ datasetId: 2, columns: [{ ...RESULT.columns[1], dataType: 'NUMBER' }], warnings: [], appliedSecurity: SECURITY });
}

describe('ReportDesignerComponent formulas, "Show value as", totals, top N and SQL', () => {
  let fixture: ComponentFixture<HostComponent>;
  let reports: jasmine.SpyObj<ReportApi>;
  let query: jasmine.SpyObj<QueryApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let toast: jasmine.SpyObj<ToastService>;
  let el: HTMLElement;

  function setup(roles: Role[] = ['ANALYST'], saved = analyticReport()): void {
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['get', 'create', 'save', 'publish', 'duplicate', 'versions', 'restore']);
    reports.get.and.returnValue(of(saved));
    reports.save.and.returnValue(of(3));
    reports.create.and.returnValue(of(9));
    const datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.returnValue(of(dataset()));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha'], truncated: false, masked: false }));
    query = jasmine.createSpyObj<QueryApi>('QueryApi', ['run', 'validate', 'explain']);
    query.run.and.returnValue(of(RESULT));
    query.validate.and.callFake(fakeValidate);
    dialogs = fakeDialogs();
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'info', 'warning', 'show']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        ECHARTS,
        { provide: ReportApi, useValue: reports },
        { provide: DatasetApi, useValue: datasets },
        { provide: QueryApi, useValue: query },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: AiStatusService, useValue: fakeAi() },
      ],
    });
    spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  async function render(reportId: number | null = 7, datasetId: number | null = null): Promise<void> {
    fixture = TestBed.createComponent(HostComponent);
    fixture.componentInstance.reportId.set(reportId);
    fixture.componentInstance.datasetId.set(datasetId);
    await settle();
    el = fixture.nativeElement;
  }

  const designer = (): ReportDesignerComponent => fixture.debugElement.query(By.directive(ReportDesignerComponent)).componentInstance;
  const lastQuery = (): QueryDefinition => query.run.calls.mostRecent().args[0];

  describe('View SQL', () => {
    for (const role of ['BI_DEVELOPER', 'DATA_ADMIN', 'PLATFORM_ADMIN'] as Role[]) {
      it(`is offered to ${role}`, async () => {
        setup([role]);
        await render();
        const button = el.querySelector<HTMLButtonElement>('[data-test="view-sql"]')!;
        expect(button.disabled).toBeFalse();
        button.click();
        expect(dialogs.open).toHaveBeenCalledWith(SqlDialogComponent, { query: lastQuery() }, { width: '760px' });
      });
    }

    it('is hidden from analysts and viewers', async () => {
      setup(['ANALYST', 'VIEWER']);
      await render();
      expect(el.querySelector('[data-test="view-sql"]')).toBeNull();
      designer().viewSql();
      expect(dialogs.open).not.toHaveBeenCalled();
    });
  });

  it('loads a report with every new property, runs it and saves it unchanged', async () => {
    setup();
    await render();
    const saved = analyticReport().version.query;
    expect(lastQuery()).toEqual(saved);
    // The report formula was probed as a dimension, then as a value (it is an aggregate).
    expect(query.validate).toHaveBeenCalledTimes(2);
    const formula = el.querySelector('[data-test="formula-group"] [data-field="band_count"]')!;
    expect(formula.textContent).toContain('Bands');
    expect(formula.textContent).toContain('report');
    expect(el.querySelector('[data-test="modifier-badge"]')!.textContent).toContain('% of total');
    expect(el.querySelector('[data-chip="band_count"] .fx')).not.toBeNull();
    expect(el.querySelector('[data-test="having-0"]')).not.toBeNull();
    expect(el.querySelector<HTMLInputElement>('[data-test="top-n-others"]')!.checked).toBeTrue();
    designer().setName('Renamed');
    dialogs.answers.set(SaveDialogComponent, { name: 'Renamed', note: '' });
    await designer().save();
    const request = reports.save.calls.mostRecent().args[1];
    expect(request.query).toEqual(saved);
    expect(request.visual).toEqual(jasmine.objectContaining({ type: 'COLUMN' }));
    expect(JSON.stringify(request.visual.options)).toContain('"modifier":{"type":"PERCENT_OF_TOTAL"}');
  });

  it('leaves an older report without the new query keys', async () => {
    setup(['ANALYST'], report());
    await render();
    expect(Object.keys(lastQuery())).toEqual(['datasetId', 'dimensions', 'measures', 'filters', 'sort', 'limit']);
    expect(query.validate).not.toHaveBeenCalled();
    expect(el.querySelector('[data-test="modifier-badge"]')).toBeNull();
  });

  it('adds a report formula through the dialog and uses it as a value', async () => {
    setup(['ANALYST'], report());
    await render();
    const draft: FormulaDraft = { name: 'double', label: 'Double', description: null, expression: '[priority] * 2', role: null, aggregation: null, format: 'NUMBER' };
    dialogs.answers.set(FormulaDialogComponent, draft);
    el.querySelector<HTMLButtonElement>('[data-test="new-formula"]')!.click();
    await settle();
    const data = dialogs.open.calls.mostRecent().args[1] as FormulaDialogData;
    expect(data.mode).toBe('query');
    expect(data.formula).toBeNull();
    expect(data.takenNames).toContain('priority');
    expect(data.fields.map((f) => f.name)).not.toContain('salary');
    const field = designer()['fields']().find((f) => f.name === 'double')!;
    expect(field).toEqual(jasmine.objectContaining({ calculated: 'ROW', adHoc: true, dataType: 'NUMBER' }));
    designer().pickField({ field, well: 'values' });
    await settle();
    expect(lastQuery().calculatedFields).toEqual([{ name: 'double', expression: '[priority] * 2', label: 'Double', format: 'NUMBER' }]);
    expect(lastQuery().measures.at(-1)).toEqual({ field: 'double', aggregation: 'SUM' });
  });

  it('edits a report formula and refuses an aggregate one on a dimension well', async () => {
    setup();
    await render();
    designer().editFormula('missing');
    expect(dialogs.open).not.toHaveBeenCalled();
    dialogs.answers.set(FormulaDialogComponent, { name: 'band_count', label: 'Bands', description: null, expression: 'COUNT([proc_name])', role: null, aggregation: null, format: null });
    designer().editFormula('band_count');
    const data = dialogs.open.calls.mostRecent().args[1] as FormulaDialogData;
    expect(data.formula!.expression).toBe('COUNT()');
    expect(data.takenNames).not.toContain('band_count');
    await settle();
    expect(lastQuery().calculatedFields![0].expression).toBe('COUNT([proc_name])');
    const bands = designer()['fields']().find((f) => f.name === 'band_count')!;
    designer().pickField({ field: bands, well: 'series' });
    expect(toast.info).toHaveBeenCalledWith('Bands is an aggregate formula: it can only be a value.');
  });

  it('removes a report formula and every use of it', async () => {
    setup();
    const saved = analyticReport();
    saved.version.query = {
      ...saved.version.query,
      having: [{ field: 'band_count', aggregation: null, operator: 'GT', values: [1] }],
      topN: { field: 'band_count', aggregation: null, n: 3, direction: 'TOP', partitionBy: [], others: false },
      sort: [{ field: 'band_count', direction: 'DESC' }],
    };
    reports.get.and.returnValue(of(saved));
    await render();
    await designer().removeFormula('band_count');
    await settle();
    expect(dialogs.confirm).toHaveBeenCalledWith(jasmine.objectContaining({ title: 'Remove “Bands”?' }));
    const q = lastQuery();
    expect(q.calculatedFields).toBeUndefined();
    expect(q.measures).toEqual([{ field: 'priority', aggregation: 'SUM', modifier: { type: 'PERCENT_OF_TOTAL' } }]);
    expect(q.having).toBeUndefined();
    expect(q.topN).toBeUndefined();
    expect(q.sort).toEqual([]);
  });

  it('keeps a formula when the removal is not confirmed', async () => {
    setup();
    await render();
    dialogs.confirm.and.resolveTo(false);
    await designer().removeFormula('band_count');
    await designer().removeFormula('nothing');
    expect(designer()['draft']()!.calculatedFields!.length).toBe(1);
  });

  it('sets "Show value as" through the dialog', async () => {
    setup(['ANALYST'], report());
    await render();
    dialogs.answers.set(ModifierDialogComponent, { modifier: { type: 'RUNNING_TOTAL' } });
    designer().configureModifier('values', 0);
    await settle();
    const data = dialogs.open.calls.mostRecent().args[1] as ModifierDialogData;
    expect(data).toEqual(jasmine.objectContaining({ modifier: null, numeric: true, dimensions: [{ value: 'proc_name', label: 'Process' }], dateDimensions: [] }));
    expect(lastQuery().measures).toEqual([{ field: null, aggregation: 'COUNT', modifier: { type: 'RUNNING_TOTAL' } }]);
    expect(el.querySelector('[data-test="modifier-badge"]')!.textContent).toContain('Running total');
    dialogs.answers.set(ModifierDialogComponent, { modifier: null });
    el.querySelector<HTMLButtonElement>('[data-test="modifier-badge"]')!.click();
    await settle();
    expect(lastQuery().measures).toEqual([{ field: null, aggregation: 'COUNT' }]);
    designer().configureModifier('values', 5);
    expect(dialogs.open).toHaveBeenCalledTimes(2);
  });

  it('puts totals and top N into the query once they are complete', async () => {
    setup(['ANALYST'], report());
    await render();
    designer().setHaving([{ field: null, aggregation: 'COUNT', operator: 'GT', values: [] }]);
    designer().setTopN({ field: null, aggregation: 'COUNT', n: 5, direction: 'BOTTOM', partitionBy: [], others: true });
    await settle();
    expect(lastQuery().having).toBeUndefined();
    expect(lastQuery().topN).toEqual({ field: null, aggregation: 'COUNT', n: 5, direction: 'BOTTOM', partitionBy: [], others: true });
    designer().setHaving([{ field: null, aggregation: 'COUNT', operator: 'GT', values: ['2'] }]);
    await settle();
    expect(lastQuery().having).toEqual([{ field: null, aggregation: 'COUNT', operator: 'GT', values: [2] }]);
  });

  it('places query errors next to the controls they are about', async () => {
    setup();
    const errors: ApiFieldError[] = [
      { code: 'INVALID_MODIFIER', message: 'Percent of total needs a value', path: 'measures[0].modifier', field: 'priority', position: null, length: null },
      { code: 'INVALID_HAVING', message: 'Not a number', path: 'having[0]', field: null, position: null, length: null },
      { code: 'INVALID_TOP_N', message: 'Others needs one field', path: 'topN.others', field: null, position: null, length: null },
      { code: 'UNKNOWN_FIELD', message: 'Unknown field x', path: 'calculatedFields[0].expression', field: 'band_count', position: 0, length: 3 },
    ];
    query.run.and.returnValue(throwError(() => new ApiError(400, 'Bad query', { title: 'Bad query', errors })));
    await render();
    const banner = el.querySelector('[data-test="query-errors"]')!;
    expect(banner.textContent).toContain('the problem is marked in the panels');
    expect(banner.textContent).toContain('Unknown field x');
    expect(el.querySelector('[data-chip="priority"] [data-test="well-error"]')!.textContent).toBe('Percent of total needs a value');
    expect(el.querySelector('[data-test="having-error"]')!.textContent).toBe('Not a number');
    expect(el.querySelector('[data-test="top-n-error"]')!.textContent).toBe('Others needs one field');
    expect(el.querySelector('[data-test="field-formula-error"]')!.textContent).toContain('Unknown field x');
  });

  it('shows errors it cannot place on the canvas as before', async () => {
    setup();
    query.run.and.returnValue(throwError(() => new ApiError(400, 'Something odd', { title: 'Bad', errors: [{ code: 'X', message: 'Something odd', path: 'limit', field: null, position: null, length: null }] })));
    await render();
    expect(el.querySelector('[data-test="query-errors"]')).toBeNull();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Something odd');
  });
});
