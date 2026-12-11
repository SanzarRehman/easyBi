import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView } from '@core/api/connection-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { TYPES, connection, csvConnection, restConnection } from '../testing/connection-fixtures';
import { ConnectionWizardComponent } from './connection-wizard.component';

describe('ConnectionWizardComponent', () => {
  let fixture: ComponentFixture<ConnectionWizardComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConnectionApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let navigate: jasmine.Spy;

  function setup(): void {
    api = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['types', 'get', 'test', 'testSaved', 'create', 'update', 'scan']);
    api.types.and.returnValue(of(TYPES));
    api.get.and.returnValue(of(connection()));
    api.test.and.returnValue(of({ ok: true, millis: 42, serverVersion: 'PostgreSQL 16.4', message: null }));
    api.testSaved.and.returnValue(of({ ok: true, millis: 7, serverVersion: 'PostgreSQL 15', message: null }));
    api.create.and.callFake((r) => of(connection({ id: 70, name: r.name, key: r.key ?? 'derived' })));
    api.update.and.callFake((id, r) => of(connection({ id, name: r.name ?? 'x' })));
    api.scan.and.returnValue(of(88));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'info']);
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: ConnectionApi, useValue: api }, { provide: ToastService, useValue: toast }],
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
  }

  async function render(inputs: { type?: string; id?: number }): Promise<void> {
    fixture = TestBed.createComponent(ConnectionWizardComponent);
    if (inputs.type) fixture.componentRef.setInput('type', inputs.type);
    if (inputs.id) fixture.componentRef.setInput('id', String(inputs.id));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!;
  function type(selector: string, value: string, event = 'input'): void {
    const input = q<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }
  function fillPostgres(): void {
    type('#conn-name', 'Sales DW');
    type('#conn-host', 'db.local');
    type('#conn-database', 'sales');
    type('#conn-username', 'bi');
    type('#conn-password', 'pw');
  }
  async function submit(): Promise<void> {
    q<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  describe('new connection', () => {
    beforeEach(setup);

    it('shows the steps, the type and its settings form; the key preview follows the name', async () => {
      await render({ type: 'POSTGRESQL' });
      expect(q('[aria-current="step"]')!.textContent).toContain('Connect');
      expect(q('h1')!.textContent).toContain('Connect to PostgreSQL');
      expect(q('#conn-host')).not.toBeNull();
      expect(q<HTMLInputElement>('#conn-password')!.type).toBe('password');
      type('#conn-name', 'Sales DW (EU)');
      expect(q('#conn-key-hint')!.textContent).toContain('sales_dw_eu');
      type('#conn-key', '9bad');
      expect(q('#conn-key-hint')!.textContent).toContain('Start with a letter');
    });

    it('does not save an incomplete form; errors appear and focus moves to the first one', fakeAsync(() => {
      void render({ type: 'POSTGRESQL' });
      flush();
      fixture.detectChanges();
      q<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));
      fixture.detectChanges();
      flush();
      expect(api.create).not.toHaveBeenCalled();
      expect(q('#conn-name-error')!.textContent).toContain('Give the connection a name');
      expect(q('#conn-host-error')).not.toBeNull();
      expect(document.activeElement).toBe(q('#conn-name'));
    }));

    it('tests the settings: password in secrets, never in config; shows latency and version', async () => {
      await render({ type: 'POSTGRESQL' });
      fillPostgres();
      button('Test connection').click();
      fixture.detectChanges();
      expect(api.test).toHaveBeenCalledWith({
        type: 'POSTGRESQL',
        config: { host: 'db.local', port: 5432, database: 'sales', username: 'bi', sslMode: 'prefer', maxConnections: 4 },
        secrets: { password: 'pw' },
        connectionId: null,
      });
      const result = q('[data-test="test-ok"]')!;
      expect(result.textContent).toContain('Connected in 42 ms');
      expect(result.textContent).toContain('PostgreSQL 16.4');
      expect(result.closest('[aria-live="polite"]')).not.toBeNull();
      // Changing a setting clears the old result.
      type('#conn-host', 'other');
      expect(q('[data-test="test-ok"]')).toBeNull();
    });

    it('shows a failed test and a test that could not run', async () => {
      await render({ type: 'POSTGRESQL' });
      fillPostgres();
      api.test.and.returnValue(of({ ok: false, millis: 3000, serverVersion: null, message: 'Connection refused' }));
      button('Test connection').click();
      fixture.detectChanges();
      expect(q('[data-test="test-failed"]')!.textContent).toContain('Connection refused');
      api.test.and.returnValue(throwError(() => new ApiError(400, "'Host' is required")));
      button('Test connection').click();
      fixture.detectChanges();
      expect(q('[data-test="test-error"]')!.textContent).toContain("'Host' is required");
    });

    it('a test of an incomplete form shows the errors instead', async () => {
      await render({ type: 'POSTGRESQL' });
      button('Test connection').click();
      fixture.detectChanges();
      expect(api.test).not.toHaveBeenCalled();
      expect(q('#conn-host-error')).not.toBeNull();
    });

    it('saves a live database, then offers a scan with a link to its progress', async () => {
      await render({ type: 'POSTGRESQL' });
      fillPostgres();
      type('#conn-key', 'sales');
      await submit();
      expect(api.create).toHaveBeenCalledWith(
        jasmine.objectContaining({ name: 'Sales DW', key: 'sales', type: 'POSTGRESQL', secrets: { password: 'pw' } }),
        { silent: true },
      );
      expect(q('[aria-current="step"]')!.textContent).toContain('Load data');
      expect(q('#wizard-load-heading')!.textContent).toContain('“Sales DW” is connected');
      button('Scan tables now').click();
      fixture.detectChanges();
      expect(api.scan).toHaveBeenCalledWith(70, null, { silent: true });
      expect(el.textContent).toContain('Scan #88 started');
      expect(q<HTMLAnchorElement>('a[href="/scans?connectionId=70"]')).not.toBeNull();
    });

    it('a scan that does not start says why', async () => {
      await render({ type: 'POSTGRESQL' });
      fillPostgres();
      await submit();
      api.scan.and.returnValue(throwError(() => new ApiError(409, 'A scan is already running')));
      button('Scan tables now').click();
      fixture.detectChanges();
      expect(q('[role="alert"]')!.textContent).toContain('A scan is already running');
    });

    it('CSV goes on to the upload step, REST API to the request step', async () => {
      api.create.and.returnValue(of(csvConnection()));
      await render({ type: 'CSV' });
      expect(el.textContent).toContain('Save, then upload a file');
      type('#conn-name', 'Budgets');
      await submit();
      expect(api.create.calls.mostRecent().args[0]).toEqual({ name: 'Budgets', key: null, type: 'CSV', config: {}, secrets: {} });
      expect(navigate).toHaveBeenCalledWith(['/data/connections', 8, 'upload'], { queryParams: { wizard: 1 } });

      api.create.and.returnValue(of(restConnection()));
      await render({ type: 'REST_API' });
      type('#conn-name', 'Shop');
      type('#conn-baseUrl', 'https://shop.example.com');
      type('#conn-authType', 'BEARER', 'change');
      type('#conn-token', 't0ken');
      await submit();
      expect(api.create.calls.mostRecent().args[0].secrets).toEqual({ token: 't0ken' });
      expect(navigate).toHaveBeenCalledWith(['/data/connections', 9, 'api-import'], { queryParams: { wizard: 1 } });
    });

    it('shows the server message when saving fails (e.g. duplicate name)', async () => {
      api.create.and.returnValue(throwError(() => new ApiError(409, 'A connection with this name or key already exists')));
      await render({ type: 'CSV' });
      type('#conn-name', 'Budgets');
      await submit();
      expect(q('#wizard-save-error')!.textContent).toContain('already exists');
      expect(navigate).not.toHaveBeenCalled();
    });

    it('explains an unavailable type and an unknown one', async () => {
      await render({ type: 'EXCEL' });
      expect(q('[role="alert"]')!.textContent).toContain('No data store is configured');
      expect(q<HTMLButtonElement>('[data-test="save-connection"]')!.disabled).toBeTrue();
      await render({ type: 'ORACLE' });
      expect(el.textContent).toContain('Unknown data source');
    });

    it('shows a load error', async () => {
      api.types.and.returnValue(throwError(() => new ApiError(503, 'Down')));
      await render({ type: 'POSTGRESQL' });
      expect(q('[role="alert"]')!.textContent).toContain('Down');
    });
  });

  describe('editing', () => {
    beforeEach(setup);

    it('prefills settings; a kept password stays out of the request; then goes to the connection', async () => {
      await render({ id: 7 });
      expect(q('h1')!.textContent).toContain('Edit Sales DW');
      expect(q<HTMLInputElement>('#conn-host')!.value).toBe('db.local');
      expect(q('[data-field="password"] [data-test="secret-set"]')).not.toBeNull();
      expect(q('#conn-key')).toBeNull();
      type('#conn-host', 'db2.local');
      await submit();
      const [id, request] = api.update.calls.mostRecent().args;
      expect(id).toBe(7);
      expect(request.secrets).toEqual({});
      expect(request.clearSecrets).toBeUndefined();
      expect(request.config!['host']).toBe('db2.local');
      expect(toast.success).toHaveBeenCalled();
      expect(navigate).toHaveBeenCalledWith(['/data/connections', 7]);
    });

    it('tests an edit with the stored secrets (connectionId) and can clear a secret', async () => {
      await render({ id: 7 });
      button('Test connection').click();
      expect(api.test.calls.mostRecent().args[0].connectionId).toBe(7);
      expect(api.test.calls.mostRecent().args[0].secrets).toEqual({});
      Array.from(q('[data-field="password"]')!.querySelectorAll('button')).find((b) => b.textContent!.includes('Clear'))!.click();
      fixture.detectChanges();
      await submit();
      expect(api.update.calls.mostRecent().args[1].clearSecrets).toEqual(['password']);
    });

    it('a connection from the server configuration only renames, and tests the saved settings', async () => {
      api.get.and.returnValue(of(connection({ origin: 'PROPERTIES', editable: false } as Partial<ConnectionView>)));
      await render({ id: 7 });
      expect(q('[data-test="read-only"]')!.textContent).toContain('Defined in server configuration');
      expect(q<HTMLInputElement>('#conn-host')!.disabled).toBeTrue();
      button('Test connection').click();
      expect(api.testSaved).toHaveBeenCalledWith(7);
      type('#conn-name', 'Source');
      await submit();
      expect(api.update).toHaveBeenCalledWith(7, { name: 'Source' }, { silent: true });
    });
  });
});
