import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { VirtualTableApi } from '@core/api/virtual-table-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { SchemaCache } from '@features/catalog/schema-cache.service';
import { of, throwError } from 'rxjs';
import { ConnectionActions } from '../connection-actions.service';
import { POSTGRES_FIELDS, TYPES, connection, copyConnection, copyOverview, csvConnection, importedTable, restConnection } from '../testing/connection-fixtures';
import { ConnectionDetailComponent, settingRows } from './connection-detail.component';

describe('settingRows', () => {
  it('lists settings in field order, secrets only as set or not', () => {
    const c = connection({ config: { host: 'db', port: 5432, ssl: true, off: false, schemas: ['a', 'b'], headers: { X: '1', Y: '2' }, empty: '' }, secretsSet: { password: false } });
    const fields = [
      { name: 'host', label: 'Host', secret: false, kind: 'text' },
      { name: 'password', label: 'Password', secret: true, kind: 'password' },
      { name: 'apiKey', label: 'API key', secret: true, kind: 'password' },
      { name: 'port', label: 'Port', secret: false, kind: 'number' },
      { name: 'ssl', label: 'SSL', secret: false, kind: 'boolean' },
      { name: 'off', label: 'Off', secret: false, kind: 'boolean' },
      { name: 'schemas', label: 'Schemas', secret: false, kind: 'list' },
      { name: 'headers', label: 'Headers', secret: false, kind: 'keyvalue' },
      { name: 'empty', label: 'Empty', secret: false, kind: 'text' },
      { name: 'missing', label: 'Missing', secret: false, kind: 'text' },
    ];
    expect(settingRows(c, fields)).toEqual([
      { label: 'Host', value: 'db', secret: false },
      { label: 'Password', value: 'Not set', secret: true },
      { label: 'Port', value: '5432', secret: false },
      { label: 'SSL', value: 'Yes', secret: false },
      { label: 'Off', value: 'No', secret: false },
      { label: 'Schemas', value: 'a, b', secret: false },
      { label: 'Headers', value: 'X, Y', secret: false },
    ]);
  });
});

describe('ConnectionDetailComponent', () => {
  let fixture: ComponentFixture<ConnectionDetailComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let actions: jasmine.SpyObj<ConnectionActions>;
  let router: Router;
  let virtualTables: jasmine.SpyObj<VirtualTableApi>;

  beforeEach(() => {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['get', 'types', 'tables', 'runs', 'list', 'copies']);
    api.list.and.returnValue(of([connection(), copyConnection()]));
    api.copies.and.returnValue(of(copyOverview()));
    virtualTables = jasmine.createSpyObj<VirtualTableApi>('VirtualTableApi', ['list']);
    virtualTables.list.and.returnValue(of([]));
    api.get.and.returnValue(of(connection({ lastScan: { id: 3, status: 'SUCCEEDED', startedAt: '2026-12-10T10:00:00Z' } as never })));
    api.types.and.returnValue(of(TYPES));
    api.tables.and.returnValue(of([]));
    api.runs.and.returnValue(of([]));
    actions = jasmine.createSpyObj<ConnectionActions>('ConnectionActions', ['test', 'scan', 'setEnabled', 'delete']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ConnectionApi, useValue: api },
        { provide: VirtualTableApi, useValue: virtualTables },
        { provide: AuthService, useValue: { hasAnyRole: () => true } },
        { provide: ConnectionActions, useValue: actions },
        { provide: SchemaCache, useValue: { invalidate: () => undefined } },
      ],
    });
    router = TestBed.inject(Router);
  });

  function render(id = '7', tab?: string): void {
    fixture = TestBed.createComponent(ConnectionDetailComponent);
    fixture.componentRef.setInput('id', id);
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
  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!;

  it('a live connection: summary, settings with field labels, catalog link and Custom SQL and Copies tabs', fakeAsync(() => {
    render();
    expect(q('h1')!.textContent).toContain('Sales DW');
    expect(q('[data-test="status"]')!.textContent).toContain('Active');
    expect(q('a[href="/catalog?connectionId=7"]')!.textContent).toContain('Browse in catalog');
    expect(q('a[href="/scans/3"]')).not.toBeNull();
    expect(Array.from(el.querySelectorAll('[role="tab"]')).map((t) => t.textContent!.trim())).toEqual(['Overview', 'Custom SQL tables', 'Copies']);
    const settings = q('[aria-labelledby="settings-heading"]')!.textContent!;
    expect(settings).toContain(POSTGRES_FIELDS[0].label);
    expect(settings).toContain('db.local');
    expect(settings).toContain('Set');
    expect(q('a[href="/data/connections/7/edit"]')!.textContent).toContain('Edit settings');
  }));

  it('tests, scans and toggles the connection', fakeAsync(() => {
    actions.test.and.returnValue(of(connection({ lastTestOk: false, lastError: 'refused', status: 'ERROR' })));
    actions.scan.and.returnValue(of(4));
    actions.setEnabled.and.returnValue(of(connection({ status: 'DISABLED' })));
    render();
    expect(q('[data-test="detail-setup"]')!.getAttribute('href')).toBe('/setup/7');
    q<HTMLButtonElement>('[data-test="detail-test"]')!.click();
    fixture.detectChanges();
    expect(q('[data-test="status"]')!.textContent).toContain('Error');
    expect(el.textContent).toContain('refused');
    button('Scan tables').click();
    flush();
    fixture.detectChanges();
    expect(actions.scan).toHaveBeenCalled();
    expect(api.get).toHaveBeenCalledTimes(2);
    button('Disable').click();
    fixture.detectChanges();
    expect(actions.setEnabled).toHaveBeenCalledWith(jasmine.objectContaining({ id: 7 }), false);
    expect(button('Enable')).toBeTruthy();
    actions.setEnabled.and.returnValue(throwError(() => new ApiError(500, 'x')));
    button('Enable').click();
    fixture.detectChanges();
    expect(button('Enable').disabled).toBeFalse();
  }));

  it('deletes and goes back to the list', fakeAsync(() => {
    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    actions.delete.and.resolveTo(true);
    render();
    q<HTMLButtonElement>('[data-test="detail-delete"]')!.click();
    flush();
    expect(nav).toHaveBeenCalledWith(['/data/connections']);
  }));

  it('a server-defined connection can only be renamed', fakeAsync(() => {
    api.get.and.returnValue(of(connection({ origin: 'PROPERTIES', editable: false })));
    render();
    expect(el.textContent).toContain('Defined in server configuration');
    expect(q('[data-test="detail-delete"]')).toBeNull();
    expect(q('a[href="/data/connections/7/edit"]')!.textContent).toContain('Rename');
  }));

  it('an import connection has Imported tables and Run history tabs', fakeAsync(() => {
    api.get.and.returnValue(of(csvConnection({ tableCount: 2 })));
    const nav = spyOn(router, 'navigate').and.resolveTo(true);
    render('8', 'tables');
    expect(q('a[href="/data/connections/8/upload"]')).not.toBeNull();
    expect(q('[role="tabpanel"]')!.id).toBe('conn-panel-tables');
    expect(q('eb-imported-tables')!.textContent).toContain('No tables imported yet');
    q<HTMLButtonElement>('#conn-tab-runs')!.click();
    settle();
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { tab: 'runs' } }));
    expect(q('eb-run-history')!.textContent).toContain('No loads yet');
    q<HTMLButtonElement>('#conn-tab-overview')!.click();
    fixture.detectChanges();
    expect(nav).toHaveBeenCalledWith([], jasmine.objectContaining({ queryParams: { tab: null } }));
    expect(q('#settings-heading')).not.toBeNull();
  }));

  it('an API connection links to the endpoint import; settings fall back to raw names without types', fakeAsync(() => {
    api.get.and.returnValue(of(restConnection()));
    api.types.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render('9');
    expect(q('a[href="/data/connections/9/api-import"]')).not.toBeNull();
    expect(el.textContent).toContain('baseUrl');
  }));

  it('a live connection lists its custom SQL tables and its copies in tabs', fakeAsync(() => {
    render('7', 'sql');
    expect(q('[role="tabpanel"]')!.id).toBe('conn-panel-sql');
    expect(virtualTables.list).toHaveBeenCalledWith(7);
    expect(q('a[data-test="vt-new"]')!.getAttribute('href')).toBe('/catalog/custom-sql/new?connectionId=7');
    render('7', 'copies');
    expect(api.copies).toHaveBeenCalledWith(7);
    expect(el.querySelectorAll('[data-test="copied-table"]').length).toBe(2);
    render('7', 'tables');
    expect(q('[role="tabpanel"]')!.id).toBe('conn-panel-overview');
  }));

  it('a database copy is labelled as such and links back to the connection it copies', fakeAsync(() => {
    api.get.and.returnValue(of(copyConnection()));
    api.tables.and.returnValue(of([importedTable({ sourceKind: 'DATABASE', options: { sourceConnection: 'sales_dw' } })]));
    render('12');
    expect(el.textContent).toContain('Database copy');
    expect(q('[data-test="copy-source"] a')!.getAttribute('href')).toBe('/data/connections/7?tab=copies');
    expect(q('[data-test="copy-more"]')!.getAttribute('href')).toBe('/data/connections/7?tab=copies');
    expect(Array.from(el.querySelectorAll('[role="tab"]')).map((t) => t.textContent!.trim()).some((t) => t.startsWith('Copied tables'))).toBeTrue();
  }));

  it('a database copy without a source key finds its source by name', fakeAsync(() => {
    api.get.and.returnValue(of(copyConnection()));
    api.tables.and.returnValue(throwError(() => new ApiError(500, 'x')));
    render('12');
    expect(q('[data-test="copy-source"]')!.textContent).toContain('Sales DW');
  }));

  it('shows an error when the connection cannot be loaded', fakeAsync(() => {
    api.get.and.returnValue(throwError(() => new ApiError(404, 'Not found')));
    render();
    expect(q('eb-error-state')).not.toBeNull();
  }));
});
