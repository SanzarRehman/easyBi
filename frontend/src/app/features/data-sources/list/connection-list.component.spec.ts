import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { ConnectionActions } from '../connection-actions.service';
import { connection, csvConnection, restConnection } from '../testing/connection-fixtures';
import { ConnectionListComponent } from './connection-list.component';

describe('ConnectionListComponent', () => {
  let fixture: ComponentFixture<ConnectionListComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let actions: jasmine.SpyObj<ConnectionActions>;

  const all = () => [
    connection(),
    csvConnection({ lastTestedAt: null, lastTestOk: null, datasetCount: 2 }),
    restConnection({ status: 'DISABLED' }),
    connection({ id: 4, key: 'erp', name: 'ERP', origin: 'PROPERTIES', editable: false, status: 'ERROR', lastTestOk: false, lastError: 'timeout', updatedAt: null }),
  ];

  beforeEach(() => {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['list']);
    api.list.and.returnValue(of(all()));
    actions = jasmine.createSpyObj<ConnectionActions>('ConnectionActions', ['test', 'scan', 'setEnabled', 'delete']);
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ConnectionApi, useValue: api }, { provide: ConnectionActions, useValue: actions }],
    });
  });

  function render(q?: string): void {
    fixture = TestBed.createComponent(ConnectionListComponent);
    if (q) fixture.componentRef.setInput('q', q);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const rows = () => Array.from(el.querySelectorAll<HTMLElement>('[data-test="connection-row"]'));
  const row = (key: string) => el.querySelector<HTMLElement>(`[data-test="connection-row"][data-key="${key}"]`)!;
  const keys = () => rows().map((r) => r.dataset['key']);
  function openMenu(key: string): HTMLElement[] {
    row(key).querySelector<HTMLButtonElement>('[data-test="row-menu"]')!.click();
    fixture.detectChanges();
    return Array.from(document.querySelectorAll<HTMLElement>('.eb-menu .eb-menu__item'));
  }
  const menuItem = (items: HTMLElement[], text: string) => items.find((i) => i.textContent!.includes(text))!;

  afterEach(() => document.querySelectorAll('.cdk-overlay-container').forEach((c) => (c.innerHTML = '')));

  it('lists connections with status, last test, counts and origin', fakeAsync(() => {
    render();
    expect(keys()).toEqual(['sales_dw', 'budgets', 'shop_api', 'erp']);
    const sales = row('sales_dw');
    expect(sales.querySelector('a#conn-7')!.getAttribute('href')).toBe('/data/connections/7');
    expect(sales.querySelector('eb-connector-icon svg')).not.toBeNull();
    expect(sales.textContent).toContain('PostgreSQL');
    expect(sales.querySelector('.eb-badge--success')!.textContent).toContain('Active');
    expect(sales.textContent).toContain('OK');
    expect(row('budgets').textContent).toContain('Not tested');
    expect(row('shop_api').textContent).toContain('Disabled');
    const erp = row('erp');
    expect(erp.textContent).toContain('Defined in server configuration');
    expect(erp.querySelector('.test-line.bad')!.textContent).toContain('Failed');
    expect(erp.querySelector('.eb-badge')!.getAttribute('title')).toBe('timeout');
    expect(el.textContent).toContain('4 of 4 connections');
  }));

  it('filters by category and text, pre-filled from ?q=', fakeAsync(() => {
    render('shop');
    expect(keys()).toEqual(['shop_api']);
    const search = el.querySelector<HTMLInputElement>('#connections-search')!;
    expect(search.value).toBe('shop');
    search.value = '';
    search.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    const chip = (label: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('.chip')).find((b) => b.textContent!.trim() === label)!;
    chip('Files').click();
    fixture.detectChanges();
    expect(chip('Files').getAttribute('aria-pressed')).toBe('true');
    expect(keys()).toEqual(['budgets']);
    search.value = 'zzz';
    search.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(el.textContent).toContain('No connection matches');
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Clear filters'))!.click();
    fixture.detectChanges();
    expect(rows().length).toBe(4);
  }));

  it('tests a row and shows the new outcome', fakeAsync(() => {
    actions.test.and.returnValue(of(connection({ lastTestOk: false, lastError: 'refused' })));
    render();
    row('sales_dw').querySelector<HTMLButtonElement>('[data-test="row-test"]')!.click();
    fixture.detectChanges();
    expect(actions.test).toHaveBeenCalledWith(jasmine.objectContaining({ id: 7 }));
    expect(row('sales_dw').textContent).toContain('Failed');
    expect(row('sales_dw').querySelector<HTMLButtonElement>('[data-test="row-test"]')!.disabled).toBeFalse();
    expect(row('sales_dw').querySelector('[data-test="row-setup"]')!.getAttribute('href')).toBe('/setup/7');
  }));

  it('the menu offers the actions that fit the connection', fakeAsync(() => {
    actions.scan.and.returnValue(of(5));
    render();
    let items = openMenu('sales_dw');
    expect(items.map((i) => i.textContent!.trim())).toEqual(['Scan tables', 'Edit', 'Disable', 'Delete…']);
    menuItem(items, 'Scan tables').click();
    fixture.detectChanges();
    expect(actions.scan).toHaveBeenCalled();

    items = openMenu('budgets');
    expect(menuItem(items, 'Upload a file').getAttribute('href')).toBe('/data/connections/8/upload');
    document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    items = openMenu('shop_api');
    expect(menuItem(items, 'Import an endpoint').getAttribute('href')).toBe('/data/connections/9/api-import');
    expect(menuItem(items, 'Enable')).toBeTruthy();

    items = openMenu('erp');
    expect(menuItem(items, 'Rename')).toBeTruthy();
    expect(menuItem(items, 'cannot be deleted')).toBeTruthy();
    const router = TestBed.inject(Router);
    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    menuItem(items, 'Rename').click();
    expect(nav).toHaveBeenCalledWith(['/data/connections', 4, 'edit']);
  }));

  it('enables or disables from the menu, and recovers from an error', fakeAsync(() => {
    actions.setEnabled.and.returnValue(of(restConnection()));
    render();
    menuItem(openMenu('shop_api'), 'Enable').click();
    fixture.detectChanges();
    expect(actions.setEnabled).toHaveBeenCalledWith(jasmine.objectContaining({ id: 9 }), true);
    expect(row('shop_api').textContent).toContain('Active');
    actions.setEnabled.and.returnValue(throwError(() => new ApiError(500, 'x')));
    menuItem(openMenu('sales_dw'), 'Disable').click();
    fixture.detectChanges();
    expect(actions.setEnabled).toHaveBeenCalledWith(jasmine.objectContaining({ id: 7 }), false);
    expect(row('sales_dw').querySelector<HTMLButtonElement>('[data-test="row-menu"]')!.disabled).toBeFalse();
  }));

  it('removes a deleted connection from the list', fakeAsync(() => {
    actions.delete.and.resolveTo(true);
    render();
    menuItem(openMenu('budgets'), 'Delete').click();
    flush();
    fixture.detectChanges();
    expect(keys()).toEqual(['sales_dw', 'shop_api', 'erp']);
    actions.delete.and.resolveTo(false);
    menuItem(openMenu('sales_dw'), 'Delete').click();
    flush();
    fixture.detectChanges();
    expect(rows().length).toBe(3);
  }));

  it('shows an empty state and an error state', fakeAsync(() => {
    api.list.and.returnValue(of([]));
    render();
    expect(el.textContent).toContain('Connect your first data source');
    expect(el.querySelector('a[href="/data/get"]')).not.toBeNull();
    api.list.and.returnValue(throwError(() => new ApiError(500, 'down')));
    render();
    expect(el.textContent).toContain('Could not load the connections');
  }));
});
