import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/** Page title row: title, optional subtitle, actions projected on the right (`<ng-container actions>`). */
@Component({
  selector: 'eb-page-header',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<header class="header">
    <div class="titles">
      <ng-content select="[eyebrow]" />
      <h1>{{ title() }}</h1>
      @if (subtitle()) {
        <p class="subtitle">{{ subtitle() }}</p>
      }
      <ng-content select="[meta]" />
    </div>
    <div class="actions"><ng-content select="[actions]" /></div>
  </header>`,
  styles: `
    .header {
      display: flex;
      align-items: flex-start;
      gap: var(--eb-space-4);
      margin-bottom: var(--eb-space-4);
    }
    .titles {
      flex: 1;
      min-width: 0;
    }
    h1 {
      overflow-wrap: anywhere;
    }
    .subtitle {
      margin: var(--eb-space-1) 0 0;
      color: var(--eb-text-2);
      max-width: 820px;
    }
    .actions {
      display: flex;
      gap: var(--eb-space-2);
      flex-wrap: wrap;
      justify-content: flex-end;
    }
  `,
})
export class PageHeaderComponent {
  readonly title = input.required<string>();
  readonly subtitle = input<string | null>(null);
}
