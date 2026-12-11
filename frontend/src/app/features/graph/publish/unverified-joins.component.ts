import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { UnverifiedJoin } from '@core/api/graph-models';
import { AuthService } from '@core/auth/auth.service';
import { CATALOG_READERS } from '@core/auth/roles';
import { IconComponent } from '@shared/components/icon/icon.component';
import { STATE_LABELS } from '../graph-labels';

/**
 * Joins of a saved dataset that no verified relationship backs (the warnings list says the same in words): each
 * with its registry state and, for catalog readers, a link to the relationships of the parent table.
 */
@Component({
  selector: 'eb-unverified-joins',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (joins().length) {
    <details class="eb-banner eb-banner--warning box" data-test="unverified-joins">
      <summary>
        <eb-icon name="link" [size]="14" />
        {{ joins().length }} {{ joins().length === 1 ? 'join is' : 'joins are' }} not verified{{ rejected() ? ', ' + rejected() + ' rejected' : '' }}
      </summary>
      <ul role="list">
        @for (j of joins(); track j.alias) {
          <li>
            @if (j.kind === 'RANGE' || j.kind === 'CROSS') {
              <span class="eb-mono">{{ j.parentTable }} → {{ j.table }}{{ j.conditions?.length ? ': ' + j.conditions!.join('; ') : '' }}</span>
              <span class="eb-badge eb-badge--warning">{{ j.kind === 'RANGE' ? 'Range join' : 'Cross join' }}</span>
            } @else {
              <span class="eb-mono">{{ j.parentTable }}({{ j.parentColumns.join(', ') }}) = {{ j.table }}({{ j.columns.join(', ') }})</span>
              <span class="eb-badge" [class.eb-badge--danger]="j.relationshipState === 'REJECTED'">{{ j.relationshipState ? stateLabels[j.relationshipState] : 'Not in the registry' }}</span>
            }
            @if (canOpen()) {
              <a [routerLink]="['/catalog/relationships']" [queryParams]="{ state: 'ALL', tableId: j.tableId }">Relationships</a>
            }
          </li>
        }
      </ul>
      <p class="eb-subtle">Publishing asks to acknowledge them; a data steward can approve them instead. Range and cross joins cannot be approved in the registry, so each publish needs a reviewer's acknowledgement.</p>
    </details>
  }`,
  styles: `
    .box {
      display: block;
      summary {
        display: flex;
        align-items: center;
        gap: var(--eb-space-2);
        cursor: pointer;
        font-weight: var(--eb-fw-medium);
      }
      ul {
        margin: var(--eb-space-2) 0;
        padding: 0;
        list-style: none;
      }
      li {
        display: flex;
        flex-wrap: wrap;
        align-items: center;
        gap: var(--eb-space-2);
        padding: 2px 0;
        font-size: var(--eb-fs-sm);
      }
      p {
        margin: 0;
        font-size: var(--eb-fs-sm);
      }
    }
  `,
})
export class UnverifiedJoinsComponent {
  private readonly auth = inject(AuthService);
  readonly joins = input<readonly UnverifiedJoin[]>([]);
  protected readonly stateLabels = STATE_LABELS;
  protected readonly rejected = computed(() => this.joins().filter((j) => j.relationshipState === 'REJECTED').length);
  protected readonly canOpen = computed(() => this.auth.hasAnyRole(CATALOG_READERS));
}
