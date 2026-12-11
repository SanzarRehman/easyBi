import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { AiPanelService, AskContext, ExplainTarget } from '@core/ai/ai-panel.service';
import { AiStatusService } from '@core/ai/ai-status.service';
import { FakeAiStatus, fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { AiDraftHandoff } from './ai-draft-handoff.service';
import { AiSlotComponent } from './ai-slot.component';

@Component({
  imports: [AiSlotComponent],
  template: `@if (show()) {
    <eb-ai-slot [ask]="ask()" [explain]="explain()" />
  }`,
})
class HostComponent {
  show = signal(true);
  ask = signal<AskContext | null>({ workspaceId: 5, myRole: 'CONTRIBUTOR', datasetId: 2 });
  explain = signal<ExplainTarget | null>({ kind: 'report', reportId: 7, title: 'R' });
}

describe('AiSlotComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let ai: FakeAiStatus;
  let panel: AiPanelService;

  function render(features: Parameters<typeof fakeAiStatus>[0]): void {
    ai = fakeAiStatus(features);
    TestBed.configureTestingModule({ providers: [{ provide: AiStatusService, useValue: ai }] });
    panel = TestBed.inject(AiPanelService);
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
  }

  const button = (test: string) => fixture.nativeElement.querySelector(`[data-test="${test}"]`) as HTMLButtonElement | null;

  it('renders nothing when AI is disabled', () => {
    render([]);
    expect(fixture.nativeElement.textContent.trim()).toBe('');
  });

  it('shows only the features the user has', () => {
    render(['EXPLAIN']);
    expect(button('ai-explain')).not.toBeNull();
    expect(button('ai-ask')).toBeNull();
    ai.set(['ASK', 'EXPLAIN']);
    fixture.detectChanges();
    expect(button('ai-ask')).not.toBeNull();
  });

  it('opens and closes the Ask panel and keeps its context in step', () => {
    render(['ASK', 'EXPLAIN']);
    button('ai-ask')!.click();
    fixture.detectChanges();
    expect(panel.state()?.mode).toBe('ask');
    expect(button('ai-ask')!.getAttribute('aria-expanded')).toBe('true');
    fixture.componentInstance.ask.set({ workspaceId: 6, myRole: 'VIEWER' });
    fixture.detectChanges();
    expect((panel.state() as { context: AskContext }).context.workspaceId).toBe(6);
    button('ai-ask')!.click();
    expect(panel.state()).toBeNull();
  });

  it('opens Explain with the target and closes the panel when the page goes away', () => {
    render(['ASK', 'EXPLAIN']);
    button('ai-explain')!.click();
    fixture.detectChanges();
    expect(panel.state()?.mode).toBe('explain');
    button('ai-explain')!.click();
    expect(panel.state()).toBeNull();
    button('ai-explain')!.click();
    fixture.componentInstance.show.set(false);
    fixture.detectChanges();
    expect(panel.state()).toBeNull();
  });

  it('closes Ask when the page has no context any more', () => {
    render(['ASK']);
    button('ai-ask')!.click();
    fixture.componentInstance.ask.set(null);
    fixture.detectChanges();
    expect(panel.state()).toBeNull();
  });
});

describe('AiDraftHandoff', () => {
  it('hands a draft over once', () => {
    const handoff = new AiDraftHandoff();
    const token = handoff.put({ name: 'n' } as never);
    expect(handoff.take(token)).toEqual({ name: 'n' } as never);
    expect(handoff.take(token)).toBeNull();
    expect(handoff.take(null)).toBeNull();
  });
});
