import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { QueryDefinition } from '@core/api/models';
import { QueryApi } from '@core/api/query-api.service';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';

export interface SqlDialogData {
  query: QueryDefinition;
}

/** A bound parameter as display text (strings quoted, so '' and null differ). */
export function paramText(value: unknown): string {
  if (value === null || value === undefined) return 'NULL';
  if (typeof value === 'string') return `'${value}'`;
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

/**
 * "View SQL" (BI developers and admins): the exact SQL and bound parameters /api/query/explain compiles for the
 * designer's current query, with the caller's row security applied. Read-only, with Copy. Nothing runs.
 */
@Component({
  selector: 'eb-sql-dialog',
  imports: [IconComponent, ErrorStateComponent, SkeletonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog" aria-labelledby="sql-title" data-test="sql-dialog">
    <div class="eb-dialog__header">
      <eb-icon name="code" />
      <h2 id="sql-title">Generated SQL</h2>
      @if (explain.value(); as e) {
        <span class="eb-badge eb-badge--outline" data-test="sql-dialect">{{ e.dialect }}</span>
      }
    </div>
    <div class="eb-dialog__body eb-stack">
      @if (explain.error(); as error) {
        <eb-error-state [error]="error" title="Could not compile the query" (retry)="explain.reload()" />
      } @else {
      @if (explain.value(); as e) {
        <p class="eb-subtle note">What the server sends to the database for you, with your row filters applied. Values are bound as parameters.</p>
        <pre class="eb-code sql" tabindex="0" aria-label="SQL" data-test="explain-sql">{{ e.sql }}</pre>
        <h3 class="sub">Parameters <span class="eb-subtle eb-num">{{ params().length }}</span></h3>
        @if (params().length) {
          <div class="eb-table-wrap">
            <table class="eb-table eb-table--compact" data-test="explain-params">
              <caption class="eb-visually-hidden">Bound parameters</caption>
              <thead>
                <tr><th scope="col">Name</th><th scope="col">Value</th></tr>
              </thead>
              <tbody>
                @for (p of params(); track p.name) {
                  <tr><td><code>:{{ p.name }}</code></td><td class="eb-mono">{{ p.value }}</td></tr>
                }
              </tbody>
            </table>
          </div>
        } @else {
          <p class="eb-subtle note">No parameters.</p>
        }
        @for (w of e.warnings; track $index) {
          <div class="eb-banner eb-banner--warning" role="status"><eb-icon name="alert" /><div class="eb-banner__body">{{ w }}</div></div>
        }
      } @else {
        <eb-skeleton [rows]="6" />
      }
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="copy()" [disabled]="!explain.value()" data-test="copy-sql">
        <eb-icon [name]="copied() ? 'check' : 'copy'" [size]="14" /> {{ copied() ? 'Copied' : 'Copy SQL' }}
      </button>
      <button type="button" class="eb-btn eb-btn--primary" (click)="ref.close()">Close</button>
    </div>
  </div>`,
  styles: `
    .sql {
      max-height: 45vh;
      white-space: pre-wrap;
    }
    .note {
      margin: 0;
      font-size: var(--eb-fs-sm);
    }
    .sub {
      margin: 0;
      font-size: var(--eb-fs-sm);
      color: var(--eb-text-2);
    }
  `,
})
export class SqlDialogComponent {
  protected readonly ref = inject(DialogRef);
  private readonly data = inject<SqlDialogData>(DIALOG_DATA);
  private readonly api = inject(QueryApi);
  private readonly toast = inject(ToastService);

  protected readonly explain = rxResource({ loader: () => this.api.explain(this.data.query) });
  protected readonly params = computed(() =>
    Object.entries(this.explain.value()?.params ?? {}).map(([name, value]) => ({ name, value: paramText(value) })),
  );
  protected readonly copied = signal(false);

  /** SQL, then the parameters as comments, on the clipboard. */
  async copy(): Promise<void> {
    const e = this.explain.value();
    if (!e) return;
    const lines = this.params().map((p) => `-- :${p.name} = ${p.value}`);
    const text = lines.length ? `${e.sql}\n\n${lines.join('\n')}\n` : `${e.sql}\n`;
    try {
      await navigator.clipboard.writeText(text);
      this.copied.set(true);
    } catch {
      this.toast.warning('Copying is blocked by the browser. Select the SQL and copy it by hand.');
    }
  }
}
