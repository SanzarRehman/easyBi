import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { DashboardAiApi } from './dashboard-ai-api.service';

describe('DashboardAiApi', () => {
  let backend: HttpTestingController;
  let api: DashboardAiApi;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
    api = TestBed.inject(DashboardAiApi);
  });

  afterEach(() => backend.verify());

  it('plans and starts a build, silently', () => {
    api.plan({ workspaceId: 3, request: 'Sales overview' }).subscribe();
    const plan = backend.expectOne((r) => r.method === 'POST' && r.url === '/api/ai/dashboards/plan');
    expect(plan.request.body).toEqual({ workspaceId: 3, request: 'Sales overview' });
    expect(plan.request.context.get(SILENT_ERRORS)).toBeTrue();
    plan.flush({});

    const body = { workspaceId: 3, name: 'Sales', description: null, request: 'Sales overview', charts: [{ question: 'Revenue', visual: 'KPI' as const, size: 'SMALL' as const }] };
    api.start(body).subscribe();
    const start = backend.expectOne((r) => r.method === 'POST' && r.url === '/api/ai/dashboards/builds');
    expect(start.request.body).toEqual(body);
    expect(start.request.context.get(SILENT_ERRORS)).toBeTrue();
    start.flush({});
  });

  it('reads, cancels and retries a build', () => {
    api.list().subscribe();
    const list = backend.expectOne((r) => r.url === '/api/ai/dashboards/builds' && r.method === 'GET');
    expect(list.request.params.get('limit')).toBe('10');
    list.flush([]);
    api.get(7).subscribe();
    expect(backend.expectOne('/api/ai/dashboards/builds/7').request.method).toBe('GET');
    api.cancel(7).subscribe();
    const cancel = backend.expectOne('/api/ai/dashboards/builds/7/cancel');
    expect(cancel.request.method).toBe('POST');
    expect(cancel.request.context.get(SILENT_ERRORS)).toBeTrue();
    api.retry(7, 2).subscribe();
    expect(backend.expectOne('/api/ai/dashboards/builds/7/charts/2/retry').request.method).toBe('POST');
  });
});
