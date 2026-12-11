import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { IconComponent } from '../icon/icon.component';
import { IconName } from '../icon/icons';

/** "Nothing here" message with an optional call to action projected as content. */
@Component({
  selector: 'eb-empty-state',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="empty" [class.compact]="compact()">
    <span class="icon"><eb-icon [name]="icon()" [size]="compact() ? 20 : 28" /></span>
    <p class="title">{{ title() }}</p>
    @if (message()) {
      <p class="message">{{ message() }}</p>
    }
    <div class="actions"><ng-content /></div>
  </div>`,
  styles: `
    .empty {
      display: flex;
      flex-direction: column;
      align-items: center;
      text-align: center;
      gap: var(--eb-space-1);
      padding: var(--eb-space-10) var(--eb-space-4);
      color: var(--eb-text-2);
    }
    .compact {
      padding: var(--eb-space-5) var(--eb-space-3);
    }
    .icon {
      display: grid;
      place-items: center;
      width: 52px;
      height: 52px;
      margin-bottom: var(--eb-space-2);
      border-radius: 50%;
      background: var(--eb-surface-3);
      color: var(--eb-text-3);
    }
    .compact .icon {
      width: 36px;
      height: 36px;
    }
    .title {
      margin: 0;
      color: var(--eb-text);
      font-weight: var(--eb-fw-semibold);
      font-size: var(--eb-fs-md);
    }
    .message {
      margin: 0;
      max-width: 460px;
    }
    .actions:not(:empty) {
      margin-top: var(--eb-space-3);
      display: flex;
      gap: var(--eb-space-2);
    }
  `,
})
export class EmptyStateComponent {
  readonly icon = input<IconName>('info');
  readonly title = input.required<string>();
  readonly message = input<string | null>(null);
  readonly compact = input(false);
}
