import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ConversationApi } from '@core/api/conversation-api.service';
import { MessageFeedback } from '@core/api/models';
import { of, throwError } from 'rxjs';
import { AnswerFeedbackComponent } from './answer-feedback.component';

describe('AnswerFeedbackComponent', () => {
  let fixture: ComponentFixture<AnswerFeedbackComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<ConversationApi>;

  async function setup(feedback: MessageFeedback | null = null): Promise<void> {
    api = jasmine.createSpyObj<ConversationApi>('ConversationApi', ['rate', 'unrate']);
    TestBed.configureTestingModule({ providers: [{ provide: ConversationApi, useValue: api }] });
    fixture = TestBed.createComponent(AnswerFeedbackComponent);
    fixture.componentRef.setInput('conversationId', 9);
    fixture.componentRef.setInput('messageId', 2);
    fixture.componentRef.setInput('feedback', feedback);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const q = (test: string) => el.querySelector<HTMLElement>(`[data-test="${test}"]`);

  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('rates an answer right, and a second click withdraws it', async () => {
    await setup();
    expect(el.textContent).toContain('Was this right?');
    api.rate.and.returnValue(of({ rating: 'UP', reason: null, comment: null }));
    q('feedback-up')!.click();
    fixture.detectChanges();
    expect(api.rate).toHaveBeenCalledWith(9, 2, 'UP', null, null);
    expect(q('feedback-up')!.getAttribute('aria-pressed')).toBe('true');
    expect(q('feedback-thanks')!.textContent).toContain('marked this answer right');
    api.unrate.and.returnValue(of(undefined));
    q('feedback-up')!.click();
    fixture.detectChanges();
    expect(api.unrate).toHaveBeenCalledWith(9, 2);
    expect(q('feedback-thanks')).toBeNull();
  });

  it('asks what was wrong before rating an answer wrong', async () => {
    await setup();
    q('feedback-down')!.click();
    await settle();
    expect(api.rate).not.toHaveBeenCalled();
    const form = q('feedback-form')!;
    const select = form.querySelector('select')!;
    select.value = select.options[2].value;
    select.dispatchEvent(new Event('change'));
    const input = form.querySelector('input')!;
    input.value = ' 2023, not 2024 ';
    input.dispatchEvent(new Event('input'));
    await settle();
    api.rate.and.returnValue(of({ rating: 'DOWN', reason: 'WRONG_FILTER', comment: '2023, not 2024' }));
    form.dispatchEvent(new Event('submit'));
    await settle();
    expect(api.rate).toHaveBeenCalledWith(9, 2, 'DOWN', 'WRONG_FILTER', '2023, not 2024');
    expect(q('feedback-form')).toBeNull();
    expect(q('feedback-thanks')!.textContent).toContain('data stewards');
  });

  it('can cancel the form, withdraws a wrong rating and shows failures', async () => {
    await setup({ rating: 'DOWN', reason: 'OTHER', comment: null });
    expect(q('feedback-down')!.getAttribute('aria-pressed')).toBe('true');
    api.unrate.and.returnValue(throwError(() => new Error('x')));
    q('feedback-down')!.click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Could not withdraw');
    api.rate.and.returnValue(throwError(() => new Error('x')));
    q('feedback-up')!.click();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Could not save');
    api.unrate.and.returnValue(of(undefined));
    q('feedback-down')!.click();
    fixture.detectChanges();
    q('feedback-down')!.click();
    fixture.detectChanges();
    expect(q('feedback-form')).not.toBeNull();
    Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim() === 'Cancel')!.click();
    fixture.detectChanges();
    expect(q('feedback-form')).toBeNull();
  });
});
