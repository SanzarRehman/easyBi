import { ChangeDetectionStrategy, Component, computed, input, inject } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { EvalApi } from '@core/api/ai-admin-api.service';
import { EvalMetrics, EvalResult, EvalRun } from '@core/api/ai-admin-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { PageHeaderComponent } from '@shared/components/page-header/page-header.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { forkJoin } from 'rxjs';
import { METRIC_TILES, deltaPoints, pct } from './ai-admin-meta';

export interface QuestionChange {
  questionId: string;
  question: string;
  a: number | null;
  b: number | null;
  delta: number;
}

/** Questions of both runs whose definition score moved, largest change first. */
export function questionChanges(a: readonly EvalResult[], b: readonly EvalResult[]): QuestionChange[] {
  const before = new Map(a.map((r) => [r.questionId, r]));
  const out: QuestionChange[] = [];
  for (const r of b) {
    const old = before.get(r.questionId);
    if (!old) continue;
    const delta = (r.definitionScore ?? 0) - (old.definitionScore ?? 0);
    if (Math.abs(delta) >= 0.0005) out.push({ questionId: r.questionId, question: r.question, a: old.definitionScore, b: r.definitionScore, delta });
  }
  return out.sort((x, y) => Math.abs(y.delta) - Math.abs(x.delta) || x.questionId.localeCompare(y.questionId));
}

/** What differs between the setups of two runs (model, prompt, retrieval, k…), as label / A / B rows. */
export function setupRows(a: EvalRun, b: EvalRun): { label: string; a: string; b: string; differs: boolean }[] {
  const text = (v: unknown) => (v === null || v === undefined || v === '' ? '—' : String(v));
  const rows: [string, unknown, unknown][] = [
    ['Gold set', `${a.goldSetId} v${a.goldSetVersion}`, `${b.goldSetId} v${b.goldSetVersion}`],
    ['Model', a.model, b.model],
    ['Prompt version', a.promptVersion, b.promptVersion],
    ['Retrieval', a.retrievalConfig?.mode, b.retrievalConfig?.mode],
    ['Embedding model', a.embeddingModel, b.embeddingModel],
    ['k', a.options?.k, b.options?.k],
    ['Questions', a.total, b.total],
  ];
  return rows.map(([label, x, y]) => ({ label, a: text(x), b: text(y), differs: text(x) !== text(y) }));
}

/** Admin → Accuracy → compare (/admin/ai-accuracy/compare?a=&b=): two runs side by side with metric deltas. */
@Component({
  selector: 'eb-eval-compare',
  imports: [RouterLink, IconComponent, PageHeaderComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-page">
    <eb-page-header title="Compare runs" subtitle="Run A is the baseline; the change shows how much run B moved each score, in percentage points.">
      <a eyebrow routerLink="/admin/ai-accuracy" class="back"><eb-icon name="arrow-left" [size]="14" /> Accuracy</a>
    </eb-page-header>
    @if (!ids()) {
      <eb-empty-state icon="columns" title="Choose two runs" message="Tick two runs in the Accuracy list, then choose Compare." />
    } @else if (pair.error()) {
      <eb-error-state [error]="pair.error()" title="Could not load the runs" (retry)="pair.reload()" />
    } @else if (!pair.value()) {
      <eb-skeleton [rows]="6" />
    } @else {
      @let p = pair.value()!;
      <section class="eb-card eb-card--flush" aria-labelledby="cmp-metrics">
        <div class="eb-card__header"><eb-icon name="chart" /><h2 id="cmp-metrics">Scores</h2></div>
        <div class="eb-table-wrap">
          <table class="eb-table" data-test="compare-metrics">
            <caption class="eb-visually-hidden">Scores of run A and run B</caption>
            <thead>
              <tr>
                <th scope="col">Score</th>
                <th scope="col" class="is-num"><a [routerLink]="['/admin/ai-accuracy/runs', p.a.id]">A · #{{ p.a.id }}</a></th>
                <th scope="col" class="is-num"><a [routerLink]="['/admin/ai-accuracy/runs', p.b.id]">B · #{{ p.b.id }}</a></th>
                <th scope="col" class="is-num">Change</th>
              </tr>
            </thead>
            <tbody>
              @for (t of tiles; track t.key) {
                @let d = delta(p.a.metrics, p.b.metrics, t.key);
                <tr data-test="compare-row" [attr.data-metric]="t.key">
                  <th scope="row">{{ t.label }}</th>
                  <td class="is-num">{{ value(p.a.metrics, t.key) }}</td>
                  <td class="is-num">{{ value(p.b.metrics, t.key) }}</td>
                  <td class="is-num" [class.up]="d?.sign === 1" [class.down]="d?.sign === -1" data-test="compare-delta">{{ d?.text ?? '—' }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      </section>

      <section class="eb-card eb-card--flush" aria-labelledby="cmp-setup">
        <div class="eb-card__header"><eb-icon name="settings" /><h2 id="cmp-setup">Setup</h2></div>
        <div class="eb-table-wrap">
          <table class="eb-table eb-table--compact" data-test="compare-setup">
            <caption class="eb-visually-hidden">Setup of run A and run B</caption>
            <thead>
              <tr><th scope="col">Setting</th><th scope="col">A</th><th scope="col">B</th></tr>
            </thead>
            <tbody>
              @for (s of setup(); track s.label) {
                <tr [class.differs]="s.differs">
                  <th scope="row">{{ s.label }}@if (s.differs) { <span class="eb-badge eb-badge--warning">differs</span>}</th>
                  <td class="eb-mono">{{ s.a }}</td>
                  <td class="eb-mono">{{ s.b }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      </section>

      <section class="eb-card eb-card--flush" aria-labelledby="cmp-questions">
        <div class="eb-card__header"><eb-icon name="list" /><h2 id="cmp-questions">Questions whose score moved</h2></div>
        @if (!changes().length) {
          <eb-empty-state icon="check" title="No question moved" message="Every question asked in both runs has the same definition score." [compact]="true" />
        } @else {
          <div class="eb-table-wrap">
            <table class="eb-table eb-table--compact" data-test="compare-questions">
              <caption class="eb-visually-hidden">Questions whose definition score changed</caption>
              <thead>
                <tr><th scope="col">Question</th><th scope="col" class="is-num">A</th><th scope="col" class="is-num">B</th><th scope="col" class="is-num">Change</th></tr>
              </thead>
              <tbody>
                @for (c of changes(); track c.questionId) {
                  <tr data-test="compare-question">
                    <td>{{ c.question }} <span class="eb-subtle eb-mono">{{ c.questionId }}</span></td>
                    <td class="is-num">{{ pct(c.a) }}</td>
                    <td class="is-num">{{ pct(c.b) }}</td>
                    <td class="is-num" [class.up]="c.delta > 0" [class.down]="c.delta < 0">{{ points(c) }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }
      </section>
    }
  </div>`,
  styles: `
    .eb-page {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-4);
    }
    .back {
      display: inline-flex;
      align-items: center;
      gap: var(--eb-space-1);
      font-size: var(--eb-fs-sm);
    }
    .up {
      color: var(--eb-success);
      font-weight: var(--eb-fw-semibold);
    }
    .down {
      color: var(--eb-danger);
      font-weight: var(--eb-fw-semibold);
    }
    .differs th .eb-badge {
      margin-left: var(--eb-space-2);
    }
  `,
})
export class EvalCompareComponent {
  private readonly api = inject(EvalApi);

  /** Query parameters ?a=&b= (bound by the router). */
  readonly a = input<string | null>(null);
  readonly b = input<string | null>(null);

  protected readonly ids = computed(() => {
    const a = Number(this.a());
    const b = Number(this.b());
    return a > 0 && b > 0 ? { a, b } : null;
  });
  protected readonly pair = rxResource({
    request: () => this.ids() ?? undefined,
    loader: ({ request }) => forkJoin({ a: this.api.run(request!.a), b: this.api.run(request!.b) }),
  });

  protected readonly tiles = METRIC_TILES;
  protected readonly pct = pct;
  protected readonly setup = computed(() => {
    const p = this.pair.value();
    return p ? setupRows(p.a, p.b) : [];
  });
  protected readonly changes = computed(() => {
    const p = this.pair.value();
    return p ? questionChanges(p.a.results ?? [], p.b.results ?? []) : [];
  });

  protected value(m: EvalMetrics | null, key: keyof EvalMetrics): string {
    return pct(m?.[key] as number | null | undefined);
  }

  protected delta(a: EvalMetrics | null, b: EvalMetrics | null, key: keyof EvalMetrics) {
    return deltaPoints(a?.[key] as number | null | undefined, b?.[key] as number | null | undefined);
  }

  protected points(c: QuestionChange): string {
    return deltaPoints(c.a ?? 0, c.b ?? 0)?.text ?? '—';
  }
}
