import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';

/** Data access administration: one page, sections as routed tabs. */
@Component({
  selector: 'eb-access-shell',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, PageHeaderComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-page-header
      title="Data access"
      subtitle="Who sees which rows and columns of the source data. Rules apply everywhere data is read: preview, reports, dashboards, exports and AI."
    />
    <nav class="eb-tabs" aria-label="Data access sections">
      @for (tab of tabs; track tab.link) {
        <a class="eb-tabs__tab" [routerLink]="tab.link" routerLinkActive="is-active" ariaCurrentWhenActive="page">{{ tab.label }}</a>
      }
    </nav>
    <div class="section"><router-outlet /></div>
  </div>`,
  styles: `
    .section {
      padding-top: var(--eb-space-4);
    }
  `,
})
export class AccessShellComponent {
  protected readonly tabs = [
    { label: 'User attributes', link: 'attributes' },
    { label: 'User values', link: 'values' },
    { label: 'Row policies', link: 'row-policies' },
    { label: 'Column policies', link: 'column-policies' },
    { label: 'Effective access', link: 'effective' },
  ];
}
