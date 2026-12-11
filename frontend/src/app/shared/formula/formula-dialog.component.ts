import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AGGREGATIONS, Aggregation, ApiFieldError, FIELD_FORMATS, FieldFormat, FieldRole } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Subject, debounceTime, map, startWith, switchMap } from 'rxjs';
import { FormulaCheck, FormulaChecker, FormulaDraft } from './formula-checks';
import { FormulaEditorComponent } from './formula-editor.component';
import { FIELD_NAME_PATTERN, FormulaField, nameFromLabel, uniqueName } from './formula-language';

export interface FormulaDialogData {
  /** dataset: stored with the dataset (description, role, aggregation); query: this report only. */
  mode: 'dataset' | 'query';
  /** The formula to edit, or null for a new one. Its name cannot change. */
  formula: FormulaDraft | null;
  /** Names already used by fields and other formulas. */
  takenNames: readonly string[];
  /** Fields the formula may use (autocomplete). */
  fields: readonly FormulaField[];
  check: FormulaChecker;
}

type CheckState = { state: 'idle' } | { state: 'checking' } | ({ state: 'done' } & FormulaCheck);

/** Where a formula error belongs in the dialog. */
export function errorTarget(e: ApiFieldError): 'name' | 'role' | 'aggregation' | 'formula' {
  const path = e.path ?? '';
  if (path.endsWith('.name') || e.code === 'INVALID_NAME' || e.code === 'NAME_CONFLICT') return 'name';
  if (path.endsWith('.role') || e.code === 'AGGREGATE_AS_DIMENSION') return 'role';
  if (path.endsWith('.aggregation') || e.code === 'INVALID_AGGREGATION') return 'aggregation';
  return 'formula';
}

const TYPE_LABELS: Record<string, string> = { NUMBER: 'Number', DATE: 'Date', TIMESTAMP: 'Date and time', BOOLEAN: 'True / false', TEXT: 'Text' };

/**
 * Add or edit a calculated field: label, name, the formula (eb-formula-editor with autocomplete), checked live by
 * the server (debounced) with errors underlined, and a preview of the type and kind the server inferred.
 * Dataset formulas also have a description, role, aggregation and format; report formulas a format.
 * Closes with the FormulaDraft, or undefined on cancel.
 */
@Component({
  selector: 'eb-formula-dialog',
  imports: [FormulaEditorComponent, IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); submit()" aria-labelledby="formula-title" data-test="formula-dialog">
    <div class="eb-dialog__header">
      <eb-icon name="formula" />
      <h2 id="formula-title">{{ editing ? 'Edit calculated field' : data.mode === 'query' ? 'New formula for this report' : 'New calculated field' }}</h2>
    </div>
    <div class="eb-dialog__body eb-stack">
      <div class="row2">
        <div class="eb-field">
          <label for="formula-label">Label</label>
          <input id="formula-label" class="eb-input" maxlength="200" required [value]="label()" (input)="setLabel($any($event.target).value)" />
        </div>
        <div class="eb-field">
          <label for="formula-name">Name</label>
          <input id="formula-name" class="eb-input eb-mono" maxlength="63" [value]="name()" (input)="setName($any($event.target).value)" [readOnly]="editing"
            [attr.aria-invalid]="!!nameProblem()" aria-describedby="formula-name-hint" />
          @if (nameProblem(); as p) {
            <span class="eb-field__error" data-test="formula-name-error">{{ p }}</span>
          } @else {
            <span class="eb-field__hint" id="formula-name-hint">{{ editing ? 'Used by reports: it cannot change.' : 'Lower case, digits and _. Other formulas use it as [' + (name() || 'name') + '].' }}</span>
          }
        </div>
      </div>

      <div class="eb-field">
        <label for="formula-expression">Formula</label>
        <eb-formula-editor inputId="formula-expression" [value]="expression()" (valueChange)="setExpression($event)" [fields]="data.fields" [errors]="formulaErrors()" hintId="formula-preview" />
      </div>

      <div class="preview" id="formula-preview" aria-live="polite" data-test="formula-preview">
        @switch (check().state) {
          @case ('checking') {
            <eb-spinner [size]="10" /> Checking…
          }
          @case ('done') {
            @if (checked(); as c) {
              @if (c.errors.length) {
                <eb-icon name="x-circle" [size]="12" class="bad" /> Fix the formula to see its type.
              } @else if (c.kind) {
                <eb-icon name="check-circle" [size]="12" class="good" />
                <span class="eb-badge eb-badge--outline">{{ typeLabel(c.dataType) }}</span>
                <span class="eb-badge eb-badge--accent">{{ c.kind === 'AGGREGATE' ? 'Aggregate' : 'Row formula' }}</span>
                <span class="eb-subtle">{{ c.kind === 'AGGREGATE' ? 'Computed over each group: use it as a value.' : 'Computed on every row: use it as a field or aggregate it.' }}</span>
              } @else if (c.note) {
                <eb-icon name="alert" [size]="12" class="warn" /> Not checked: {{ c.note }}
              }
            }
          }
          @default {
            <span class="eb-subtle">Write a formula to check it.</span>
          }
        }
      </div>

      @if (data.mode === 'dataset') {
        <div class="eb-field">
          <label for="formula-description">Description <span class="eb-subtle">(optional)</span></label>
          <input id="formula-description" class="eb-input" maxlength="2000" [value]="description()" (input)="description.set($any($event.target).value)" />
        </div>
      }
      <div class="row3">
        @if (data.mode === 'dataset') {
          <div class="eb-field">
            <label for="formula-role">Role</label>
            <select id="formula-role" class="eb-select" [value]="role() ?? ''" (change)="setRole($any($event.target).value)" [attr.aria-invalid]="!!roleProblem()">
              <option value="" [selected]="!role()">Automatic</option>
              <option value="DIMENSION" [selected]="role() === 'DIMENSION'" [disabled]="isAggregate()">Dimension</option>
              <option value="MEASURE" [selected]="role() === 'MEASURE'">Measure</option>
            </select>
            @if (roleProblem(); as p) {
              <span class="eb-field__error">{{ p }}</span>
            }
          </div>
          <div class="eb-field">
            <label for="formula-aggregation">Aggregation</label>
            <select id="formula-aggregation" class="eb-select" [value]="aggregation() ?? ''" (change)="setAggregation($any($event.target).value)" [disabled]="isAggregate()"
              [attr.aria-invalid]="!!aggregationProblem()">
              <option value="" [selected]="!aggregation()">Automatic</option>
              @for (a of aggregations; track a) {
                <option [value]="a" [selected]="a === aggregation()">{{ a === 'NONE' ? 'None' : a }}</option>
              }
            </select>
            @if (aggregationProblem(); as p) {
              <span class="eb-field__error">{{ p }}</span>
            } @else if (isAggregate()) {
              <span class="eb-field__hint">An aggregate formula is not aggregated again.</span>
            }
          </div>
        }
        <div class="eb-field">
          <label for="formula-format">Format</label>
          <select id="formula-format" class="eb-select" [value]="format() ?? ''" (change)="format.set($any($event.target).value || null)">
            <option value="" [selected]="!format()">Automatic</option>
            @for (f of formats; track f) {
              <option [value]="f" [selected]="f === format()">{{ f }}</option>
            }
          </select>
        </div>
      </div>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!canSave()" data-test="formula-save">{{ editing ? 'Apply' : 'Add' }}</button>
    </div>
  </form>`,
  styles: `
    .row2,
    .row3 {
      display: grid;
      gap: var(--eb-space-3);
    }
    .row2 {
      grid-template-columns: 1fr 1fr;
    }
    .row3 {
      grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
    }
    .preview {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--eb-space-2);
      min-height: 22px;
      font-size: var(--eb-fs-sm);
    }
    .good {
      color: var(--eb-success);
    }
    .bad {
      color: var(--eb-danger);
    }
    .warn {
      color: var(--eb-warning);
    }
  `,
})
export class FormulaDialogComponent {
  protected readonly ref = inject<DialogRef<FormulaDraft>>(DialogRef);
  protected readonly data = inject<FormulaDialogData>(DIALOG_DATA);
  protected readonly editing = !!this.data.formula;
  protected readonly aggregations: readonly Aggregation[] = AGGREGATIONS;
  protected readonly formats: readonly FieldFormat[] = FIELD_FORMATS;

  protected readonly label = signal(this.data.formula?.label ?? '');
  protected readonly name = signal(this.data.formula?.name ?? '');
  private readonly nameEdited = signal(this.editing);
  protected readonly expression = signal(this.data.formula?.expression ?? '');
  protected readonly description = signal(this.data.formula?.description ?? '');
  protected readonly role = signal<FieldRole | null>(this.data.formula?.role ?? null);
  protected readonly aggregation = signal<Aggregation | null>(this.data.formula?.aggregation ?? null);
  protected readonly format = signal<FieldFormat | null>(this.data.formula?.format ?? null);
  /** Role and aggregation the user chose in this dialog (others go back to automatic when the formula changes). */
  private readonly chosen = new Set<'role' | 'aggregation'>();

  protected readonly check = signal<CheckState>({ state: 'idle' });
  protected readonly checked = computed(() => {
    const c = this.check();
    return c.state === 'done' ? c : null;
  });
  private readonly taken = new Set(this.data.takenNames);

  protected readonly nameProblem = computed<string | null>(() => {
    const n = this.name();
    if (!this.editing) {
      if (!n) return this.label().trim() ? 'Give it a name.' : null;
      if (!FIELD_NAME_PATTERN.test(n)) return 'Start with a letter; use only a–z, 0–9 and _ (at most 63).';
      if (this.taken.has(n)) return `'${n}' is already used by another field.`;
    }
    return this.serverErrors('name')[0]?.message ?? null;
  });
  protected readonly roleProblem = computed(() => this.serverErrors('role')[0]?.message ?? null);
  protected readonly aggregationProblem = computed(() => this.serverErrors('aggregation')[0]?.message ?? null);
  protected readonly formulaErrors = computed(() => this.serverErrors('formula'));
  protected readonly isAggregate = computed(() => this.checked()?.kind === 'AGGREGATE');

  protected readonly canSave = computed(() => {
    const c = this.checked();
    return !!this.label().trim() && !!this.name() && !this.nameProblem() && !!this.expression().trim() && !!c && c.errors.length === 0;
  });

  private readonly changes = new Subject<FormulaDraft>();

  constructor() {
    this.changes
      .pipe(
        debounceTime(400),
        switchMap((draft) =>
          draft.expression.trim() && draft.name
            ? this.data.check(draft).pipe(
                map((c): CheckState => ({ state: 'done', ...c })),
                startWith<CheckState>({ state: 'checking' }),
              )
            : [{ state: 'idle' } as CheckState],
        ),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((state) => this.check.set(state));
    if (this.expression().trim()) this.queueCheck();
  }

  private serverErrors(target: ReturnType<typeof errorTarget>): ApiFieldError[] {
    const c = this.checked();
    return c ? c.errors.filter((e) => errorTarget(e) === target) : [];
  }

  protected typeLabel(type: string | null): string {
    return type ? (TYPE_LABELS[type] ?? type) : 'Unknown type';
  }

  draft(): FormulaDraft {
    return {
      name: this.name(),
      label: this.label().trim(),
      description: this.data.mode === 'dataset' ? this.description().trim() || null : null,
      expression: this.expression().trim(),
      role: this.data.mode === 'dataset' ? this.role() : null,
      aggregation: this.data.mode === 'dataset' ? this.aggregation() : null,
      format: this.format(),
    };
  }

  private queueCheck(): void {
    this.check.set({ state: 'checking' });
    this.changes.next(this.draft());
  }

  setLabel(value: string): void {
    this.label.set(value);
    if (!this.nameEdited()) {
      this.name.set(uniqueName(nameFromLabel(value), this.taken));
      this.queueCheck();
    }
  }

  setName(value: string): void {
    if (this.editing) return;
    this.nameEdited.set(true);
    this.name.set(value.trim());
    this.queueCheck();
  }

  setExpression(value: string): void {
    this.expression.set(value);
    if (!this.chosen.has('role')) this.role.set(null);
    if (!this.chosen.has('aggregation')) this.aggregation.set(null);
    this.queueCheck();
  }

  setRole(value: string): void {
    this.chosen.add('role');
    this.role.set((value || null) as FieldRole | null);
    this.queueCheck();
  }

  setAggregation(value: string): void {
    this.chosen.add('aggregation');
    this.aggregation.set((value || null) as Aggregation | null);
    this.queueCheck();
  }

  submit(): void {
    if (!this.canSave()) return;
    this.ref.close(this.draft());
  }
}
