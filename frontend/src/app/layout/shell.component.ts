import { ChangeDetectionStrategy, Component, afterNextRender, inject } from '@angular/core';
import { DashboardBuildTracker } from '@features/dashboards/ai/build-tracker.service';
import { RouterOutlet } from '@angular/router';
import { AiPanelHostComponent } from './ai-panel-host.component';
import { WhatsNewService } from './help/whats-new.service';
import { RailComponent } from './rail.component';
import { SectionPanelComponent } from './section-panel.component';
import { ShellNav } from './shell-nav.service';
import { TabBarComponent } from './tab-bar.component';
import { TopbarComponent } from './topbar.component';

/**
 * Application frame for signed-in users: navigation rail (desktop) or bottom tab bar (below 900px), the section
 * panel of the current section, the top bar and the scrolling content area. Pages use `.eb-page` for readable
 * width or `.eb-page--full` for canvases. A named outlet `panel` renders a right-hand side panel next to the
 * content when a route targets it; the AI panel host sits beside it.
 */
@Component({
  selector: 'eb-shell',
  imports: [RouterOutlet, RailComponent, SectionPanelComponent, TabBarComponent, TopbarComponent, AiPanelHostComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<a class="skip" href="#eb-main" (click)="skip($event)">Skip to content</a>
    <div class="shell">
      <eb-rail class="rail" />
      @if (nav.panelVisible()) {
        <eb-section-panel class="section-panel" />
      }
      <div class="main-col">
        <eb-topbar />
        <div class="work">
          <main id="eb-main" class="content" tabindex="-1">
            <router-outlet />
          </main>
          <router-outlet name="panel" />
          <eb-ai-panel-host />
        </div>
      </div>
    </div>
    <eb-tab-bar class="tabbar" />`,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      height: 100vh;
      height: 100dvh;
    }
    .shell {
      flex: 1;
      display: flex;
      min-height: 0;
    }
    .rail {
      flex: none;
      z-index: var(--eb-z-nav);
    }
    .section-panel {
      flex: none;
    }
    .main-col {
      flex: 1;
      display: flex;
      flex-direction: column;
      min-width: 0;
    }
    .work {
      flex: 1;
      display: flex;
      min-height: 0;
    }
    .content {
      flex: 1;
      min-width: 0;
      overflow: auto;
      &:focus {
        box-shadow: none;
      }
    }
    .skip {
      position: absolute;
      left: 8px;
      top: -40px;
      z-index: var(--eb-z-toast);
      padding: 6px 10px;
      background: var(--eb-surface);
      border-radius: var(--eb-radius);
      &:focus {
        top: 8px;
      }
    }
    .tabbar {
      display: none;
      flex: none;
      z-index: var(--eb-z-nav);
    }
    @media (max-width: 900px) {
      .rail,
      .section-panel {
        display: none;
      }
      .tabbar {
        display: block;
      }
    }
  `,
})
export class ShellComponent {
  protected readonly nav = inject(ShellNav);
  private readonly whatsNew = inject(WhatsNewService);
  /** Started here so AI dashboard builds are followed on every page (and their end announced). */
  private readonly builds = inject(DashboardBuildTracker);

  constructor() {
    afterNextRender(() => void this.whatsNew.showOnce());
  }

  skip(event: Event): void {
    event.preventDefault();
    document.getElementById('eb-main')?.focus();
  }
}
