import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AiDescriptionsApi } from '@core/api/ai-descriptions-api.service';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { InboxItem, InboxPage } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { descriptionView } from '../ai/testing/ai-fixtures';
import { INBOX_PAGE_SIZE, InboxPanelComponent } from './inbox-panel.component';
import { inboxItem } from './knowledge-fixtures';

describe('InboxPanelComponent', () => {
  let fixture: ComponentFixture<InboxPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;

  const page = (items: InboxItem[], total = items.length): InboxPage => ({ items, page: 0, size: INBOX_PAGE_SIZE, total });
  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!;

  function setup(canDecide: boolean, items: InboxItem[] = [inboxItem(), inboxItem({ id: 8, title: 'act_hi_task', usage: 0, emptyWhenProfiled: true })], total?: number): void {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['inbox', 'decide']);
    api.inbox.and.returnValue(of(page(items, total)));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'warning']);
    const descriptions = jasmine.createSpyObj<AiDescriptionsApi>('AiDescriptionsApi', ['table', 'review', 'generate']);
    descriptions.table.and.returnValue(of(descriptionView()));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: KnowledgeApi, useValue: api },
        { provide: AiDescriptionsApi, useValue: descriptions },
        { provide: AiStatusService, useValue: fakeAiStatus([]) },
        { provide: ToastService, useValue: toast },
      ],
    });
    fixture = TestBed.createComponent(InboxPanelComponent);
    fixture.componentRef.setInput('schemaId', 1);
    fixture.componentRef.setInput('canDecide', canDecide);
    el = fixture.nativeElement;
  }

  function settle(): void {
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
  }

  it('lists drafted descriptions with their usage, drafts and emptiness', fakeAsync(() => {
    setup(false);
    settle();
    expect(api.inbox).toHaveBeenCalledWith({ schemaId: 1, type: 'DESCRIPTION', page: 0, size: INBOX_PAGE_SIZE });
    const items = el.querySelectorAll('[data-test="inbox-item"]');
    expect(items.length).toBe(2);
    expect(items[0].textContent).toContain('3 queries in 90 days');
    expect(items[0].textContent).toContain('4 columns in draft');
    expect(items[1].textContent).toContain('empty');
    expect(el.querySelector('[data-test="approve"]')).toBeNull();
    expect(el.querySelector('input[type="checkbox"]')).toBeNull();
  }));

  it('switches to joins and shows their confidence', fakeAsync(() => {
    setup(false);
    settle();
    api.inbox.and.returnValue(of(page([inboxItem({ type: 'JOIN', id: 3, title: 'a.x = b.y', confidence: 0.8, usage: 1, pendingColumns: 0 })])));
    button('Joins').click();
    settle();
    expect(api.inbox).toHaveBeenCalledWith({ schemaId: 1, type: 'JOIN', page: 0, size: INBOX_PAGE_SIZE });
    expect(el.textContent).toContain('80% confidence');
    expect(el.textContent).toContain('1 query in 90 days');
    expect(el.querySelector('a[href="/catalog/relationships"]')).not.toBeNull();
  }));

  it('shows an empty state per type', fakeAsync(() => {
    setup(true, []);
    settle();
    expect(el.textContent).toContain('No drafted descriptions to review');
    button('Joins').click();
    settle();
    expect(el.textContent).toContain('No suggested joins to review');
  }));

  it('approves the selected items and reports failures', fakeAsync(() => {
    setup(true);
    settle();
    let changed = 0;
    fixture.componentInstance.changed.subscribe(() => changed++);
    expect(el.querySelector<HTMLButtonElement>('[data-test="approve"]')!.disabled).toBeTrue();
    const boxes = el.querySelectorAll<HTMLInputElement>('input[type="checkbox"]');
    boxes[1].click();
    fixture.detectChanges();
    expect(el.textContent).toContain('1 selected');
    boxes[1].click();
    fixture.detectChanges();
    boxes[0].click(); // select all
    fixture.detectChanges();
    expect(el.textContent).toContain('2 selected');
    api.decide.and.returnValue(of({ done: 1, failed: [{ type: 'DESCRIPTION', id: 8, error: 'Nothing of this table awaits review.' }] }));
    el.querySelector<HTMLButtonElement>('[data-test="approve"]')!.click();
    settle();
    expect(api.decide).toHaveBeenCalledWith(
      [
        { type: 'DESCRIPTION', id: 7 },
        { type: 'DESCRIPTION', id: 8 },
      ],
      'APPROVE',
    );
    expect(toast.success).toHaveBeenCalledWith('Approved 1 item.');
    expect(toast.warning).toHaveBeenCalledWith('Nothing of this table awaits review.', '1 not decided');
    expect(changed).toBe(1);
    expect(el.textContent).toContain('0 selected');
    expect(api.inbox).toHaveBeenCalledTimes(2);
  }));

  it('rejects, and keeps the selection when the call fails', fakeAsync(() => {
    setup(true);
    settle();
    el.querySelectorAll<HTMLInputElement>('input[type="checkbox"]')[0].click();
    fixture.detectChanges();
    api.decide.and.returnValue(of({ done: 2, failed: [] }));
    el.querySelector<HTMLButtonElement>('[data-test="reject"]')!.click();
    settle();
    expect(api.decide.calls.mostRecent().args[1]).toBe('REJECT');
    expect(toast.success).toHaveBeenCalledWith('Rejected 2 items.');
    el.querySelectorAll<HTMLInputElement>('input[type="checkbox"]')[0].click();
    fixture.detectChanges();
    api.decide.and.returnValue(throwError(() => new Error('down')));
    el.querySelector<HTMLButtonElement>('[data-test="reject"]')!.click();
    settle();
    expect(el.textContent).toContain('2 selected');
  }));

  it('opens a description for editing in place and reloads after review', fakeAsync(() => {
    setup(true);
    settle();
    button('Edit').click();
    settle();
    expect(el.querySelector('eb-description-review')).not.toBeNull();
    (fixture.componentInstance as unknown as { reviewed(): void }).reviewed();
    settle();
    expect(el.querySelector('eb-description-review')).toBeNull();
    expect(api.inbox).toHaveBeenCalledTimes(2);
  }));

  it('pages through long inboxes', fakeAsync(() => {
    setup(false, [inboxItem()], 60);
    settle();
    expect(el.textContent).toContain('Page 1 of 3');
    button('Next').click();
    settle();
    expect(api.inbox.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ page: 1 }));
    button('Previous').click();
    settle();
    expect(api.inbox.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ page: 0 }));
  }));

  it('shows a load error', fakeAsync(() => {
    setup(false);
    api.inbox.and.returnValue(throwError(() => new Error('down')));
    settle();
    expect(el.querySelector('eb-error-state')).not.toBeNull();
  }));
});
