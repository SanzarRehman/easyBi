import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { DownloadedFile } from './delivery-models';
import { ExportApi, fileNameOf } from './export-api.service';
import { MailApi } from './mail-api.service';
import { SubscriptionApi } from './subscription-api.service';

describe('delivery API services', () => {
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  describe('fileNameOf', () => {
    it('prefers the UTF-8 name, then the plain one', () => {
      expect(fileNameOf(`attachment; filename="x.xlsx"; filename*=UTF-8''Sales%20%E2%80%93%20EU.xlsx`)).toBe('Sales – EU.xlsx');
      expect(fileNameOf('attachment; filename="sales.xlsx"')).toBe('sales.xlsx');
      expect(fileNameOf('attachment; filename=plain.xlsx')).toBe('plain.xlsx');
      expect(fileNameOf(`attachment; filename*=UTF-8''%E0%A4%A; filename="fallback.xlsx"`)).toBe('fallback.xlsx');
      expect(fileNameOf('attachment')).toBeNull();
      expect(fileNameOf(null)).toBeNull();
    });
  });

  describe('ExportApi', () => {
    let api: ExportApi;
    beforeEach(() => (api = TestBed.inject(ExportApi)));

    it('posts the report run request and returns the file with its name', () => {
      let file: DownloadedFile | undefined;
      api.reportXlsx(4, { filters: [{ field: 'region', operator: 'EQ', values: ['NORTH'] }] }).subscribe((f) => (file = f));
      const req = expectRequest('POST', '/api/reports/4/export.xlsx');
      expect(req.request.responseType).toBe('blob');
      expect(req.request.body.filters[0].field).toBe('region');
      expect(req.request.context.get(SILENT_ERRORS)).toBeFalse();
      req.flush(new Blob(['xlsx']), { headers: { 'Content-Disposition': 'attachment; filename="balances.xlsx"' } });
      expect(file!.fileName).toBe('balances.xlsx');
      expect(file!.blob.size).toBe(4);
    });

    it('posts a dashboard export with the tile and falls back to a default name', () => {
      let file: DownloadedFile | undefined;
      api.dashboardXlsx(9, { tileId: 't1', crossFilters: [] }).subscribe((f) => (file = f));
      const req = expectRequest('POST', '/api/dashboards/9/export.xlsx');
      expect(req.request.body.tileId).toBe('t1');
      req.flush(new Blob(['x']));
      expect(file!.fileName).toBe('dashboard.xlsx');
    });

    it('defaults to an empty request', () => {
      api.reportXlsx(1).subscribe();
      expect(expectRequest('POST', '/api/reports/1/export.xlsx').request.body).toEqual({});
    });
  });

  describe('MailApi', () => {
    let api: MailApi;
    beforeEach(() => (api = TestBed.inject(MailApi)));

    it('reads the status and the settings silently', () => {
      api.status().subscribe();
      const status = expectRequest('GET', '/api/mail/status');
      expect(status.request.context.get(SILENT_ERRORS)).toBeTrue();
      status.flush({ enabled: true });
      api.get().subscribe();
      expectRequest('GET', '/api/admin/mail/settings').flush({});
    });

    it('saves, resets and tests with the errors shown by the page', () => {
      api.save({ host: 'smtp.example.com' }).subscribe();
      const save = expectRequest('PUT', '/api/admin/mail/settings');
      expect(save.request.body).toEqual({ host: 'smtp.example.com' });
      expect(save.request.context.get(SILENT_ERRORS)).toBeTrue();
      save.flush({});
      api.reset().subscribe();
      expectRequest('POST', '/api/admin/mail/settings/reset').flush({});
      api.test().subscribe();
      expectRequest('POST', '/api/admin/mail/settings/test').flush({ ok: true });
    });

    it("sets and clears a user's address", () => {
      api.setUserEmail(5, 'ana@example.com').subscribe();
      expect(expectRequest('PUT', '/api/admin/users/5/email').request.body).toEqual({ email: 'ana@example.com' });
      api.setUserEmail(5, null, { silent: true }).subscribe();
      const clear = expectRequest('PUT', '/api/admin/users/5/email');
      expect(clear.request.body).toEqual({ email: null });
      expect(clear.request.context.get(SILENT_ERRORS)).toBeTrue();
    });
  });

  describe('SubscriptionApi', () => {
    let api: SubscriptionApi;
    beforeEach(() => (api = TestBed.inject(SubscriptionApi)));

    it('lists, creates, updates and deletes', () => {
      api.list().subscribe();
      expectRequest('GET', '/api/subscriptions').flush([]);
      const request = { itemType: 'REPORT' as const, itemId: 3, schedule: { frequency: 'DAILY' as const, time: '08:00' } };
      api.create(request).subscribe();
      expect(expectRequest('POST', '/api/subscriptions').request.body).toEqual(request);
      api.update(7, request).subscribe();
      expectRequest('PUT', '/api/subscriptions/7').flush({});
      api.delete(7).subscribe();
      expectRequest('DELETE', '/api/subscriptions/7').flush(null);
    });

    it('pauses, resumes, unsubscribes, sends now and reads runs', () => {
      api.setEnabled(7, false).subscribe();
      expectRequest('POST', '/api/subscriptions/7/pause').flush({});
      api.setEnabled(7, true).subscribe();
      expectRequest('POST', '/api/subscriptions/7/resume').flush({});
      api.unsubscribe(7).subscribe();
      expectRequest('DELETE', '/api/subscriptions/7/recipients/me').flush(null);
      api.sendNow(7).subscribe();
      expectRequest('POST', '/api/subscriptions/7/send').flush({});
      api.runs(7).subscribe();
      const runs = expectRequest('GET', '/api/subscriptions/7/runs?limit=20');
      expect(runs.request.context.get(SILENT_ERRORS)).toBeTrue();
      runs.flush([]);
    });
  });
});
