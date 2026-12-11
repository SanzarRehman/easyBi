import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { AccessApi } from './access-api.service';
import { CatalogApi } from './catalog-api.service';
import { params } from './http-options';
import { UsersApi } from './users-api.service';
import { WorkspaceApi } from './workspace-api.service';

describe('API services', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  it('params() skips empty values', () => {
    expect(params({ a: 1, b: null, c: undefined, d: '', e: false }).toString()).toBe('a=1&e=false');
  });

  describe('CatalogApi', () => {
    let api: CatalogApi;
    beforeEach(() => (api = TestBed.inject(CatalogApi)));

    it('reads are silent (screens show inline errors)', () => {
      api.overview().subscribe();
      const req = expectRequest('GET', '/api/catalog/overview');
      expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
      req.flush({});
    });

    it('builds catalog URLs and parameters', () => {
      api.schemas().subscribe();
      expectRequest('GET', '/api/catalog/schemas').flush([]);
      api.tables(4, '  cal ', 2, 200).subscribe();
      expectRequest('GET', '/api/catalog/schemas/4/tables?filter=cal&page=2&size=200').flush({ items: [] });
      api.tables(4, null, 0).subscribe();
      expectRequest('GET', '/api/catalog/schemas/4/tables?page=0&size=100').flush({ items: [] });
      api.table(85).subscribe();
      expectRequest('GET', '/api/catalog/tables/85').flush({});
      api.preview(85, 100).subscribe();
      expectRequest('GET', '/api/catalog/tables/85/preview?rows=100').flush({});
      api.search(' branch ', 10).subscribe();
      expectRequest('GET', '/api/catalog/search?q=branch&limit=10').flush({ tables: [], columns: [] });
      api.source().subscribe();
      expectRequest('GET', '/api/source').flush({});
    });

    it('caps search text at 200 characters', () => {
      api.search('x'.repeat(300)).subscribe();
      const req = backend.expectOne((r) => r.url === '/api/catalog/search');
      expect(req.request.params.get('q')!.length).toBe(200);
      req.flush({ tables: [], columns: [] });
    });

    it('scans: list, one, changes and start', () => {
      api.scans(5).subscribe();
      expectRequest('GET', '/api/catalog/scans?limit=5').flush([]);
      api.scan(2).subscribe();
      expectRequest('GET', '/api/catalog/scans/2').flush({});
      api.scanChanges(2).subscribe();
      expectRequest('GET', '/api/catalog/scans/2/changes?limit=500').flush([]);
      let id = 0;
      api.startScan('FULL').subscribe((v) => (id = v));
      const start = expectRequest('POST', '/api/catalog/scans');
      expect(start.request.body).toEqual({ type: 'FULL' });
      expect(start.request.context.get(SILENT_ERRORS)).toBeFalse();
      start.flush({ id: 9 });
      expect(id).toBe(9);
    });

    it('writes can opt out of the toast', () => {
      api.startScan('INCREMENTAL', { silent: true }).subscribe();
      const req = expectRequest('POST', '/api/catalog/scans');
      expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
      req.flush({ id: 1 });
    });
  });

  describe('wave-2 additions', () => {
    it('searches the people directory with a capped limit', () => {
      const api = TestBed.inject(UsersApi);
      api.directory(' nor ', 80).subscribe();
      const req = expectRequest('GET', '/api/users/directory?q=nor&limit=50');
      expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
      req.flush([]);
      api.directory(null).subscribe();
      expectRequest('GET', '/api/users/directory?limit=20').flush([]);
    });

    it('toggles policies with PATCH {enabled}', () => {
      const api = TestBed.inject(AccessApi);
      api.setRowPolicyEnabled(3, false).subscribe();
      const row = expectRequest('PATCH', '/api/access/row-policies/3');
      expect(row.request.body).toEqual({ enabled: false });
      row.flush(null, { status: 204, statusText: 'No Content' });
      api.setColumnPolicyEnabled(4, true).subscribe();
      const col = expectRequest('PATCH', '/api/access/column-policies/4');
      expect(col.request.body).toEqual({ enabled: true });
      col.flush(null, { status: 204, statusText: 'No Content' });
    });
  });

  describe('AccessApi', () => {
    let api: AccessApi;
    beforeEach(() => (api = TestBed.inject(AccessApi)));

    it('attributes CRUD', () => {
      const body = { name: 'region', description: null, sourceType: 'CLAIM' as const, claimPath: 'groups', valuePrefix: '/regions/' };
      api.attributes().subscribe();
      expectRequest('GET', '/api/access/attributes').flush([]);
      let id = 0;
      api.createAttribute(body).subscribe((v) => (id = v));
      const create = expectRequest('POST', '/api/access/attributes');
      expect(create.request.body).toEqual(body);
      create.flush({ id: 3 });
      expect(id).toBe(3);
      api.updateAttribute(3, body).subscribe();
      expectRequest('PUT', '/api/access/attributes/3').flush(null);
      api.deleteAttribute(3).subscribe();
      expectRequest('DELETE', '/api/access/attributes/3').flush(null);
    });

    it('user values', () => {
      api.userValues(7).subscribe();
      expectRequest('GET', '/api/access/users/7/values').flush({});
      api.setUserValues(7, 2, ['B001']).subscribe();
      const put = expectRequest('PUT', '/api/access/users/7/values/2');
      expect(put.request.body).toEqual({ values: ['B001'] });
      put.flush(null);
    });

    it('row and column policies, optionally by table', () => {
      const row = { tableId: 1, column: 'branch', attributeId: 2, exemptRoles: [], enabled: true, description: null };
      const col = { tableId: 1, column: 'name', action: 'HIDE' as const, exemptRoles: [], enabled: true, description: null };
      api.rowPolicies().subscribe();
      expectRequest('GET', '/api/access/row-policies').flush([]);
      api.rowPolicies(21).subscribe();
      expectRequest('GET', '/api/access/row-policies?tableId=21').flush([]);
      api.createRowPolicy(row).subscribe();
      expectRequest('POST', '/api/access/row-policies').flush({ id: 1 });
      api.updateRowPolicy(1, row).subscribe();
      expectRequest('PUT', '/api/access/row-policies/1').flush(null);
      api.deleteRowPolicy(1).subscribe();
      expectRequest('DELETE', '/api/access/row-policies/1').flush(null);
      api.columnPolicies(21).subscribe();
      expectRequest('GET', '/api/access/column-policies?tableId=21').flush([]);
      api.createColumnPolicy(col).subscribe();
      expectRequest('POST', '/api/access/column-policies').flush({ id: 2 });
      api.updateColumnPolicy(2, col).subscribe();
      expectRequest('PUT', '/api/access/column-policies/2').flush(null);
      api.deleteColumnPolicy(2).subscribe();
      expectRequest('DELETE', '/api/access/column-policies/2').flush(null);
    });

    it('effective access', () => {
      api.effective(3, 21).subscribe();
      expectRequest('GET', '/api/access/effective?userId=3&tableId=21').flush({});
    });
  });

  describe('UsersApi', () => {
    it('list, create, roles, enabled, password', () => {
      const api = TestBed.inject(UsersApi);
      api.list().subscribe();
      expectRequest('GET', '/api/admin/users').flush([]);
      let id = 0;
      api.create({ username: 'a', password: 'p', roles: ['VIEWER'] }).subscribe((v) => (id = v));
      expectRequest('POST', '/api/admin/users').flush({ id: 4 });
      expect(id).toBe(4);
      api.setRoles(4, ['ANALYST']).subscribe();
      expect(expectRequest('PUT', '/api/admin/users/4/roles').request.body).toEqual({ roles: ['ANALYST'] });
      backend.match(() => true).forEach((r) => r.flush(null));
      api.setEnabled(4, false).subscribe();
      const enabled = expectRequest('PUT', '/api/admin/users/4/enabled');
      expect(enabled.request.body).toEqual({ enabled: false });
      enabled.flush(null);
      api.resetPassword(4, 'x').subscribe();
      expectRequest('PUT', '/api/admin/users/4/password').flush(null);
    });
  });

  describe('WorkspaceApi', () => {
    it('list, get, create, members, archive', () => {
      const api = TestBed.inject(WorkspaceApi);
      api.list().subscribe();
      expectRequest('GET', '/api/workspaces').flush([]);
      api.get(5).subscribe();
      expectRequest('GET', '/api/workspaces/5').flush({});
      let id = 0;
      api.create('Sales', null).subscribe((v) => (id = v));
      const create = expectRequest('POST', '/api/workspaces');
      expect(create.request.body).toEqual({ name: 'Sales', description: null });
      create.flush({ id: 6 });
      expect(id).toBe(6);
      api.setMember(6, 3, 'CONTRIBUTOR').subscribe();
      expect(expectRequest('PUT', '/api/workspaces/6/members/3').request.body).toEqual({ role: 'CONTRIBUTOR' });
      backend.match(() => true).forEach((r) => r.flush(null));
      api.removeMember(6, 3).subscribe();
      expectRequest('DELETE', '/api/workspaces/6/members/3').flush(null);
      api.archive(6).subscribe();
      expectRequest('DELETE', '/api/workspaces/6').flush(null);
    });
  });
});
