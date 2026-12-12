import { ComponentFixture, TestBed } from '@angular/core/testing';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { AnswerFeedback } from '@core/api/knowledge-models';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { of, throwError } from 'rxjs';
import { FeedbackPanelComponent } from './feedback-panel.component';
import { answerFeedback } from './knowledge-fixtures';

describe('FeedbackPanelComponent', () => {
  let fixture: ComponentFixture<FeedbackPanelComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<KnowledgeApi>;
  let toast: jasmine.SpyObj<ToastService>;

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function setup(items: AnswerFeedback[], total = items.length): Promise<void> {
    api = jasmine.createSpyObj<KnowledgeApi>('KnowledgeApi', ['feedback', 'reviewFeedback', 'promoteFeedback']);
    api.feedback.and.returnValue(of({ items, page: 0, size: 20, total }));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success']);
    TestBed.configureTestingModule({ providers: [{ provide: KnowledgeApi, useValue: api }, { provide: ToastService, useValue: toast }] });
    fixture = TestBed.createComponent(FeedbackPanelComponent);
    el = fixture.nativeElement;
    await settle();
  }

  const q = (test: string) => el.querySelector<HTMLElement>(`[data-test="${test}"]`);

  function select(test: string, value: string): void {
    const s = q(test) as HTMLSelectElement;
    s.value = value;
    s.dispatchEvent(new Event('change'));
  }

  function typeIn(selector: string, value: string): void {
    const input = el.querySelector<HTMLInputElement | HTMLTextAreaElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  it('lists ratings to review, wrong ones with what the user said', async () => {
    await setup([answerFeedback(), answerFeedback({ id: 2, rating: 'UP', reason: null, comment: null, status: 'REVIEWED', reviewNote: 'Fine', reviewedBy: 'bi.admin' })]);
    expect(api.feedback).toHaveBeenCalledWith({ status: 'NEW', rating: null, page: 0, size: 20 });
    const cards = el.querySelectorAll('[data-test="feedback"]');
    expect(cards.length).toBe(2);
    expect(cards[0].textContent).toContain('Revenue by status in 2024');
    expect(cards[0].querySelector('[data-test="said"]')!.textContent).toContain('Wrong filter or period');
    expect(cards[0].querySelector('[data-test="said"]')!.textContent).toContain('We meant 2023');
    expect(cards[0].textContent).toContain('Orders · status, total_amount (SUM)');
    expect(cards[0].querySelector('[data-test="make-example"]')!.textContent).toContain('Correct and save');
    expect(cards[1].textContent).toContain('Note from bi.admin: Fine');
    expect(cards[1].querySelector('[data-test="mark-reviewed"]')).toBeNull();
    expect(cards[1].querySelector('[data-test="make-example"]')!.textContent).toContain('Save as example');

    select('feedback-status', '');
    select('feedback-rating', 'DOWN');
    await settle();
    expect(api.feedback).toHaveBeenCalledWith({ status: null, rating: 'DOWN', page: 0, size: 20 });
    select('feedback-status', 'REVIEWED');
    select('feedback-rating', '');
    await settle();
    expect(api.feedback).toHaveBeenCalledWith({ status: 'REVIEWED', rating: null, page: 0, size: 20 });
  });

  it('marks a rating reviewed', async () => {
    await setup([answerFeedback()]);
    api.reviewFeedback.and.returnValue(of(answerFeedback({ status: 'REVIEWED' })));
    q('mark-reviewed')!.click();
    await settle();
    expect(api.reviewFeedback).toHaveBeenCalledWith(1);
    expect(api.feedback).toHaveBeenCalledTimes(2);
    api.reviewFeedback.and.returnValue(throwError(() => new Error('x')));
    q('mark-reviewed')!.click();
    await settle();
    expect((q('mark-reviewed') as HTMLButtonElement).disabled).toBeFalse();
  });

  it('saves a wrong answer as an example only with a corrected query', async () => {
    await setup([answerFeedback()]);
    q('make-example')!.click();
    await settle();
    const form = q('example-form')!;
    form.dispatchEvent(new Event('submit'));
    await settle();
    expect(q('example-error')!.textContent).toContain('correct the query');
    typeIn('textarea', '{oops');
    await settle();
    form.dispatchEvent(new Event('submit'));
    await settle();
    expect(q('example-error')!.textContent).toContain('not valid JSON');

    const corrected = { dimensions: [{ field: 'status' }], measures: [], filters: [{ field: 'year', operator: 'EQ', values: [2023] }], sort: [] };
    typeIn('textarea', JSON.stringify(corrected));
    typeIn('input[name="question"]', 'Revenue by status in 2023');
    typeIn('input[name="note"]', ' wrong year ');
    await settle();
    api.promoteFeedback.and.returnValue(throwError(() => new ApiError(400, 'The dataset has no field year')));
    form.dispatchEvent(new Event('submit'));
    await settle();
    expect(q('example-error')!.textContent).toContain('no field year');
    api.promoteFeedback.and.returnValue(of(answerFeedback({ exampleId: 7, status: 'REVIEWED' })));
    form.dispatchEvent(new Event('submit'));
    await settle();
    expect(api.promoteFeedback).toHaveBeenCalledWith(1, { question: 'Revenue by status in 2023', query: corrected as never, note: 'wrong year' });
    expect(toast.success).toHaveBeenCalledWith(jasmine.stringContaining('#7'));
    expect(q('example-form')).toBeNull();
  });

  it('saves a right answer as it was, and cancels', async () => {
    await setup([answerFeedback({ rating: 'UP', reason: null, comment: null }), answerFeedback({ id: 9, exampleId: 3, status: 'REVIEWED' })]);
    expect(q('example-badge')!.textContent).toContain('Example #3');
    q('make-example')!.click();
    await settle();
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Cancel')!.click();
    await settle();
    expect(q('example-form')).toBeNull();
    q('make-example')!.click();
    await settle();
    api.promoteFeedback.and.returnValue(of(answerFeedback({ exampleId: null })));
    q('example-form')!.dispatchEvent(new Event('submit'));
    await settle();
    expect(api.promoteFeedback).toHaveBeenCalledWith(1, { question: null, query: null, note: null });
  });

  it('pages, and shows the empty and error states', async () => {
    await setup([answerFeedback()], 45);
    expect((q('prev') as HTMLButtonElement).disabled).toBeTrue();
    q('next')!.click();
    await settle();
    expect(api.feedback).toHaveBeenCalledWith({ status: 'NEW', rating: null, page: 1, size: 20 });
    q('prev')!.click();
    await settle();
    api.feedback.and.returnValue(of({ items: [], page: 0, size: 20, total: 0 }));
    select('feedback-status', 'REVIEWED');
    await settle();
    expect(q('no-feedback')).not.toBeNull();
    api.feedback.and.returnValue(throwError(() => new Error('down')));
    select('feedback-status', 'NEW');
    await settle();
    expect(el.querySelector('eb-error-state')).not.toBeNull();
  });
});
