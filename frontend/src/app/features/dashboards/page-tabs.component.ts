import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, ElementRef, computed, inject, input, output } from '@angular/core';
import { DashboardPage } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { MAX_PAGES } from './dashboard-pages';

/** An action on a page in the editor. */
export type PageAction = 'rename' | 'left' | 'right' | 'duplicate' | 'delete';

/**
 * The page tabs of a dashboard (Power BI style, under the title). A tablist: arrow keys, Home and End move between
 * tabs and select them. In the editor (`editable`) the selected tab has a menu (rename, move, duplicate, delete) and
 * an "Add page" button follows the tabs; viewers only see tabs when there is more than one page.
 */
@Component({
  selector: 'eb-page-tabs',
  imports: [IconComponent, CdkMenu, CdkMenuItem, CdkMenuTrigger],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (visible()) {
      <div class="tabs" data-test="page-tabs">
        <div class="tablist" role="tablist" aria-label="Dashboard pages" (keydown)="onKey($event)">
          @for (p of pages(); track p.id; let i = $index) {
            <span class="tab-wrap" [class.on]="p.id === selectedId()">
              <button
                type="button"
                role="tab"
                class="tab"
                [id]="'page-tab-' + p.id"
                [attr.aria-selected]="p.id === selectedId()"
                [attr.tabindex]="p.id === selectedId() ? 0 : -1"
                [attr.data-page]="p.id"
                (click)="select.emit(p.id)"
              >
                <span class="eb-truncate">{{ p.name }}</span>
                @if (counts()) {
                  <span class="count eb-subtle">{{ p.tiles.length }}</span>
                }
              </button>
              @if (editable() && p.id === selectedId()) {
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon menu-btn" [cdkMenuTriggerFor]="menu" [attr.aria-label]="'Actions for page ' + p.name" data-test="page-menu">
                  <eb-icon name="more" [size]="14" />
                </button>
                <ng-template #menu>
                  <div class="eb-menu" cdkMenu>
                    <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="action.emit({ id: p.id, action: 'rename' })" data-action="rename"><eb-icon name="edit" /> Rename</button>
                    <button type="button" class="eb-menu__item" cdkMenuItem [disabled]="i === 0" (cdkMenuItemTriggered)="action.emit({ id: p.id, action: 'left' })" data-action="left"><eb-icon name="arrow-left" /> Move left</button>
                    <button type="button" class="eb-menu__item" cdkMenuItem [disabled]="i === pages().length - 1" (cdkMenuItemTriggered)="action.emit({ id: p.id, action: 'right' })" data-action="right"><eb-icon name="arrow-right" /> Move right</button>
                    <button type="button" class="eb-menu__item" cdkMenuItem [disabled]="full()" (cdkMenuItemTriggered)="action.emit({ id: p.id, action: 'duplicate' })" data-action="duplicate"><eb-icon name="copy" /> Duplicate</button>
                    <button type="button" class="eb-menu__item danger" cdkMenuItem [disabled]="pages().length <= 1" (cdkMenuItemTriggered)="action.emit({ id: p.id, action: 'delete' })" data-action="delete"><eb-icon name="trash" /> Delete</button>
                  </div>
                </ng-template>
              }
            </span>
          }
        </div>
        @if (editable()) {
          <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" [disabled]="full()" (click)="add.emit()" data-test="page-add"><eb-icon name="plus" [size]="14" /> Add page</button>
        }
      </div>
    }
  `,
  styles: `
    .tabs {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin-bottom: var(--eb-space-3);
      border-bottom: 1px solid var(--eb-border);
      overflow-x: auto;
    }
    .tablist {
      display: flex;
      align-items: flex-end;
      gap: var(--eb-space-1);
    }
    .tab-wrap {
      display: inline-flex;
      align-items: center;
      border-bottom: 2px solid transparent;
      margin-bottom: -1px;
      &.on {
        border-bottom-color: var(--eb-accent);
      }
    }
    .tab {
      display: inline-flex;
      align-items: center;
      gap: var(--eb-space-1);
      max-width: 220px;
      padding: var(--eb-space-2) var(--eb-space-3);
      border: 0;
      background: none;
      color: var(--eb-text-2);
      font: inherit;
      font-weight: var(--eb-fw-medium);
      cursor: pointer;
      border-radius: var(--eb-radius-sm) var(--eb-radius-sm) 0 0;
      &:hover {
        color: var(--eb-text);
        background: var(--eb-surface-2);
      }
      &[aria-selected='true'] {
        color: var(--eb-accent-text);
      }
    }
    .count {
      font-size: var(--eb-fs-xs);
    }
    .menu-btn {
      margin-left: calc(-1 * var(--eb-space-2));
    }
    .danger {
      color: var(--eb-danger);
    }
  `,
})
export class PageTabsComponent {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  readonly pages = input.required<readonly DashboardPage[]>();
  readonly selectedId = input.required<string>();
  readonly editable = input(false);
  /** Show how many tiles each page has (editor). */
  readonly counts = input(false);
  readonly select = output<string>();
  readonly add = output<void>();
  readonly action = output<{ id: string; action: PageAction }>();

  protected readonly visible = computed(() => this.editable() || this.pages().length > 1);
  protected readonly full = computed(() => this.pages().length >= MAX_PAGES);

  protected onKey(event: KeyboardEvent): void {
    const pages = this.pages();
    const index = pages.findIndex((p) => p.id === this.selectedId());
    let next = -1;
    if (event.key === 'ArrowRight') next = (index + 1) % pages.length;
    else if (event.key === 'ArrowLeft') next = (index - 1 + pages.length) % pages.length;
    else if (event.key === 'Home') next = 0;
    else if (event.key === 'End') next = pages.length - 1;
    if (next < 0 || !(event.target as HTMLElement)?.matches?.('[role="tab"]')) return;
    event.preventDefault();
    const id = pages[next].id;
    this.select.emit(id);
    queueMicrotask(() => this.host.nativeElement.querySelector<HTMLElement>(`[data-page="${CSS.escape(id)}"]`)?.focus());
  }
}
