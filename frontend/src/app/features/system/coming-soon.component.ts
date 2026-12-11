import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';

/** Placeholder for a rail destination whose screen ships with the next release (route data: title, text, icon). */
@Component({
  selector: 'eb-coming-soon',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page wrap" data-test="coming-soon">
    <div class="card">
      <span class="icon"><eb-icon [name]="icon()" [size]="28" /></span>
      <span class="eb-badge eb-badge--outline">Coming soon</span>
      <h1>{{ title() }}</h1>
      <p>{{ text() }}</p>
      <div class="actions">
        <a routerLink="/" class="eb-btn eb-btn--primary">Back to Home</a>
        <a routerLink="/library" class="eb-btn">Open the Library</a>
      </div>
    </div>
  </div>`,
  styles: `
    .wrap {
      display: grid;
      place-items: center;
      min-height: 100%;
    }
    .card {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: var(--eb-space-3);
      max-width: 520px;
      padding: var(--eb-space-10) var(--eb-space-8);
      text-align: center;
      border-radius: var(--eb-radius-xl);
      background: var(--eb-brand-gradient-soft);
      border: 1px solid var(--eb-border-subtle);
    }
    .icon {
      display: grid;
      place-items: center;
      width: 60px;
      height: 60px;
      border-radius: 18px;
      background: var(--eb-brand-gradient);
      color: #fff;
      box-shadow: var(--eb-shadow-md);
    }
    h1 {
      font-size: var(--eb-fs-2xl);
      font-weight: var(--eb-fw-display);
      letter-spacing: var(--eb-tracking-tight);
    }
    p {
      margin: 0;
      color: var(--eb-text-2);
      font-size: var(--eb-fs-md);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: var(--eb-space-2);
      margin-top: var(--eb-space-2);
    }
  `,
})
export class ComingSoonComponent {
  /** Route data (component input binding). */
  readonly title = input('Coming soon');
  readonly text = input('');
  readonly icon = input<IconName>('sparkles');
}
