import { ComponentFixture, TestBed, discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { DocumentFact, KnowledgeDocument } from '@core/api/knowledge-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { DOCUMENT_POLL_MS, DocumentReviewComponent } from './document-review.component';
import { documentFact, knowledgeDocument } from './knowledge-fixtures';

const IMPACT = {
  tables: [
    { id: 5, name: 'invoice', known: true, facts: ['TABLE' as const] },
    { id: null, name: 'refund', known: false, facts: ['CHANGE' as const] },
  ],
  datasets: [{ uid: 'dataset:1', kind: 'Dataset', id: 1, name: 'Billing' }],
  reports: [],
  dashboards: [],
  terms: [{ id: 3, key: 'invoice', name: 'Invoice', status: 'APPROVED' }],
  truncated: true,
};

describe('DocumentReviewComponent', () => {
  let fixture: ComponentFixture<DocumentReviewComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['document', 'facts', 'readDocument', 'decideFact', 'decideFacts', 'excerpt', 'documentImpact']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
  });

  function render(doc: KnowledgeDocument, facts: DocumentFact[] = [], canRead = true, total = facts.length): void {
    api.document.and.returnValue(of(doc));
    api.facts.and.returnValue(of({ items: facts, page: 0, size: 50, total }));
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }],
    });
    fixture = TestBed.createComponent(DocumentReviewComponent);
    fixture.componentRef.setInput('documentId', 4);
    fixture.componentRef.setInput('canRead', canRead);
    settle();
    el = fixture.nativeElement;
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  const q = <T extends Element = HTMLElement>(sel: string) => el.querySelector(sel) as T | null;
  const qa = (sel: string) => Array.from(el.querySelectorAll<HTMLElement>(sel));
  const text = (sel: string) => q(sel)!.textContent!.replace(/\s+/g, ' ');

  it('shows the document, its reading and its facts with their quotes', fakeAsync(() => {
    render(knowledgeDocument({ factsDropped: 1 }), [
      documentFact(),
      documentFact({ id: 11, kind: 'COLUMN', page: null, chunk: 1, payload: { table: 'invoice', column: 'status', description: 'Paid or not' }, current: 'Old text' }),
    ]);
    expect(text('[data-test="document"]')).toContain('CR 42');
    expect(text('[data-test="read-status"]')).toContain('2 facts to review');
    expect(text('[data-test="read-status"]')).toContain('1 left out');
    expect(text('[data-test="read"]')).toContain('Read again');
    expect(api.facts).toHaveBeenCalledWith(4, { status: 'PENDING', kind: null, page: 0, size: 50 });
    const facts = qa('[data-test="fact"]');
    expect(facts[0].textContent).toContain('Invoice');
    expect(facts[0].textContent).toContain('Page 2');
    expect(facts[1].textContent).toContain('invoice.status');
    expect(facts[1].textContent).toContain('Part 2');
    expect(facts[1].textContent).toContain('Old text');
    expect(text('[data-test="approve-all"]')).toContain('Approve 2 without problems');
  }));

  it('lets only administrators read, and shows failures', fakeAsync(() => {
    render(knowledgeDocument({ readStatus: 'NEW', pending: 0, factsFound: 0 }), [], false);
    expect(q('[data-test="read"]')).toBeNull();
    expect(el.textContent).toContain('An administrator reads the document');
    expect(el.textContent).toContain('The document has not been read yet.');
    TestBed.resetTestingModule();
    render(knowledgeDocument({ readStatus: 'FAILED', readError: 'AI assistant is not configured' }));
    expect(text('[data-test="read-error"]')).toContain('not configured');
    TestBed.resetTestingModule();
    render(knowledgeDocument({ readError: 'One part timed out' }));
    expect(text('[data-test="read-warning"]')).toContain('timed out');
  }));

  it('reads with the AI and follows the reading until it ends', fakeAsync(() => {
    render(knowledgeDocument({ readStatus: 'NEW', pending: 0 }));
    expect(text('[data-test="read"]')).toContain('Read with AI');
    api.readDocument.and.returnValue(of(knowledgeDocument({ readStatus: 'RUNNING', readChunks: 0 })));
    api.document.and.returnValue(of(knowledgeDocument({ readStatus: 'RUNNING', readChunks: 1 })));
    q<HTMLButtonElement>('[data-test="read"]')!.click();
    settle();
    expect(q<HTMLButtonElement>('[data-test="read"]')!.disabled).toBeTrue();
    expect(q('[role="progressbar"]')).not.toBeNull();
    tick(DOCUMENT_POLL_MS);
    settle();
    expect(text('[data-test="read-status"]')).toContain('Reading: 1 of 2 parts');
    api.document.and.returnValue(of(knowledgeDocument({ pending: 5 })));
    const factCalls = api.facts.calls.count();
    tick(DOCUMENT_POLL_MS);
    settle();
    expect(text('[data-test="read-status"]')).toContain('5 facts to review');
    expect(api.facts.calls.count()).toBeGreaterThan(factCalls);
    expect(q('[role="progressbar"]')).toBeNull();
    discardPeriodicTasks();
  }));

  it('follows a document that is being read when it opens', fakeAsync(() => {
    render(knowledgeDocument({ readStatus: 'RUNNING', readChunks: 1 }));
    api.document.calls.reset();
    api.document.and.returnValue(of(knowledgeDocument()));
    tick(DOCUMENT_POLL_MS);
    settle();
    expect(api.document).toHaveBeenCalledWith(4);
    expect(text('[data-test="read-status"]')).toContain('2 facts to review');
  }));

  it('a read request that fails leaves the button usable', fakeAsync(() => {
    render(knowledgeDocument({ readStatus: 'NEW' }));
    api.readDocument.and.returnValue(throwError(() => new ApiError(503, 'off')));
    q<HTMLButtonElement>('[data-test="read"]')!.click();
    settle();
    expect(q<HTMLButtonElement>('[data-test="read"]')!.disabled).toBeFalse();
  }));

  it('approves, rejects and shows why a fact cannot be applied', fakeAsync(() => {
    const metric = documentFact({ id: 12, kind: 'METRIC', payload: { name: 'Revenue', table: 'invoice', expression: '[amount]' }, problem: 'Formula: a metric aggregates rows' });
    render(knowledgeDocument(), [documentFact(), metric]);
    const [term, bad] = qa('[data-test="fact"]');
    expect(bad.querySelector('[data-test="problem"]')!.textContent).toContain('aggregates rows');
    expect(bad.querySelector<HTMLButtonElement>('[data-test="approve"]')!.disabled).toBeTrue();
    expect(text('[data-test="approve-all"]')).toContain('Approve 1 without');

    api.decideFact.and.returnValue(of(documentFact({ status: 'APPROVED' })));
    term.querySelector<HTMLButtonElement>('[data-test="approve"]')!.click();
    settle();
    expect(api.decideFact).toHaveBeenCalledWith(10, 'APPROVE', null, null);
    expect(toast.success).toHaveBeenCalledWith('Approved: Invoice');
    expect(api.facts.calls.count()).toBeGreaterThan(1);

    api.decideFact.and.returnValue(throwError(() => new ApiError(409, 'A term named “Invoice” exists already')));
    qa('[data-test="fact"]')[0].querySelector<HTMLButtonElement>('[data-test="reject"]')!.click();
    settle();
    expect(api.decideFact).toHaveBeenCalledWith(10, 'REJECT', null, null);
    expect(qa('[data-test="fact"]')[0].querySelector('[data-test="problem"]')!.textContent).toContain('exists already');

    api.decideFact.and.returnValue(of(documentFact({ status: 'REJECTED' })));
    qa('[data-test="fact"]')[0].querySelector<HTMLButtonElement>('[data-test="reject"]')!.click();
    settle();
    expect(toast.success).toHaveBeenCalledWith('Rejected: Invoice');
    expect(qa('[data-test="fact"]')[0].querySelector('[data-test="problem"]')).toBeNull();
  }));

  it('edits a fact before approving it', fakeAsync(() => {
    const metric = documentFact({ id: 12, kind: 'METRIC', payload: { name: 'Revenue', table: 'invoice', expression: '[amount]' }, problem: 'Formula: no' });
    render(knowledgeDocument(), [metric]);
    q<HTMLButtonElement>('[data-test="edit"]')!.click();
    settle();
    const formula = q<HTMLTextAreaElement>('#fact-12-expression')!;
    expect(formula.value).toBe('[amount]');
    formula.value = 'SUM([amount])';
    formula.dispatchEvent(new Event('input'));
    const note = q<HTMLInputElement>('#fact-12-note')!;
    note.value = ' fixed ';
    note.dispatchEvent(new Event('input'));
    api.decideFact.and.returnValue(of(documentFact({ status: 'APPROVED' })));
    q<HTMLButtonElement>('[data-test="save-fact"]')!.click();
    settle();
    expect(api.decideFact).toHaveBeenCalledWith(12, 'APPROVE', { name: 'Revenue', table: 'invoice', expression: 'SUM([amount])' }, 'fixed');
    expect(q('[data-test="fact-form"]')).toBeNull();
  }));

  it('edits every kind of field, and cancels', fakeAsync(() => {
    render(knowledgeDocument(), [
      documentFact({ id: 13, kind: 'CHANGE', payload: { action: 'ADD', summary: 'Refunds', tables: ['refund'] } }),
      documentFact({ id: 14, kind: 'COLUMN', payload: { table: 't', column: 'c', description: 'd', values: [{ value: 'P', meaning: 'paid' }] } }),
    ]);
    qa('[data-test="edit"]')[0].click();
    settle();
    const action = q<HTMLSelectElement>('#fact-13-action')!;
    action.value = 'REMOVE';
    action.dispatchEvent(new Event('change'));
    const tables = q<HTMLInputElement>('#fact-13-tables')!;
    expect(tables.value).toBe('refund');
    el.querySelector<HTMLButtonElement>('[data-test="fact-form"] .eb-btn:not(.eb-btn--primary)')!.click();
    settle();
    expect(q('[data-test="fact-form"]')).toBeNull();
    qa('[data-test="edit"]')[1].click();
    settle();
    expect(q<HTMLTextAreaElement>('#fact-14-values')!.value).toBe('P = paid');
  }));

  it('approves every fact without problems at once', fakeAsync(() => {
    render(knowledgeDocument(), [documentFact(), documentFact({ id: 11, payload: { name: 'Bill', definition: 'x' } })]);
    api.decideFacts.and.returnValue(of({ done: 1, failed: [{ id: 11, error: 'A term named “Bill” exists already' }] }));
    q<HTMLButtonElement>('[data-test="approve-all"]')!.click();
    settle();
    expect(api.decideFacts).toHaveBeenCalledWith(4, [10, 11], 'APPROVE');
    expect(toast.success).toHaveBeenCalledWith('1 fact approved; 1 could not be applied.');
    expect(qa('[data-test="fact"]')[1].querySelector('[data-test="problem"]')!.textContent).toContain('exists already');
    api.decideFacts.and.returnValue(throwError(() => new ApiError(500, 'x')));
    q<HTMLButtonElement>('[data-test="approve-all"]')!.click();
    settle();
    expect(q<HTMLButtonElement>('[data-test="approve-all"]')!.disabled).toBeFalse();
    api.decideFacts.and.returnValue(of({ done: 2, failed: [] }));
    q<HTMLButtonElement>('[data-test="approve-all"]')!.click();
    settle();
    expect(toast.success).toHaveBeenCalledWith('2 facts approved.');
  }));

  it('shows the text around a quote, highlighted', fakeAsync(() => {
    render(knowledgeDocument(), [documentFact()]);
    api.excerpt.and.returnValue(throwError(() => new ApiError(404, 'gone')));
    q<HTMLButtonElement>('[data-test="context"]')!.click();
    settle();
    expect(el.textContent).toContain('The text could not be loaded.');
    api.excerpt.and.returnValue(of({ chunk: 0, page: 2, text: 'Intro. An invoice is a bill sent out.' }));
    q<HTMLButtonElement>('[data-test="context"]')!.click();
    settle();
    expect(api.excerpt).toHaveBeenCalledWith(4, 0);
    expect(q('[data-test="excerpt"] mark')!.textContent).toBe('An invoice is a bill');
    expect(text('[data-test="context"]')).toContain('Hide');
    q<HTMLButtonElement>('[data-test="context"]')!.click();
    settle();
    expect(q('[data-test="excerpt"]')).toBeNull();
  }));

  it('lists decided facts with where they went', fakeAsync(() => {
    render(knowledgeDocument(), [documentFact({ status: 'APPROVED', decidedBy: 'sam', decidedAt: '2026-12-12T09:00:00Z', appliedRef: 'term:7', note: 'ok' })]);
    const fact = q('[data-test="fact"]')!;
    expect(fact.textContent).toContain('Approved by sam');
    expect(fact.textContent).toContain('“ok”');
    expect(fact.querySelector('a')!.getAttribute('href')).toBe('/glossary/terms/7');
    expect(fact.querySelector('[data-test="approve"]')).toBeNull();
  }));

  it('filters by status and kind, and pages', fakeAsync(() => {
    render(knowledgeDocument(), [documentFact()], true, 120);
    qa('.seg .eb-btn').find((b) => b.textContent!.includes('All'))!.click();
    settle();
    expect(api.facts).toHaveBeenCalledWith(4, { status: null, kind: null, page: 0, size: 50 });
    const kind = q<HTMLSelectElement>('[data-test="fact-kind"]')!;
    kind.value = 'JOIN';
    kind.dispatchEvent(new Event('change'));
    settle();
    expect(api.facts).toHaveBeenCalledWith(4, { status: null, kind: 'JOIN', page: 0, size: 50 });
    expect(el.textContent).toContain('Page 1 of 3');
    q<HTMLButtonElement>('[data-test="next"]')!.click();
    settle();
    expect(api.facts).toHaveBeenCalledWith(4, { status: null, kind: 'JOIN', page: 1, size: 50 });
    q<HTMLButtonElement>('.pager .eb-btn')!.click();
    settle();
    expect(api.facts.calls.mostRecent().args[1]!.page).toBe(0);
    kind.value = '';
    kind.dispatchEvent(new Event('change'));
    settle();
    expect(api.facts.calls.mostRecent().args[1]!.kind).toBeNull();
  }));

  it('shows nothing to review, and load errors', fakeAsync(() => {
    render(knowledgeDocument({ pending: 0 }), []);
    expect(el.textContent).toContain('Nothing to review');
    TestBed.resetTestingModule();
    api.facts.and.returnValue(throwError(() => new ApiError(500, 'x')));
    api.document.and.returnValue(throwError(() => new ApiError(404, 'x')));
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }] });
    fixture = TestBed.createComponent(DocumentReviewComponent);
    fixture.componentRef.setInput('documentId', 4);
    settle();
    expect(fixture.nativeElement.textContent).toContain('Could not load the document');
  }));

  it('shows what a change request touches', fakeAsync(() => {
    render(knowledgeDocument(), []);
    expect(api.documentImpact).not.toHaveBeenCalled();
    api.documentImpact.and.returnValue(of(IMPACT));
    q<HTMLButtonElement>('[data-test="impact-toggle"]')!.click();
    settle();
    const impact = text('[data-test="impact"]');
    expect(impact).toContain('invoice');
    expect(impact).toContain('refund not in the catalog');
    expect(impact).toContain('Billing');
    expect(impact).toContain('Invoice');
    expect(impact).toContain('there may be more');
    expect(qa('[data-test="impact-table"]').length).toBe(2);
    q<HTMLButtonElement>('[data-test="impact-toggle"]')!.click();
    settle();
    expect(q('[data-test="impact"]')).toBeNull();

    api.documentImpact.and.returnValue(of({ ...IMPACT, tables: [] }));
    q<HTMLButtonElement>('[data-test="impact-toggle"]')!.click();
    settle();
    expect(text('[data-test="impact"]')).toContain('No facts name a table yet');
  }));
});
