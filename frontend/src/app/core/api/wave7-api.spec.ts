import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { EmbeddingApi, EvalApi } from './ai-admin-api.service';
import { ConnectionApi } from './connection-api.service';
import { VirtualTableApi } from './virtual-table-api.service';

describe('wave 7 API clients', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  function silent(req: TestRequest): boolean {
    return req.request.context.get(SILENT_ERRORS);
  }

  describe('VirtualTableApi', () => {
    let api: VirtualTableApi;
    beforeEach(() => (api = TestBed.inject(VirtualTableApi)));

    it('lists (optionally by connection) and reads silently', () => {
      api.list().subscribe();
      api.list(3).subscribe();
      api.get(9).subscribe();
      for (const url of ['/api/virtual-tables', '/api/virtual-tables?connectionId=3', '/api/virtual-tables/9']) {
        const req = expectRequest('GET', url);
        expect(silent(req)).toBeTrue();
        req.flush(url.endsWith('9') ? {} : []);
      }
    });

    it('validates, creates and updates silently, so the editor shows SQL errors in place', () => {
      api.validate(3, 'select 1').subscribe();
      const v = expectRequest('POST', '/api/virtual-tables/validate');
      expect(v.request.body).toEqual({ connectionId: 3, sql: 'select 1' });
      expect(silent(v)).toBeTrue();
      v.flush({});

      api.create({ connectionId: 3, name: 'open_tasks', description: null, sql: 'select 1' }).subscribe();
      const c = expectRequest('POST', '/api/virtual-tables');
      expect(c.request.body.name).toBe('open_tasks');
      expect(silent(c)).toBeTrue();
      c.flush({});

      api.update(9, { description: 'd', sql: 'select 2' }).subscribe();
      const u = expectRequest('PUT', '/api/virtual-tables/9');
      expect(u.request.body.sql).toBe('select 2');
      expect(silent(u)).toBeTrue();
      u.flush({});
    });

    it('refreshes, and deletes with ?force=true only when forced', () => {
      api.refresh(9).subscribe();
      const r = expectRequest('POST', '/api/virtual-tables/9/refresh');
      expect(silent(r)).toBeFalse();
      r.flush({});

      api.delete(9).subscribe();
      expectRequest('DELETE', '/api/virtual-tables/9').flush(null);
      api.delete(9, true, { silent: true }).subscribe();
      const forced = expectRequest('DELETE', '/api/virtual-tables/9?force=true');
      expect(silent(forced)).toBeTrue();
      forced.flush(null);
    });
  });

  describe('ConnectionApi copies', () => {
    let api: ConnectionApi;
    beforeEach(() => (api = TestBed.inject(ConnectionApi)));

    it('reads the copies of a live connection and copies a table silently', () => {
      api.copies(4).subscribe();
      const list = expectRequest('GET', '/api/connections/4/copy');
      expect(silent(list)).toBeTrue();
      list.flush({});

      api.copyTable(4, { sourceTableId: 21, tableName: 'orders', rowLimit: 1000, schedule: null }).subscribe();
      const copy = expectRequest('POST', '/api/connections/4/copy/tables');
      expect(copy.request.body).toEqual({ sourceTableId: 21, tableName: 'orders', rowLimit: 1000, schedule: null });
      expect(silent(copy)).toBeTrue();
      copy.flush({});
    });
  });

  describe('EmbeddingApi', () => {
    let api: EmbeddingApi;
    beforeEach(() => (api = TestBed.inject(EmbeddingApi)));

    it('reads the status, the jobs and one job', () => {
      api.status().subscribe();
      api.jobs().subscribe();
      api.job(5).subscribe();
      for (const url of ['/api/ai/embeddings/status', '/api/ai/embeddings/jobs?limit=20', '/api/ai/embeddings/jobs/5']) {
        const req = expectRequest('GET', url);
        expect(silent(req)).toBeTrue();
        req.flush({});
      }
    });

    it('rebuilds changes only or everything, silently by default; cancels', () => {
      api.rebuild(false).subscribe();
      const inc = expectRequest('POST', '/api/ai/embeddings/rebuild');
      expect(inc.request.body).toEqual({});
      expect(silent(inc)).toBeTrue();
      inc.flush({});

      api.rebuild(true, {}).subscribe();
      const full = expectRequest('POST', '/api/ai/embeddings/rebuild');
      expect(full.request.body).toEqual({ full: true });
      expect(silent(full)).toBeFalse();
      full.flush({});

      api.cancel(5).subscribe();
      expectRequest('POST', '/api/ai/embeddings/jobs/5/cancel').flush(null);
    });
  });

  describe('EvalApi', () => {
    let api: EvalApi;
    beforeEach(() => (api = TestBed.inject(EvalApi)));

    it('reads gold sets, runs (optionally of one gold set) and one run', () => {
      api.goldSets().subscribe();
      api.runs().subscribe();
      api.runs('bpa', 5).subscribe();
      api.run(8).subscribe();
      for (const url of ['/api/ai/eval/gold-sets', '/api/ai/eval/runs?limit=50', '/api/ai/eval/runs?goldSetId=bpa&limit=5', '/api/ai/eval/runs/8']) {
        const req = expectRequest('GET', url);
        expect(silent(req)).toBeTrue();
        req.flush(url.endsWith('8') ? {} : []);
      }
    });

    it('starts a run silently and cancels one', () => {
      api.start({ goldSetId: 'bpa', workspaceId: 1, k: 10, execute: true }).subscribe();
      const start = expectRequest('POST', '/api/ai/eval/runs');
      expect(start.request.body).toEqual({ goldSetId: 'bpa', workspaceId: 1, k: 10, execute: true });
      expect(silent(start)).toBeTrue();
      start.flush({});

      api.cancel(8).subscribe();
      expectRequest('POST', '/api/ai/eval/runs/8/cancel').flush(null);
    });
  });
});
