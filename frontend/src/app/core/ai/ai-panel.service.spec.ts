import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { AiPanelService, AskContext } from './ai-panel.service';

describe('AiPanelService', () => {
  const ctx: AskContext = { workspaceId: 5, myRole: 'ADMIN' };
  let panel: AiPanelService;
  let button: HTMLButtonElement;

  beforeEach(() => {
    panel = TestBed.inject(AiPanelService);
    button = document.createElement('button');
    document.body.appendChild(button);
    button.focus();
  });

  afterEach(() => button.remove());

  it('opens Ask and Explain for an owner, one at a time', () => {
    const owner = {};
    panel.openAsk(ctx, owner);
    expect(panel.isOpen('ask', owner)).toBeTrue();
    panel.openExplain({ kind: 'report', reportId: 7, title: 'R' }, owner);
    expect(panel.isOpen('ask', owner)).toBeFalse();
    expect(panel.isOpen('explain', owner)).toBeTrue();
    const first = panel.state();
    panel.openExplain({ kind: 'report', reportId: 8, title: 'S' }, owner);
    expect((panel.state() as { seq: number }).seq).toBeGreaterThan((first as { seq: number }).seq);
  });

  it('returns focus to the opener on close', fakeAsync(() => {
    panel.openAsk(ctx, {});
    button.blur();
    panel.close();
    tick();
    expect(panel.state()).toBeNull();
    expect(document.activeElement).toBe(button);
    panel.close(); // no-op
  }));

  it('updates the Ask context only for its owner', () => {
    const owner = {};
    panel.openAsk(ctx, owner);
    panel.updateAskContext({}, { ...ctx, workspaceId: 9 });
    expect((panel.state() as { context: AskContext }).context.workspaceId).toBe(5);
    panel.updateAskContext(owner, { ...ctx, workspaceId: 9 });
    expect((panel.state() as { context: AskContext }).context.workspaceId).toBe(9);
  });

  it('closes when its owner is released', () => {
    const owner = {};
    panel.openAsk(ctx, owner);
    panel.release({});
    expect(panel.state()).not.toBeNull();
    panel.release(owner);
    expect(panel.state()).toBeNull();
  });
});
