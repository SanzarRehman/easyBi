import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { DomainView } from '@core/api/glossary-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { DomainNode, domainTree } from '../glossary-meta';

/**
 * Nested glossary domains with term counts (each count includes sub-domains, like the term filter). Choosing a
 * domain filters the term list; stewards get a menu per domain (new sub-domain, rename, move, delete).
 */
@Component({
  selector: 'eb-domain-tree',
  imports: [NgTemplateOutlet, CdkMenu, CdkMenuItem, CdkMenuTrigger, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<nav class="tree" aria-label="Domains">
      <div class="head">
        <h2>Domains</h2>
        @if (canManage()) {
          <button type="button" class="eb-btn eb-btn--sm eb-btn--ghost" (click)="create.emit(null)" data-test="new-domain"><eb-icon name="plus" [size]="14" /> New</button>
        }
      </div>
      <ul role="list">
        <li>
          <div class="row" [class.is-current]="selected() === null">
            <button type="button" class="pick" [attr.aria-current]="selected() === null ? 'true' : null" (click)="select.emit(null)">
              <eb-icon name="book" [size]="14" /> <span class="name">All terms</span>
            </button>
          </div>
        </li>
        <ng-container *ngTemplateOutlet="level; context: { $implicit: tree() }" />
      </ul>
      @if (!tree().length) {
        <p class="eb-subtle none">No domains yet.{{ canManage() ? ' Group terms by business area.' : '' }}</p>
      }
    </nav>

    <ng-template #level let-nodes>
      @for (n of $any(nodes); track n.domain.id) {
        @let node = asNode(n);
        <li>
          <div class="row" [class.is-current]="selected() === node.domain.id" [style.--depth]="node.depth">
            <button type="button" class="pick" [attr.aria-current]="selected() === node.domain.id ? 'true' : null" (click)="select.emit(node.domain.id)" data-test="domain">
              <eb-icon [name]="node.children.length ? 'folder' : 'tag'" [size]="14" />
              <span class="name">{{ node.domain.name }}</span>
              <span class="count eb-num" [attr.aria-label]="node.total + ' terms'">{{ node.total }}</span>
            </button>
            @if (canManage()) {
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon menu" [cdkMenuTriggerFor]="menu" [cdkMenuTriggerData]="{ $implicit: node.domain }" [attr.aria-label]="'Actions for domain ' + node.domain.name" data-test="domain-menu">
                <eb-icon name="more" [size]="14" />
              </button>
            }
          </div>
          @if (node.children.length) {
            <ul role="list"><ng-container *ngTemplateOutlet="level; context: { $implicit: node.children }" /></ul>
          }
        </li>
      }
    </ng-template>

    <ng-template #menu let-d>
      <div class="eb-menu" cdkMenu [attr.aria-label]="'Actions for ' + d.name">
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="create.emit(d.id)"><eb-icon name="plus" /> New sub-domain…</button>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="rename.emit(d)"><eb-icon name="edit" /> Rename…</button>
        <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="move.emit(d)"><eb-icon name="arrow-right" /> Move…</button>
        <div class="eb-menu__sep" role="separator"></div>
        <button type="button" class="eb-menu__item danger" cdkMenuItem (cdkMenuItemTriggered)="remove.emit(d)"><eb-icon name="trash" /> Delete…</button>
      </div>
    </ng-template>`,
  styles: `
    :host {
      display: block;
    }
    .head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      margin-bottom: var(--eb-space-2);
    }
    h2 {
      font-size: var(--eb-fs-md);
    }
    ul {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .row {
      display: flex;
      align-items: center;
      border-radius: var(--eb-radius);
      &:hover {
        background: var(--eb-surface-2);
      }
      &.is-current {
        background: var(--eb-accent-subtle);
        color: var(--eb-accent-text);
      }
    }
    .pick {
      display: flex;
      flex: 1;
      align-items: center;
      gap: var(--eb-space-2);
      min-width: 0;
      height: 32px;
      padding: 0 var(--eb-space-2) 0 calc(var(--eb-space-2) + var(--depth, 0) * 16px);
      border: 0;
      background: none;
      color: inherit;
      font: inherit;
      text-align: left;
      cursor: pointer;
    }
    .name {
      flex: 1;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .count {
      color: var(--eb-text-3);
      font-size: var(--eb-fs-xs);
    }
    .menu {
      opacity: 0.6;
    }
    .row:hover .menu,
    .menu:focus-visible {
      opacity: 1;
    }
    .none {
      margin: var(--eb-space-2);
      font-size: var(--eb-fs-sm);
    }
    .danger {
      color: var(--eb-danger);
    }
  `,
})
export class DomainTreeComponent {
  readonly domains = input.required<DomainView[]>();
  readonly selected = input<number | null>(null);
  readonly canManage = input(false);

  readonly select = output<number | null>();
  /** New domain under the given parent (null = top level). */
  readonly create = output<number | null>();
  readonly rename = output<DomainView>();
  readonly move = output<DomainView>();
  readonly remove = output<DomainView>();

  protected readonly tree = computed(() => domainTree(this.domains()));
  protected readonly asNode = (n: unknown) => n as DomainNode;
}
