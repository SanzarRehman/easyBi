import { HttpEventType, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { MetadataIoApi, fileNameFrom } from './metadata-io-api.service';
import { DownloadedFile, ImportEvent } from './metadata-io-models';

describe('fileNameFrom', () => {
  it('reads plain, quoted and extended file names', () => {
    expect(fileNameFrom('attachment; filename="glossary.xlsx"', 'x')).toBe('glossary.xlsx');
    expect(fileNameFrom('attachment; filename=relationships.csv', 'x')).toBe('relationships.csv');
    expect(fileNameFrom(`attachment; filename="a.json"; filename*=UTF-8''caf%C3%A9%20bundle.json`, 'x')).toBe('café bundle.json');
  });

  it('falls back when the header is missing, empty or broken, and never keeps path separators', () => {
    expect(fileNameFrom(null, 'glossary.csv')).toBe('glossary.csv');
    expect(fileNameFrom('attachment', 'glossary.csv')).toBe('glossary.csv');
    expect(fileNameFrom('attachment; filename=""', 'f.csv')).toBe('f.csv');
    expect(fileNameFrom(`attachment; filename*=UTF-8''%E0%A4%A; filename="ok.csv"`, 'f.csv')).toBe('ok.csv');
    expect(fileNameFrom('attachment; filename="../../etc/passwd"', 'f')).toBe('.._.._etc_passwd');
  });
});

describe('MetadataIoApi', () => {
  let api: MetadataIoApi;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(MetadataIoApi);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  it('downloads exports as blobs with the server file name, silently', () => {
    const files: DownloadedFile[] = [];
    api.exportGlossary('xlsx').subscribe((f) => files.push(f));
    api.exportCatalog('sales_db', 'public').subscribe((f) => files.push(f));
    api.exportCatalog('sales_db').subscribe((f) => files.push(f));
    api.exportRelationships({ connection: 'sales_db', schema: null, state: 'ALL' }).subscribe((f) => files.push(f));
    api.exportRelationships().subscribe((f) => files.push(f));
    api.exportBundle({ sections: ['GLOSSARY', 'WORKSPACES'], workspaces: ['sales', 'finance'], includeMembers: true }).subscribe((f) => files.push(f));
    api.exportBundle({ sections: ['GLOSSARY'], workspaces: [], includeMembers: false }).subscribe((f) => files.push(f));

    const glossary = expectRequest('GET', '/api/metadata/glossary/export?format=xlsx');
    expect(glossary.request.responseType).toBe('blob');
    expect(glossary.request.context.get(SILENT_ERRORS)).toBeTrue();
    glossary.flush(new Blob(['x']), { headers: { 'Content-Disposition': 'attachment; filename="glossary-2026-12-11.xlsx"' } });
    expectRequest('GET', '/api/metadata/catalog/export?connection=sales_db&schema=public').flush(new Blob(['x']));
    expectRequest('GET', '/api/metadata/catalog/export?connection=sales_db').flush(new Blob(['x']));
    expectRequest('GET', '/api/metadata/relationships/export?connection=sales_db&state=ALL').flush(new Blob(['x']));
    expectRequest('GET', '/api/metadata/relationships/export').flush(new Blob(['x']));
    expectRequest('GET', '/api/metadata/bundle/export?sections=GLOSSARY,WORKSPACES&workspaces=sales,finance&includeMembers=true').flush(new Blob(['x']));
    expectRequest('GET', '/api/metadata/bundle/export?sections=GLOSSARY&includeMembers=false').flush(null);

    expect(files.map((f) => f.fileName)).toEqual([
      'glossary-2026-12-11.xlsx',
      'catalog.xlsx',
      'catalog.xlsx',
      'relationships.csv',
      'relationships.csv',
      'easybi-bundle.json',
      'easybi-bundle.json',
    ]);
    expect(files[6].blob).toEqual(jasmine.any(Blob));
  });

  it('uploads an import as multipart with the options of its artifact, reporting progress and the job', () => {
    const events: ImportEvent[] = [];
    const file = new File(['a'], 'glossary.csv');
    api.import('GLOSSARY', file, { mode: 'DRY_RUN', asApproved: true }).subscribe((e) => events.push(e));
    const req = expectRequest('POST', '/api/metadata/glossary/import?mode=DRY_RUN&skipErrors=false&asApproved=true');
    expect(req.request.body).toEqual(jasmine.any(FormData));
    expect((req.request.body as FormData).get('file')).toEqual(jasmine.any(File));
    expect(req.request.reportProgress).toBeTrue();
    expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
    req.event({ type: HttpEventType.Sent });
    req.event({ type: HttpEventType.UploadProgress, loaded: 5, total: 10 });
    req.event({ type: HttpEventType.UploadProgress, loaded: 5 });
    req.flush({ id: 3 });
    expect(events).toEqual([
      { kind: 'progress', loaded: 5, total: 10 },
      { kind: 'progress', loaded: 5, total: null },
      { kind: 'done', job: jasmine.objectContaining({ id: 3 }) },
    ]);

    api.import('BUNDLE', new File(['{}'], 'b.json'), { mode: 'APPLY', includeMembers: true, skipErrors: true }).subscribe();
    expectRequest('POST', '/api/metadata/bundle/import?mode=APPLY&skipErrors=true&asApproved=false&includeMembers=true').flush({ id: 4 });
    api.import('CATALOG', new File(['x'], 'c.xlsx'), { mode: 'APPLY', asApproved: true, includeMembers: true }).subscribe();
    expectRequest('POST', '/api/metadata/catalog/import?mode=APPLY&skipErrors=false').flush({ id: 5 });
    api.import('RELATIONSHIPS', new File(['x'], 'r.csv'), { mode: 'DRY_RUN' }).subscribe();
    expectRequest('POST', '/api/metadata/relationships/import?mode=DRY_RUN&skipErrors=false').flush({ id: 6 });
    api.import('KNOWLEDGE', new File(['{}'], 'k.json'), { mode: 'DRY_RUN', connection: ' copy_db ' }).subscribe();
    expectRequest('POST', '/api/metadata/knowledge/import?mode=DRY_RUN&skipErrors=false&connection=copy_db').flush({ id: 7 });
    api.import('KNOWLEDGE', new File(['{}'], 'k.json'), { mode: 'APPLY', connection: '  ' }).subscribe();
    expectRequest('POST', '/api/metadata/knowledge/import?mode=APPLY&skipErrors=false').flush({ id: 8 });
    api.import('GLOSSARY', new File(['x'], 'g.csv'), { mode: 'APPLY', connection: 'ignored' }).subscribe();
    expectRequest('POST', '/api/metadata/glossary/import?mode=APPLY&skipErrors=false&asApproved=false').flush({ id: 9 });
  });

  it('downloads a knowledge pack of a connection, optionally one schema', () => {
    const files: DownloadedFile[] = [];
    api.exportKnowledge('sales_db', 'sales').subscribe((f) => files.push(f));
    api.exportKnowledge('sales_db').subscribe((f) => files.push(f));
    const pack = expectRequest('GET', '/api/metadata/knowledge/export?connection=sales_db&schema=sales');
    expect(pack.request.responseType).toBe('blob');
    pack.flush(new Blob(['{}']), { headers: { 'Content-Disposition': 'attachment; filename="easybi-knowledge-sales_db-sales.json"' } });
    expectRequest('GET', '/api/metadata/knowledge/export?connection=sales_db').flush(new Blob(['{}']));
    expect(files.map((f) => f.fileName)).toEqual(['easybi-knowledge-sales_db-sales.json', 'easybi-knowledge.json']);
  });

  it('reads the history and one job silently', () => {
    api.imports().subscribe();
    api.imports({ artifact: 'CATALOG', page: 2, size: 50 }).subscribe();
    api.importJob(9).subscribe();
    api.limits().subscribe();
    for (const url of ['/api/metadata/imports?page=0&size=20', '/api/metadata/imports?artifact=CATALOG&page=2&size=50', '/api/metadata/imports/9', '/api/metadata/imports/limits']) {
      const req = expectRequest('GET', url);
      expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
      req.flush({});
    }
  });
});
