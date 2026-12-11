import { Injectable, computed, inject } from '@angular/core';
import { AiStatusService } from '@core/ai/ai-status.service';
import { AuthService } from '@core/auth/auth.service';
import { FEATURES } from '@core/features';
import { LayoutService } from '@core/layout/layout.service';
import { VisibleRailItem, activeRailId, railFor, showsSectionPanel } from '@core/nav/nav-items';
import { CurrentUrl } from './current-url.service';

/** Navigation state shared by the rail, the section panel, the top bar and the mobile tab bar. */
@Injectable({ providedIn: 'root' })
export class ShellNav {
  private readonly auth = inject(AuthService);
  private readonly ai = inject(AiStatusService);
  private readonly layout = inject(LayoutService);
  readonly url = inject(CurrentUrl).url;

  readonly items = computed(() => railFor({ roles: this.auth.roles(), canAsk: this.ai.canAsk() }));
  readonly top = computed(() => this.items().filter((i) => i.zone === 'top'));
  readonly bottom = computed(() => this.items().filter((i) => i.zone === 'bottom'));
  readonly activeId = computed(() => activeRailId(this.url(), this.items()));
  readonly activeItem = computed<VisibleRailItem | null>(() => this.items().find((i) => i.id === this.activeId()) ?? null);

  /** The current section has a panel (destinations, the list of spaces or of conversations) and the page leaves room for it. */
  readonly panelAvailable = computed(() => {
    const item = this.activeItem();
    return !!item && (item.children.length > 0 || item.id === 'spaces' || (item.id === 'ask' && FEATURES.conversations === 'on')) && showsSectionPanel(this.url());
  });
  readonly panelVisible = computed(() => this.panelAvailable() && this.layout.sectionPanelOpen());
}
