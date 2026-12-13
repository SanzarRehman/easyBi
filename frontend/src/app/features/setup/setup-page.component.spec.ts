import { ComponentFixture, TestBed, fakeAsync, flush, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { ConnectionApi } from '@core/api/connection-api.service';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { JoinCheck, Readiness } from '@core/api/knowledge-models';
import { SetupApi } from '@core/api/setup-api.service';
import { SetupStatus } from '@core/api/setup-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { SchemaPrepareService } from '@features/knowledge/schema-prepare.service';
import { CreateService } from '@layout/create.service';
import { of, throwError } from 'rxjs';
import { overview, status, steps } from './setup-fixtures';
import { SETUP_POLL_MS, SetupPageComponent } from './setup-page.component';
import { SetupAction } from './setup-steps';

describe('SetupPageComponent', () => {
  let fixture: ComponentFixture<SetupPageComponent>;
  let el: HTMLElement;
  let setup: { connections: jasmine.Spy; status: jasmine.Spy };
  let connections: jasmine.SpyObj<ConnectionApi>;
  let knowledge: jasmine.SpyObj<KnowledgeApi>;
  let preparer: jasmine.SpyObj<SchemaPrepareService>;
  let creator: jasmine.SpyObj<CreateService>;
  let toast: jasmine.SpyObj<ToastService>;
  let navigate: jasmine.Spy;

  function configure(current: SetupStatus = status()): void {
    setup = {
      connections: jasmine.createSpy('connections').and.returnValue(of(overview())),
      status: jasmine.createSpy('status').and.returnValue(of(current)),
    };
    connections = jasmine.createSpyObj<ConnectionApi>('ConnectionApi', ['testSaved', 'scan']);
    knowledge = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['startJoinCheck', 'setAiUse']);
    preparer = jasmine.createSpyObj<SchemaPrepareService>('SchemaPrepareService', ['prepare']);
    creator = jasmine.createSpyObj<CreateService>('CreateService', ['create']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error', 'warning']);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: SetupApi, useValue: setup },
        { provide: ConnectionApi, useValue: connections },
        { provide: KnowledgeApi, useValue: knowledge },
        { provide: SchemaPrepareService, useValue: preparer },
        { provide: CreateService, useValue: creator },
        { provide: ToastService, useValue: toast },
      ],
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
  }

  /** Call inside fakeAsync: the resources load after the first change detection. */
  function render(inputs: { connectionId?: string; schemaId?: string; schema?: string } = {}): void {
    fixture = TestBed.createComponent(SetupPageComponent);
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
    settle();
    el = fixture.nativeElement;
  }

  function settle(): void {
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  const q = <T extends HTMLElement = HTMLElement>(s: string) => el.querySelector<T>(s);
  const run = (a: Partial<SetupAction>) => (fixture.componentInstance['run'] as (a: SetupAction) => Promise<void>).call(fixture.componentInstance, { label: 'x', icon: 'plug', ...a } as SetupAction);

  it('without a connection lists every connection', fakeAsync(() => {
    configure();
    render();
    expect(setup.status).not.toHaveBeenCalled();
    expect(el.querySelectorAll('[data-test="setup-connection"]').length).toBe(2);
    const picker = q<HTMLSelectElement>('[data-test="setup-connection-picker"]')!;
    expect(picker.options.length).toBe(3);
    expect(picker.value).toBe('');
  }));

  it('shows the steps of a connection with its progress and next step', fakeAsync(() => {
    configure();
    render({ connectionId: '4' });
    expect(setup.status).toHaveBeenCalledWith(4, null);
    expect(q('[data-test="setup-summary"]')!.textContent).toContain('Sales DB');
    expect(q('[data-test="setup-progress"]')!.textContent).toContain('2 of 5 required steps done');
    expect(q('[role="progressbar"]')!.getAttribute('aria-valuenow')).toBe('40');
    expect(q('[data-test="setup-score"]')!.textContent).toContain('41');
    expect(q('[data-test="setup-next"]')!.textContent).toContain('Describe with AI');
    const all = el.querySelectorAll('[data-test="setup-step"]');
    expect(all.length).toBe(7);
    expect(el.querySelectorAll('.step--next').length).toBe(1);
    expect(q('.step--next')!.getAttribute('data-step')).toBe('DESCRIBE');
    expect(q<HTMLSelectElement>('[data-test="setup-schema-picker"]')!.options.length).toBe(2);
    expect(q<HTMLSelectElement>('[data-test="setup-connection-picker"]')!.value).toBe('4');
  }));

  it('says when the schema is outside the scope, when it is ready and when there is no schema', fakeAsync(() => {
    configure(status({ schema: { ...status().schema!, inScope: false }, ready: true }));
    render({ connectionId: '4', schemaId: '9' });
    expect(setup.status).toHaveBeenCalledWith(4, 9);
    expect(el.textContent).toContain('Outside graph scope');
    expect(q('[data-test="setup-next"]')!.textContent).toContain('Ready for questions');

    TestBed.resetTestingModule();
    configure(status({ schema: null, schemas: [], detail: null }));
    render({ connectionId: '4' });
    expect(q('[data-test="setup-no-schema"]')).not.toBeNull();
    expect(q('[data-test="setup-schema-picker"]')).toBeNull();
  }));

  it('pickers change the URL', fakeAsync(() => {
    configure();
    render({ connectionId: '4' });
    const schemaPicker = q<HTMLSelectElement>('[data-test="setup-schema-picker"]')!;
    schemaPicker.value = '10';
    schemaPicker.dispatchEvent(new Event('change'));
    expect(navigate).toHaveBeenCalledWith(['/setup', 4, 10]);
    const picker = q<HTMLSelectElement>('[data-test="setup-connection-picker"]')!;
    picker.value = '5';
    picker.dispatchEvent(new Event('change'));
    expect(navigate).toHaveBeenCalledWith(['/setup', 5]);
    picker.value = '';
    picker.dispatchEvent(new Event('change'));
    expect(navigate).toHaveBeenCalledWith(['/setup']);
  }));

  it('/setup?schema=ID opens the connection that holds it', fakeAsync(() => {
    configure();
    render({ schema: '10' });
    expect(navigate).toHaveBeenCalledWith(['/setup', 4, 10], { replaceUrl: true });
  }));

  it('runs tests, scans, preparing and join checks in place, then reloads', fakeAsync(() => {
    configure();
    render({ connectionId: '4' });
    connections.testSaved.and.returnValue(of({ ok: true, millis: 12, serverVersion: null, message: null }));
    void run({ kind: 'test' });
    flush();
    expect(connections.testSaved).toHaveBeenCalledWith(4, { silent: false });
    expect(toast.success).toHaveBeenCalledWith('“Sales DB” answered in 12 ms.');
    connections.testSaved.and.returnValue(of({ ok: false, millis: 12, serverVersion: null, message: 'refused' }));
    void run({ kind: 'test' });
    flush();
    expect(toast.error).toHaveBeenCalledWith('refused', 'Test failed');

    connections.scan.and.returnValue(of(77));
    void run({ kind: 'scan' });
    flush();
    expect(connections.scan).toHaveBeenCalledWith(4);
    expect(toast.success).toHaveBeenCalledWith('Scan #77 started. This page follows it.');

    preparer.prepare.and.resolveTo(true);
    void run({ kind: 'prepare' });
    flush();
    expect(preparer.prepare).toHaveBeenCalledWith(9, 'sales');

    knowledge.startJoinCheck.and.returnValue(of({} as JoinCheck));
    void run({ kind: 'check-joins' });
    flush();
    expect(knowledge.startJoinCheck).toHaveBeenCalledWith(9);

    connections.scan.and.returnValue(throwError(() => new ApiError(409, 'A scan is already running')));
    void run({ kind: 'scan' });
    flush();
    settle();
    expect(setup.status.calls.count()).toBeGreaterThan(1);
  }));

  it('opens Ask, the Create dialogs and links', fakeAsync(() => {
    configure();
    render({ connectionId: '4' });
    void run({ kind: 'ask' });
    flush();
    expect(navigate).toHaveBeenCalledWith(['/ask']);
    creator.create.and.resolveTo();
    void run({ kind: 'create-report' });
    flush();
    expect(creator.create).toHaveBeenCalledWith('report');
    void run({ kind: 'create-dashboard' });
    flush();
    expect(creator.create).toHaveBeenCalledWith('dashboard');
    void run({ kind: 'link', link: ['/knowledge'], queryParams: { tab: 'inbox' } });
    flush();
    expect(navigate).toHaveBeenCalledWith(['/knowledge'], { queryParams: { tab: 'inbox' } });
  }));

  it('a step button runs its action', fakeAsync(() => {
    configure();
    render({ connectionId: '4' });
    preparer.prepare.and.resolveTo(false);
    const prepare = Array.from(el.querySelectorAll<HTMLButtonElement>('button[data-test="step-action"]')).find((b) => b.textContent!.includes('Describe with AI'))!;
    prepare.click();
    flush();
    expect(preparer.prepare).toHaveBeenCalledWith(9, 'sales');
  }));

  it('changes what Ask may read', fakeAsync(() => {
    configure();
    render({ connectionId: '4' });
    knowledge.setAiUse.and.returnValue(of({} as Readiness));
    const select = q<HTMLSelectElement>('[data-test="ai-use"]')!;
    select.value = 'APPROVED_ONLY';
    select.dispatchEvent(new Event('change'));
    flush();
    expect(knowledge.setAiUse).toHaveBeenCalledWith(9, 'APPROVED_ONLY');
    expect(toast.success).toHaveBeenCalledWith('Ask now reads only reviewed text in sales.');
    knowledge.setAiUse.calls.reset();
    void (fixture.componentInstance['setAiUse'] as (v: string) => Promise<void>).call(fixture.componentInstance, 'DRAFTS');
    flush();
    expect(knowledge.setAiUse).not.toHaveBeenCalled();
  }));

  it('follows running jobs until they end', fakeAsync(() => {
    configure(status({ steps: steps({ SCAN: 'IN_PROGRESS' }) }));
    render({ connectionId: '4' });
    expect(setup.status.calls.count()).toBe(1);
    setup.status.and.returnValue(of(status()));
    tick(SETUP_POLL_MS);
    settle();
    expect(setup.status.calls.count()).toBe(2);
    tick(SETUP_POLL_MS * 2);
    settle();
    expect(setup.status.calls.count()).toBe(2);
  }));

  it('reloads when the user comes back to the tab', fakeAsync(() => {
    configure();
    render({ connectionId: '4' });
    document.dispatchEvent(new Event('visibilitychange'));
    settle();
    expect(setup.status.calls.count()).toBe(2);
    expect(setup.connections.calls.count()).toBe(2);
  }));

  it('shows errors with a retry', fakeAsync(() => {
    configure();
    setup.status.and.returnValue(throwError(() => new ApiError(404, 'Connection not found')));
    render({ connectionId: '99' });
    expect(q('eb-error-state')).not.toBeNull();
    TestBed.resetTestingModule();
    configure();
    setup.connections.and.returnValue(throwError(() => new ApiError(500, 'down')));
    render();
    expect(q('eb-error-state')).not.toBeNull();
  }));
});
