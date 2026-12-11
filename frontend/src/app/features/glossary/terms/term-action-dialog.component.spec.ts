import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed, fakeAsync, flush, tick } from '@angular/core/testing';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { TermView } from '@core/api/glossary-models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { page, summary, term } from '../testing/glossary-fixtures';
import { TermActionDialogComponent, WorkflowAction } from './term-action-dialog.component';

describe('TermActionDialogComponent', () => {
  let fixture: ComponentFixture<TermActionDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<GlossaryApi>;
  let ref: { close: jasmine.Spy };
  const updated = term({ version: 9 });

  function render(action: WorkflowAction, t: TermView = term()): void {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['submit', 'approve', 'reject', 'deprecate', 'restore', 'terms']);
    for (const m of ['submit', 'approve', 'reject', 'deprecate', 'restore'] as const) api[m].and.returnValue(of(updated));
    api.terms.and.returnValue(of(page([summary({ id: 7 }), summary({ id: 12, name: 'Revenue (net)', domain: null })])));
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: GlossaryApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { term: t, action } },
      ],
    });
    fixture = TestBed.createComponent(TermActionDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  function comment(text: string): void {
    const input = el.querySelector<HTMLTextAreaElement>('#action-comment')!;
    input.value = text;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }
  const submit = () => {
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };

  it('submits with an optional comment', () => {
    render('submit', term({ status: 'DRAFT' }));
    expect(el.querySelector('h2')!.textContent).toBe('Submit for review: Net revenue');
    submit();
    expect(api.submit).toHaveBeenCalledWith(7, null, { silent: true });
    expect(ref.close).toHaveBeenCalledWith(updated);
  });

  it('names revision steps for an approved term with a revision in review', () => {
    const t = term({ pendingRevision: { name: 'x', definition: 'y', domain: null, owner: null, certified: false, status: 'IN_REVIEW', updatedBy: null, updatedAt: null } });
    render('approve', t);
    expect(el.querySelector('h2')!.textContent).toBe('Approve revision: Net revenue');
    comment('ok');
    submit();
    expect(api.approve).toHaveBeenCalledWith(7, 'ok', { silent: true });
  });

  it('requires a comment to reject', () => {
    render('reject', term({ status: 'IN_REVIEW' }));
    expect(el.textContent).toContain('(required)');
    submit();
    expect(api.reject).not.toHaveBeenCalled();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Say why it is rejected');
    comment('  Too vague ');
    submit();
    expect(api.reject).toHaveBeenCalledWith(7, 'Too vague', { silent: true });
  });

  it('restores', () => {
    render('restore', term({ status: 'DEPRECATED' }));
    submit();
    expect(api.restore).toHaveBeenCalledWith(7, null, { silent: true });
  });

  it('deprecates with a replacement picked among other approved terms', fakeAsync(() => {
    render('deprecate');
    tick(0);
    fixture.detectChanges();
    expect(api.terms).toHaveBeenCalledWith({ status: 'APPROVED', q: '', size: 20 });
    const options = () => Array.from(el.querySelectorAll<HTMLLIElement>('li[role="option"]'));
    expect(options().map((o) => o.textContent!.trim())).toEqual(['Revenue (net)']);
    const search = el.querySelector<HTMLInputElement>('#replacement-search')!;
    search.value = 'rev';
    search.dispatchEvent(new Event('input'));
    tick(250);
    expect(api.terms).toHaveBeenCalledWith({ status: 'APPROVED', q: 'rev', size: 20 });
    fixture.detectChanges();
    options()[0].click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test="replacement"]')!.textContent).toContain('Revenue (net)');
    submit();
    expect(api.deprecate).toHaveBeenCalledWith(7, 12, null, { silent: true });
    flush();
  }));

  it('can clear the replacement, shows an empty match list, and shows server errors inline', fakeAsync(() => {
    render('deprecate');
    tick(0);
    fixture.detectChanges();
    el.querySelector<HTMLLIElement>('li[role="option"]')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('[data-test="replacement"] button')!.click();
    fixture.detectChanges();
    api.terms.and.returnValue(throwError(() => new ApiError(500, 'x')));
    const search = el.querySelector<HTMLInputElement>('#replacement-search')!;
    search.value = 'zzz';
    search.dispatchEvent(new Event('input'));
    tick(250);
    fixture.detectChanges();
    expect(el.textContent).toContain('No approved term matches.');
    api.deprecate.and.returnValue(throwError(() => new ApiError(409, 'The replacement term must be approved')));
    submit();
    expect(api.deprecate).toHaveBeenCalledWith(7, null, null, { silent: true });
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('The replacement term must be approved');
    expect(ref.close).not.toHaveBeenCalled();
    flush();
  }));

  it('shows a 403 (the submitter cannot approve) inline', () => {
    render('approve', term({ status: 'IN_REVIEW' }));
    api.approve.and.returnValue(throwError(() => new ApiError(403, 'Someone other than the submitter must approve this')));
    submit();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Someone other than the submitter');
  });
});
