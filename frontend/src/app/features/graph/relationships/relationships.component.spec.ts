import { signal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, flush, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { RelationshipApi } from '@core/api/graph-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PendingRelationships } from '@core/graph/pending-relationships.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { Role } from '@core/api/models';
import { shellAuth } from '@layout/testing/shell-fakes';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { rel, relPage } from '../testing/graph-fixtures';
import { RelationshipsComponent, stateFilter } from './relationships.component';

describe('stateFilter', () => {
  it('defaults to pending review; ALL means every state', () => {
    expect(stateFilter(undefined)).toBe('PENDING_REVIEW');
    expect(stateFilter('ALL')).toBeNull();
    expect(stateFilter('VERIFIED')).toBe('VERIFIED');
  });
});

describe('RelationshipsComponent', () => {
  let fixture: ComponentFixture<RelationshipsComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<RelationshipApi>;
  let dialogs: { open: jasmine.Spy; confirm: jasmine.Spy };
  let pending: { count: ReturnType<typeof signal<number>>; ensureLoaded: jasmine.Spy; refresh: jasmine.Spy };
  let toast: jasmine.SpyObj<ToastService>;
  let router: Router;
  let dialogResult: unknown;
  let catalogTable: jasmine.Spy;

  const items = [
    rel(),
    rel({ id: 49, state: 'VERIFIED', method: 'DATABASE_CONSTRAINT', confidence: 1, constraintName: 'fk_x', evidence: { constraint: 'fk_x' }, reviewedBy: 'ann', reviewedAt: '2026-12-11T09:00:00Z' }),
    rel({ id: 50, state: 'VERIFIED', method: 'HUMAN_DEFINED', confidence: 1, evidence: null, note: 'by hand', source: { ...rel().source, active: false } }),
    rel({ id: 51, state: 'REJECTED', evidence: null, target: { ...rel().target, active: false } }),
  ];

  function setup(roles: Role[] = ['DATA_STEWARD']): void {
    api = jasmine.createSpyObj<RelationshipApi>('RelationshipApi', ['list', 'approve', 'reject', 'delete', 'update', 'create']);
    api.list.and.returnValue(of(relPage(items, 120)));
    api.approve.and.returnValue(of(rel({ state: 'VERIFIED' })));
    api.reject.and.returnValue(of(rel({ state: 'REJECTED' })));
    api.delete.and.returnValue(of(undefined));
    dialogResult = undefined;
    dialogs = {
      open: jasmine.createSpy('open').and.callFake(() => ({ closed: of(dialogResult) })),
      confirm: jasmine.createSpy('confirm').and.resolveTo(true),
    };
    pending = { count: signal(7), ensureLoaded: jasmine.createSpy('ensureLoaded'), refresh: jasmine.createSpy('refresh') };
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'info']);
    catalogTable = jasmine.createSpy('table').and.returnValue(of({ table: { id: 94, schema: 's', name: 'act_ru_task' } }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: RelationshipApi, useValue: api },
        { provide: CatalogApi, useValue: { table: catalogTable, search: () => of({ query: '', tables: [], columns: [] }) } },
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: PendingRelationships, useValue: pending },
        { provide: DialogService, useValue: dialogs },
        { provide: ToastService, useValue: toast },
      ],
    });
    router = TestBed.inject(Router);
  }

  function render(inputs: Record<string, unknown> = {}): void {
    fixture = TestBed.createComponent(RelationshipsComponent);
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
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
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const all = (s: string) => Array.from(el.querySelectorAll<HTMLElement>(s));
  const row = (id: number) => q(`tr[data-rel="${id}"]`)!;

  it('lists relationships with columns, method, confidence, state and evidence; pending count in the header', fakeAsync(() => {
    setup();
    render();
    expect(api.list).toHaveBeenCalledWith(jasmine.objectContaining({ state: 'PENDING_REVIEW', page: 0, size: 50 }));
    expect(pending.ensureLoaded).toHaveBeenCalled();
    expect(q('[data-test="pending-count"]')!.textContent).toContain('7 pending review');
    expect(all('tbody tr').length).toBe(4);
    const first = row(48).textContent!;
    expect(first).toContain('act_ru_task');
    expect(first).toContain('proc_def_id_');
    expect(first).toContain('act_re_procdef');
    expect(first).toContain('N:1');
    expect(first).toContain('Name match');
    expect(first).toContain('75%');
    expect(first).toContain('Pending review');
    expect(first).toContain('Rule: SAME_NAME_KEY');
    expect(row(49).textContent).toContain('by ann');
    expect(row(50).textContent).toContain('Note: by hand');
    expect(row(50).textContent).toContain('Removed');
    expect(row(51).textContent).toContain('—');
    expect(el.textContent).toContain('1–4 of 120');
    expect(q('.pager')).not.toBeNull();
  }));

  it('reviewers get actions by state; readers get none', fakeAsync(() => {
    setup();
    render();
    expect(row(48).querySelector('[data-test="rel-approve"]')).not.toBeNull();
    expect(row(48).querySelector('[data-test="rel-reject"]')).not.toBeNull();
    expect(row(48).querySelector('[data-test="rel-delete"]')).toBeNull();
    expect(row(49).querySelector('[data-test="rel-approve"]')).toBeNull();
    expect(row(50).querySelector('[data-test="rel-delete"]')).not.toBeNull();
    expect(row(51).querySelector('[data-test="rel-reject"]')).toBeNull();
    expect(row(48).querySelector('input[type="checkbox"]')).not.toBeNull();
    expect(row(49).querySelector('input[type="checkbox"]')).toBeNull();
    expect(q('[data-test="rel-create"]')).not.toBeNull();
    TestBed.resetTestingModule();

    setup(['ANALYST']);
    render();
    expect(all('tbody tr').length).toBe(4);
    expect(q('[data-test="rel-approve"]')).toBeNull();
    expect(q('[data-test="rel-create"]')).toBeNull();
    expect(q('input[type="checkbox"]')).toBeNull();
  }));

  it('approves, rejects with a note and deletes, then reloads the list and the count', fakeAsync(() => {
    setup();
    render();
    row(48).querySelector<HTMLButtonElement>('[data-test="rel-approve"]')!.click();
    settle();
    expect(api.approve).toHaveBeenCalledWith(48);
    expect(toast.success).toHaveBeenCalledWith('Relationship approved.');
    expect(pending.refresh).toHaveBeenCalled();
    expect(api.list).toHaveBeenCalledTimes(2);

    dialogResult = 'wrong join';
    row(48).querySelector<HTMLButtonElement>('[data-test="rel-reject"]')!.click();
    settle();
    expect(api.reject).toHaveBeenCalledWith(48, 'wrong join');

    dialogResult = undefined;
    api.reject.calls.reset();
    row(48).querySelector<HTMLButtonElement>('[data-test="rel-reject"]')!.click();
    settle();
    expect(api.reject).not.toHaveBeenCalled();

    dialogResult = '';
    row(48).querySelector<HTMLButtonElement>('[data-test="rel-reject"]')!.click();
    settle();
    expect(api.reject).toHaveBeenCalledWith(48, null);

    row(50).querySelector<HTMLButtonElement>('[data-test="rel-delete"]')!.click();
    settle();
    expect(api.delete).toHaveBeenCalledWith(50);
    dialogs.confirm.and.resolveTo(false);
    api.delete.calls.reset();
    row(50).querySelector<HTMLButtonElement>('[data-test="rel-delete"]')!.click();
    settle();
    expect(api.delete).not.toHaveBeenCalled();
  }));

  it('keeps the row usable when a review fails (the interceptor shows the message)', fakeAsync(() => {
    setup();
    api.approve.and.returnValue(throwError(() => new ApiError(409, 'changed')));
    render();
    row(48).querySelector<HTMLButtonElement>('[data-test="rel-approve"]')!.click();
    settle();
    expect(row(48).querySelector<HTMLButtonElement>('[data-test="rel-approve"]')!.disabled).toBeFalse();
    expect(toast.success).not.toHaveBeenCalled();
  }));

  it('creates and edits through the dialog', fakeAsync(() => {
    setup();
    render();
    dialogResult = rel({ id: 60 });
    q<HTMLButtonElement>('[data-test="rel-create"]')!.click();
    settle();
    expect(dialogs.open.calls.mostRecent().args[1]).toEqual({ source: null });
    expect(toast.success).toHaveBeenCalledWith('Relationship created.');
    row(48).querySelector<HTMLButtonElement>('[data-test="rel-edit"]')!.click();
    settle();
    expect(dialogs.open.calls.mostRecent().args[1]).toEqual({ relationship: items[0] });
    expect(toast.success).toHaveBeenCalledWith('Relationship saved.');
    dialogResult = undefined;
    toast.success.calls.reset();
    row(48).querySelector<HTMLButtonElement>('[data-test="rel-edit"]')!.click();
    settle();
    expect(toast.success).not.toHaveBeenCalled();
  }));

  it('bulk approves and rejects the selected unreviewed rows', fakeAsync(() => {
    setup();
    api.list.and.returnValue(of(relPage([rel(), rel({ id: 52, state: 'INFERRED' }), rel({ id: 53, state: 'VERIFIED' })])));
    render();
    expect(q('[data-test="bulk-bar"]')).toBeNull();
    const selectAll = q<HTMLInputElement>('thead input[type="checkbox"]')!;
    selectAll.click();
    settle();
    expect(q('[data-test="bulk-bar"]')!.textContent).toContain('2 selected');
    dialogResult = 'batch';
    q<HTMLButtonElement>('[data-test="bulk-approve"]')!.click();
    settle();
    expect(api.approve).toHaveBeenCalledWith(48, 'batch', { silent: true });
    expect(api.approve).toHaveBeenCalledWith(52, 'batch', { silent: true });
    expect(toast.success).toHaveBeenCalledWith('2 relationships approved.');

    row(48).querySelector<HTMLInputElement>('input')!.click();
    settle();
    api.reject.and.returnValue(throwError(() => new ApiError(409, 'x')));
    dialogResult = '';
    q<HTMLButtonElement>('[data-test="bulk-reject"]')!.click();
    settle();
    expect(api.reject).toHaveBeenCalledWith(48, null, { silent: true });
    expect(toast.error).toHaveBeenCalledWith('0 rejected, 1 could not be changed (they may have changed meanwhile).', 'Some reviews failed');

    // Cancelled: nothing is sent; unticking and clearing empty the selection.
    row(48).querySelector<HTMLInputElement>('input')!.click();
    settle();
    api.reject.calls.reset();
    dialogResult = undefined;
    q<HTMLButtonElement>('[data-test="bulk-reject"]')!.click();
    settle();
    expect(api.reject).not.toHaveBeenCalled();
    row(48).querySelector<HTMLInputElement>('input')!.click();
    settle();
    expect(q('[data-test="bulk-bar"]')).toBeNull();
    selectAll.click();
    settle();
    selectAll.click();
    settle();
    expect(q('[data-test="bulk-bar"]')).toBeNull();
  }));

  it('filters through the URL and pages', fakeAsync(() => {
    setup();
    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    render({ state: 'ALL', method: 'NAME_INFERENCE', tableId: '94', q: ' task ', minConfidence: '0.5', page: '1' });
    expect(api.list).toHaveBeenCalledWith({ state: null, method: 'NAME_INFERENCE', tableId: 94, q: 'task', minConfidence: 0.5, page: 1, size: 50 });
    const search = q<HTMLInputElement>('[data-test="rel-search"]')!;
    expect(search.value).toBe(' task ');
    search.value = 'act_ru';
    search.dispatchEvent(new Event('input'));
    search.value = 'act_ru_';
    search.dispatchEvent(new Event('input'));
    tick(300);
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { q: 'act_ru_', page: null } }));
    expect(nav).not.toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { q: 'act_ru', page: null } }));
    search.value = '  ';
    search.dispatchEvent(new Event('input'));
    tick(300);
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { q: null, page: null } }));
    expect(el.querySelector('eb-table-picker')!.textContent).toContain('act_ru_task');
    const state = q<HTMLSelectElement>('#rel-state')!;
    state.value = 'VERIFIED';
    state.dispatchEvent(new Event('change'));
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { state: 'VERIFIED', page: null } }));
    const method = q<HTMLSelectElement>('#rel-method')!;
    method.value = '';
    method.dispatchEvent(new Event('change'));
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { method: null, page: null } }));
    const conf = q<HTMLSelectElement>('#rel-confidence')!;
    conf.value = '0.9';
    conf.dispatchEvent(new Event('change'));
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { minConfidence: '0.9', page: null } }));
    fixture.componentInstance.pickTable(null);
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { tableId: null, page: null } }));
    Array.from(el.querySelectorAll<HTMLButtonElement>('.pager button'))[0].click();
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { page: null } }));
    Array.from(el.querySelectorAll<HTMLButtonElement>('.pager button'))[1].click();
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { page: 2 } }));
    q<HTMLButtonElement>('.clear')!.click();
    expect(nav).toHaveBeenCalledWith([], { queryParams: { state: 'ALL' }, replaceUrl: true });
  }));

  it('shows empty and error states', fakeAsync(() => {
    setup();
    api.list.and.returnValue(of(relPage([])));
    render();
    expect(el.textContent).toContain('Nothing waiting for a review');
    TestBed.resetTestingModule();

    setup();
    api.list.and.returnValue(of(relPage([])));
    render({ state: 'ALL' });
    expect(el.textContent).toContain('No relationships match these filters');
    TestBed.resetTestingModule();

    setup();
    api.list.and.returnValue(throwError(() => new ApiError(403, 'You do not have permission to do this.')));
    render();
    expect(el.textContent).toContain('Could not load relationships');
    expect(el.textContent).toContain('You do not have permission');
  }));

  it('shows a fallback name when the filter table cannot be read', fakeAsync(() => {
    setup();
    catalogTable.and.returnValue(throwError(() => new ApiError(404, 'gone')));
    render({ tableId: 5 });
    expect(el.querySelector('eb-table-picker')!.textContent).toContain('table 5');
  }));
});
