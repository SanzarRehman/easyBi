import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from '@core/auth/auth.service';
import { METADATA_IMPORTERS } from '@core/metadata/metadata-roles';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';

/** Import & export: business metadata as files. Export for every catalog reader; Import and History for stewards. */
@Component({
  selector: 'eb-metadata-shell',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, PageHeaderComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-page-header
      title="Import & export"
      subtitle="Move business metadata in and out as files: the glossary, catalog descriptions, relationships and whole environment bundles. Never data rows, never secrets."
    />
    <nav class="eb-tabs" aria-label="Import and export sections">
      @for (tab of tabs(); track tab.link) {
        <a class="eb-tabs__tab" [routerLink]="tab.link" routerLinkActive="is-active" ariaCurrentWhenActive="page" [attr.data-test]="'tab-' + tab.link">{{ tab.label }}</a>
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
export class MetadataShellComponent {
  private readonly auth = inject(AuthService);

  protected readonly tabs = computed(() => {
    const steward = this.auth.hasAnyRole(METADATA_IMPORTERS);
    return [
      { label: 'Export', link: 'export' },
      ...(steward
        ? [
            { label: 'Import', link: 'import' },
            { label: 'History', link: 'history' },
          ]
        : []),
    ];
  });
}
