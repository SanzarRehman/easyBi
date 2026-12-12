import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { KnowledgeApi } from './knowledge-api.service';

describe('KnowledgeApi', () => {
  let api: KnowledgeApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(KnowledgeApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads readiness, the inbox and column names with their filters', () => {
    api.readiness().subscribe();
    expect(http.expectOne('/api/knowledge/readiness').request.method).toBe('GET');
    api.readiness(3).subscribe();
    http.expectOne('/api/knowledge/readiness?schemaId=3').flush([]);

    api.inbox().subscribe();
    http.expectOne('/api/knowledge/inbox?type=DESCRIPTION&page=0&size=50').flush({ items: [] });
    api.inbox({ schemaId: 2, type: 'JOIN', page: 1, size: 10 }).subscribe();
    http.expectOne('/api/knowledge/inbox?schemaId=2&type=JOIN&page=1&size=10').flush({ items: [] });

    api.columnNames({ schemaId: 2, q: '  status ' }).subscribe();
    http.expectOne('/api/knowledge/column-names?schemaId=2&q=status&minTables=2&page=0&size=50').flush({ items: [] });
    api.columnNames({ schemaId: 2, q: ' ', minTables: 3, page: 2, size: 5 }).subscribe();
    http.expectOne('/api/knowledge/column-names?schemaId=2&minTables=3&page=2&size=5').flush({ items: [] });
  });

  it('sends decisions, column meanings, AI use and typed joins', () => {
    api.decide([{ type: 'JOIN', id: 4 }], 'APPROVE').subscribe();
    const decide = http.expectOne('/api/knowledge/inbox/decide');
    expect(decide.request.body).toEqual({ items: [{ type: 'JOIN', id: 4 }], decision: 'APPROVE' });
    decide.flush({ done: 1, failed: [] });

    api.applyName({ schemaId: 1, name: 'tenant_id', description: 'The tenant.' }).subscribe();
    const apply = http.expectOne('/api/knowledge/column-names/apply');
    expect(apply.request.method).toBe('POST');
    apply.flush({ columns: 3 });

    api.setAiUse(1, 'APPROVED_ONLY').subscribe();
    const use = http.expectOne('/api/knowledge/schemas/1/ai-use');
    expect(use.request.method).toBe('PUT');
    expect(use.request.body).toEqual({ aiUse: 'APPROVED_ONLY' });
    use.flush({});

    api.typeJoin({ schemaId: 1, text: 'a.x = b.y' }).subscribe();
    const join = http.expectOne('/api/knowledge/joins');
    expect(join.request.body).toEqual({ schemaId: 1, text: 'a.x = b.y' });
    join.flush({});
  });
  it('starts and reads join checks, and manages preferred paths', () => {
    api.startJoinCheck(2).subscribe();
    const start = http.expectOne('/api/knowledge/join-checks');
    expect(start.request.body).toEqual({ schemaId: 2 });
    start.flush({});
    api.joinChecks(2).subscribe();
    http.expectOne('/api/knowledge/join-checks?schemaId=2&limit=5').flush([]);
    api.joinCheck(7).subscribe();
    http.expectOne('/api/knowledge/join-checks/7').flush({});
    api.joinAmbiguities(2).subscribe();
    http.expectOne('/api/knowledge/join-ambiguities?schemaId=2').flush([]);
    api.joinPreferences().subscribe();
    http.expectOne('/api/knowledge/join-preferences').flush([]);
    api.prefer([3, 4]).subscribe();
    const prefer = http.expectOne('/api/knowledge/join-preferences');
    expect(prefer.request.body).toEqual({ relationshipIds: [3, 4], note: null });
    prefer.flush({});
    api.removePreference(9).subscribe();
    expect(http.expectOne('/api/knowledge/join-preferences/9').request.method).toBe('DELETE');
  });

  it('uploads, lists, reads and deletes documents', () => {
    api.documents().subscribe();
    http.expectOne('/api/knowledge/documents').flush([]);
    api.documents(3).subscribe();
    http.expectOne('/api/knowledge/documents?schemaId=3').flush([]);
    api.document(4).subscribe();
    http.expectOne('/api/knowledge/documents/4').flush({});

    const file = new File(['text'], 'cr.md');
    api.uploadDocument(3, file, '  CR 42 ', 'CR').subscribe();
    const upload = http.expectOne('/api/knowledge/documents');
    const body = upload.request.body as FormData;
    expect(body.get('file')).toEqual(jasmine.any(File));
    expect(body.get('schemaId')).toBe('3');
    expect(body.get('kind')).toBe('CR');
    expect(body.get('title')).toBe('CR 42');
    expect(upload.request.context.get(SILENT_ERRORS)).toBeTrue();
    upload.flush({});
    api.uploadDocument(3, file, null, 'SPEC').subscribe();
    const untitled = http.expectOne('/api/knowledge/documents');
    expect((untitled.request.body as FormData).has('title')).toBeFalse();
    untitled.flush({});

    api.readDocument(4).subscribe();
    expect(http.expectOne('/api/knowledge/documents/4/read').request.method).toBe('POST');
    api.deleteDocument(4).subscribe();
    expect(http.expectOne('/api/knowledge/documents/4').request.method).toBe('DELETE');
  });

  it('lists, explains and decides facts', () => {
    api.facts(4).subscribe();
    http.expectOne('/api/knowledge/documents/4/facts?page=0&size=50').flush({ items: [] });
    api.facts(4, { status: 'PENDING', kind: 'TERM', page: 2, size: 10 }).subscribe();
    http.expectOne('/api/knowledge/documents/4/facts?status=PENDING&kind=TERM&page=2&size=10').flush({ items: [] });
    api.excerpt(4, 2).subscribe();
    http.expectOne('/api/knowledge/documents/4/excerpts/2').flush({});
    api.documentImpact(4).subscribe();
    http.expectOne('/api/knowledge/documents/4/impact').flush({});

    api.decideFact(7, 'APPROVE', { name: 'x' }, 'ok').subscribe();
    const decide = http.expectOne('/api/knowledge/facts/7/decision');
    expect(decide.request.body).toEqual({ decision: 'APPROVE', payload: { name: 'x' }, note: 'ok' });
    expect(decide.request.context.get(SILENT_ERRORS)).toBeTrue();
    decide.flush({});
    api.decideFact(7, 'REJECT').subscribe();
    expect(http.expectOne('/api/knowledge/facts/7/decision').request.body).toEqual({ decision: 'REJECT', payload: null, note: null });
    api.decideFacts(4, [1, 2], 'APPROVE').subscribe();
    expect(http.expectOne('/api/knowledge/documents/4/facts/decide').request.body).toEqual({ ids: [1, 2], decision: 'APPROVE' });
  });

  it('lists changes, marks them handled and prepares a schema', () => {
    api.changes().subscribe();
    http.expectOne('/api/knowledge/changes?limit=50').flush([]);
    api.changes(3, 'OPEN', 10).subscribe();
    http.expectOne('/api/knowledge/changes?schemaId=3&status=OPEN&limit=10').flush([]);
    api.markChangeHandled(5).subscribe();
    expect(http.expectOne('/api/knowledge/changes/5/handled').request.method).toBe('POST');
    api.prepare(3).subscribe();
    const prepare = http.expectOne('/api/knowledge/schemas/3/prepare');
    expect(prepare.request.body).toEqual({});
    prepare.flush({});
    api.prepare(3, { checkJoins: false }).subscribe();
    expect(http.expectOne('/api/knowledge/schemas/3/prepare').request.body).toEqual({ checkJoins: false });
  });

  it('lists and reviews ratings and manages examples', () => {
    api.feedback().subscribe();
    http.expectOne('/api/knowledge/feedback?page=0&size=25').flush({ items: [] });
    api.feedback({ status: 'NEW', rating: 'DOWN', workspaceId: 2, page: 1, size: 10 }).subscribe();
    http.expectOne('/api/knowledge/feedback?status=NEW&rating=DOWN&workspaceId=2&page=1&size=10').flush({ items: [] });
    api.reviewFeedback(3).subscribe();
    expect(http.expectOne('/api/knowledge/feedback/3/review').request.body).toEqual({ note: null });
    api.promoteFeedback(3, { note: 'n' }).subscribe();
    const promote = http.expectOne('/api/knowledge/feedback/3/example');
    expect(promote.request.body).toEqual({ note: 'n' });
    expect(promote.request.context.get(SILENT_ERRORS)).toBeTrue();
    promote.flush({});

    api.examples().subscribe();
    http.expectOne('/api/knowledge/examples?page=0&size=25').flush({ items: [] });
    api.examples({ workspaceId: 2, status: 'ACTIVE', q: ' rev ', page: 1, size: 5 }).subscribe();
    http.expectOne('/api/knowledge/examples?workspaceId=2&status=ACTIVE&q=rev&page=1&size=5').flush({ items: [] });
    api.updateExample(4, { status: 'RETIRED' }).subscribe();
    const update = http.expectOne('/api/knowledge/examples/4');
    expect(update.request.method).toBe('PATCH');
    expect(update.request.context.get(SILENT_ERRORS)).toBeTrue();
    update.flush({});
    api.deleteExample(4).subscribe();
    expect(http.expectOne('/api/knowledge/examples/4').request.method).toBe('DELETE');
  });
});
