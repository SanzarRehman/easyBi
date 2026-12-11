import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { UsersApi } from '@core/api/users-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { DOMAINS, fakeAuth, term } from '../testing/glossary-fixtures';
import { TermDialogComponent, TermDialogData } from './term-dialog.component';
import { aiDraftMessage, isStaleVersion, parseSynonyms } from './term-form';

describe('term-form', () => {
  it('parses synonyms from lines and commas, without blanks or repeats', () => {
    expect(parseSynonyms(' Sales, turnover\n\nsales ,Income ')).toEqual(['Sales', 'turnover', 'Income']);
    expect(parseSynonyms('')).toEqual([]);
  });

  it('recognises a stale-version conflict', () => {
    const stale = new ApiError(409, 'x', { status: 409, detail: 'The term was changed by someone else (now version 5)' } as never);
    expect(isStaleVersion(stale)).toBeTrue();
    expect(isStaleVersion(new ApiError(409, 'Another term is already named X'))).toBeFalse();
    expect(isStaleVersion(new ApiError(400, 'version'))).toBeFalse();
    expect(isStaleVersion(new Error('version'))).toBeFalse();
  });

  it('explains AI drafting being off, and other AI failures', () => {
    expect(aiDraftMessage(new ApiError(503, 'off', { status: 503, detail: 'AI is not configured' } as never))).toContain('AI drafting is turned off');
    expect(aiDraftMessage(new ApiError(503, 'busy', { status: 503, detail: 'Provider busy (rate limited)' } as never))).toContain('busy');
    expect(aiDraftMessage(new ApiError(429, 'x'))).toContain('too many AI requests');
  });
});

describe('TermDialogComponent', () => {
  let fixture: ComponentFixture<TermDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<GlossaryApi>;
  let ref: { close: jasmine.Spy };

  function render(data: TermDialogData): void {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['createTerm', 'updateTerm', 'aiDraft', 'addSynonym']);
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: GlossaryApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
        { provide: AuthService, useValue: fakeAuth(['DATA_STEWARD']) },
        { provide: UsersApi, useValue: { list: () => of([]), directory: () => of([]) } },
      ],
    });
    fixture = TestBed.createComponent(TermDialogComponent);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  function set(selector: string, value: string, event = 'input'): void {
    const input = el.querySelector<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }
  const submit = () => {
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };
  const alert = () => el.querySelector('[role="alert"]')?.textContent ?? '';

  it('creates a draft with key, synonyms and the chosen domain', fakeAsync(() => {
    render({ domains: DOMAINS, domainId: 2 });
    expect(el.querySelector('h2')!.textContent).toBe('New term');
    expect(el.querySelector('[data-test="ai-draft"]')).toBeNull();
    expect(el.textContent).toContain('“Draft definition with AI” is available when editing');
    expect(el.querySelector<HTMLSelectElement>('#term-domain')!.value).toBe('2');
    submit();
    expect(alert()).toContain('Give the term a name.');
    set('#term-name', 'Revenue');
    submit();
    expect(alert()).toContain('Write a definition.');
    set('#term-definition', 'Money in.');
    set('#term-key', 'rev');
    set('#term-synonyms', 'Sales, Income');
    set('#term-comment', 'first');
    el.querySelector<HTMLInputElement>('.eb-check input')!.click();
    set('#term-domain', '', 'change');
    const saved = term({ id: 9, status: 'DRAFT' });
    api.createTerm.and.returnValue(of(saved));
    submit();
    expect(api.createTerm).toHaveBeenCalledWith(
      { name: 'Revenue', definition: 'Money in.', domainId: null, ownerId: null, certified: true, comment: 'first', key: 'rev', synonyms: ['Sales', 'Income'] },
      { silent: true },
    );
    expect(ref.close).toHaveBeenCalledWith(saved);
    flush();
  }));

  it('edits a draft with expectedVersion and explains a stale version clearly', fakeAsync(() => {
    render({ domains: DOMAINS, term: term({ status: 'DRAFT', version: 4 }) });
    expect(el.querySelector('h2')!.textContent).toContain('Edit “Net revenue”');
    expect(el.querySelector('[data-test="revision-note"]')).toBeNull();
    expect(el.querySelector('#term-key')).toBeNull();
    expect(el.textContent).toContain('Currently Sam Steward');
    api.updateTerm.and.returnValue(throwError(() => new ApiError(409, 'stale', { status: 409, detail: 'The term was changed by someone else (now version 5)' } as never)));
    submit();
    expect(api.updateTerm).toHaveBeenCalledWith(
      7,
      { name: 'Net revenue', definition: 'Revenue after returns and discounts.', domainId: 2, ownerId: 4, certified: true, comment: null, expectedVersion: 4 },
      { silent: true },
    );
    expect(el.querySelector('[data-test="stale"]')!.textContent).toContain('Someone else changed this term');
    expect(el.querySelector<HTMLButtonElement>('button[type="submit"]')!.disabled).toBeTrue();
    flush();
  }));

  it('shows other save errors as the server says them', fakeAsync(() => {
    render({ domains: DOMAINS, term: term({ status: 'DRAFT' }) });
    api.updateTerm.and.returnValue(throwError(() => new ApiError(409, 'Another term is already named Net revenue')));
    submit();
    expect(el.querySelector('[data-test="error"]')!.textContent).toContain('Another term is already named Net revenue');
    flush();
  }));

  it('starts an approved term from its pending revision and saves a revision', fakeAsync(() => {
    const t = term({
      pendingRevision: { name: 'Net revenue (new)', definition: 'Pending text', domain: null, owner: null, certified: false, status: 'DRAFT', updatedBy: 'sam', updatedAt: null },
    });
    render({ domains: DOMAINS, term: t });
    expect(el.querySelector('[data-test="revision-note"]')).not.toBeNull();
    expect(el.querySelector<HTMLInputElement>('#term-name')!.value).toBe('Net revenue (new)');
    expect(el.querySelector<HTMLTextAreaElement>('#term-definition')!.value).toBe('Pending text');
    expect(el.querySelector<HTMLInputElement>('.eb-check input')!.checked).toBeFalse();
    expect(el.querySelector('button[type="submit"]')!.textContent).toContain('Save revision');
    flush();
  }));

  it('fills the definition from an AI draft without saving, and adds picked synonyms after the save', fakeAsync(() => {
    const t = term({ status: 'DRAFT' });
    render({ domains: DOMAINS, term: t });
    api.aiDraft.and.returnValue(of({ termId: 7, definition: 'AI text', synonyms: ['Turnover', 'Gross take', 'Sales'], model: 'm1' }));
    el.querySelector<HTMLButtonElement>('[data-test="ai-draft"]')!.click();
    fixture.detectChanges();
    expect(api.updateTerm).not.toHaveBeenCalled();
    expect(el.querySelector<HTMLTextAreaElement>('#term-definition')!.value).toBe('AI text');
    expect(el.textContent).toContain('Drafted by AI (m1)');
    const suggestions = Array.from(el.querySelectorAll<HTMLButtonElement>('.suggest button'));
    expect(suggestions.map((b) => b.textContent!.trim())).toEqual(['Gross take', 'Sales']);
    suggestions[0].click();
    suggestions[1].click();
    suggestions[1].click();
    fixture.detectChanges();
    const saved = term({ status: 'DRAFT', definition: 'AI text' });
    api.updateTerm.and.returnValue(of(saved));
    const withSynonym = term({ synonyms: [{ id: 3, synonym: 'Gross take' }] });
    api.addSynonym.and.returnValue(of(withSynonym));
    submit();
    expect(api.addSynonym).toHaveBeenCalledOnceWith(7, 'Gross take', { silent: true });
    expect(ref.close).toHaveBeenCalledWith(withSynonym);
    flush();
  }));

  it('keeps the saved term when a picked synonym is refused', fakeAsync(() => {
    render({ domains: DOMAINS, term: term({ status: 'DRAFT', synonyms: [] }) });
    api.aiDraft.and.returnValue(of({ termId: 7, definition: 'AI text', synonyms: ['Gross take'], model: '' }));
    el.querySelector<HTMLButtonElement>('[data-test="ai-draft"]')!.click();
    fixture.detectChanges();
    expect(el.textContent).toContain('Drafted by AI.');
    el.querySelector<HTMLButtonElement>('.suggest button')!.click();
    const saved = term({ status: 'DRAFT' });
    api.updateTerm.and.returnValue(of(saved));
    api.addSynonym.and.returnValue(throwError(() => new ApiError(409, 'duplicate')));
    submit();
    expect(ref.close).toHaveBeenCalledWith(saved);
    flush();
  }));

  it('says so kindly when AI is off (503)', fakeAsync(() => {
    render({ domains: DOMAINS, term: term({ status: 'DRAFT' }) });
    api.aiDraft.and.returnValue(throwError(() => new ApiError(503, 'off', { status: 503, detail: 'The AI assistant is not configured' } as never)));
    el.querySelector<HTMLButtonElement>('[data-test="ai-draft"]')!.click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="ai-error"]')!.textContent).toContain('AI drafting is turned off on this server');
    expect(el.querySelector<HTMLTextAreaElement>('#term-definition')!.value).toBe('Revenue after returns and discounts.');
    flush();
  }));
});
