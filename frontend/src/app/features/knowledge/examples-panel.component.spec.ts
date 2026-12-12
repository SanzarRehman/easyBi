import { ComponentFixture, TestBed } from '@angular/core/testing';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { AskExample } from '@core/api/knowledge-models';
import { ApiError } from '@core/http/api-error';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { ExamplesPanelComponent } from './examples-panel.component';
import { askExample } from './knowledge-fixtures';

describe('ExamplesPanelComponent', () => {
  let fixture: ComponentFixture<ExamplesPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let confirm: jasmine.Spy;

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function setup(items: AskExample[], total = items.length): Promise<void> {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['examples', 'updateExample', 'deleteExample']);
    api.examples.and.returnValue(of({ items, page: 0, size: 20, total }));
    confirm = jasmine.createSpy('confirm').and.resolveTo(true);
    TestBed.configureTestingModule({ providers: [{ provide: KnowledgeApi, useValue: api }, { provide: DialogService, useValue: { confirm } }] });
    fixture = TestBed.createComponent(ExamplesPanelComponent);
    el = fixture.nativeElement;
    await settle();
  }

  const q = (test: string) => el.querySelector<HTMLElement>(`[data-test="${test}"]`);

  function typeIn(selector: string, value: string): void {
    const input = el.querySelector<HTMLInputElement | HTMLTextAreaElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  it('lists the examples in use with where they read and how often they were used', async () => {
    await setup([askExample(), askExample({ id: 8, stale: true, status: 'RETIRED', source: 'MANUAL', usedCount: 1, lastUsedAt: null, filterValues: false, note: null })]);
    expect(api.examples).toHaveBeenCalledWith({ status: 'ACTIVE', q: '', page: 0, size: 20 });
    const cards = el.querySelectorAll('[data-test="example"]');
    expect(cards[0].textContent).toContain('Revenue by status in 2023');
    expect(cards[0].textContent).toContain('used 2 times, last');
    expect(cards[0].querySelector('[data-test="example-tables"]')!.textContent).toContain('sales.sales_order, sales.customer');
    expect(cards[0].textContent).toContain('filter values');
    expect(cards[0].textContent).toContain('From feedback');
    expect(cards[1].textContent).toContain('Dataset deleted');
    expect(cards[1].textContent).toContain('used 1 time ·');
    expect(cards[1].textContent).toContain('Written');
    expect(cards[1].querySelector('[data-test="activate"]')).not.toBeNull();

    typeIn('[data-test="examples-search"]', 'rev');
    const status = q('examples-status') as HTMLSelectElement;
    status.value = '';
    status.dispatchEvent(new Event('change'));
    await settle();
    expect(api.examples).toHaveBeenCalledWith({ status: null, q: 'rev', page: 0, size: 20 });
    status.value = 'RETIRED';
    status.dispatchEvent(new Event('change'));
    await settle();
    expect(api.examples).toHaveBeenCalledWith({ status: 'RETIRED', q: 'rev', page: 0, size: 20 });
  });

  it('edits the question, note and query', async () => {
    await setup([askExample()]);
    q('edit')!.click();
    await settle();
    const form = q('example-edit')!;
    form.dispatchEvent(new Event('submit'));
    await settle();
    expect(api.updateExample).not.toHaveBeenCalled();
    expect(q('example-edit')).toBeNull();

    q('edit')!.click();
    await settle();
    typeIn('textarea', '{bad');
    await settle();
    q('example-edit')!.dispatchEvent(new Event('submit'));
    await settle();
    expect(q('edit-error')!.textContent).toContain('not valid JSON');

    typeIn('textarea', '{"dimensions":[],"measures":[],"filters":[],"sort":[]}');
    typeIn('input[name="question"]', 'Order revenue per status, 2023');
    typeIn('input[name="note"]', 'checked');
    await settle();
    api.updateExample.and.returnValue(throwError(() => new ApiError(400, 'Bad query')));
    q('example-edit')!.dispatchEvent(new Event('submit'));
    await settle();
    expect(q('edit-error')!.textContent).toContain('Bad query');
    api.updateExample.and.returnValue(of(askExample()));
    q('example-edit')!.dispatchEvent(new Event('submit'));
    await settle();
    expect(api.updateExample).toHaveBeenCalledWith(7, {
      question: 'Order revenue per status, 2023',
      note: 'checked',
      query: { dimensions: [], measures: [], filters: [], sort: [] } as never,
    });
    expect(q('example-edit')).toBeNull();
    q('edit')!.click();
    await settle();
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Cancel')!.click();
    await settle();
    expect(q('example-edit')).toBeNull();
  });

  it('retires, uses again and deletes', async () => {
    await setup([askExample(), askExample({ id: 8, status: 'RETIRED' })]);
    api.updateExample.and.returnValue(of(askExample()));
    q('retire')!.click();
    await settle();
    expect(api.updateExample).toHaveBeenCalledWith(7, { status: 'RETIRED' });
    q('activate')!.click();
    await settle();
    expect(api.updateExample).toHaveBeenCalledWith(8, { status: 'ACTIVE' });
    api.updateExample.and.returnValue(throwError(() => new ApiError(409, 'Dataset deleted')));
    q('activate')!.click();
    await settle();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Dataset deleted');

    api.deleteExample.and.returnValue(of(undefined));
    confirm.and.resolveTo(false);
    q('delete')!.click();
    await settle();
    expect(api.deleteExample).not.toHaveBeenCalled();
    confirm.and.resolveTo(true);
    q('delete')!.click();
    await settle();
    expect(api.deleteExample).toHaveBeenCalledWith(7);
    api.deleteExample.and.returnValue(throwError(() => new Error('x')));
    q('delete')!.click();
    await settle();
    expect((q('delete') as HTMLButtonElement).disabled).toBeFalse();
  });

  it('pages, and shows the empty and error states', async () => {
    await setup([askExample()], 30);
    q('next')!.click();
    await settle();
    expect(api.examples).toHaveBeenCalledWith({ status: 'ACTIVE', q: '', page: 1, size: 20 });
    q('prev')!.click();
    await settle();
    api.examples.and.returnValue(of({ items: [], page: 0, size: 20, total: 0 }));
    typeIn('[data-test="examples-search"]', 'zzz');
    await settle();
    expect(q('no-examples')).not.toBeNull();
    api.examples.and.returnValue(throwError(() => new Error('down')));
    typeIn('[data-test="examples-search"]', 'zz');
    await settle();
    expect(el.querySelector('eb-error-state')).not.toBeNull();
  });
});
