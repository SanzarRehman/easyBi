import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { AiApi } from './ai-api.service';
import { AiDescriptionsApi } from './ai-descriptions-api.service';
import { DashboardApi } from './dashboard-api.service';
import { DatasetApi } from './dataset-api.service';
import { DatasetRequest, DashboardRequest, QueryDefinition, ReportRequest } from './models';
import { QueryApi } from './query-api.service';
import { ReportApi } from './report-api.service';

describe('analytics API services', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  describe('DatasetApi', () => {
    let api: DatasetApi;
    beforeEach(() => (api = TestBed.inject(DatasetApi)));
    const request: DatasetRequest = { workspaceId: 1, name: 'n', description: null, tables: [{ tableId: 9 }], fields: null };

    it('lists, reads and suggests silently', () => {
      api.list(3, ' a ').subscribe();
      const list = expectRequest('GET', '/api/datasets?workspaceId=3&q=%20a%20');
      expect(list.request.context.get(SILENT_ERRORS)).toBeTrue();
      list.flush([]);
      api.list(null).subscribe();
      expectRequest('GET', '/api/datasets').flush([]);
      api.get(5).subscribe();
      expectRequest('GET', '/api/datasets/5').flush({});
      api.suggest(94).subscribe();
      expectRequest('GET', '/api/datasets/suggest?tableId=94').flush({});
      api.values(5, 'region name', 'no', 500).subscribe();
      expectRequest('GET', '/api/datasets/5/fields/region%20name/values?prefix=no&limit=200').flush({});
      api.validate(request).subscribe();
      const v = expectRequest('POST', '/api/datasets/validate');
      expect(v.request.context.get(SILENT_ERRORS)).toBeTrue();
      v.flush({});
    });

    it('writes with toasts unless silent', () => {
      let id = 0;
      api.create(request).subscribe((x) => (id = x));
      const c = expectRequest('POST', '/api/datasets');
      expect(c.request.context.get(SILENT_ERRORS)).toBeFalse();
      c.flush({ id: 12 });
      expect(id).toBe(12);
      api.update(12, request, { silent: true }).subscribe();
      const put = expectRequest('PUT', '/api/datasets/12');
      expect(put.request.context.get(SILENT_ERRORS)).toBeTrue();
      put.flush(null);
      api.publish(12).subscribe();
      expectRequest('POST', '/api/datasets/12/publish').flush(null);
      api.unpublish(12).subscribe();
      expectRequest('POST', '/api/datasets/12/unpublish').flush(null);
      api.delete(12).subscribe();
      expectRequest('DELETE', '/api/datasets/12').flush(null);
    });
  });

  it('QueryApi runs queries and reads history', () => {
    const api = TestBed.inject(QueryApi);
    const q: QueryDefinition = { datasetId: 1, dimensions: [], measures: [{ aggregation: 'COUNT' }], filters: [], sort: [] };
    api.run(q).subscribe();
    const run = expectRequest('POST', '/api/query');
    expect(run.request.body).toEqual(q);
    expect(run.request.context.get(SILENT_ERRORS)).toBeTrue();
    run.flush({});
    api.validate(q).subscribe();
    const validate = expectRequest('POST', '/api/query/validate');
    expect(validate.request.body).toEqual(q);
    expect(validate.request.context.get(SILENT_ERRORS)).toBeTrue();
    validate.flush({});
    api.explain(q).subscribe();
    const explain = expectRequest('POST', '/api/query/explain');
    expect(explain.request.body).toEqual(q);
    explain.flush({});
    api.history(1, 5).subscribe();
    expectRequest('GET', '/api/query/history?datasetId=1&limit=5').flush([]);
  });

  describe('ReportApi', () => {
    let api: ReportApi;
    beforeEach(() => (api = TestBed.inject(ReportApi)));
    const request = { workspaceId: 1, name: 'r' } as ReportRequest;

    it('covers the report lifecycle', () => {
      const ids: number[] = [];
      api.list({ workspaceId: 2, q: 'x' }).subscribe();
      expectRequest('GET', '/api/reports?workspaceId=2&q=x').flush([]);
      api.list().subscribe();
      expectRequest('GET', '/api/reports').flush([]);
      api.get(4).subscribe();
      expectRequest('GET', '/api/reports/4?version=LATEST').flush({});
      api.get(4, 'PUBLISHED').subscribe();
      expectRequest('GET', '/api/reports/4?version=PUBLISHED').flush({});
      api.create(request).subscribe((id) => ids.push(id));
      expectRequest('POST', '/api/reports').flush({ id: 4 });
      api.save(4, request).subscribe((no) => ids.push(no));
      expectRequest('PUT', '/api/reports/4').flush({ versionNo: 2 });
      api.publish(4).subscribe();
      const pub1 = expectRequest('POST', '/api/reports/4/publish');
      expect(pub1.request.body).toEqual({ versionId: null });
      pub1.flush(null);
      api.publish(4, 7).subscribe();
      const pub = expectRequest('POST', '/api/reports/4/publish');
      expect(pub.request.body).toEqual({ versionId: 7 });
      pub.flush(null);
      api.unpublish(4).subscribe();
      expectRequest('POST', '/api/reports/4/unpublish').flush(null);
      api.versions(4).subscribe();
      expectRequest('GET', '/api/reports/4/versions').flush([]);
      api.version(4, 7).subscribe();
      expectRequest('GET', '/api/reports/4/versions/7').flush({});
      api.restore(4, 7).subscribe((no) => ids.push(no));
      expectRequest('POST', '/api/reports/4/versions/7/restore').flush({ versionNo: 3 });
      api.duplicate(4, 'copy').subscribe((id) => ids.push(id));
      const dup = expectRequest('POST', '/api/reports/4/duplicate');
      expect(dup.request.body).toEqual({ name: 'copy' });
      dup.flush({ id: 5 });
      api.delete(4).subscribe();
      expectRequest('DELETE', '/api/reports/4').flush(null);
      api.run(4, { filters: [], version: 'PUBLISHED' }).subscribe();
      const run = expectRequest('POST', '/api/reports/4/run');
      expect(run.request.context.get(SILENT_ERRORS)).toBeTrue();
      run.flush({});
      expect(ids).toEqual([4, 2, 3, 5]);
    });
  });

  describe('DashboardApi', () => {
    let api: DashboardApi;
    beforeEach(() => (api = TestBed.inject(DashboardApi)));
    const request = { workspaceId: 1, name: 'd' } as DashboardRequest;

    it('covers the dashboard lifecycle', () => {
      const ids: number[] = [];
      api.list({ workspaceId: 2 }).subscribe();
      expectRequest('GET', '/api/dashboards?workspaceId=2').flush([]);
      api.list().subscribe();
      expectRequest('GET', '/api/dashboards').flush([]);
      api.get(4, 'PUBLISHED').subscribe();
      expectRequest('GET', '/api/dashboards/4?version=PUBLISHED').flush({});
      api.get(4).subscribe();
      expectRequest('GET', '/api/dashboards/4?version=LATEST').flush({});
      api.create(request).subscribe((id) => ids.push(id));
      expectRequest('POST', '/api/dashboards').flush({ id: 4 });
      api.save(4, request).subscribe((no) => ids.push(no));
      expectRequest('PUT', '/api/dashboards/4').flush({ versionNo: 2 });
      api.publish(4, 9).subscribe();
      const pub = expectRequest('POST', '/api/dashboards/4/publish');
      expect(pub.request.body).toEqual({ versionId: 9 });
      pub.flush(null);
      api.publish(4).subscribe();
      expectRequest('POST', '/api/dashboards/4/publish').flush(null);
      api.unpublish(4).subscribe();
      expectRequest('POST', '/api/dashboards/4/unpublish').flush(null);
      api.versions(4).subscribe();
      expectRequest('GET', '/api/dashboards/4/versions').flush([]);
      api.version(4, 9).subscribe();
      expectRequest('GET', '/api/dashboards/4/versions/9').flush({});
      api.restore(4, 9).subscribe((no) => ids.push(no));
      expectRequest('POST', '/api/dashboards/4/versions/9/restore').flush({ versionNo: 3 });
      api.duplicate(4).subscribe((id) => ids.push(id));
      const dup = expectRequest('POST', '/api/dashboards/4/duplicate');
      expect(dup.request.body).toEqual({ name: null });
      dup.flush({ id: 6 });
      api.delete(4).subscribe();
      expectRequest('DELETE', '/api/dashboards/4').flush(null);
      api.run(4, { filters: [], version: 'LATEST' }).subscribe();
      const run = expectRequest('POST', '/api/dashboards/4/run');
      expect(run.request.body).toEqual({ filters: [], version: 'LATEST' });
      run.flush({});
      expect(ids).toEqual([4, 2, 3, 6]);
    });
  });

  describe('AiApi', () => {
    it('reads the status and posts ask / explain silently', () => {
      const api = TestBed.inject(AiApi);
      api.status().subscribe();
      const status = expectRequest('GET', '/api/ai/status');
      expect(status.request.context.get(SILENT_ERRORS)).toBeTrue();
      status.flush({ enabled: false, provider: null, model: null, features: [] });

      api.ask({ workspaceId: 5, question: 'q', datasetId: 2, run: true }).subscribe();
      const ask = expectRequest('POST', '/api/ai/ask');
      expect(ask.request.body).toEqual({ workspaceId: 5, question: 'q', datasetId: 2, run: true });
      expect(ask.request.context.get(SILENT_ERRORS)).toBeTrue();
      ask.flush({});

      api.explain({ reportId: 7 }).subscribe();
      const explain = expectRequest('POST', '/api/ai/explain');
      expect(explain.request.body).toEqual({ reportId: 7 });
      expect(explain.request.context.get(SILENT_ERRORS)).toBeTrue();
      explain.flush({});
    });
  });

  describe('AiDescriptionsApi', () => {
    it('builds description URLs, bodies and parameters', () => {
      const api = TestBed.inject(AiDescriptionsApi);
      api.table(9).subscribe();
      expectRequest('GET', '/api/ai/descriptions/tables/9').flush({});
      api.generate(9).subscribe();
      const gen = expectRequest('POST', '/api/ai/descriptions/tables/9/generate');
      expect(gen.request.context.get(SILENT_ERRORS)).toBeTrue();
      gen.flush({});
      api.review(9, { status: 'APPROVED', columns: [] }).subscribe();
      const review = expectRequest('POST', '/api/ai/descriptions/tables/9/review');
      expect(review.request.body).toEqual({ status: 'APPROVED', columns: [] });
      expect(review.request.context.get(SILENT_ERRORS)).toBeFalse();
      review.flush({});
      api.queue().subscribe();
      expectRequest('GET', '/api/ai/descriptions/tables?status=SUGGESTED&page=0&size=50').flush({ items: [] });
      api.queue({ schemaId: 3, page: 2, size: 10 }).subscribe();
      expectRequest('GET', '/api/ai/descriptions/tables?status=SUGGESTED&schemaId=3&page=2&size=10').flush({ items: [] });
      let id = 0;
      api.startJob({ schemaId: null, onlyWithoutComment: true }).subscribe((x) => (id = x));
      const start = expectRequest('POST', '/api/ai/descriptions/jobs');
      expect(start.request.body).toEqual({ schemaId: null, onlyWithoutComment: true });
      start.flush({ id: 4 }, { status: 202, statusText: 'Accepted' });
      expect(id).toBe(4);
      api.jobs().subscribe();
      expectRequest('GET', '/api/ai/descriptions/jobs?limit=20').flush([]);
      api.job(4).subscribe();
      expectRequest('GET', '/api/ai/descriptions/jobs/4').flush({});
      api.cancelJob(4).subscribe();
      expectRequest('POST', '/api/ai/descriptions/jobs/4/cancel').flush(null, { status: 204, statusText: 'No Content' });
    });
  });
});
