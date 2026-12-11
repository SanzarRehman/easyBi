import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { NgTemplateOutlet } from '@angular/common';
import { RouterLink } from '@angular/router';
import { IconComponent } from '../icon/icon.component';
import { IconName } from '../icon/icons';

/** A labelled number (KPI tile). Optional link makes the whole tile navigable. */
@Component({
  selector: 'eb-stat-tile',
  imports: [IconComponent, RouterLink, NgTemplateOutlet],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (link()) {
      <a class="tile is-link" [routerLink]="link()">
        <ng-container *ngTemplateOutlet="body" />
      </a>
    } @else {
      <div class="tile"><ng-container *ngTemplateOutlet="body" /></div>
    }
    <ng-template #body>
      <span class="label">
        @if (icon()) {
          <eb-icon [name]="icon()!" [size]="14" />
        }
        {{ label() }}
      </span>
      <span class="value">
        @if (value() === null || value() === undefined) {
          <span class="eb-skeleton placeholder"></span>
        } @else {
          {{ value() }}
        }
      </span>
      @if (hint()) {
        <span class="hint">{{ hint() }}</span>
      }
    </ng-template>
  `,
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    .tile {
      display: flex;
      flex-direction: column;
      gap: 2px;
      height: 100%;
      padding: var(--eb-space-3) var(--eb-space-4);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius-lg);
      background: var(--eb-surface);
      color: var(--eb-text);
      box-shadow: var(--eb-shadow-1);
    }
    .is-link:hover {
      border-color: var(--eb-border-strong);
      text-decoration: none;
    }
    .label {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
      color: var(--eb-text-2);
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-medium);
    }
    .value {
      font-size: var(--eb-fs-2xl);
      font-weight: var(--eb-fw-semibold);
      letter-spacing: -0.02em;
      line-height: 1.3;
    }
    .placeholder {
      display: inline-block;
      width: 72px;
      height: 22px;
      vertical-align: middle;
    }
    .hint {
      color: var(--eb-text-3);
      font-size: var(--eb-fs-xs);
    }
  `,
})
export class StatTileComponent {
  readonly label = input.required<string>();
  readonly value = input<string | number | null | undefined>(undefined);
  readonly hint = input<string | null>(null);
  readonly icon = input<IconName | null>(null);
  readonly link = input<string | null>(null);
}
