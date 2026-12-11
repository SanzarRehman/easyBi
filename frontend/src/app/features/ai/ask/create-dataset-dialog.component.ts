import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { DatasetApi } from '@core/api/dataset-api.service';
import { DatasetRequest, DatasetTable } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';

export interface CreateDatasetData {
  proposal: DatasetRequest;
}

export interface CreatedDataset {
  id: number;
  name: string;
}

const CARDINALITY: Record<string, string> = { MANY_TO_ONE: 'many to one', ONE_TO_MANY: 'one to many', ONE_TO_ONE: 'one to one' };

/**
 * Review of a dataset the AI proposed: tables, joins and fields as the backend resolves them (POST
 * /api/datasets/validate), editable name and description. "Create dataset" saves it as a draft dataset.
 */
@Component({
  selector: 'eb-create-dataset-dialog',
  imports: [IconComponent, SkeletonComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); save()" aria-labelledby="cds-title" aria-describedby="cds-intro">
    <div class="eb-dialog__header">
      <h2 id="cds-title">Create the proposed dataset</h2>
      <span class="eb-badge eb-badge--ai"><eb-icon name="sparkles" [size]="11" /> Proposed by AI</span>
    </div>
    <div class="eb-dialog__body eb-stack">
      <p id="cds-intro" class="eb-muted">The AI suggests this dataset to answer your question. Check the tables, joins and fields; it is saved as a draft in the workspace.</p>
      <div class="eb-form-grid">
        <div class="eb-field">
          <label for="cds-name">Name</label>
          <input id="cds-name" class="eb-input" required maxlength="200" [value]="name()" (input)="name.set($any($event.target).value)" />
        </div>
        <div class="eb-field">
          <label for="cds-desc">Description <span class="eb-subtle">(optional)</span></label>
          <input id="cds-desc" class="eb-input" maxlength="2000" [value]="description()" (input)="description.set($any($event.target).value)" />
        </div>
      </div>
      @let v = check.value();
      @if (check.isLoading()) {
        <eb-skeleton [rows]="4" />
      } @else if (check.error()) {
        <div class="eb-banner eb-banner--danger" role="alert"><eb-icon name="alert" /><div class="eb-banner__body">This dataset is not valid: {{ message(check.error()) }}</div></div>
      } @else if (v) {
        <section aria-labelledby="cds-tables">
          <h3 id="cds-tables" class="sub">Tables and joins <span class="eb-subtle eb-num">{{ v.tables.length }}</span></h3>
          <ul class="list" role="list">
            @for (t of v.tables; track t.alias) {
              <li>
                <eb-icon name="table" [size]="14" />
                <span class="eb-mono">{{ t.schema }}.{{ t.table }}</span>
                @if (t.parentAlias) {
                  <span class="eb-subtle">{{ joinText(t) }}</span>
                } @else {
                  <span class="eb-badge">Base table</span>
                }
              </li>
            }
          </ul>
        </section>
        <section aria-labelledby="cds-fields">
          <h3 id="cds-fields" class="sub">Fields <span class="eb-subtle eb-num">{{ v.fields.length }}</span></h3>
          <div class="eb-table-wrap fields">
            <table class="eb-table eb-table--compact">
              <thead><tr><th scope="col">Field</th><th scope="col">Role</th><th scope="col">From</th></tr></thead>
              <tbody>
                @for (f of v.fields; track f.name) {
                  <tr>
                    <td>{{ f.label }} @if (f.access === 'MASKED') { <span class="eb-badge eb-badge--masked">Masked</span> }</td>
                    <td>{{ f.role === 'MEASURE' ? 'Measure (' + f.aggregation.toLowerCase().replace('_', ' ') + ')' : 'Dimension' }}</td>
                    <td class="eb-mono eb-subtle">{{ f.tableAlias }}.{{ f.column }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        </section>
        @if (v.warnings.length) {
          <div class="eb-banner eb-banner--warning" role="status">
            <eb-icon name="alert" />
            <div class="eb-banner__body"><ul>@for (w of v.warnings; track $index) { <li>{{ w }}</li> }</ul></div>
          </div>
        }
      }
      @if (error()) {
        <div class="eb-banner eb-banner--danger" role="alert"><eb-icon name="alert" /><div class="eb-banner__body">{{ error() }}</div></div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!canSave()">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        Create dataset
      </button>
    </div>
  </form>`,
  styles: `
    .sub {
      font-size: var(--eb-fs-md);
      margin-bottom: var(--eb-space-2);
    }
    .list {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      li {
        display: flex;
        align-items: center;
        gap: var(--eb-space-2);
        flex-wrap: wrap;
      }
    }
    .fields {
      max-height: 240px;
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
    }
  `,
})
export class CreateDatasetDialogComponent {
  protected readonly ref = inject<DialogRef<CreatedDataset>>(DialogRef);
  private readonly data = inject<CreateDatasetData>(DIALOG_DATA);
  private readonly api = inject(DatasetApi);

  protected readonly name = signal(this.data.proposal.name || 'AI dataset');
  protected readonly description = signal(this.data.proposal.description ?? '');
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly check = rxResource({ loader: () => this.api.validate(this.data.proposal) });
  protected readonly canSave = computed(() => !!this.name().trim() && !!this.check.value() && !this.saving());
  protected readonly message = errorMessage;

  protected joinText(t: DatasetTable): string {
    const on = t.joinColumns.map((c) => `${t.parentAlias}.${c.parentColumn} = ${t.alias}.${c.childColumn}`).join(' and ');
    const kind = (t.joinType ?? 'LEFT').toLowerCase();
    const card = t.cardinality ? `, ${CARDINALITY[t.cardinality] ?? t.cardinality}` : '';
    return `${kind} join to ${t.parentAlias}${on ? ` on ${on}` : ''}${card}`;
  }

  save(): void {
    if (!this.canSave()) return;
    const request: DatasetRequest = { ...this.data.proposal, name: this.name().trim(), description: this.description().trim() || null };
    this.saving.set(true);
    this.error.set(null);
    this.api.create(request, { silent: true }).subscribe({
      next: (id) => this.ref.close({ id, name: request.name }),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(`Could not create the dataset: ${errorMessage(e)}`);
      },
    });
  }
}
