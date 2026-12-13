import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { fakeAuth } from '../glossary/testing/glossary-fixtures';
import { readiness } from './knowledge-fixtures';
import { KnowledgePageComponent } from './knowledge-page.component';

describe('KnowledgePageComponent', () => {
  let fixture: ComponentFixture<KnowledgePageComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let router: Router;

  async function setup(roles: Role[], url = '/knowledge'): Promise<void> {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['readiness', 'inbox', 'columnNames', 'setAiUse', 'typeJoin', 'decide', 'applyName', 'joinChecks', 'joinAmbiguities', 'joinPreferences', 'documents', 'changes', 'feedback', 'examples']);
    api.documents.and.returnValue(of([]));
    api.changes.and.returnValue(of([]));
    api.feedback.and.returnValue(of({ items: [], page: 0, size: 20, total: 0 }));
    api.examples.and.returnValue(of({ items: [], page: 0, size: 20, total: 0 }));
    api.joinChecks.and.returnValue(of([]));
    api.joinAmbiguities.and.returnValue(of([]));
    api.joinPreferences.and.returnValue(of([]));
    api.readiness.and.returnValue(of([readiness(), readiness({ schemaId: 2, schema: 'sales', joinsPending: 0, described: 3, reviewed: 3 })]));
    api.inbox.and.returnValue(of({ items: [], page: 0, size: 25, total: 0 }));
    api.columnNames.and.returnValue(of({ items: [], page: 0, size: 30, total: 0 }));
    api.setAiUse.and.returnValue(of(readiness({ aiUse: 'APPROVED_ONLY', score: 50 })));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([{ path: 'knowledge', component: KnowledgePageComponent }]),
        { provide: KnowledgeApi, useValue: api },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: AiStatusService, useValue: fakeAiStatus([]) },
        { provide: ToastService, useValue: jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning']) },
      ],
    });
    router = TestBed.inject(Router);
    await router.navigateByUrl(url);
    fixture = TestBed.createComponent(KnowledgePageComponent);
    el = fixture.nativeElement;
  }

  function settle(): void {
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  const tab = (label: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('[role="tab"]')).find((b) => b.textContent!.includes(label))!;

  it('opens on readiness, counts what awaits review and filters by schema', fakeAsync(async () => {
    await setup(['DATA_STEWARD']);
    settle();
    expect(el.querySelector('[data-test="metadata-io-menu"]')).withContext('knowledge pack import / export').not.toBeNull();
    expect(el.querySelectorAll('[data-test="readiness-card"]').length).toBe(2);
    expect(tab('Review inbox').textContent).toContain('7');
    const select = el.querySelector<HTMLSelectElement>('[data-test="schema"]')!;
    select.value = '2';
    select.dispatchEvent(new Event('change'));
    settle();
    expect(el.querySelectorAll('[data-test="readiness-card"]').length).toBe(1);
    expect(tab('Review inbox').textContent).toContain('0');
    expect(router.url).toBe('/knowledge?schema=2');
    expect(el.querySelector('[data-test="knowledge-setup"]')!.getAttribute('href')).toBe('/setup?schema=2');
    expect(el.querySelector('[data-test="ai-use"]')).toBeNull();
  }));

  it('reads the tab and schema from the URL, and moves between tabs', fakeAsync(async () => {
    await setup(['DATA_ADMIN'], '/knowledge?tab=names&schema=2');
    settle();
    expect(tab('Column names').getAttribute('aria-selected')).toBe('true');
    expect(api.columnNames).toHaveBeenCalledWith(jasmine.objectContaining({ schemaId: 2 }));
    tab('Joins').click();
    settle();
    expect(el.querySelector('eb-typed-join-panel')!.textContent).toContain('sales');
    expect(router.url).toBe('/knowledge?tab=joins&schema=2');
    tab('Review inbox').click();
    settle();
    expect(api.inbox).toHaveBeenCalledWith(jasmine.objectContaining({ schemaId: 2, type: 'DESCRIPTION' }));
    tab('Documents').click();
    settle();
    expect(api.documents).toHaveBeenCalledWith(2);
    expect(router.url).toBe('/knowledge?tab=documents&schema=2');
    tab('Changes').click();
    settle();
    expect(api.changes).toHaveBeenCalledWith(2, 'OPEN');
    expect(router.url).toBe('/knowledge?tab=changes&schema=2');
    tab('Answer feedback').click();
    settle();
    expect(api.feedback).toHaveBeenCalled();
    tab('Verified examples').click();
    settle();
    expect(api.examples).toHaveBeenCalled();
    expect(router.url).toBe('/knowledge?tab=examples&schema=2');
    tab('Readiness').click();
    settle();
    expect(router.url).toBe('/knowledge?schema=2');
    expect(el.querySelector('[data-test="knowledge-setup"]')!.getAttribute('href')).toBe('/setup?schema=2');
  }));

  it('shows column names of the first schema when none is chosen', fakeAsync(async () => {
    await setup(['DATA_ADMIN'], '/knowledge?tab=names&schema=abc');
    settle();
    expect(api.columnNames).toHaveBeenCalledWith(jasmine.objectContaining({ schemaId: 1 }));
    expect(el.textContent).toContain('Choose a schema above');
  }));

  it('opens the inbox of a schema from its card, and swaps in a changed card', fakeAsync(async () => {
    await setup(['DATA_ADMIN']);
    settle();
    const select = el.querySelector<HTMLSelectElement>('[data-test="ai-use"]')!;
    select.value = 'APPROVED_ONLY';
    select.dispatchEvent(new Event('change'));
    settle();
    expect(el.querySelector('[data-test="score"]')!.textContent).toContain('50');
    el.querySelector<HTMLButtonElement>('[data-test="readiness-card"] button')!.click();
    settle();
    expect(router.url).toBe('/knowledge?tab=inbox&schema=1');
    expect(api.readiness).toHaveBeenCalledTimes(1);
  }));

  it('shows a load error with retry', fakeAsync(async () => {
    await setup(['DATA_ADMIN']);
    api.readiness.and.returnValue(throwError(() => new Error('down')));
    settle();
    expect(el.querySelector('eb-error-state')).not.toBeNull();
  }));
});
