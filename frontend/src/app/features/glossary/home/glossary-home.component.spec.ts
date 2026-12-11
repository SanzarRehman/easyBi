import { ComponentFixture, TestBed, fakeAsync, flush, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { DomainDialogComponent } from '../domains/domain-dialog.component';
import { DOMAINS, fakeAuth, page, summary, term } from '../testing/glossary-fixtures';
import { TermDialogComponent } from '../terms/term-dialog.component';
import { GlossaryHomeComponent, SEARCH_DEBOUNCE_MS } from './glossary-home.component';

describe('GlossaryHomeComponent', () => {
  let fixture: ComponentFixture<GlossaryHomeComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<GlossaryApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let navigate: jasmine.Spy;

  beforeEach(() => {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['domains', 'terms', 'deleteDomain']);
    api.domains.and.returnValue(of(DOMAINS));
    api.terms.and.returnValue(of(page([summary(), summary({ id: 8, key: 'order', name: 'Order', status: 'DRAFT', certified: false, synonyms: [], hasPendingRevision: false, domain: null })])));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['open', 'confirm']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
  });

  function render(roles: Role[], inputs: Record<string, unknown> = {}): void {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: GlossaryApi, useValue: api },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
      ],
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(GlossaryHomeComponent);
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
    settle();
    el = fixture.nativeElement;
  }
  function settle(): void {
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
  }
  const rows = () => Array.from(el.querySelectorAll<HTMLTableRowElement>('[data-test="term-row"]'));
  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim() === text)!;
  const lastQuery = () => navigate.calls.mostRecent().args[1].queryParams;

  it('lists terms with status, certified mark, domain, first synonyms, mappings and pending changes', fakeAsync(() => {
    api.terms.and.returnValue(of(page([summary({ hasPendingRevision: true })])));
    render(['ANALYST']);
    expect(api.terms).toHaveBeenCalledWith({ q: '', status: null, domainId: null, page: 0, size: 20 });
    const row = rows()[0];
    expect(row.querySelector('a')!.getAttribute('href')).toBe('/glossary/terms/7');
    expect(row.querySelector('[data-test="term-status"]')!.textContent).toContain('Approved');
    expect(row.querySelector('[data-test="certified"]')).not.toBeNull();
    expect(row.querySelector('[data-test="pending"]')).not.toBeNull();
    expect(row.textContent).toContain('Revenue');
    expect(Array.from(row.querySelectorAll('.syn .eb-badge')).map((b) => b.textContent!.trim())).toEqual(['Net sales', 'Turnover', 'Income']);
    expect(row.querySelector('.syn .more')!.textContent).toContain('+1');
    expect(el.querySelector('[role="status"]')!.textContent).toContain('1–1 of 1 terms');
  }));

  it('hides steward controls from other readers', fakeAsync(() => {
    render(['ANALYST']);
    expect(el.querySelector('[data-test="new-term"]')).toBeNull();
    expect(el.querySelector('[data-test="new-domain"]')).toBeNull();
    expect(el.querySelector('[data-test="domain-menu"]')).toBeNull();
  }));

  it('filters through the URL: debounced search, status chips, domains and paging', fakeAsync(() => {
    render(['ANALYST']);
    const search = el.querySelector<HTMLInputElement>('#glossary-search')!;
    search.value = ' rev ';
    search.dispatchEvent(new Event('input'));
    tick(SEARCH_DEBOUNCE_MS);
    expect(lastQuery()).toEqual({ q: 'rev', page: null });
    // The URL catching up does not rewrite what is typed; a different query (back button) does.
    fixture.componentRef.setInput('q', 'rev');
    settle();
    expect(search.value).toBe(' rev ');
    fixture.componentRef.setInput('q', 'margin');
    settle();
    expect(search.value).toBe('margin');
    el.querySelector<HTMLButtonElement>('[data-status="IN_REVIEW"]')!.click();
    expect(lastQuery()).toEqual({ status: 'IN_REVIEW', page: null });
    el.querySelector<HTMLButtonElement>('[data-test="domain"]')!.click();
    expect(lastQuery()).toEqual({ domainId: 1, page: null });
  }));

  it('reads its filters from the query and pages', fakeAsync(() => {
    api.terms.and.returnValue(of(page([summary()], { page: 1, size: 20, total: 45 })));
    render(['ANALYST'], { q: 'rev', status: 'APPROVED', domainId: '2', page: '1' });
    expect(api.terms).toHaveBeenCalledWith({ q: 'rev', status: 'APPROVED', domainId: 2, page: 1, size: 20 });
    expect(el.querySelector<HTMLInputElement>('#glossary-search')!.value).toBe('rev');
    expect(el.querySelector('[data-status="APPROVED"]')!.getAttribute('aria-pressed')).toBe('true');
    expect(el.querySelector('[data-test="domain-filter"]')!.textContent).toContain('Finance › Revenue');
    expect(el.querySelector('[role="status"]')!.textContent).toContain('21–21 of 45 terms');
    button('Next').click();
    expect(lastQuery()).toEqual({ page: 2 });
    Array.from(el.querySelectorAll<HTMLButtonElement>('.pager button'))[0].click();
    expect(lastQuery()).toEqual({ page: null });
    button('Show all').click();
    expect(lastQuery()).toEqual({ domainId: null, page: null });
  }));

  it('ignores bad query values', fakeAsync(() => {
    render(['ANALYST'], { status: 'NOPE', domainId: 'x', page: '-3' });
    expect(api.terms).toHaveBeenCalledWith({ q: '', status: null, domainId: null, page: 0, size: 20 });
  }));

  it('offers to clear filters when nothing matches', fakeAsync(() => {
    api.terms.and.returnValue(of(page([])));
    render(['ANALYST'], { q: 'zzz' });
    expect(el.textContent).toContain('No term matches');
    button('Clear filters').click();
    expect(lastQuery()).toEqual({ q: null, status: null, domainId: null, page: null });
  }));

  it('invites stewards to create the first term', fakeAsync(() => {
    api.terms.and.returnValue(of(page([])));
    render(['DATA_STEWARD']);
    expect(el.textContent).toContain('No business terms yet');
    expect(el.querySelectorAll('button').length).toBeGreaterThan(1);
  }));

  it('tells other readers no term exists yet', fakeAsync(() => {
    api.terms.and.returnValue(of(page([])));
    render(['AUDITOR']);
    expect(el.textContent).toContain('Data stewards have not defined any terms yet.');
  }));

  it('explains a 403 instead of the list', fakeAsync(() => {
    api.terms.and.returnValue(throwError(() => new ApiError(403, 'Forbidden')));
    render(['VIEWER']);
    expect(el.textContent).toContain('The glossary is not available to you');
    expect(el.querySelector('eb-domain-tree')).toBeNull();
  }));

  it('shows load errors with a retry', fakeAsync(() => {
    api.terms.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    api.domains.and.returnValue(throwError(() => new ApiError(500, 'Down')));
    render(['ANALYST']);
    expect(el.textContent).toContain('Could not load the terms');
    expect(el.textContent).toContain('Could not load the domains');
  }));

  it('creates a term and opens it', fakeAsync(() => {
    const created = term({ id: 9, status: 'DRAFT' });
    dialogs.open.and.returnValue({ closed: of(created) } as never);
    render(['DATA_STEWARD'], { domainId: '2' });
    el.querySelector<HTMLButtonElement>('[data-test="new-term"]')!.click();
    expect(dialogs.open).toHaveBeenCalledWith(TermDialogComponent, { domains: DOMAINS, domainId: 2 }, { width: '600px' });
    expect(toast.success).toHaveBeenCalled();
    expect(navigate).toHaveBeenCalledWith(['/glossary/terms', 9]);
  }));

  it('manages domains: create reloads the tree, rename reloads the terms too', fakeAsync(() => {
    dialogs.open.and.returnValue({ closed: of(DOMAINS[0]) } as never);
    render(['DATA_ADMIN']);
    el.querySelector<HTMLButtonElement>('[data-test="new-domain"]')!.click();
    expect(dialogs.open).toHaveBeenCalledWith(DomainDialogComponent, { mode: 'create', domains: DOMAINS, domain: undefined, parentId: null });
    settle();
    expect(api.domains).toHaveBeenCalledTimes(2);
    const termCalls = api.terms.calls.count();
    fixture.componentInstance.openDomain('rename', DOMAINS[1]);
    settle();
    expect(api.terms.calls.count()).toBe(termCalls + 1);
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    fixture.componentInstance.openDomain('move', DOMAINS[1]);
    settle();
    expect(api.domains).toHaveBeenCalledTimes(3);
  }));

  it('deletes an empty domain, and explains the 409 for one that still has terms', fakeAsync(() => {
    render(['PLATFORM_ADMIN'], { domainId: '3' });
    dialogs.confirm.and.resolveTo(false);
    fixture.componentInstance.deleteDomain(DOMAINS[2]);
    flush();
    expect(api.deleteDomain).not.toHaveBeenCalled();

    dialogs.confirm.and.resolveTo(true);
    api.deleteDomain.and.returnValue(of(undefined));
    fixture.componentInstance.deleteDomain(DOMAINS[2]);
    flush();
    expect(api.deleteDomain).toHaveBeenCalledWith(3, { silent: true });
    expect(toast.success).toHaveBeenCalledWith('Domain “Operations” was deleted.');
    expect(lastQuery()).toEqual({ domainId: null, page: null });

    api.deleteDomain.and.returnValue(throwError(() => new ApiError(409, 'Domain still has terms or sub-domains')));
    fixture.componentInstance.deleteDomain(DOMAINS[0]);
    flush();
    expect(toast.error).toHaveBeenCalledWith('“Finance” still has terms or sub-domains. Move or delete them first, then delete the domain.', 'Domain not deleted');

    api.deleteDomain.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    fixture.componentInstance.deleteDomain(DOMAINS[0]);
    flush();
    expect(toast.error).toHaveBeenCalledWith('Boom', 'Domain not deleted');
  }));
});
