import { CdkDragDrop } from '@angular/cdk/drag-drop';
import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { DatasetApi } from '@core/api/dataset-api.service';
import { QueryDefinition, Role } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ReportApi } from '@core/api/report-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { AiDraftHandoff } from '@shared/ai/ai-draft-handoff.service';
import { askToDraft } from '@shared/ai/ask-draft';
import { WellId } from '@shared/charts/visual-options';
import { askAnswer } from '../ai/testing/ai-fixtures';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { DragPayload } from './designer/well.component';
import { SaveDialogComponent } from './dialogs/save-dialog.component';
import { ReportVersionsDialogComponent } from './dialogs/versions-dialog.component';
import { ReportDesignerComponent } from './report-designer.component';
import { ECHARTS, RESULT, dataset, fakeAi, fakeAuth, fakeDialogs, report } from './testing/report-fixtures';

@Component({
  imports: [ReportDesignerComponent],
  template: `<eb-report-designer [reportId]="reportId()" [datasetId]="datasetId()" [aiDraft]="aiDraft()" />`,
})
class HostComponent {
  reportId = signal<number | null>(null);
  datasetId = signal<number | null>(2);
  aiDraft = signal<string | null>(null);
}

describe('ReportDesignerComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let reports: jasmine.SpyObj<ReportApi>;
  let datasets: jasmine.SpyObj<DatasetApi>;
  let query: jasmine.SpyObj<QueryApi>;
  let dialogs: ReturnType<typeof fakeDialogs>;
  let toast: jasmine.SpyObj<ToastService>;
  let router: Router;
  let el: HTMLElement;

  function setup(roles: Role[] = ['ANALYST']): void {
    reports = jasmine.createSpyObj<ReportApi>('ReportApi', ['get', 'create', 'save', 'publish', 'duplicate', 'versions', 'restore']);
    reports.get.and.returnValue(of(report()));
    reports.create.and.returnValue(of(9));
    reports.save.and.returnValue(of(3));
    reports.publish.and.returnValue(of(undefined));
    reports.duplicate.and.returnValue(of(11));
    datasets = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['get', 'values']);
    datasets.get.and.returnValue(of(dataset()));
    datasets.values.and.returnValue(of({ field: 'proc_name', values: ['Alpha'], truncated: false, masked: false }));
    query = jasmine.createSpyObj<QueryApi>('QueryApi', ['run']);
    query.run.and.returnValue(of(RESULT));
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
    router = TestBed.inject(Router);
    spyOn(router, 'navigate').and.resolveTo(true);
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 4; i++) {
      fixture.detectChanges();
      await fixture.whenStable();
    }
    fixture.detectChanges();
  }

  async function render(reportId: number | null = null, datasetId: number | null = 2, aiDraft: string | null = null): Promise<void> {
    fixture = TestBed.createComponent(HostComponent);
    fixture.componentInstance.reportId.set(reportId);
    fixture.componentInstance.datasetId.set(datasetId);
    fixture.componentInstance.aiDraft.set(aiDraft);
    await settle();
    el = fixture.nativeElement;
  }

  function designer(): ReportDesignerComponent {
    return fixture.debugElement.query(By.directive(ReportDesignerComponent)).componentInstance;
  }

  function button(label: string | RegExp): HTMLButtonElement {
    const all = Array.from(el.querySelectorAll<HTMLButtonElement>('button'));
    const found = all.find((b) => (typeof label === 'string' ? b.getAttribute('aria-label') === label || b.textContent!.trim() === label : label.test(b.getAttribute('aria-label') ?? b.textContent!)));
    if (!found) throw new Error(`No button ${label}`);
    return found;
  }

  function lastQuery(): QueryDefinition {
    return query.run.calls.mostRecent().args[0];
  }

  it('opens an AI draft handed over by the Ask panel as unsaved changes', async () => {
    setup();
    const token = TestBed.inject(AiDraftHandoff).put(askToDraft(askAnswer(), 2, 5));
    await render(null, 2, token);
    expect((el.querySelector('#report-name') as HTMLInputElement).value).toBe('Tasks per month');
    expect(el.querySelector('[data-test="ai-draft-banner"]')).not.toBeNull();
    expect(lastQuery().dimensions).toEqual([jasmine.objectContaining({ field: 'created', timeGrain: 'MONTH' })]);
    expect(designer().hasUnsavedChanges()).toBeTrue();
  });

  it('ignores an AI draft for another dataset or a token that was already used', async () => {
    setup();
    const token = TestBed.inject(AiDraftHandoff).put(askToDraft(askAnswer(), 7, 5));
    await render(null, 2, token);
    expect((el.querySelector('#report-name') as HTMLInputElement).value).toBe('Tasks report');
    expect(el.querySelector('[data-test="ai-draft-banner"]')).toBeNull();
  });

  it('starts a new report on the dataset and asks for fields before running', async () => {
    setup();
    await render();
    expect(datasets.get).toHaveBeenCalledWith(2);
    expect((el.querySelector('#report-name') as HTMLInputElement).value).toBe('Tasks report');
    expect(el.textContent).toContain('Add a field to Values');
    expect(query.run).not.toHaveBeenCalled();
    // hidden fields are not offered
    expect(el.querySelector('[data-field="salary"]')).toBeNull();
    expect(el.querySelector('[data-field="owner"] eb-icon[name="mask"]')).not.toBeNull();
  });

  it('adds fields with the keyboard-friendly buttons and runs the query', async () => {
    setup();
    await render();
    button('Add Process').click();
    button('Add Row count').click();
    await settle();
    expect(query.run).toHaveBeenCalledTimes(1);
    expect(lastQuery()).toEqual(jasmine.objectContaining({ datasetId: 2, dimensions: [{ field: 'proc_name', timeGrain: null }], measures: [{ field: null, aggregation: 'COUNT' }], limit: 500 }));
    expect(el.querySelector('eb-chart')).not.toBeNull();
    expect(el.querySelector('[data-test="result-meta"]')!.textContent).toContain('2 rows');
    expect(el.querySelector('[data-test="unsaved"]')).not.toBeNull();
    // admins see the SQL on demand
    button('Show SQL').click();
    fixture.detectChanges();
    expect(el.querySelector('#eb-result-sql')!.textContent).toContain('select 1');
  });

  it('switches the visual type, keeping compatible fields', async () => {
    setup();
    await render();
    button('Add Process').click();
    button('Add Priority').click();
    await settle();
    button('Pie').click();
    await settle();
    expect(designer()['draft']()!.type).toBe('PIE');
    expect(lastQuery().measures).toEqual([{ field: 'priority', aggregation: 'SUM' }]);
    expect(el.querySelector('[role="radio"][aria-checked="true"]')!.getAttribute('aria-label')).toBe('Pie');
  });

  it('routes a dropped field or chip to the right well', async () => {
    setup();
    await render();
    const d = designer();
    const drop = (target: WellId, data: DragPayload, currentIndex = 0) =>
      d.drop({ container: { data: target }, item: { data }, currentIndex } as unknown as CdkDragDrop<WellId, unknown, DragPayload>);
    drop('category', { kind: 'field', field: dataset().fields[1] });
    drop('values', { kind: 'field', field: dataset().fields[0] });
    drop('category', { kind: 'field', field: null }); // row count is not a dimension
    expect(d['draft']()!.options.wells.category).toEqual([{ field: 'created', aggregation: null, timeGrain: 'MONTH' }]);
    expect(d['draft']()!.options.wells.values).toEqual([{ field: 'proc_name', aggregation: 'COUNT_DISTINCT', timeGrain: null }]);
    drop('series', { kind: 'chip', well: 'category', index: 0 });
    expect(d['draft']()!.options.wells.series[0].field).toBe('created');
    drop('values', { kind: 'chip', well: 'series', index: 0 }, 1);
    expect(d['draft']()!.options.wells.values[1]).toEqual({ field: 'created', aggregation: 'COUNT_DISTINCT', timeGrain: null });
    drop('values', { kind: 'chip', well: 'values', index: 1 }, 0);
    expect(d['draft']()!.options.wells.values[0].field).toBe('created');
  });

  it('edits chips, filters, sort and limit', async () => {
    setup();
    await render();
    const d = designer();
    d.pickField({ field: dataset().fields[1], well: 'category' });
    d.pickField({ field: dataset().fields[2], well: null });
    d.changeItem('category', { index: 0, patch: { timeGrain: 'YEAR' } });
    d.addFilter('proc_name');
    d.addFilter('nope');
    d.addSort();
    d.setSort(0, { direction: 'ASC' });
    d.setLimit('20000');
    await settle();
    let q = lastQuery();
    expect(q.dimensions).toEqual([{ field: 'created', timeGrain: 'YEAR' }]);
    expect(q.filters).toEqual([]); // the new filter has no values yet
    expect(q.sort).toEqual([{ field: 'created__year', direction: 'ASC' }]);
    expect(q.limit).toBe(10_000);
    d.setFilter(0, { field: 'proc_name', operator: 'IN', values: ['Alpha'] });
    d.setLimit('');
    await settle();
    q = lastQuery();
    expect(q.filters).toEqual([{ field: 'proc_name', operator: 'IN', values: ['Alpha'] }]);
    expect(q.limit).toBe(500);
    d.removeFilter(0);
    d.removeSort(0);
    d.moveItem('category', { from: 0, to: 0 });
    d.removeItem('category', 0);
    expect(d['draft']()!.options.wells.category).toEqual([]);
    expect(d['draft']()!.filters).toEqual([]);
  });

  it('tells the user when a well is full or row count is dropped on a dimension', async () => {
    setup();
    await render();
    const d = designer();
    d.setType('KPI');
    d.pickField({ field: null, well: null });
    d.pickField({ field: dataset().fields[2], well: null });
    expect(toast.info).toHaveBeenCalledWith('Every well of this visual is full. Remove a field first.');
    d.setType('TABLE');
    d.pickField({ field: null, well: 'category' });
    expect(toast.info).toHaveBeenCalledWith('Row count can only be a value.');
  });

  it('saves a new report with versioned options and opens it for editing', async () => {
    setup();
    await render();
    button('Add Process').click();
    button('Add Row count').click();
    dialogs.answers.set(SaveDialogComponent, { name: 'My report', note: 'first' });
    await designer().save();
    expect(reports.create).toHaveBeenCalled();
    const request = reports.create.calls.mostRecent().args[0];
    expect(request).toEqual(jasmine.objectContaining({ workspaceId: 5, datasetId: 2, name: 'My report', note: 'first' }));
    expect(request.visual.options['v']).toBe(1);
    expect(request.query.measures).toEqual([{ field: null, aggregation: 'COUNT' }]);
    expect(router.navigate).toHaveBeenCalledWith(['/reports', 9, 'edit'], { replaceUrl: true });
    expect(designer().hasUnsavedChanges()).toBeFalse();
  });

  it('does nothing when the save dialog is cancelled', async () => {
    setup();
    await render();
    await designer().save();
    expect(reports.create).not.toHaveBeenCalled();
  });

  it('can save and publish a new report in one go', async () => {
    setup();
    await render();
    dialogs.answers.set(SaveDialogComponent, { name: 'R', note: '' });
    designer().publish();
    await fixture.whenStable();
    expect(reports.create).toHaveBeenCalled();
    expect(reports.publish).toHaveBeenCalledWith(9);
  });

  describe('existing report', () => {
    it('loads the latest version, runs it and tracks changes', async () => {
      setup();
      await render(7, null);
      expect(reports.get).toHaveBeenCalledWith(7, 'LATEST');
      expect(datasets.get).toHaveBeenCalledWith(2);
      expect(lastQuery().filters).toEqual([{ field: 'proc_name', operator: 'IN', values: ['Alpha', 'Beta'] }]);
      expect(el.textContent).toContain('Published v1');
      expect(designer().hasUnsavedChanges()).toBeFalse();
      expect(button(/^\s*Save\s*$/).disabled).toBeTrue();
      designer().setName('Renamed');
      fixture.detectChanges();
      expect(designer().hasUnsavedChanges()).toBeTrue();
      expect(button(/Save and publish/)).toBeTruthy();
    });

    it('saves a new version with a note', async () => {
      setup();
      await render(7, null);
      designer().setName('Renamed');
      dialogs.answers.set(SaveDialogComponent, { name: 'Renamed', note: 'tweak' });
      await designer().save();
      expect(reports.save).toHaveBeenCalledWith(7, jasmine.objectContaining({ name: 'Renamed', note: 'tweak' }));
      expect(toast.success).toHaveBeenCalledWith('Saved as version 3.');
      await settle();
      expect(reports.get).toHaveBeenCalledTimes(2);
    });

    it('publishes the latest version when nothing changed, else saves first', async () => {
      setup();
      await render(7, null);
      designer().publish();
      expect(reports.publish).toHaveBeenCalledWith(7);
      designer().setOptions({ ...designer()['draft']()!.options, dataLabels: true });
      dialogs.answers.set(SaveDialogComponent, { name: 'x', note: '' });
      designer().publish();
      await fixture.whenStable();
      expect(reports.save).toHaveBeenCalled();
      expect(toast.success).toHaveBeenCalledWith('Saved and published version 3.');
    });

    it('restores a version from the history and duplicates', async () => {
      setup();
      await render(7, null);
      dialogs.answers.set(ReportVersionsDialogComponent, true);
      designer().versions();
      expect(dialogs.open).toHaveBeenCalledWith(ReportVersionsDialogComponent, { reportId: 7, canRestore: true, canPublish: true }, { width: '560px' });
      await settle();
      expect(reports.get).toHaveBeenCalledTimes(2);
      designer().duplicate();
      expect(reports.duplicate).toHaveBeenCalledWith(7, 'Tasks by process (copy)');
      expect(router.navigate).toHaveBeenCalledWith(['/reports', 11, 'edit']);
    });

    it('is read-only for workspace viewers', async () => {
      setup(['VIEWER']);
      reports.get.and.returnValue(of(report({ myRole: 'VIEWER' })));
      await render(7, null);
      expect(el.textContent).toContain('You can view this report');
      expect(el.querySelector('button.eb-btn--primary')).toBeNull();
      designer().setName('x');
      expect(designer().hasUnsavedChanges()).toBeFalse();
    });

    it('shows a not-found state', async () => {
      setup();
      reports.get.and.returnValue(throwError(() => new ApiError(404, 'gone')));
      await render(7, null);
      expect(el.textContent).toContain('Not found');
    });

    it('shows query errors inline and flags fields the dataset lost', async () => {
      setup();
      query.run.and.returnValue(throwError(() => new ApiError(403, "You do not have access to field 'x'")));
      await render(7, null);
      expect(el.querySelector('[role="alert"]')!.textContent).toContain("You do not have access to field 'x'");
      designer().pickField({ field: { ...dataset().fields[0], name: 'gone' }, well: 'category' });
      await settle();
      expect(el.textContent).toContain("Field 'gone' is not available");
    });
  });

  it('asks for a dataset when opened without one', async () => {
    setup();
    await render(null, null);
    expect(el.textContent).toContain('Choose a dataset first');
  });
});
