import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { TermView } from '@core/api/glossary-models';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { BreadcrumbService } from '@core/layout/breadcrumb.service';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { DOMAINS, fakeAuth, mapping, term, version } from '../testing/glossary-fixtures';
import { MappingDialogComponent } from '../terms/mapping-dialog.component';
import { TermActionDialogComponent } from '../terms/term-action-dialog.component';
import { TermDialogComponent } from '../terms/term-dialog.component';
import { TermDetailComponent } from './term-detail.component';

const REVISION = { name: 'Net revenue', definition: 'Revenue after returns.', domain: null, owner: null, certified: true, status: 'IN_REVIEW' as const, updatedBy: 'sam', updatedAt: '2026-12-10T10:00:00Z' };

describe('TermDetailComponent', () => {
  let fixture: ComponentFixture<TermDetailComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<GlossaryApi>;
  let dialogs: jasmine.SpyObj<DialogService>;
  let toast: jasmine.SpyObj<ToastService>;
  let crumbs: jasmine.SpyObj<BreadcrumbService>;
  let navigate: jasmine.Spy;

  beforeEach(() => {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['term', 'domains', 'versions', 'addSynonym', 'removeSynonym', 'removeMapping', 'deleteTerm', 'discardRevision', 'ontology']);
    api.domains.and.returnValue(of(DOMAINS));
    api.versions.and.returnValue(of([version(), version({ version: 2, changeType: 'SUBMITTED', status: 'IN_REVIEW', comment: null, author: 'sam' })]));
    dialogs = jasmine.createSpyObj<DialogService>('DialogService', ['open', 'confirm']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    crumbs = jasmine.createSpyObj<BreadcrumbService>('BreadcrumbService', ['set']);
  });

  function render(t: TermView | (() => ReturnType<GlossaryApi['term']>), roles: Role[] = ['DATA_STEWARD'], tab?: string): void {
    api.term.and.callFake(typeof t === 'function' ? t : () => of(t));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: GlossaryApi, useValue: api },
        { provide: CatalogApi, useValue: jasmine.createSpyObj<CatalogApi>('CatalogApi', ['search']) },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
        { provide: BreadcrumbService, useValue: crumbs },
      ],
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    fixture = TestBed.createComponent(TermDetailComponent);
    fixture.componentRef.setInput('id', '7');
    if (tab) fixture.componentRef.setInput('tab', tab);
    settle();
    el = fixture.nativeElement;
  }
  function settle(): void {
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
    fixture.detectChanges();
  }
  const actions = () => Array.from(el.querySelectorAll<HTMLButtonElement>('[data-action]')).map((b) => b.textContent!.trim());
  const action = (name: string) => el.querySelector<HTMLButtonElement>(`[data-action="${name}"]`)!;

  it('shows the definition, status, synonyms and details, and sets the breadcrumbs', fakeAsync(() => {
    render(term(), ['ANALYST']);
    expect(el.querySelector('h1')!.textContent).toBe('Net revenue');
    expect(el.querySelector('.eyebrow')!.textContent).toContain('net_revenue');
    expect(el.querySelector('[data-test="certified"]')).not.toBeNull();
    expect(el.querySelector('.definition')!.textContent).toContain('Revenue after returns and discounts.');
    expect(Array.from(el.querySelectorAll('[data-test="synonym"]')).map((s) => s.textContent!.trim())).toEqual(['Net sales', 'Turnover']);
    expect(el.querySelector('.facts')!.textContent).toContain('Sam Steward');
    expect(crumbs.set).toHaveBeenCalledWith([
      { label: 'Glossary', url: '/glossary' },
      { label: 'Revenue', url: '/glossary?domainId=2' },
      { label: 'Net revenue', url: null },
    ]);
  }));

  it('gives readers who are not stewards no actions and no editing', fakeAsync(() => {
    render(term(), ['ANALYST']);
    expect(actions()).toEqual([]);
    expect(el.querySelector('#new-synonym')).toBeNull();
    expect(el.querySelector('[aria-label^="Remove synonym"]')).toBeNull();
    expect(api.domains).not.toHaveBeenCalled();
  }));

  it('shows the actions each status allows', fakeAsync(() => {
    let current = term({ status: 'DRAFT' });
    render(() => of(current));
    expect(actions()).toEqual(['Edit', 'Submit for review', 'Delete draft']);
    for (const [patch, expected] of [
      [{ status: 'IN_REVIEW' }, ['Approve', 'Reject']],
      [{ status: 'APPROVED' }, ['Edit', 'Deprecate…']],
      [{ status: 'APPROVED', pendingRevision: { ...REVISION, status: 'DRAFT' } }, ['Edit revision', 'Submit revision', 'Discard revision', 'Deprecate…']],
      [{ status: 'APPROVED', pendingRevision: REVISION }, ['Approve revision', 'Reject revision', 'Edit revision', 'Discard revision', 'Deprecate…']],
      [{ status: 'DEPRECATED' }, ['Restore']],
    ] as [Partial<TermView>, string[]][]) {
      current = term(patch);
      fixture.componentRef.setInput('id', String(Math.random()));
      settle();
      expect(actions()).withContext(JSON.stringify(patch)).toEqual(expected);
    }
  }));

  it('compares a pending revision with the live text, word by word', fakeAsync(() => {
    render(term({ pendingRevision: REVISION }));
    const revision = el.querySelector('[data-test="revision"]')!;
    expect(revision.querySelector('h2')!.textContent).toBe('Revision in review');
    expect(el.querySelector('[data-test="pending"]')).not.toBeNull();
    const changed = Array.from(revision.querySelectorAll('tr.changed th')).map((th) => th.textContent!.replace('Changed', '').trim());
    expect(changed).toEqual(['Definition', 'Domain', 'Owner']);
    expect(Array.from(revision.querySelectorAll('del')).map((d) => d.textContent)).toEqual(['returns and discounts.']);
    expect(Array.from(revision.querySelectorAll('ins')).map((d) => d.textContent)).toEqual(['returns.']);
  }));

  it('links replacements of deprecated terms and shows the review comment', fakeAsync(() => {
    render(
      term({
        status: 'DEPRECATED',
        certified: false,
        reviewComment: 'Use the finance definition',
        replacement: { id: 12, key: 'rev', name: 'Revenue', status: 'APPROVED' },
        replaces: [{ id: 3, key: 'old', name: 'Old revenue', status: 'DEPRECATED' }],
      }),
    );
    expect(el.querySelector('[data-test="deprecated"]')!.textContent).toContain('Use Revenue instead.');
    expect(el.querySelector<HTMLAnchorElement>('[data-test="replacement"]')!.getAttribute('href')).toBe('/glossary/terms/12');
    expect(el.querySelector<HTMLAnchorElement>('[data-test="replaces"]')!.getAttribute('href')).toBe('/glossary/terms/3');
    expect(el.querySelector('[data-test="review-comment"]')!.textContent).toContain('Use the finance definition');
    // A deprecated term keeps its synonyms and mappings as they are.
    expect(el.querySelector('#new-synonym')).toBeNull();
  }));

  it('lists mappings with links and warnings for missing or removed objects', fakeAsync(() => {
    render(
      term({
        mappings: [
          mapping(),
          mapping({ id: 6, targetType: 'COLUMN', tableId: 85, label: 'sales.orders.net' }),
          mapping({ id: 7, targetType: 'DATASET', datasetId: 4, label: 'Sales' }),
          mapping({ id: 8, targetType: 'TABLE', targetId: null, targetStatus: 'MISSING', label: 'old.gone' }),
          mapping({ id: 9, targetType: 'TABLE', targetStatus: 'REMOVED', label: 'sales.dropped' }),
        ],
      }),
      ['DATA_STEWARD'],
      'mappings',
    );
    const items = Array.from(el.querySelectorAll('[data-test="mapping"]'));
    expect(items.map((i) => i.querySelector('a')?.getAttribute('href') ?? null)).toEqual([
      '/catalog/tables/85',
      '/catalog/tables/85?column=net',
      '/datasets/4',
      null,
      '/catalog/tables/85',
    ]);
    expect(items.map((i) => i.querySelector('[data-test="target-warning"]')?.textContent!.trim() ?? null)).toEqual([null, null, null, 'Missing', 'Removed from source']);
    expect(el.querySelector('[data-test="add-mapping"]')).not.toBeNull();
  }));

  it('explains an unmapped term', fakeAsync(() => {
    render(term({ mappings: [] }), ['ANALYST'], 'mappings');
    expect(el.textContent).toContain('Not mapped yet');
    expect(el.querySelector('[data-test="add-mapping"]')).toBeNull();
  }));

  it('adds and removes mappings', fakeAsync(() => {
    render(term(), ['DATA_STEWARD'], 'mappings');
    const added = term({ version: 4, mappings: [] });
    dialogs.open.and.returnValue({ closed: of(added) } as never);
    el.querySelector<HTMLButtonElement>('[data-test="add-mapping"]')!.click();
    settle();
    expect(dialogs.open).toHaveBeenCalledWith(MappingDialogComponent, { term: jasmine.objectContaining({ id: 7 }) }, { width: '560px' });
    expect(toast.success).toHaveBeenCalledWith('Mapping added.');
    expect(el.textContent).toContain('Not mapped yet');

    fixture.componentRef.setInput('id', '8');
    settle();
    api.removeMapping.and.returnValue(of(term({ mappings: [] })));
    el.querySelector<HTMLButtonElement>('[aria-label="Remove mapping sales.orders"]')!.click();
    settle();
    expect(api.removeMapping).toHaveBeenCalledWith(7, 5);
    expect(toast.success).toHaveBeenCalledWith('Mapping to sales.orders removed.');
  }));

  it('adds and removes synonyms; a refused write re-enables the controls', fakeAsync(() => {
    render(term());
    const input = el.querySelector<HTMLInputElement>('#new-synonym')!;
    input.value = ' Sales ';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    api.addSynonym.and.returnValue(of(term({ synonyms: [{ id: 3, synonym: 'Sales' }] })));
    el.querySelector('.add-synonym')!.dispatchEvent(new Event('submit'));
    settle();
    expect(api.addSynonym).toHaveBeenCalledWith(7, 'Sales');
    expect(Array.from(el.querySelectorAll('[data-test="synonym"]')).map((s) => s.textContent!.trim())).toEqual(['Sales']);
    expect(el.querySelector<HTMLInputElement>('#new-synonym')!.value).toBe('');

    api.removeSynonym.and.returnValue(throwError(() => new ApiError(409, 'Deprecated')));
    el.querySelector<HTMLButtonElement>('[aria-label="Remove synonym Sales"]')!.click();
    settle();
    expect(api.removeSynonym).toHaveBeenCalledWith(7, 3);
    expect(el.querySelector<HTMLButtonElement>('[aria-label="Remove synonym Sales"]')!.disabled).toBeFalse();
  }));

  it('edits through the dialog: a saved revision updates the page, a cancel reloads it', fakeAsync(() => {
    render(term());
    const saved = term({ pendingRevision: { ...REVISION, status: 'DRAFT' } });
    dialogs.open.and.returnValue({ closed: of(saved) } as never);
    action('edit').click();
    settle();
    expect(dialogs.open).toHaveBeenCalledWith(TermDialogComponent, { term: jasmine.objectContaining({ id: 7 }), domains: DOMAINS }, { width: '600px' });
    expect(toast.success).toHaveBeenCalledWith('Revision saved. The approved text stays live until the revision is approved.');
    expect(el.querySelector('[data-test="revision"]')).not.toBeNull();

    const loads = api.term.calls.count();
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    action('edit').click();
    settle();
    expect(api.term.calls.count()).toBe(loads + 1);
  }));

  it('runs workflow steps through the action dialog', fakeAsync(() => {
    render(term({ status: 'DRAFT' }));
    const submitted = term({ status: 'IN_REVIEW', certified: false });
    dialogs.open.and.returnValue({ closed: of(submitted) } as never);
    action('submit').click();
    settle();
    expect(dialogs.open).toHaveBeenCalledWith(TermActionDialogComponent, { term: jasmine.objectContaining({ status: 'DRAFT' }), action: 'submit' }, { width: '520px' });
    expect(actions()).toEqual(['Approve', 'Reject']);
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    action('reject').click();
    settle();
    expect(actions()).toEqual(['Approve', 'Reject']);
  }));

  it('deletes a draft after confirming', fakeAsync(() => {
    render(term({ status: 'DRAFT' }));
    dialogs.confirm.and.resolveTo(false);
    action('delete').click();
    flush();
    expect(api.deleteTerm).not.toHaveBeenCalled();
    dialogs.confirm.and.resolveTo(true);
    api.deleteTerm.and.returnValue(throwError(() => new ApiError(409, 'Only a draft')));
    action('delete').click();
    flush();
    fixture.detectChanges();
    expect(action('delete').disabled).toBeFalse();

    api.deleteTerm.and.returnValue(of(undefined));
    action('delete').click();
    flush();
    expect(api.deleteTerm).toHaveBeenCalledWith(7);
    expect(navigate).toHaveBeenCalledWith(['/glossary']);
    expect(toast.success).toHaveBeenCalledWith('“Net revenue” was deleted.');
  }));

  it('discards a pending revision after confirming', fakeAsync(() => {
    render(term({ pendingRevision: { ...REVISION, status: 'DRAFT' } }));
    dialogs.confirm.and.resolveTo(true);
    api.discardRevision.and.returnValue(of(term()));
    action('discard').click();
    settle();
    expect(api.discardRevision).toHaveBeenCalledWith(7);
    expect(el.querySelector('[data-test="revision"]')).toBeNull();
    expect(toast.success).toHaveBeenCalledWith('Revision discarded.');
  }));

  it('shows the meaning tab with the ontology card, editable by stewards', fakeAsync(() => {
    api.ontology.and.returnValue(of({ termId: 7, rule: null, relations: [] }));
    render(term(), ['DATA_STEWARD'], 'meaning');
    expect(api.ontology).toHaveBeenCalledWith(7);
    expect(el.querySelector('eb-term-ontology [data-test="no-rule"]')).not.toBeNull();
    expect(el.querySelector('[data-test="edit-rule"]')).not.toBeNull();
  }));

  it('switches tabs through the URL and shows the history', fakeAsync(() => {
    render(term(), ['AUDITOR'], 'history');
    const rows = Array.from(el.querySelectorAll('[data-test="version-row"]'));
    expect(rows.length).toBe(2);
    expect(rows[0].textContent).toContain('Approved');
    expect(rows[0].textContent).toContain('Looks good');
    expect(rows[1].textContent).toContain('Submitted for review');
    el.querySelector<HTMLButtonElement>('#term-tab-overview')!.click();
    expect(navigate).toHaveBeenCalledWith([], { queryParams: { tab: null }, queryParamsHandling: 'merge', replaceUrl: true });
    el.querySelector<HTMLButtonElement>('#term-tab-mappings')!.click();
    expect(navigate.calls.mostRecent().args[1].queryParams).toEqual({ tab: 'mappings' });
  }));

  it('shows history errors and an empty history', fakeAsync(() => {
    api.versions.and.returnValue(throwError(() => new ApiError(500, 'Boom')));
    render(term(), ['ANALYST'], 'history');
    expect(el.textContent).toContain('Could not load the history');
    api.versions.and.returnValue(of([]));
    el.querySelector<HTMLButtonElement>('eb-term-history .eb-btn')!.click();
    settle();
    expect(el.textContent).toContain('No history yet');
  }));

  it('explains 404, 403 and other load errors', fakeAsync(() => {
    render(() => throwError(() => new ApiError(404, 'Not found')));
    expect(el.textContent).toContain('Term not found');
    let error = new ApiError(403, 'Forbidden');
    api.term.and.callFake(() => throwError(() => error));
    fixture.componentRef.setInput('id', '8');
    settle();
    expect(el.textContent).toContain('The glossary is not available to you');
    error = new ApiError(500, 'Boom');
    fixture.componentRef.setInput('id', '9');
    settle();
    expect(el.textContent).toContain('Could not load this term');
  }));

  it('falls back to the term’s own domain when the domain list is not loaded', fakeAsync(() => {
    api.domains.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render(term());
    dialogs.open.and.returnValue({ closed: of(undefined) } as never);
    action('edit').click();
    settle();
    expect(dialogs.open.calls.mostRecent().args[1]).toEqual({ term: jasmine.anything(), domains: [jasmine.objectContaining({ id: 2, name: 'Revenue' })] } as never);
  }));
});
