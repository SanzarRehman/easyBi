import { ChangeDetectionStrategy, Component, ElementRef, inject, input, model } from '@angular/core';

export interface TabItem {
  id: string;
  label: string;
  count?: number | null;
}

/**
 * Accessible tab list (WAI-ARIA tabs pattern, automatic activation): arrow keys / Home / End move between tabs.
 * The panel is rendered by the parent: give it role="tabpanel", id="{idPrefix}-panel-{tab.id}" and
 * aria-labelledby="{idPrefix}-tab-{tab.id}".
 */
@Component({
  selector: 'eb-tabs',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-tabs" role="tablist" [attr.aria-label]="label()" (keydown)="onKey($event)">
    @for (tab of tabs(); track tab.id) {
      <button
        type="button"
        role="tab"
        class="eb-tabs__tab"
        [id]="idPrefix() + '-tab-' + tab.id"
        [attr.aria-selected]="tab.id === selected()"
        [attr.aria-controls]="idPrefix() + '-panel-' + tab.id"
        [attr.tabindex]="tab.id === selected() ? 0 : -1"
        (click)="selected.set(tab.id)"
      >
        {{ tab.label }}
        @if (tab.count !== undefined && tab.count !== null) {
          <span class="eb-tabs__count">{{ tab.count }}</span>
        }
      </button>
    }
  </div>`,
})
export class TabsComponent {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly tabs = input.required<TabItem[]>();
  readonly selected = model.required<string>();
  readonly label = input('Sections');
  readonly idPrefix = input('eb');

  onKey(event: KeyboardEvent): void {
    const tabs = this.tabs();
    const index = tabs.findIndex((t) => t.id === this.selected());
    let next = index;
    if (event.key === 'ArrowRight') next = (index + 1) % tabs.length;
    else if (event.key === 'ArrowLeft') next = (index - 1 + tabs.length) % tabs.length;
    else if (event.key === 'Home') next = 0;
    else if (event.key === 'End') next = tabs.length - 1;
    else return;
    event.preventDefault();
    this.selected.set(tabs[next].id);
    const buttons = this.host.nativeElement.querySelectorAll<HTMLButtonElement>('[role="tab"]');
    buttons[next]?.focus();
  }
}
