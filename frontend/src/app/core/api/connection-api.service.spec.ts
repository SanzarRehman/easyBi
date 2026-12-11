import { HttpEventType, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { ConnectionApi } from './connection-api.service';
import { UploadEvent } from './connection-models';

describe('ConnectionApi', () => {
  let api: ConnectionApi;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(ConnectionApi);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  it('reads types, the list and one connection silently', () => {
    api.types().subscribe();
    api.list().subscribe();
    api.get(7).subscribe();
    for (const url of ['/api/connections/types', '/api/connections', '/api/connections/7']) {
      const req = expectRequest('GET', url);
      expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
      req.flush([]);
    }
  });

  it('creates and updates with the body as given; writes toast unless silent', () => {
    api.create({ name: 'A', type: 'POSTGRESQL', config: { host: 'h' }, secrets: { password: 'p' } }).subscribe();
    const create = expectRequest('POST', '/api/connections');
    expect(create.request.body).toEqual({ name: 'A', type: 'POSTGRESQL', config: { host: 'h' }, secrets: { password: 'p' } });
    expect(create.request.context.get(SILENT_ERRORS)).toBeFalse();
    create.flush({});

    api.update(7, { name: 'B', clearSecrets: ['password'] }, { silent: true }).subscribe();
    const update = expectRequest('PUT', '/api/connections/7');
    expect(update.request.body).toEqual({ name: 'B', clearSecrets: ['password'] });
    expect(update.request.context.get(SILENT_ERRORS)).toBeTrue();
    update.flush({});
  });

  it('deletes, with ?force=true only when forced', () => {
    api.delete(7).subscribe();
    expectRequest('DELETE', '/api/connections/7').flush(null);
    api.delete(7, true).subscribe();
    expectRequest('DELETE', '/api/connections/7?force=true').flush(null);
  });

  it('tests unsaved settings and saved connections silently (the screen shows the outcome)', () => {
    api.test({ type: 'MYSQL', config: {}, secrets: {}, connectionId: 3 }).subscribe();
    const unsaved = expectRequest('POST', '/api/connections/test');
    expect(unsaved.request.body.connectionId).toBe(3);
    expect(unsaved.request.context.get(SILENT_ERRORS)).toBeTrue();
    unsaved.flush({ ok: true, millis: 5, serverVersion: 'x', message: null });

    api.testSaved(7).subscribe();
    expectRequest('POST', '/api/connections/7/test').flush({ ok: false, millis: 1, serverVersion: null, message: 'no' });
  });

  it('starts a scan and resolves to the job id', () => {
    let id: number | undefined;
    api.scan(7).subscribe((v) => (id = v));
    const req = expectRequest('POST', '/api/connections/7/scan');
    expect(req.request.body).toEqual({});
    req.flush({ id: 41 });
    expect(id).toBe(41);
    api.scan(7, 'FULL').subscribe();
    expect(expectRequest('POST', '/api/connections/7/scan').request.body).toEqual({ type: 'FULL' });
  });

  it('uploads a file as multipart "file" and reports progress, then the upload', () => {
    const events: UploadEvent[] = [];
    api.upload(8, new File(['a;b'], 'x.csv')).subscribe((e) => events.push(e));
    const req = expectRequest('POST', '/api/connections/8/files');
    expect(req.request.body instanceof FormData).toBeTrue();
    expect((req.request.body as FormData).get('file')).toEqual(jasmine.any(File));
    expect(req.request.reportProgress).toBeTrue();
    expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
    req.event({ type: HttpEventType.Sent });
    req.event({ type: HttpEventType.UploadProgress, loaded: 5, total: 10 });
    req.event({ type: HttpEventType.UploadProgress, loaded: 7 });
    req.flush({ uploadId: 'u' });
    expect(events).toEqual([
      { kind: 'progress', loaded: 5, total: 10 },
      { kind: 'progress', loaded: 7, total: null },
      { kind: 'done', upload: jasmine.objectContaining({ uploadId: 'u' }) },
    ]);
  });

  it('previews and imports files and API requests', () => {
    api.filePreview(8, 'u/1', { delimiter: ';' }).subscribe();
    expect(expectRequest('POST', '/api/connections/8/files/u%2F1/preview').request.body).toEqual({ options: { delimiter: ';' } });
    api.fileImport(8, 'u1', { tableName: 't', options: {}, columns: [] }).subscribe();
    expect(expectRequest('POST', '/api/connections/8/files/u1/import').request.body.tableName).toBe('t');
    api.apiPreview(9, { path: '/orders' }).subscribe();
    expect(expectRequest('POST', '/api/connections/9/api-preview').request.body).toEqual({ request: { path: '/orders' } });
    api.apiImport(9, { tableName: 'orders', request: {}, columns: [], schedule: null }).subscribe();
    expectRequest('POST', '/api/connections/9/api-import').flush({});
    backend.match(() => true).forEach((r) => r.flush({}));
  });

  it('reads and changes imported tables, schedules and runs', () => {
    api.tables(8).subscribe();
    expectRequest('GET', '/api/connections/8/tables').flush([]);
    api.table(8, 'my table').subscribe();
    expectRequest('GET', '/api/connections/8/tables/my%20table').flush({});
    api.deleteTable(8, 't').subscribe();
    expectRequest('DELETE', '/api/connections/8/tables/t').flush(null);
    api.deleteTable(8, 't', true).subscribe();
    expectRequest('DELETE', '/api/connections/8/tables/t?force=true').flush(null);
    api.refreshTable(8, 't').subscribe();
    expectRequest('POST', '/api/connections/8/tables/t/refresh').flush({});
    api.schedule(8, 't').subscribe();
    expectRequest('GET', '/api/connections/8/tables/t/schedule').flush({});
    api.setSchedule(8, 't', { frequency: 'DAILY', time: '06:00', day: null }).subscribe();
    expect(expectRequest('PUT', '/api/connections/8/tables/t/schedule').request.body.frequency).toBe('DAILY');
    api.runs(8).subscribe();
    expectRequest('GET', '/api/connections/8/runs?limit=50').flush([]);
    api.runs(8, { table: 't', limit: 5 }).subscribe();
    expectRequest('GET', '/api/connections/8/runs?table=t&limit=5').flush([]);
    api.run(8, 31).subscribe();
    expectRequest('GET', '/api/connections/8/runs/31').flush({});
    backend.match(() => true).forEach((r) => r.flush({}));
  });
});
