import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { Readiness } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { readiness } from './knowledge-fixtures';
import { ReadinessPanelComponent } from './readiness-panel.component';
import { SchemaPrepareService } from './schema-prepare.service';

describe('ReadinessPanelComponent', () => {
  let fixture: ComponentFixture<ReadinessPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let preparer: jasmine.SpyObj<SchemaPrepareService>;

  function setup(schemas: Readiness[], canManage: boolean): void {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['setAiUse']);
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success']);
    preparer = jasmine.createSpyObj<SchemaPrepareService>('SchemaPrepareService', ['prepare']);
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }, { provide: SchemaPrepareService, useValue: preparer }],
    });
    fixture = TestBed.createComponent(ReadinessPanelComponent);
    fixture.componentRef.setInput('schemas', schemas);
    fixture.componentRef.setInput('canManage', canManage);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  it('shows a card per schema with its score, meters and next steps', () => {
    setup([readiness(), readiness({ schemaId: 2, schema: 'sales', score: 90 })], false);
    const cards = el.querySelectorAll('[data-test="readiness-card"]');
    expect(cards.length).toBe(2);
    expect(cards[0].querySelector('[data-test="score"]')!.className).toContain('score--warning');
    expect(cards[1].querySelector('[data-test="score"]')!.className).toContain('score--success');
    expect(cards[0].textContent).toContain('Tables described');
    expect(cards[0].querySelector('[data-test="next-steps"]')!.textContent).toContain('Review 3 suggested joins');
    expect(el.querySelector('[data-test="ai-use"]')).toBeNull();
    expect(cards[0].textContent).toContain('Reviewed text, and AI drafts marked as drafts');
    expect(cards[1].querySelector('[data-test="setup-link"]')!.getAttribute('href')).toBe('/setup?schema=2');
  });

  it('says when no schema is in scope', () => {
    setup([], true);
    expect(el.querySelector('[data-test="no-schemas"]')).not.toBeNull();
  });

  it('lets admins change what Ask may read', () => {
    setup([readiness()], true);
    const updated = readiness({ aiUse: 'APPROVED_ONLY' });
    api.setAiUse.and.returnValue(of(updated));
    let emitted: Readiness | undefined;
    fixture.componentInstance.changed.subscribe((r) => (emitted = r));
    const select = el.querySelector<HTMLSelectElement>('[data-test="ai-use"]')!;
    expect(select.value).toBe('DRAFTS');
    select.value = 'APPROVED_ONLY';
    select.dispatchEvent(new Event('change'));
    expect(api.setAiUse).toHaveBeenCalledWith(1, 'APPROVED_ONLY');
    expect(emitted).toBe(updated);
    expect(toast.success.calls.mostRecent().args[0]).toContain('only reviewed text');

    fixture.componentInstance.setAiUse(readiness(), 'DRAFTS');
    expect(api.setAiUse).toHaveBeenCalledTimes(1);

    api.setAiUse.and.returnValue(of(readiness()));
    fixture.componentInstance.setAiUse(updated, 'DRAFTS');
    expect(toast.success.calls.mostRecent().args[0]).toContain('AI drafts');

    api.setAiUse.and.returnValue(throwError(() => new Error('no')));
    fixture.componentInstance.setAiUse(readiness(), 'APPROVED_ONLY');
    expect(toast.success).toHaveBeenCalledTimes(2);
  });

  it('opens the inbox of a schema', () => {
    setup([readiness({ schemaId: 5 })], false);
    let opened: number | undefined;
    fixture.componentInstance.openInbox.subscribe((id) => (opened = id));
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Review inbox'))!.click();
    expect(opened).toBe(5);
  });

  it('prepares a schema (admins) and tells the page when something started', async () => {
    setup([readiness()], true);
    const prepared: number[] = [];
    fixture.componentInstance.prepared.subscribe((id) => prepared.push(id));
    const button = el.querySelector<HTMLButtonElement>('[data-test="prepare"]')!;
    preparer.prepare.and.resolveTo(true);
    button.click();
    await fixture.whenStable();
    expect(preparer.prepare).toHaveBeenCalledWith(readiness().schemaId, readiness().schema);
    expect(prepared).toEqual([readiness().schemaId]);
    preparer.prepare.and.resolveTo(false);
    button.click();
    await fixture.whenStable();
    expect(prepared.length).toBe(1);
  });

  it('has no Prepare button for stewards', () => {
    setup([readiness()], false);
    expect(el.querySelector('[data-test="prepare"]')).toBeNull();
  });
});
