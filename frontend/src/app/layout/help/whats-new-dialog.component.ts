import { DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';
import { LogoComponent } from '@shared/components/logo/logo.component';
import { FEATURES, FeatureName } from '@core/features';

interface Tile {
  icon: IconName;
  title: string;
  text: string;
  /** Marked "Coming soon" until the feature flag is on. */
  feature?: FeatureName;
}

export const WHATS_NEW_TILES: readonly Tile[] = [
  { icon: 'sparkles', title: 'Ask from Home', text: 'Type a question on Home and get a chart with the query behind it. Nothing is saved until you say so.' },
  { icon: 'activity', title: 'Feed', text: 'A timeline of what changed in the numbers you follow, with the size of each change at a glance.', feature: 'feed' },
  { icon: 'library', title: 'Library', text: 'Dashboards, reports and datasets in one place, filtered by type and sorted by what you touched last.' },
  { icon: 'spaces', title: 'Spaces', text: 'Your team workspaces, now one click away on the left rail.' },
  { icon: 'repeat', title: 'Routines', text: 'Schedule a report to be checked and summarised for you, and get told when a number crosses a line.', feature: 'routines' },
  { icon: 'chart-combo', title: 'Report designer', text: 'Same designer, new coat: softer surfaces, clearer wells and charts in the new palette.' },
];

/** "What's new in EasyBI": six feature tiles, shown once after the redesign and from Help. */
@Component({
  selector: 'eb-whats-new-dialog',
  imports: [IconComponent, LogoComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog whats-new" data-test="whats-new">
    <div class="hero">
      <eb-logo [size]="40" [decorative]="true" />
      <div>
        <h2 id="whats-new-title">What's new in EasyBI</h2>
        <p>A new look, a left rail with everything one click away, and Ask on the Home page. Some features below are on their way and are marked as such in the rail.</p>
      </div>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--icon close" (click)="ref.close()" aria-label="Close">
        <eb-icon name="x" />
      </button>
    </div>
    <div class="eb-dialog__body">
      <ul role="list" class="tiles">
        @for (tile of tiles; track tile.title) {
          <li class="tile">
            <span class="tile-icon"><eb-icon [name]="tile.icon" [size]="20" /></span>
            <h3>
              {{ tile.title }}
              @if (tile.feature && features[tile.feature] !== 'on') {
                <span class="eb-badge eb-badge--outline">Coming soon</span>
              }
            </h3>
            <p>{{ tile.text }}</p>
          </li>
        }
      </ul>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn eb-btn--primary" (click)="ref.close()" data-autofocus>Get started</button>
    </div>
  </div>`,
  styles: `
    .hero {
      position: relative;
      display: flex;
      gap: var(--eb-space-4);
      align-items: flex-start;
      padding: var(--eb-space-6) var(--eb-space-12) var(--eb-space-5) var(--eb-space-6);
      background: var(--eb-brand-gradient-soft);
      border-bottom: 1px solid var(--eb-border-subtle);
      h2 {
        font-size: var(--eb-fs-2xl);
        font-weight: var(--eb-fw-display);
        letter-spacing: var(--eb-tracking-tight);
        margin-bottom: var(--eb-space-1);
      }
      p {
        margin: 0;
        color: var(--eb-text-2);
        max-width: 56ch;
      }
    }
    .close {
      position: absolute;
      top: var(--eb-space-3);
      right: var(--eb-space-3);
    }
    .eb-dialog__body {
      padding-top: var(--eb-space-5);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--eb-space-3);
    }
    @media (max-width: 600px) {
      .tiles {
        grid-template-columns: 1fr;
      }
    }
    .tile {
      padding: var(--eb-space-4);
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius-lg);
      background: var(--eb-surface-2);
      h3 {
        display: flex;
        align-items: center;
        gap: var(--eb-space-2);
        margin: var(--eb-space-3) 0 var(--eb-space-1);
        font-size: var(--eb-fs-md);
      }
      p {
        margin: 0;
        color: var(--eb-text-2);
      }
    }
    .tile-icon {
      display: grid;
      place-items: center;
      width: 36px;
      height: 36px;
      border-radius: 10px;
      background: var(--eb-accent-subtle);
      color: var(--eb-accent-text);
    }
  `,
})
export class WhatsNewDialogComponent {
  protected readonly ref = inject(DialogRef);
  protected readonly tiles = WHATS_NEW_TILES;
  protected readonly features = FEATURES;
}
