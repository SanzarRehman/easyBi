import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SILENT_ERRORS } from '../http/api-error';
import { GlossaryApi } from './glossary-api.service';

describe('GlossaryApi', () => {
  let api: GlossaryApi;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(GlossaryApi);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  function expectRequest(method: string, url: string): TestRequest {
    return backend.expectOne((r) => r.method === method && r.urlWithParams === url);
  }

  it('reads domains, terms, one term, versions and the reverse lookup silently', () => {
    api.domains().subscribe();
    api.terms().subscribe();
    api.terms({ status: 'APPROVED', domainId: 3, q: '  rev ', page: 2, size: 50 }).subscribe();
    api.terms({ mappedType: 'DATASET_FIELD', mappedId: 4, mappedField: 'amount' }).subscribe();
    api.term(7).subscribe();
    api.versions(7).subscribe();
    api.termsFor('TABLE', 85).subscribe();
    api.termsFor('DATASET_FIELD', 4, 'amount').subscribe();
    for (const url of [
      '/api/glossary/domains',
      '/api/glossary/terms?page=0&size=20',
      '/api/glossary/terms?status=APPROVED&domainId=3&q=rev&page=2&size=50',
      '/api/glossary/terms?mappedType=DATASET_FIELD&mappedId=4&mappedField=amount&page=0&size=20',
      '/api/glossary/terms/7',
      '/api/glossary/terms/7/versions',
      '/api/glossary/mappings?type=TABLE&id=85',
      '/api/glossary/mappings?type=DATASET_FIELD&id=4&field=amount',
    ]) {
      const req = expectRequest('GET', url);
      expect(req.request.context.get(SILENT_ERRORS)).withContext(url).toBeTrue();
      req.flush([]);
    }
  });

  it('writes domains; toasts unless silent', () => {
    api.createDomain({ name: 'Finance' }).subscribe();
    const create = expectRequest('POST', '/api/glossary/domains');
    expect(create.request.body).toEqual({ name: 'Finance' });
    expect(create.request.context.get(SILENT_ERRORS)).toBeFalse();
    create.flush({});

    api.updateDomain(3, { name: 'Money', parentId: 1 }, { silent: true }).subscribe();
    const update = expectRequest('PUT', '/api/glossary/domains/3');
    expect(update.request.body).toEqual({ name: 'Money', parentId: 1 });
    expect(update.request.context.get(SILENT_ERRORS)).toBeTrue();
    update.flush({});

    api.deleteDomain(3).subscribe();
    expectRequest('DELETE', '/api/glossary/domains/3').flush(null);
  });

  it('creates, edits, deletes terms and discards a revision', () => {
    api.createTerm({ name: 'Revenue', definition: 'Money in', synonyms: ['Sales'] }, { silent: true }).subscribe();
    expect(expectRequest('POST', '/api/glossary/terms').request.body).toEqual({ name: 'Revenue', definition: 'Money in', synonyms: ['Sales'] });

    api.updateTerm(7, { name: 'Revenue', definition: 'x', expectedVersion: 4 }).subscribe();
    expect(expectRequest('PUT', '/api/glossary/terms/7').request.body).toEqual({ name: 'Revenue', definition: 'x', expectedVersion: 4 });

    api.deleteTerm(7).subscribe();
    expectRequest('DELETE', '/api/glossary/terms/7').flush(null);
    api.discardRevision(7).subscribe();
    expectRequest('DELETE', '/api/glossary/terms/7/revision').flush({});
    backend.match(() => true).forEach((r) => r.flush({}));
  });

  it('posts workflow actions with their bodies', () => {
    api.submit(7).subscribe();
    api.approve(7, 'ok').subscribe();
    api.reject(7, 'too vague').subscribe();
    api.deprecate(7, 9, 'merged').subscribe();
    api.deprecate(8, null).subscribe();
    api.restore(7).subscribe();
    const bodies: [string, unknown][] = [
      ['/api/glossary/terms/7/submit', { comment: null }],
      ['/api/glossary/terms/7/approve', { comment: 'ok' }],
      ['/api/glossary/terms/7/reject', { comment: 'too vague' }],
      ['/api/glossary/terms/7/deprecate', { replacementTermId: 9, comment: 'merged' }],
      ['/api/glossary/terms/8/deprecate', { replacementTermId: null, comment: null }],
      ['/api/glossary/terms/7/restore', { comment: null }],
    ];
    for (const [url, body] of bodies) {
      const req = expectRequest('POST', url);
      expect(req.request.body).withContext(url).toEqual(body);
      expect(req.request.context.get(SILENT_ERRORS)).toBeFalse();
      req.flush({});
    }
  });

  it('adds and removes synonyms and mappings', () => {
    api.addSynonym(7, 'Turnover').subscribe();
    expect(expectRequest('POST', '/api/glossary/terms/7/synonyms').request.body).toEqual({ synonym: 'Turnover' });
    api.removeSynonym(7, 2).subscribe();
    expectRequest('DELETE', '/api/glossary/terms/7/synonyms/2');
    api.addMapping(7, { targetType: 'COLUMN', targetId: 11 }).subscribe();
    expect(expectRequest('POST', '/api/glossary/terms/7/mappings').request.body).toEqual({ targetType: 'COLUMN', targetId: 11 });
    api.removeMapping(7, 5).subscribe();
    expectRequest('DELETE', '/api/glossary/terms/7/mappings/5');
    backend.match(() => true).forEach((r) => r.flush({}));
  });

  it('asks for an AI draft silently, without a body', () => {
    api.aiDraft(7).subscribe();
    const req = expectRequest('POST', '/api/glossary/terms/7/ai-draft');
    expect(req.request.body).toBeNull();
    expect(req.request.context.get(SILENT_ERRORS)).toBeTrue();
    req.flush({});
  });

  it('reads and writes the ontology of a term', () => {
    api.ontology(7).subscribe();
    expect(expectRequest('GET', '/api/glossary/terms/7/ontology').request.context.get(SILENT_ERRORS)).toBeTrue();
    const rule = { kind: 'METRIC' as const, tableId: 3, expression: 'sum([total])', filter: null, unit: 'USD' };
    api.saveRule(7, rule, { silent: true }).subscribe();
    const put = expectRequest('PUT', '/api/glossary/terms/7/rule');
    expect(put.request.body).toEqual(rule);
    expect(put.request.context.get(SILENT_ERRORS)).toBeTrue();
    api.deleteRule(7).subscribe();
    expectRequest('DELETE', '/api/glossary/terms/7/rule');
    api.checkRule(rule).subscribe();
    const check = expectRequest('POST', '/api/glossary/rules/check');
    expect(check.request.body).toEqual(rule);
    expect(check.request.context.get(SILENT_ERRORS)).toBeTrue();
    api.relate(7, 9, 'HAS').subscribe();
    expect(expectRequest('POST', '/api/glossary/terms/7/relations').request.body).toEqual({ toTermId: 9, relation: 'HAS' });
    api.unrelate(4).subscribe();
    expectRequest('DELETE', '/api/glossary/relations/4');
    backend.match(() => true).forEach((r) => r.flush({}));
  });
});
