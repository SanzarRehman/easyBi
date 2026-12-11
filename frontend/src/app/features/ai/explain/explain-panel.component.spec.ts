import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ExplainTarget } from '@core/ai/ai-panel.service';
import { AiApi } from '@core/api/ai-api.service';
import { ExplainResponse } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { Subject } from 'rxjs';
import { EXPLAINED } from '../testing/ai-fixtures';
import { ExplainPanelComponent } from './explain-panel.component';

@Component({ imports: [ExplainPanelComponent], template: `<eb-explain-panel [target]="target()" />` })
class HostComponent {
  target = signal<ExplainTarget>({ kind: 'report', reportId: 7, title: 'Tasks by month', note: 'Without your filters.' });
}

describe('ExplainPanelComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let el: HTMLElement;
  let calls: Subject<ExplainResponse>[];
  let explain: jasmine.Spy;

  beforeEach(() => {
    calls = [];
    explain = jasmine.createSpy('explain').and.callFake(() => {
      const s = new Subject<ExplainResponse>();
      calls.push(s);
      return s;
    });
    TestBed.configureTestingModule({ providers: [{ provide: AiApi, useValue: { explain } }] });
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  const live = () => el.querySelector('[data-test="explain-live"]')!.textContent!.trim();

  it('explains a report and says what was sent', () => {
    expect(explain).toHaveBeenCalledWith({ reportId: 7 });
    expect(live()).toBe('Explaining the result…');
    expect(el.textContent).toContain('Without your filters.');
    calls[0].next(EXPLAINED);
    fixture.detectChanges();
    expect(live()).toBe('Explanation ready.');
    expect(el.querySelector('[data-test="explain-summary"]')!.textContent).toContain('rose steadily');
    expect(el.textContent).toContain('February had the most tasks');
    expect(el.textContent).toContain('Only two months of data.');
    expect(el.textContent).toContain('AI-generated');
    expect(el.querySelector('[data-test="explain-sent"]')!.textContent).toContain('all 2 result rows were sent');
  });

  it('notes when only some or no rows were sent', () => {
    calls[0].next({ ...EXPLAINED, rowCount: 500, rowsSent: 200 });
    fixture.detectChanges();
    expect(el.textContent).toContain('200 of 500 result rows');
    fixture.componentInstance.target.set({ kind: 'query', query: { datasetId: 2, dimensions: [], measures: [], filters: [], sort: [] }, title: 'Draft' });
    fixture.detectChanges();
    expect(explain.calls.mostRecent().args[0]).toEqual({ query: jasmine.objectContaining({ datasetId: 2 }) });
    calls[1].next({ ...EXPLAINED, dataSent: false, rowsSent: 0 });
    fixture.detectChanges();
    expect(el.textContent).toContain('No result rows were sent');
    expect(el.textContent).toContain('Current query of');
  });

  it('asks a follow-up question', () => {
    calls[0].next(EXPLAINED);
    fixture.detectChanges();
    const input = el.querySelector<HTMLInputElement>('#explain-question')!;
    input.value = 'Why February?';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    el.querySelector<HTMLFormElement>('.follow')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    expect(explain.calls.mostRecent().args[0]).toEqual({ reportId: 7, question: 'Why February?' });
    expect(el.textContent).toContain('Why February?');
  });

  it('shows friendly errors and retries', () => {
    calls[0].error(new ApiError(503, 'busy', { status: 503, detail: 'AI provider is rate limiting, try again' }));
    fixture.detectChanges();
    expect(live()).toContain('Could not explain');
    expect(el.textContent).toContain('busy right now');
    (Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Try again')) as HTMLButtonElement).click();
    expect(explain).toHaveBeenCalledTimes(2);
  });
});
