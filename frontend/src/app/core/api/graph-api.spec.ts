import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { DatasetApi } from './dataset-api.service';
import { GraphApi, ProfileApi, RelationshipApi } from './graph-api.service';

describe('graph API services', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  describe('RelationshipApi', () => {
    let api: RelationshipApi;
    beforeEach(() => (api = TestBed.inject(RelationshipApi)));

    it('lists with filters and paging (size capped at 100), silently', () => {
      api.list({ state: 'PENDING_REVIEW', method: 'NAME_INFERENCE', tableId: 9, schemaId: 2, connectionId: 1, minConfidence: 0.5, includeRemoved: true, page: 2, size: 500 }).subscribe();
      const req = expectRequest(
        'GET',
        '/api/relationships?state=PENDING_REVIEW&method=NAME_INFERENCE&tableId=9&schemaId=2&connectionId=1&minConfidence=0.5&includeRemoved=true&page=2&size=100',
      );
      expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
      req.flush({ items: [], page: 2, size: 100, total: 0 });
      api.list().subscribe();
      expectRequest('GET', '/api/relationships?page=0&size=50').flush({ items: [], page: 0, size: 50, total: 0 });
      api.list({ state: 'ALL', q: '  task ' }).subscribe();
      expectRequest('GET', '/api/relationships?state=ALL&q=task&page=0&size=50').flush({ items: [], page: 0, size: 50, total: 0 });
    });

    it('reads the pending count from one tiny page', () => {
      let count = -1;
      api.pendingCount().subscribe((n) => (count = n));
      expectRequest('GET', '/api/relationships?state=PENDING_REVIEW&page=0&size=1').flush({ items: [], page: 0, size: 1, total: 343 });
      expect(count).toBe(343);
    });

    it('reviews, edits, creates and deletes with toasts by default', () => {
      api.get(4).subscribe();
      expectRequest('GET', '/api/relationships/4').flush({});
      api.approve(4).subscribe();
      const approve = expectRequest('POST', '/api/relationships/4/approve');
      expect(approve.request.body).toEqual({});
      expect(approve.request.context.get(SILENT_ERRORS)).toBeFalse();
      approve.flush({});
      api.approve(4, 'fine').subscribe();
      expect(expectRequest('POST', '/api/relationships/4/approve').request.body).toEqual({ note: 'fine' });
      api.reject(4, 'wrong', { silent: true }).subscribe();
      const reject = expectRequest('POST', '/api/relationships/4/reject');
      expect(reject.request.body).toEqual({ note: 'wrong' });
      expect(reject.request.context.get(SILENT_ERRORS)).toBeTrue();
      reject.flush({});
      api.reject(5).subscribe();
      expect(expectRequest('POST', '/api/relationships/5/reject').request.body).toEqual({});
      api.update(4, { cardinality: 'ONE_TO_ONE' }).subscribe();
      const patch = expectRequest('PATCH', '/api/relationships/4');
      expect(patch.request.body).toEqual({ cardinality: 'ONE_TO_ONE' });
      patch.flush({});
      const create = { sourceTableId: 1, sourceColumns: ['a'], targetTableId: 1, targetColumns: ['b'], cardinality: 'MANY_TO_ONE' as const };
      api.create(create).subscribe();
      expect(expectRequest('POST', '/api/relationships').request.body).toEqual(create);
      api.delete(4).subscribe();
      expectRequest('DELETE', '/api/relationships/4').flush(null);
    });
  });

  describe('GraphApi', () => {
    let api: GraphApi;
    beforeEach(() => (api = TestBed.inject(GraphApi)));

    it('reads status and syncs, starts a rebuild', () => {
      api.status().subscribe();
      expectRequest('GET', '/api/graph/status').flush({});
      api.syncs(5).subscribe();
      expectRequest('GET', '/api/graph/syncs?limit=5').flush([]);
      api.sync(3).subscribe();
      expectRequest('GET', '/api/graph/syncs/3').flush({});
      let id = 0;
      api.rebuild().subscribe((n) => (id = n));
      expectRequest('POST', '/api/graph/sync').flush({ id: 9 });
      expect(id).toBe(9);
    });

    it('finds join paths, lineage (depth clamped), impact and neighbourhoods', () => {
      api.joinPath(1, 2).subscribe();
      expectRequest('GET', '/api/graph/join-path?from=1&to=2&includePending=false').flush({});
      api.joinPath(1, 2, true).subscribe();
      expectRequest('GET', '/api/graph/join-path?from=1&to=2&includePending=true').flush({});
      api.lineage('TABLE', 3, 50).subscribe();
      expectRequest('GET', '/api/graph/lineage?type=TABLE&id=3&depth=10').flush({});
      api.lineage('REPORT', 3).subscribe();
      expectRequest('GET', '/api/graph/lineage?type=REPORT&id=3&depth=3').flush({});
      api.impact('COLUMN', 8).subscribe();
      expectRequest('GET', '/api/graph/impact?type=COLUMN&id=8').flush({});
      api.neighbourhood({ uid: 'table:x' }, 9, 1000).subscribe();
      expectRequest('GET', '/api/graph/neighbourhood?uid=table:x&hops=3&limit=300').flush({});
      api.neighbourhood({ type: 'TABLE', id: 4 }).subscribe();
      expectRequest('GET', '/api/graph/neighbourhood?type=TABLE&id=4&hops=1&limit=150').flush({});
    });

    it('lists failed objects and retries all or some', () => {
      api.failedObjects().subscribe();
      expectRequest('GET', '/api/catalog/failed-objects?status=FAILED').flush([]);
      api.failedObjects(2, 'ALL').subscribe();
      expectRequest('GET', '/api/catalog/failed-objects?connectionId=2&status=ALL').flush([]);
      api.retryFailed(2).subscribe();
      expect(expectRequest('POST', '/api/catalog/failed-objects/retry').request.body).toEqual({ connectionId: 2 });
      api.retryFailed(2, [5, 6]).subscribe();
      expect(expectRequest('POST', '/api/catalog/failed-objects/retry').request.body).toEqual({ connectionId: 2, ids: [5, 6] });
    });
  });

  describe('ProfileApi', () => {
    let api: ProfileApi;
    beforeEach(() => (api = TestBed.inject(ProfileApi)));

    it('starts jobs and reads jobs and profiles', () => {
      let id = 0;
      api.start({ tableId: 21 }, { silent: true }).subscribe((n) => (id = n));
      const start = expectRequest('POST', '/api/profiles/jobs');
      expect(start.request.body).toEqual({ tableId: 21 });
      expect(start.request.context.get(SILENT_ERRORS)).toBeTrue();
      start.flush({ id: 7 });
      expect(id).toBe(7);
      api.jobs().subscribe();
      expectRequest('GET', '/api/profiles/jobs?limit=20').flush([]);
      api.jobs(5, 21).subscribe();
      expectRequest('GET', '/api/profiles/jobs?limit=5&tableId=21').flush([]);
      api.job(7).subscribe();
      expectRequest('GET', '/api/profiles/jobs/7').flush({});
      api.table(21).subscribe();
      expectRequest('GET', '/api/profiles/tables/21').flush({});
    });
  });

  it('DatasetApi.publish acknowledges unverified joins only when asked', () => {
    const api = TestBed.inject(DatasetApi);
    api.publish(3).subscribe();
    expect(expectRequest('POST', '/api/datasets/3/publish').request.body).toBeNull();
    api.publish(3, { silent: true }, true).subscribe();
    expect(expectRequest('POST', '/api/datasets/3/publish').request.body).toEqual({ acknowledgeUnverifiedJoins: true });
  });
});
