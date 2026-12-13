import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { ConversationSummary } from '@core/api/models';
import { ConversationList } from '@core/ai/conversation-list.service';
import { ReportApi } from '@core/api/report-api.service';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PERSISTENT_STORAGE } from '@core/browser';
import { PendingRelationships } from '@core/graph/pending-relationships.service';
import { LayoutService } from '@core/layout/layout.service';
import { dashboardItem, reportItem, workspace } from '@features/library/testing/library-fixtures';
import { of } from 'rxjs';
import { SectionPanelComponent } from './section-panel.component';
import { memoryStorage, shellAuth, shellDataFakes } from './testing/shell-fakes';
import { SHELL_TEST_ROUTES } from './testing/shell-routes';

describe('SectionPanelComponent', () => {
  let fixture: ComponentFixture<SectionPanelComponent>;
  let el: HTMLElement;
  let apis: { dashboards: jasmine.Spy; reports: jasmine.Spy; workspaces: jasmine.Spy };
  let pending: { count: ReturnType<typeof signal<number>>; ensureLoaded: jasmine.Spy; refresh: jasmine.Spy };

  function setup(options: { dashboards?: unknown[]; reports?: unknown[]; workspaces?: unknown[]; conversations?: ConversationSummary[] } = {}): void {
    apis = {
      dashboards: jasmine.createSpy('dashboards').and.returnValue(of(options.dashboards ?? [dashboardItem(1, 'Revenue board', '2026-02-01')])),
      reports: jasmine.createSpy('reports').and.returnValue(of(options.reports ?? [reportItem(2, 'Tasks report', '2026-03-01')])),
      workspaces: jasmine.createSpy('workspaces').and.returnValue(of(options.workspaces ?? [workspace(3, 'sales'), workspace(4, 'Ops')])),
    };
    pending = { count: signal(0), ensureLoaded: jasmine.createSpy('ensureLoaded'), refresh: jasmine.createSpy('refresh') };
    TestBed.configureTestingModule({
      providers: [
        provideRouter(SHELL_TEST_ROUTES),
        { provide: PendingRelationships, useValue: pending },
        ...shellDataFakes(0, options.conversations ?? []),
        { provide: AuthService, useValue: shellAuth(['DATA_ADMIN']) },
        { provide: AiStatusService, useValue: fakeAiStatus(['ASK']) },
        { provide: PERSISTENT_STORAGE, useValue: memoryStorage() },
        { provide: DashboardApi, useValue: { list: apis.dashboards } },
        { provide: ReportApi, useValue: { list: apis.reports } },
        { provide: WorkspaceApi, useValue: { list: apis.workspaces } },
      ],
    });
    fixture = TestBed.createComponent(SectionPanelComponent);
    el = fixture.nativeElement;
  }

  async function at(url: string): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(url);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const links = () => Array.from(el.querySelectorAll<HTMLAnchorElement>('a.link')).map((a) => a.textContent!.trim());
  const current = () => el.querySelector('[aria-current="page"]')?.textContent!.trim();

  it('Library: destinations with the current one marked, then recent items', async () => {
    setup();
    await at('/reports');
    expect(el.querySelector('h2')!.textContent).toBe('Library');
    expect(links()).toEqual(['Everything', 'Dashboards', 'Reports', 'Datasets', 'Tasks report', 'Revenue board']);
    expect(current()).toBe('Reports');
    expect(el.querySelector('a.recent')!.getAttribute('href')).toBe('/reports/2');
    expect(apis.workspaces).not.toHaveBeenCalled();
  });

  it('Ask: a new conversation, then the saved ones, the open one current', async () => {
    const convo = (id: number, title: string) => ({ id, title, workspaceName: 'Sales' }) as ConversationSummary;
    setup({ conversations: [convo(5, 'Open tasks by owner'), convo(6, 'Revenue trend')] });
    await at('/ask/6');
    expect(el.querySelector('h2')!.textContent).toBe('Ask');
    expect(links()).toEqual(['New conversation', 'Open tasks by owner', 'Revenue trend']);
    expect(current()).toBe('Revenue trend');
    expect(el.querySelector('a.convo')!.getAttribute('href')).toBe('/ask/5');
    expect(TestBed.inject(ConversationList).reload).toHaveBeenCalled();
  });

  it('Ask: says when there are no conversations yet', async () => {
    setup();
    await at('/ask');
    expect(current()).toBe('New conversation');
    expect(el.textContent).toContain('No conversations yet');
  });

  it('Library: says when nothing was opened yet', async () => {
    setup({ dashboards: [], reports: [] });
    await at('/library');
    expect(current()).toBe('Everything');
    expect(el.textContent).toContain('Nothing opened yet');
  });

  it('Spaces: all spaces and the user\'s spaces', async () => {
    setup();
    await at('/workspaces/3');
    expect(links()[0]).toBe('All spaces');
    expect(Array.from(el.querySelectorAll('.eb-truncate')).map((s) => s.textContent)).toEqual(['sales', 'Ops']);
    expect(el.querySelectorAll('eb-space-badge').length).toBe(2);
    expect(current()).toContain('sales');
    expect(apis.dashboards).not.toHaveBeenCalled();
  });

  it('Spaces: moving between space pages refreshes "Your spaces"', async () => {
    setup();
    await at('/workspaces/3');
    expect(apis.workspaces).toHaveBeenCalledTimes(1);
    apis.workspaces.and.returnValue(of([workspace(4, 'Ops')]));
    await at('/workspaces');
    await at('/workspaces');
    expect(apis.workspaces).toHaveBeenCalledTimes(2);
    expect(Array.from(el.querySelectorAll('.eb-truncate')).map((s) => s.textContent)).toEqual(['Ops']);
  });

  it('Spaces: says when there are none', async () => {
    setup({ workspaces: [] });
    await at('/workspaces');
    expect(current()).toBe('All spaces');
    expect(el.textContent).toContain('No spaces yet');
  });

  it('Data: catalog destinations, the most specific one current', async () => {
    setup();
    await at('/catalog/search?q=x');
    expect(links()).toEqual(['Set up data', 'Get data', 'Connections', 'Data catalog', 'Search', 'Relationships', 'Graph', 'Custom SQL', 'Metadata scans', 'Import & export']);
    expect(current()).toBe('Search');
    expect(pending.ensureLoaded).toHaveBeenCalled();
    expect(el.querySelector('[data-test="panel-badge-relationships"]')).toBeNull();
  });

  it('Data: shows how many relationships wait for review', async () => {
    setup();
    pending.count.set(4);
    await at('/catalog/relationships');
    expect(current()).toContain('Relationships');
    const badge = el.querySelector('[data-test="panel-badge-relationships"]')!;
    expect(badge.textContent!.trim()).toBe('4');
    expect(badge.closest('a')!.textContent).toContain('4 pending review');
  });

  it('Data: Get data and Connections pages belong to the Data section', async () => {
    setup();
    await at('/data/connections/4');
    expect(current()).toBe('Connections');
  });

  it('the hide button closes the panel', async () => {
    setup();
    await at('/catalog');
    const hide = el.querySelector<HTMLButtonElement>('.head button')!;
    expect(hide.getAttribute('aria-label')).toBe('Hide the Data panel');
    hide.click();
    fixture.detectChanges();
    expect(TestBed.inject(LayoutService).sectionPanelOpen()).toBeFalse();
    expect(el.querySelector('[data-test="section-panel"]')).toBeNull();
  });

  it('is empty on editors and on pages without a section panel', async () => {
    setup();
    await at('/reports/14/edit');
    expect(el.querySelector('[data-test="section-panel"]')).toBeNull();
    await at('/');
    expect(el.querySelector('[data-test="section-panel"]')).toBeNull();
  });
});
