import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { EVAL_COMPONENTS, EvalComponentName, EvalResult } from '@core/api/ai-admin-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { OUTCOME_META, pct } from './ai-admin-meta';

export const COMPONENT_LABELS: Readonly<Record<EvalComponentName, string>> = {
  dimensions: 'Dimensions',
  measures: 'Measures',
  filters: 'Filters',
  having: 'Totals (HAVING)',
  topN: 'Top N',
  calculated: 'Formulas',
};

/** Pretty JSON of a drafted query or dataset, or null when there is none. */
export function prettyJson(value: unknown): string | null {
  if (value === null || value === undefined) return null;
  try {
    return JSON.stringify(value, null, 2);
  } catch {
    return String(value);
  }
}

/** One question of an eval run, in a side drawer: scores per part, the drafted query JSON, the clarification, errors. */
@Component({
  selector: 'eb-eval-result-drawer',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<section class="drawer" aria-labelledby="eval-result-title">
    <header class="drawer__head">
      <div>
        <p class="eb-subtle eyebrow">Question {{ r.ordinal }} · <span class="eb-mono">{{ r.questionId }}</span> · {{ r.difficulty }}</p>
        <h2 id="eval-result-title">{{ r.question }}</h2>
        <p class="tags">
          <span class="eb-badge" [class]="'eb-badge eb-badge--' + outcome.tone">{{ outcome.label }}</span>
          @for (c of r.categories; track c) {
            <span class="eb-badge eb-badge--outline">{{ c }}</span>
          }
        </p>
      </div>
      <button type="button" class="eb-btn eb-btn--ghost eb-btn--icon" (click)="ref.close()" aria-label="Close"><eb-icon name="x" /></button>
    </header>
    <div class="drawer__body">
      <dl class="scores">
        <div><dt>Recall&#64;k</dt><dd>{{ pct(r.recallAtK) }}</dd></div>
        <div><dt>Tables in the answer</dt><dd>{{ pct(r.tableRecall) }}</dd></div>
        <div><dt>Definition score</dt><dd>{{ pct(r.definitionScore) }}</dd></div>
        <div><dt>Exact match</dt><dd>{{ r.exactMatch ? 'Yes' : 'No' }}</dd></div>
        <div><dt>Executed</dt><dd>{{ !r.executed ? 'Not run' : r.executionOk ? 'OK' : 'Failed' }}</dd></div>
        <div><dt>Result check</dt><dd>{{ r.resultMatch === null ? '—' : r.resultMatch ? 'Passed' : 'Failed' }}</dd></div>
      </dl>

      @if (r.error) {
        <div class="eb-banner eb-banner--danger" role="note"><eb-icon name="alert" /><div class="eb-banner__body">{{ r.error }}</div></div>
      }

      @if (r.draft?.clarification; as c) {
        <div class="eb-banner eb-banner--warning" role="note" data-test="drawer-clarification">
          <eb-icon name="message" />
          <div class="eb-banner__body">
            <div class="eb-banner__title">Ask asked back: {{ c.question }}</div>
            <ul>
              @for (o of c.options; track $index) {
                <li>{{ o }}</li>
              }
            </ul>
          </div>
        </div>
      }

      <h3>Parts of the definition</h3>
      <table class="eb-table eb-table--compact">
        <caption class="eb-visually-hidden">Scores per part</caption>
        <thead>
          <tr>
            <th scope="col">Part</th>
            <th scope="col" class="is-num">Expected</th>
            <th scope="col" class="is-num">Drafted</th>
            <th scope="col" class="is-num">Matched</th>
            <th scope="col" class="is-num">F1</th>
          </tr>
        </thead>
        <tbody>
          @for (name of parts; track name) {
            @if (r.components?.[name]; as c) {
              <tr>
                <th scope="row">{{ labels[name] }}</th>
                <td class="is-num">{{ c.expected }}</td>
                <td class="is-num">{{ c.drafted }}</td>
                <td class="is-num">{{ c.matched }}</td>
                <td class="is-num">{{ pct(c.f1) }}</td>
              </tr>
            }
          }
        </tbody>
      </table>

      @if (r.retrievedTables?.length) {
        <h3>Tables retrieval offered</h3>
        <p class="eb-mono small">{{ r.retrievedTables!.join(', ') }}</p>
      }

      <h3>Drafted query</h3>
      @if (query) {
        <pre class="eb-code json" data-test="drawer-query">{{ query }}</pre>
      } @else {
        <p class="eb-subtle">No query was drafted.</p>
      }
      @if (dataset) {
        <h3>Proposed dataset</h3>
        <pre class="eb-code json">{{ dataset }}</pre>
      }
      <p class="eb-subtle small">{{ r.repairRounds ?? 0 }} repair rounds · {{ r.millis ?? 0 }} ms</p>
    </div>
  </section>`,
  styles: `
    :host {
      display: block;
      height: 100%;
    }
    .drawer {
      display: flex;
      flex-direction: column;
      height: 100%;
      background: var(--eb-surface);
      box-shadow: var(--eb-shadow-lg);
    }
    .drawer__head {
      display: flex;
      align-items: flex-start;
      gap: var(--eb-space-3);
      padding: var(--eb-space-4);
      border-bottom: 1px solid var(--eb-border);
      > div {
        flex: 1;
        min-width: 0;
      }
      h2 {
        margin: 0;
        font-size: var(--eb-fs-lg);
      }
    }
    .eyebrow {
      margin: 0 0 var(--eb-space-1);
      font-size: var(--eb-fs-xs);
    }
    .tags {
      display: flex;
      flex-wrap: wrap;
      gap: var(--eb-space-1);
      margin: var(--eb-space-2) 0 0;
    }
    .drawer__body {
      flex: 1;
      overflow: auto;
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-3);
      padding: var(--eb-space-4);
      h3 {
        margin: var(--eb-space-2) 0 0;
        font-size: var(--eb-fs-sm);
        color: var(--eb-text-2);
      }
    }
    .scores {
      display: grid;
      grid-template-columns: repeat(3, 1fr);
      gap: var(--eb-space-3);
      margin: 0;
      dt {
        color: var(--eb-text-3);
        font-size: var(--eb-fs-xs);
      }
      dd {
        margin: 2px 0 0;
        font-weight: var(--eb-fw-semibold);
      }
    }
    .json {
      max-height: 360px;
      overflow: auto;
      white-space: pre;
      font-size: var(--eb-fs-xs);
    }
    .small {
      font-size: var(--eb-fs-xs);
      overflow-wrap: anywhere;
    }
  `,
})
export class EvalResultDrawerComponent {
  protected readonly ref = inject<DialogRef<void>>(DialogRef);
  protected readonly r = inject<EvalResult>(DIALOG_DATA);
  protected readonly outcome = OUTCOME_META[this.r.outcome] ?? { label: this.r.outcome, tone: 'neutral' };
  protected readonly parts = EVAL_COMPONENTS;
  protected readonly labels = COMPONENT_LABELS;
  protected readonly pct = pct;
  protected readonly query = prettyJson(this.r.draft?.query);
  protected readonly dataset = prettyJson(this.r.draft?.proposedDataset);
}
