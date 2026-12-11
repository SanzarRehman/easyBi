import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { LineageType } from '@core/api/graph-models';
import { AuthService } from '@core/auth/auth.service';
import { CATALOG_READERS } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';

/** A small "Lineage" button for dataset, report and dashboard pages; only catalog readers can open lineage. */
@Component({
  selector: 'eb-lineage-link',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (visible()) {
    <a class="eb-btn" [class.eb-btn--sm]="small()" [routerLink]="['/catalog/lineage', type().toLowerCase(), id()]" data-test="lineage-link" title="Where the data comes from and what uses it">
      <eb-icon name="lineage" [size]="14" /> Lineage
    </a>
  }`,
  styles: `
    :host {
      display: contents;
    }
  `,
})
export class LineageLinkComponent {
  private readonly auth = inject(AuthService);
  readonly type = input.required<LineageType>();
  readonly id = input.required<number>();
  readonly small = input(true);
  protected readonly visible = computed(() => this.auth.hasAnyRole(CATALOG_READERS));
}
