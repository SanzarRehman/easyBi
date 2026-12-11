import { Component } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { GraphApi } from '@core/api/graph-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { shellAuth } from '@layout/testing/shell-fakes';
import { of, throwError } from 'rxjs';
import { GraphCanvasComponent } from '../graph-canvas.component';
import { DATASET, ECHARTS, REPORT, TASK, hood, impact, lineage } from '../testing/graph-fixtures';
import { ImpactPanelComponent } from './impact-panel.component';
import { LineageLinkComponent } from './lineage-link.component';
import { LineagePageComponent } from './lineage-page.component';
import { LineagePanelComponent } from './lineage-panel.component';
import { TableLineageComponent } from './table-lineage.component';

function providers(api: Partial<Record<keyof GraphApi, jasmine.Spy>>, roles: Role[] = ['ANALYST']) {
  return [provideRouter([]), ECHARTS, { provide: GraphApi, useValue: api }, { provide: AuthService, useValue: shellAuth(roles) }];
}

function settle(fixture: ComponentFixture<unknown>): void {
  for (let i = 0; i < 3; i++) {
    fixture.detectChanges();
    flush();
  }
}

describe('LineagePanelComponent', () => {
  let fixture: ComponentFixture<LineagePanelComponent>;
  let el: HTMLElement;
  let api: { lineage: jasmine.Spy };

  function render(type = 'TABLE', id = 94, extra: Record<string, unknown> = {}): void {
    fixture = TestBed.createComponent(LineagePanelComponent);
    fixture.componentRef.setInput('type', type);
    fixture.componentRef.setInput('id', id);
    for (const [k, v] of Object.entries(extra)) fixture.componentRef.setInput(k, v);
    el = fixture.nativeElement;
    settle(fixture);
  }

  beforeEach(() => {
    api = { lineage: jasmine.createSpy('lineage').and.returnValue(of(lineage())) };
    TestBed.configureTestingModule({ providers: providers(api) });
  });

  it('draws upstream and downstream with lists of links and a depth selector', fakeAsync(() => {
    render();
    expect(api.lineage).toHaveBeenCalledWith('TABLE', 94, 3);
    expect(el.querySelector('eb-graph-canvas')).not.toBeNull();
    expect(el.querySelector('[data-test="lineage-upstream"]')!.textContent).toContain('s.act_re_procdef');
    const down = el.querySelector('[data-test="lineage-downstream"]')!;
    expect(down.querySelector('a[href="/datasets/12"]')).not.toBeNull();
    expect(down.querySelector('a[href="/dashboards/7"]')).not.toBeNull();
    expect(el.querySelector('[data-test="lineage-source"]')).toBeNull();
    expect(el.querySelector('[data-test="lineage-root"]')).toBeNull();
    const depth = el.querySelector<HTMLSelectElement>('[data-test="lineage-depth"]')!;
    depth.value = '5';
    depth.dispatchEvent(new Event('change'));
    settle(fixture);
    expect(api.lineage).toHaveBeenCalledWith('TABLE', 94, 5);
  }));

  it('opens a clicked node, but not the root', fakeAsync(() => {
    render('DATASET', 12, { initialDepth: 2, showRoot: true });
    expect(api.lineage).toHaveBeenCalledWith('DATASET', 12, 2);
    expect(el.querySelector('[data-test="lineage-root"]')!.textContent).toContain('s.act_ru_task');
    const nav = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    const canvas = fixture.debugElement.query((d) => d.componentInstance instanceof GraphCanvasComponent).componentInstance as GraphCanvasComponent;
    canvas.nodeClick.emit(REPORT.uid);
    expect(nav).toHaveBeenCalledWith(['/reports', 15], { queryParams: undefined });
    nav.calls.reset();
    canvas.nodeClick.emit(TASK.uid);
    canvas.nodeClick.emit('unknown');
    expect(nav).not.toHaveBeenCalled();
    canvas.onClick({ dataType: 'node', data: { id: DATASET.uid } });
    expect(nav).toHaveBeenCalledWith(['/datasets', 12], { queryParams: undefined });
    nav.calls.reset();
    canvas.onClick({ dataType: 'edge', data: {} });
    canvas.onClick(null);
    expect(nav).not.toHaveBeenCalled();
  }));

  it('mentions truncation and the catalog fallback quietly; says when nothing flows', fakeAsync(() => {
    api.lineage.and.returnValue(of(lineage({ truncated: true, source: 'POSTGRES' })));
    render();
    expect(el.querySelector('[data-test="lineage-truncated"]')).not.toBeNull();
    expect(el.querySelector('[data-test="lineage-source"]')).not.toBeNull();
    api.lineage.and.returnValue(of(lineage({ upstream: [], downstream: [], edges: [] })));
    render('TABLE', 5);
    expect(el.textContent).toContain('Nothing flows in or out yet');
    expect(el.querySelector('eb-graph-canvas')).toBeNull();
  }));

  it('explains out-of-scope objects (404) and shows other errors with a retry', fakeAsync(() => {
    api.lineage.and.returnValue(throwError(() => new ApiError(404, 'Not found, or not in the graph scope')));
    render();
    expect(el.textContent).toContain('No lineage for this object');
    api.lineage.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    render();
    expect(el.textContent).toContain('Could not load the lineage');
    api.lineage.and.returnValue(of(lineage({ upstream: [TASK], downstream: [] })));
    el.querySelector<HTMLButtonElement>('eb-error-state button')!.click();
    settle(fixture);
    expect(el.textContent).toContain('Nothing downstream');
  }));
});

describe('ImpactPanelComponent', () => {
  let fixture: ComponentFixture<ImpactPanelComponent>;
  let el: HTMLElement;
  let api: { impact: jasmine.Spy };

  beforeEach(() => {
    api = { impact: jasmine.createSpy('impact').and.returnValue(of(impact())) };
    TestBed.configureTestingModule({ providers: providers(api) });
  });

  function render(columns: { id: number; name: string }[] = []): void {
    fixture = TestBed.createComponent(ImpactPanelComponent);
    fixture.componentRef.setInput('tableId', 94);
    fixture.componentRef.setInput('columns', columns);
    el = fixture.nativeElement;
    settle(fixture);
  }

  it('groups views, datasets, reports and dashboards with links; narrows to a column', fakeAsync(() => {
    render([{ id: 1086, name: 'proc_def_id_' }]);
    expect(api.impact).toHaveBeenCalledWith('TABLE', 94);
    expect(el.querySelector('[data-test="impact-summary"]')!.textContent).toContain('5 objects depend on this table');
    expect(el.querySelector('[data-test="impact-views"] a[href="/catalog/tables/120"]')).not.toBeNull();
    expect(el.querySelector('[data-test="impact-datasets"]')!.textContent).toContain('Draft');
    expect(el.querySelector('[data-test="impact-reports"] a[href="/reports/15"]')).not.toBeNull();
    const pick = el.querySelector<HTMLSelectElement>('[data-test="impact-column"]')!;
    api.impact.and.returnValue(of(impact({ views: [], datasets: [DATASET], reports: [], dashboards: [], truncated: true })));
    pick.value = '1086';
    pick.dispatchEvent(new Event('change'));
    settle(fixture);
    expect(api.impact).toHaveBeenCalledWith('COLUMN', 1086);
    expect(el.textContent).toContain('1 object depends on this column');
    expect(el.textContent).toContain('Only the first objects are listed');
  }));

  it('says when nothing depends on it, and handles 404 and errors', fakeAsync(() => {
    api.impact.and.returnValue(of(impact({ views: [], datasets: [], reports: [], dashboards: [] })));
    render();
    expect(el.querySelector('[data-test="impact-column"]')).toBeNull();
    expect(el.textContent).toContain('Nothing depends on it');
    api.impact.and.returnValue(throwError(() => new ApiError(404, 'x')));
    render();
    expect(el.textContent).toContain('No impact information');
    api.impact.and.returnValue(throwError(() => new ApiError(503, 'down')));
    render();
    expect(el.textContent).toContain('Could not load the impact');
  }));
});

describe('LineagePageComponent, TableLineageComponent and LineageLinkComponent', () => {
  let api: { lineage: jasmine.Spy; impact: jasmine.Spy };

  function setup(roles: Role[] = ['ANALYST']): void {
    api = { lineage: jasmine.createSpy('lineage').and.returnValue(of(lineage())), impact: jasmine.createSpy('impact').and.returnValue(of(impact())) };
    TestBed.configureTestingModule({ providers: providers(api, roles) });
  }

  it('the page shows lineage by type, impact for tables, and rejects unknown types', fakeAsync(() => {
    setup();
    const crumbs = spyOn(TestBed.inject(BreadcrumbService), 'set');
    let fixture = TestBed.createComponent(LineagePageComponent);
    fixture.componentRef.setInput('type', 'report');
    fixture.componentRef.setInput('id', '15');
    settle(fixture);
    expect(api.lineage).toHaveBeenCalledWith('REPORT', 15, 3);
    expect((fixture.nativeElement as HTMLElement).querySelector('h1')!.textContent).toContain('Report lineage');
    expect((fixture.nativeElement as HTMLElement).querySelector('eb-impact-panel')).toBeNull();
    expect(crumbs).toHaveBeenCalledWith([{ label: 'Data catalog', url: '/catalog' }, { label: 'Report lineage', url: null }]);

    fixture = TestBed.createComponent(LineagePageComponent);
    fixture.componentRef.setInput('type', 'table');
    fixture.componentRef.setInput('id', 94);
    settle(fixture);
    expect((fixture.nativeElement as HTMLElement).querySelector('eb-impact-panel')).not.toBeNull();

    fixture = TestBed.createComponent(LineagePageComponent);
    fixture.componentRef.setInput('type', 'spaceship');
    fixture.componentRef.setInput('id', 1);
    settle(fixture);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Unknown lineage type');
  }));

  it('the table tab holds the lineage and the impact', fakeAsync(() => {
    setup();
    const fixture = TestBed.createComponent(TableLineageComponent);
    fixture.componentRef.setInput('tableId', 94);
    settle(fixture);
    expect(api.lineage).toHaveBeenCalledWith('TABLE', 94, 3);
    expect(api.impact).toHaveBeenCalledWith('TABLE', 94);
  }));

  @Component({
    imports: [LineageLinkComponent],
    template: `<eb-lineage-link type="DASHBOARD" [id]="7" />`,
  })
  class HostComponent {}

  it('the link shows for catalog readers only', fakeAsync(() => {
    setup(['ANALYST']);
    let fixture = TestBed.createComponent(HostComponent);
    settle(fixture);
    expect((fixture.nativeElement as HTMLElement).querySelector('a[href="/catalog/lineage/dashboard/7"]')).not.toBeNull();
    TestBed.resetTestingModule();
    setup(['VIEWER']);
    fixture = TestBed.createComponent(HostComponent);
    settle(fixture);
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-test="lineage-link"]')).toBeNull();
  }));
});

describe('GraphCanvasComponent', () => {
  it('builds an option from a neighbourhood, or nothing', fakeAsync(() => {
    TestBed.configureTestingModule({ providers: [ECHARTS] });
    TestBed.overrideComponent(GraphCanvasComponent, { set: { template: '', imports: [] } });
    const fixture = TestBed.createComponent(GraphCanvasComponent);
    settle(fixture);
    const option = () => (fixture.componentInstance as unknown as { option: () => Record<string, unknown> }).option();
    expect(option()).toEqual({});
    fixture.componentRef.setInput('neighbourhood', hood());
    settle(fixture);
    expect(option()['series']).toBeDefined();
  }));
});
