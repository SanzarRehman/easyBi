import { CdkMenu, CdkMenuItem, CdkMenuTrigger } from '@angular/cdk/menu';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { Router } from '@angular/router';
import { MetadataArtifact } from '@core/api/metadata-io-models';
import { AuthService } from '@core/auth/auth.service';
import { METADATA_EXPORTERS, importRoles } from '@core/metadata/metadata-roles';
import { IconComponent } from '@shared/components/icon/icon.component';

/**
 * "Import / Export" menu for a page that owns an artifact (glossary home, relationships): opens the export card, the
 * import wizard with the artifact chosen, or its import history. Import entries only for those who may import.
 */
@Component({
  selector: 'eb-metadata-io-menu',
  imports: [CdkMenuTrigger, CdkMenu, CdkMenuItem, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (canExport()) {
      <button type="button" class="eb-btn" [cdkMenuTriggerFor]="menu" data-test="metadata-io-menu"><eb-icon name="download" [size]="14" /> Import / Export <eb-icon name="chevron-down" [size]="14" /></button>
      <ng-template #menu>
        <div class="eb-menu" cdkMenu aria-label="Import and export">
          <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="open('export')" data-test="mio-export"><eb-icon name="download" /> Export…</button>
          @if (canImport()) {
            <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="open('import')" data-test="mio-import"><eb-icon name="upload" /> Import…</button>
            <button type="button" class="eb-menu__item" cdkMenuItem (cdkMenuItemTriggered)="open('history')" data-test="mio-history"><eb-icon name="history" /> Import history</button>
          }
        </div>
      </ng-template>
    }`,
})
export class MetadataIoMenuComponent {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  readonly artifact = input.required<MetadataArtifact>();

  protected readonly canExport = computed(() => this.auth.hasAnyRole(METADATA_EXPORTERS));
  protected readonly canImport = computed(() => this.auth.hasAnyRole(importRoles(this.artifact())));

  open(section: 'export' | 'import' | 'history'): void {
    void this.router.navigate(['/metadata', section], { queryParams: { artifact: this.artifact() } });
  }
}
