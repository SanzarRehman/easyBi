import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { GraphApi } from '@core/api/graph-api.service';
import { GraphNode, LineageType } from '@core/api/graph-models';
import { ApiError } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { GraphCanvasComponent } from '../graph-canvas.component';
import { nodeKind, nodeLink, nodeTitle } from '../graph-chart';

export const DEPTHS: readonly number[] = [1, 2, 3, 4, 5];

/**
 * Upstream and downstream of one object (table, column, dataset, report, dashboard) as a layered graph, with a depth
 * selector and the same nodes as lists of links. Works without Neo4j (the server falls back to the catalog); the
 * source and truncation are mentioned quietly.
 */
@Component({
  selector: 'eb-lineage-panel',
  imports: [RouterLink, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, GraphCanvasComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="lineage" aria-labelledby="lineage-heading">
    <div class="bar">
      <h2 id="lineage-heading">Lineage</h2>
      <span class="eb-spacer"></span>
      <label for="lineage-depth" class="eb-subtle">Depth</label>
      <select id="lineage-depth" class="eb-select eb-input--sm depth" (change)="depth.set(+$any($event.target).value)" data-test="lineage-depth">
        @for (d of depths; track d) {
          <option [value]="d" [selected]="d === depth()">{{ d }} {{ d === 1 ? 'hop' : 'hops' }}</option>
        }
      </select>
    </div>
    @if (lineage.error(); as error) {
      @if (isNotFound(error)) {
        <eb-empty-state
          icon="lineage"
          [compact]="true"
          title="No lineage for this object"
          message="Lineage covers the schemas in the graph scope and the objects you can see. Tables outside the scope have no lineage yet."
        />
      } @else {
        <eb-error-state [error]="error" title="Could not load the lineage" (retry)="lineage.reload()" />
      }
    } @else if (!lineage.value()) {
      <eb-skeleton [rows]="5" />
    } @else {
      @let l = lineage.value()!;
      @if (showRoot()) {
        <p class="root" data-test="lineage-root">
          <span class="kind eb-subtle">{{ kind(l.root) }}</span>
          @if (link(l.root); as to) {
            <a [routerLink]="to.path" [queryParams]="to.query" class="strong">{{ title(l.root) }}</a>
          } @else {
            <strong>{{ title(l.root) }}</strong>
          }
        </p>
      }
      @if (l.truncated) {
        <p class="note eb-subtle" data-test="lineage-truncated"><eb-icon name="info" [size]="12" /> Large lineage: only part of it is shown. Lower the depth to focus.</p>
      }
      @if (!l.upstream.length && !l.downstream.length) {
        <eb-empty-state icon="lineage" [compact]="true" title="Nothing flows in or out yet" message="No dataset, report, dashboard or view uses this object, and it is built from no other object." />
      } @else {
        <eb-graph-canvas class="canvas" [lineage]="l" [label]="'Lineage of ' + title(l.root)" (nodeClick)="open($event)" />
        <div class="lists">
          <div>
            <h3>Upstream <span class="eb-subtle eb-num">({{ l.upstream.length }})</span></h3>
            <ul role="list" data-test="lineage-upstream">
              @for (n of l.upstream; track n.uid) {
                <li>
                  <span class="kind eb-subtle">{{ kind(n) }}</span>
                  @if (link(n); as to) {
                    <a [routerLink]="to.path" [queryParams]="to.query">{{ title(n) }}</a>
                  } @else {
                    <span>{{ title(n) }}</span>
                  }
                </li>
              } @empty {
                <li class="eb-subtle">Nothing upstream</li>
              }
            </ul>
          </div>
          <div>
            <h3>Downstream <span class="eb-subtle eb-num">({{ l.downstream.length }})</span></h3>
            <ul role="list" data-test="lineage-downstream">
              @for (n of l.downstream; track n.uid) {
                <li>
                  <span class="kind eb-subtle">{{ kind(n) }}</span>
                  @if (link(n); as to) {
                    <a [routerLink]="to.path" [queryParams]="to.query">{{ title(n) }}</a>
                  } @else {
                    <span>{{ title(n) }}</span>
                  }
                </li>
              } @empty {
                <li class="eb-subtle">Nothing downstream</li>
              }
            </ul>
          </div>
        </div>
      }
      @if (l.source === 'POSTGRES') {
        <p class="note eb-subtle" data-test="lineage-source">Computed from the catalog while the graph service is offline.</p>
      }
    }
  </section>`,
  styles: `
    .bar {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin-bottom: var(--eb-space-2);
      h2 {
        margin: 0;
        font-size: var(--eb-fs-md);
      }
    }
    .depth {
      width: auto;
    }
    .canvas {
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius-lg);
      background: var(--eb-surface);
    }
    .lists {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--eb-space-4);
      margin-top: var(--eb-space-3);
      h3 {
        margin: 0 0 var(--eb-space-1);
        font-size: var(--eb-fs-base);
      }
      ul {
        margin: 0;
        padding: 0;
        list-style: none;
      }
      li {
        display: flex;
        gap: var(--eb-space-2);
        padding: 2px 0;
      }
    }
    .kind {
      width: 72px;
      flex: none;
      font-size: var(--eb-fs-xs);
      text-transform: uppercase;
      letter-spacing: 0.04em;
      line-height: 20px;
    }
    .root {
      display: flex;
      align-items: baseline;
      gap: var(--eb-space-2);
      margin: 0 0 var(--eb-space-2);
      .strong {
        font-weight: var(--eb-fw-semibold);
      }
    }
    .note {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
      margin: var(--eb-space-2) 0;
      font-size: var(--eb-fs-sm);
    }
  `,
})
export class LineagePanelComponent implements OnInit {
  private readonly api = inject(GraphApi);
  private readonly router = inject(Router);
  readonly type = input.required<LineageType>();
  readonly id = input.required<number>();
  readonly initialDepth = input(3);
  /** Name the object at the top (on the stand-alone lineage page). */
  readonly showRoot = input(false);

  protected readonly depths = DEPTHS;
  protected readonly depth = signal(3);

  protected readonly lineage = rxResource({
    request: () => ({ type: this.type(), id: this.id(), depth: this.depth() }),
    loader: ({ request }) => this.api.lineage(request.type, request.id, request.depth),
  });

  protected readonly kind = nodeKind;
  protected readonly title = nodeTitle;
  protected readonly link = nodeLink;

  ngOnInit(): void {
    this.depth.set(this.initialDepth());
  }

  open(uid: string): void {
    const l = this.lineage.value();
    const node = [l?.root, ...(l?.upstream ?? []), ...(l?.downstream ?? [])].find((n): n is GraphNode => !!n && n.uid === uid);
    const to = node ? nodeLink(node) : null;
    if (to && node!.uid !== l?.root.uid) void this.router.navigate(to.path, { queryParams: to.query });
  }

  protected isNotFound(error: unknown): boolean {
    return error instanceof ApiError && error.isNotFound;
  }
}
