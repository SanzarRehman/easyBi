import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { RailId } from '@core/nav/nav-items';
import { IconComponent } from '@shared/components/icon/icon.component';
import { CREATE_ICONS, CREATE_LABELS } from './create-labels';
import { CreateKind, CreateService } from './create.service';
import { HelpService } from './help/help.service';
import { ShellNav } from './shell-nav.service';

export interface MoreSheetData {
  /** Rail items already in the tab bar. */
  exclude: RailId[];
}

/** Mobile "More" sheet: the rest of the rail, Create, admin pages and Help. */
@Component({
  selector: 'eb-more-sheet',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog sheet">
    <div class="eb-dialog__header">
      <h2 id="more-title">More</h2>
      <span class="eb-spacer"></span>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--icon" (click)="ref.close()" aria-label="Close"><eb-icon name="x" /></button>
    </div>
    <div class="eb-dialog__body">
      <ul role="list" class="grid">
        @for (item of rest(); track item.id) {
          @for (link of item.children.length ? item.children : [item]; track link.link) {
            <li>
              <a class="cell" [routerLink]="link.link" (click)="ref.close()">
                <eb-icon [name]="link.icon" [size]="22" />
                <span>{{ link.label }}</span>
                @if (item.soon) {
                  <span class="eb-badge eb-badge--outline">Soon</span>
                }
              </a>
            </li>
          }
        }
      </ul>
      <h3 class="group">Create</h3>
      <ul role="list" class="grid">
        @for (kind of kinds; track kind) {
          <li>
            <button type="button" class="cell" (click)="createNew(kind)">
              <eb-icon [name]="createIcons[kind]" [size]="22" />
              <span>{{ createLabels[kind] }}</span>
            </button>
          </li>
        }
      </ul>
      <h3 class="group">Help</h3>
      <ul role="list" class="grid">
        <li><button type="button" class="cell" (click)="ref.close(); help.whatsNew()"><eb-icon name="gift" [size]="22" /><span>What's new</span></button></li>
        <li><button type="button" class="cell" (click)="ref.close(); help.shortcuts()"><eb-icon name="keyboard" [size]="22" /><span>Shortcuts</span></button></li>
      </ul>
    </div>
  </div>`,
  styles: `
    .sheet {
      border-radius: var(--eb-radius-xl) var(--eb-radius-xl) 0 0;
    }
    .grid {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--eb-space-2);
    }
    .group {
      margin: var(--eb-space-4) 0 var(--eb-space-2);
      font-size: var(--eb-fs-sm);
      color: var(--eb-text-3);
    }
    .cell {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: 6px;
      width: 100%;
      min-height: 76px;
      padding: var(--eb-space-2);
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius-lg);
      background: var(--eb-surface-2);
      color: var(--eb-text);
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-medium);
      text-align: center;
      text-decoration: none;
      eb-icon {
        color: var(--eb-accent-text);
      }
      &:hover {
        background: var(--eb-accent-subtle);
        text-decoration: none;
      }
    }
  `,
})
export class MoreSheetComponent {
  protected readonly ref = inject(DialogRef);
  private readonly data = inject<MoreSheetData>(DIALOG_DATA);
  private readonly nav = inject(ShellNav);
  private readonly create = inject(CreateService);
  protected readonly help = inject(HelpService);
  protected readonly createLabels = CREATE_LABELS;
  protected readonly createIcons = CREATE_ICONS;
  protected readonly kinds = this.create.kinds();
  protected readonly rest = computed(() => this.nav.items().filter((i) => !this.data.exclude.includes(i.id)));

  createNew(kind: CreateKind): void {
    this.ref.close();
    void this.create.create(kind);
  }
}
