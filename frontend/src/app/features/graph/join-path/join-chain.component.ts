import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { JoinPath } from '@core/api/graph-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { CARDINALITY_LABELS, CARDINALITY_SHORT, METHOD_LABELS, STATE_LABELS, confidencePct } from '../graph-labels';

/** A join path as a horizontal chain: table → (columns, cardinality, verified or not) → table → … */
@Component({
  selector: 'eb-join-chain',
  imports: [RouterLink, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<ol class="chain" [attr.aria-label]="label()">
    @for (stop of stops(); track $index; let last = $last; let i = $index) {
      <li class="table">
        <a [routerLink]="['/catalog/tables', stop.id]" class="eb-mono">
          <eb-icon name="table" [size]="13" />
          {{ stop.name }}
        </a>
      </li>
      @if (!last) {
        @let hop = path().hops[i];
        <li class="hop" [class.unverified]="!hop.verified" [attr.data-test]="'hop-' + i">
          <span class="cols eb-mono">{{ hop.fromColumns.join(', ') }} = {{ hop.toColumns.join(', ') }}</span>
          <span class="line" aria-hidden="true"><eb-icon name="arrow-right" [size]="14" /></span>
          <span class="meta">
            <span class="eb-badge eb-badge--outline" [title]="cardLabels[hop.cardinality]">{{ cardShort[hop.cardinality] }}</span>
            @if (hop.verified) {
              <span class="eb-badge eb-badge--success"><eb-icon name="check" [size]="10" /> Verified</span>
            } @else {
              <span class="eb-badge eb-badge--warning" [title]="methodLabels[hop.method] + ', confidence ' + pct(hop.confidence)">
                <eb-icon name="alert" [size]="10" /> {{ stateLabels[hop.state] || 'Unverified' }}
              </span>
            }
          </span>
        </li>
      }
    }
  </ol>`,
  styles: `
    .chain {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .table a {
      display: inline-flex;
      align-items: center;
      gap: var(--eb-space-1);
      padding: var(--eb-space-1) var(--eb-space-3);
      border: 1px solid var(--eb-border-strong);
      border-radius: var(--eb-radius);
      background: var(--eb-surface);
      color: var(--eb-text);
      font-weight: var(--eb-fw-semibold);
      text-decoration: none;
      &:hover {
        border-color: var(--eb-accent);
      }
    }
    .hop {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 2px;
      min-width: 120px;
      padding: 0 var(--eb-space-1);
      color: var(--eb-text-2);
      font-size: var(--eb-fs-sm);
    }
    .line {
      display: flex;
      align-items: center;
      width: 100%;
      justify-content: center;
      border-top: 2px solid var(--eb-success);
      height: 0;
      margin: var(--eb-space-1) 0;
      eb-icon {
        margin-top: -1px;
        background: var(--eb-bg);
        color: var(--eb-text-2);
      }
    }
    .unverified .line {
      border-top-style: dashed;
      border-top-color: var(--eb-warning);
    }
    .meta {
      display: flex;
      gap: var(--eb-space-1);
    }
  `,
})
export class JoinChainComponent {
  readonly path = input.required<JoinPath>();

  protected readonly cardShort = CARDINALITY_SHORT;
  protected readonly cardLabels = CARDINALITY_LABELS;
  protected readonly stateLabels = STATE_LABELS;
  protected readonly methodLabels = METHOD_LABELS;
  protected readonly pct = confidencePct;

  protected readonly stops = computed(() => {
    const hops = this.path().hops;
    if (!hops.length) return [];
    return [{ id: hops[0].fromTableId, name: hops[0].fromTable }, ...hops.map((h) => ({ id: h.toTableId, name: h.toTable }))];
  });
  protected readonly label = computed(() => `Join path: ${this.stops().map((s) => s.name).join(', then ')}`);
}
