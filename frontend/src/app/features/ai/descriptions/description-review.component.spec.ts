import { Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AiDescriptionsApi } from '@core/api/ai-descriptions-api.service';
import { AiFeature, DescriptionView } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { descriptionView } from '../testing/ai-fixtures';
import { DescriptionReviewComponent } from './description-review.component';

@Component({ imports: [DescriptionReviewComponent], template: `<eb-description-review [tableId]="94" (reviewed)="last = $event" />` })
class HostComponent {
  last: DescriptionView | null = null;
}

describe('DescriptionReviewComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<AiDescriptionsApi>;

  async function render(features: AiFeature[] = ['TABLE_DESCRIPTIONS'], view = descriptionView()): Promise<void> {
    api = jasmine.createSpyObj<AiDescriptionsApi>('AiDescriptionsApi', ['table', 'generate', 'review']);
    api.table.and.returnValue(of(view));
    api.review.and.callFake((_id, body) => of(descriptionView({ aiStatus: body.status ?? 'SUGGESTED', reviewedBy: 'bi.admin', reviewedAt: '2026-12-11T00:00:00Z' })));
    api.generate.and.returnValue(of(descriptionView({ aiDescription: 'Fresh text.' })));
    TestBed.configureTestingModule({
      providers: [
        { provide: AiDescriptionsApi, useValue: api },
        { provide: AiStatusService, useValue: fakeAiStatus(features) },
      ],
    });
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const button = (text: string) => Array.from(el.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim() === text);
  const byLabel = (label: string) => el.querySelector<HTMLButtonElement>(`[aria-label="${label}"]`)!;

  it('shows the comment next to the editable AI suggestion', async () => {
    await render();
    expect(el.textContent).toContain('bpa.act_ru_task');
    expect(el.textContent).toContain('Awaiting review');
    expect(el.querySelector<HTMLTextAreaElement>('#ai-table-94')!.value).toBe('Open user tasks of running processes.');
    expect(el.textContent).toContain('Primary key');
    expect(el.textContent).toContain('3 suggestions awaiting review');
  });

  it('approves the table with an edit', async () => {
    await render();
    const box = el.querySelector<HTMLTextAreaElement>('#ai-table-94')!;
    box.value = 'Edited text';
    box.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    button('Approve')!.click();
    expect(api.review).toHaveBeenCalledWith(94, { status: 'APPROVED', description: 'Edited text', columns: [] }, { silent: true });
    fixture.detectChanges();
    expect(fixture.componentInstance.last?.aiStatus).toBe('APPROVED');
  });

  it('approves and rejects single columns', async () => {
    await render();
    const input = el.querySelector<HTMLInputElement>('#ai-col-94-name_')!;
    input.value = 'Shown task name';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    byLabel('Approve description of name_').click();
    expect(api.review.calls.mostRecent().args[1]).toEqual({ status: null, columns: [{ name: 'name_', status: 'APPROVED', description: 'Shown task name' }] });
    fixture.detectChanges();
    byLabel('Reject description of id_').click();
    expect(api.review.calls.mostRecent().args[1]).toEqual({ status: null, columns: [{ name: 'id_', status: 'REJECTED' }] });
  });

  it('edits the kind, grain, a column role and its code meanings', async () => {
    const view = descriptionView({
      kind: 'FACT',
      grain: 'One row per task',
      columns: [{ name: 'state_', dataType: 'text', comment: null, aiDescription: 'State', aiStatus: 'SUGGESTED', role: 'TEXT', unit: null, values: [] }],
    });
    await render(['TABLE_DESCRIPTIONS'], view);
    const kind = el.querySelector<HTMLSelectElement>('[data-test="table-kind"]')!;
    expect(kind.value).toBe('FACT');
    expect(el.querySelector<HTMLInputElement>('[data-test="table-grain"]')!.value).toBe('One row per task');
    expect(el.querySelector('[data-test="codes-state_"]')).toBeNull();

    const role = el.querySelector<HTMLSelectElement>('[data-test="role-state_"]')!;
    role.value = 'CODE';
    role.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    const codes = el.querySelector<HTMLTextAreaElement>('[data-test="codes-state_"]')!;
    codes.value = 'a = Active\nc = Closed';
    codes.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    byLabel('Approve description of state_').click();
    expect(api.review.calls.mostRecent().args[1]).toEqual({
      status: null,
      columns: [{ name: 'state_', status: 'APPROVED', role: 'CODE', values: [{ value: 'a', meaning: 'Active' }, { value: 'c', meaning: 'Closed' }] }],
    });

    fixture.detectChanges();
    const kindAgain = el.querySelector<HTMLSelectElement>('[data-test="table-kind"]')!;
    kindAgain.value = 'HISTORY';
    kindAgain.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    button('Approve')!.click();
    expect(api.review.calls.mostRecent().args[1]).toEqual(jasmine.objectContaining({ status: 'APPROVED', kind: 'HISTORY', columns: [] }));
  });

  it('approves or rejects everything pending', async () => {
    await render();
    button('Reject all')!.click();
    expect(api.review.calls.mostRecent().args[1]).toEqual({
      status: 'REJECTED',
      columns: [
        { name: 'id_', status: 'REJECTED' },
        { name: 'name_', status: 'REJECTED' },
      ],
    });
  });

  it('generates a new suggestion when AI is on, and shows AI errors', async () => {
    await render();
    button('Regenerate')!.click();
    fixture.detectChanges();
    expect(el.querySelector<HTMLTextAreaElement>('#ai-table-94')!.value).toBe('Fresh text.');
    api.generate.and.returnValue(throwError(() => new ApiError(502, 'x', { detail: 'AI provider rejected the credentials' })));
    button('Regenerate')!.click();
    fixture.detectChanges();
    expect(el.textContent).toContain('rejected the server’s credentials');
  });

  it('hides Generate when AI is off but still allows the review', async () => {
    await render([], descriptionView({ aiStatus: 'NONE', aiDescription: null }));
    expect(button('Generate description')).toBeUndefined();
    expect(el.textContent).toContain('No AI description yet.');
    expect(el.textContent).toContain('2 suggestions awaiting review');
  });

  it('shows review errors inline', async () => {
    await render();
    api.review.and.returnValue(throwError(() => new ApiError(400, 'There is no description to approve')));
    button('Approve all')!.click();
    fixture.detectChanges();
    expect(el.textContent).toContain('There is no description to approve');
  });
});
