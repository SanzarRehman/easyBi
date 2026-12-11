import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { ConnectorIconComponent } from './connector-icon.component';

/** Small "type icon + connection name" chip for catalog lists, search hits and table pages. */
@Component({
  selector: 'eb-connection-chip',
  imports: [ConnectorIconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (name()) {
    <span class="chip" [attr.title]="'Connection: ' + name()">
      <eb-connector-icon [type]="type()" [size]="16" />
      <span class="eb-visually-hidden">Connection </span><span class="label">{{ name() }}</span>
    </span>
  }`,
  styles: `
    .chip {
      display: inline-flex;
      align-items: center;
      gap: 4px;
      max-width: 100%;
      padding: 1px 8px 1px 2px;
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius-pill);
      background: var(--eb-surface-2);
      color: var(--eb-text-2);
      font-size: var(--eb-fs-xs);
      font-weight: var(--eb-fw-medium);
      vertical-align: middle;
    }
    .label {
      overflow: hidden;
      white-space: nowrap;
      text-overflow: ellipsis;
    }
  `,
})
export class ConnectionChipComponent {
  readonly name = input<string | null | undefined>(null);
  readonly type = input<string | null | undefined>(null);
}
