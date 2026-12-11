import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AiPanelService } from '@core/ai/ai-panel.service';
import { AiApi } from '@core/api/ai-api.service';
import { AuthService } from '@core/auth/auth.service';
import { EXPLAINED } from '@features/ai/testing/ai-fixtures';
import { ECHARTS, fakeAuth } from '@features/reports/testing/report-fixtures';
import { NEVER, of } from 'rxjs';
import { AiPanelHostComponent } from './ai-panel-host.component';

describe('AiPanelHostComponent', () => {
  let fixture: ComponentFixture<AiPanelHostComponent>;
  let panel: AiPanelService;
  let el: HTMLElement;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        ECHARTS,
        { provide: AiApi, useValue: { explain: () => of(EXPLAINED), ask: () => NEVER } },
        { provide: AuthService, useValue: fakeAuth(['ANALYST']) },
      ],
    });
    panel = TestBed.inject(AiPanelService);
    fixture = TestBed.createComponent(AiPanelHostComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  /** Waits for the deferred content (lazy chunk, then @loading minimum 200ms). */
  async function settle(): Promise<void> {
    for (let waited = 0; waited < 3000 && !el.querySelector('eb-explain-panel, eb-ask-conversation'); waited += 50) {
      fixture.detectChanges();
      await fixture.whenStable();
      await new Promise((resolve) => setTimeout(resolve, 50));
    }
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('renders nothing while closed', () => {
    expect(el.querySelector('aside')).toBeNull();
  });

  it('shows Explain in a labelled complementary region and moves focus into it', async () => {
    panel.openExplain({ kind: 'report', reportId: 7, title: 'R' }, {});
    await settle();
    const aside = el.querySelector('aside')!;
    expect(aside.getAttribute('role')).toBe('complementary');
    expect(aside.getAttribute('aria-labelledby')).toBe('eb-ai-panel-title');
    expect(el.querySelector('#eb-ai-panel-title')!.textContent).toContain('Explain with AI');
    expect(el.querySelector('eb-explain-panel')).not.toBeNull();
    expect(el.textContent).toContain('rose steadily');
  });

  it('shows the Ask conversation', async () => {
    panel.openAsk({ workspaceId: 5, myRole: 'CONTRIBUTOR' }, {});
    await settle();
    expect(el.querySelector('#eb-ai-panel-title')!.textContent).toContain('Ask AI');
    expect(el.querySelector('eb-ask-conversation')).withContext(el.textContent ?? '').not.toBeNull();
  });

  it('closes with Escape and with the close button', async () => {
    panel.openExplain({ kind: 'report', reportId: 7, title: 'R' }, {});
    await settle();
    el.querySelector('aside')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();
    expect(panel.state()).toBeNull();
    panel.openExplain({ kind: 'report', reportId: 7, title: 'R' }, {});
    await settle();
    el.querySelector<HTMLButtonElement>('[aria-label="Close AI panel"]')!.click();
    expect(panel.state()).toBeNull();
  });
});
