import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, model, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatasetApi } from '@core/api/dataset-api.service';
import { CellValue, FieldDataType, FilterOperator, FilterValue, QueryFilter, RELATIVE_PERIODS } from '@core/api/models';
import { Subject, catchError, debounceTime, distinctUntilChanged, map, of, switchMap } from 'rxjs';
import { IconComponent } from '../components/icon/icon.component';
import { RELATIVE_PERIOD_LABELS, arity, coerceValue, defaultOperator, filterProblem, inputType, operatorLabel, operatorsFor, valuesForOperator } from './filter-rules';

/** A field a filter can use (dataset field, or a dashboard-wide field). */
export interface FilterField {
  name: string;
  label: string;
  dataType: FieldDataType;
  masked: boolean;
}

let nextId = 0;

/**
 * Edits one filter: field, operator (by data type) and values. "One of" lists pick from the field's distinct
 * values (GET /api/datasets/{id}/fields/{field}/values, with row security) or take typed values; relative dates
 * pick a period. Shows why an incomplete filter is not applied yet.
 */
@Component({
  selector: 'eb-filter-editor',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="fe" role="group" [attr.aria-label]="'Filter on ' + (field()?.label ?? 'a field')">
      <div class="row">
        @if (fieldLocked()) {
          <strong class="eb-truncate field-name">{{ field()?.label ?? filter().field }}</strong>
        } @else {
          <label class="eb-visually-hidden" [for]="uid + '-field'">Field</label>
          <select class="eb-select eb-input--sm grow" [id]="uid + '-field'" [value]="filter().field" (change)="setField($any($event.target).value)">
            @if (!field()) {
              <option value="" disabled [selected]="true">Choose a field…</option>
            }
            @for (f of fields(); track f.name) {
              <option [value]="f.name" [selected]="f.name === filter().field">{{ f.label }}</option>
            }
          </select>
        }
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="remove.emit()" [attr.aria-label]="removeLabel() + ' ' + (field()?.label ?? 'field')">
          <eb-icon name="x" [size]="14" />
        </button>
      </div>
      @if (field(); as f) {
        <label class="eb-visually-hidden" [for]="uid + '-op'">Condition</label>
        <select class="eb-select eb-input--sm" [id]="uid + '-op'" [value]="filter().operator" (change)="setOperator($any($event.target).value)">
          @for (op of operators(); track op) {
            <option [value]="op" [selected]="op === filter().operator">{{ opLabel(op, f.dataType) }}</option>
          }
        </select>
        @switch (kind()) {
          @case ('relative') {
            <label class="eb-visually-hidden" [for]="uid + '-period'">Period</label>
            <select class="eb-select eb-input--sm" [id]="uid + '-period'" [value]="display(filter().values[0])" (change)="setValues([$any($event.target).value])">
              <option value="" disabled [selected]="!filter().values.length">Choose a period…</option>
              @for (p of periods; track p) {
                <option [value]="p" [selected]="p === filter().values[0]">{{ periodLabels[p] }}</option>
              }
            </select>
          }
          @case ('boolean') {
            <label class="eb-visually-hidden" [for]="uid + '-bool'">Value</label>
            <select class="eb-select eb-input--sm" [id]="uid + '-bool'" [value]="filter().values[0] === undefined ? '' : String(filter().values[0])" (change)="setValues([$any($event.target).value === 'true'])">
              <option value="" disabled [selected]="!filter().values.length">Choose…</option>
              <option value="true" [selected]="filter().values[0] === true">Yes</option>
              <option value="false" [selected]="filter().values[0] === false">No</option>
            </select>
          }
          @case ('one') {
            <label class="eb-visually-hidden" [for]="uid + '-v0'">Value</label>
            <input class="eb-input eb-input--sm" [id]="uid + '-v0'" [type]="htmlType()" [value]="display(filter().values[0])" [attr.list]="uid + '-dl'"
              (input)="onSearch($any($event.target).value)" (change)="setAt(0, $any($event.target).value)" placeholder="Value" />
            <datalist [id]="uid + '-dl'">
              @for (v of suggestions(); track $index) {
                <option [value]="v"></option>
              }
            </datalist>
          }
          @case ('two') {
            <div class="between">
              <label class="eb-visually-hidden" [for]="uid + '-v0'">From</label>
              <input class="eb-input eb-input--sm" [id]="uid + '-v0'" [type]="htmlType()" [value]="display(filter().values[0])" (change)="setAt(0, $any($event.target).value)" placeholder="From" />
              <span class="eb-subtle">and</span>
              <label class="eb-visually-hidden" [for]="uid + '-v1'">To</label>
              <input class="eb-input eb-input--sm" [id]="uid + '-v1'" [type]="htmlType()" [value]="display(filter().values[1])" (change)="setAt(1, $any($event.target).value)" placeholder="To" />
            </div>
          }
          @case ('many') {
            @if (filter().values.length) {
              <ul class="chips" aria-label="Chosen values">
                @for (v of filter().values; track $index) {
                  <li class="eb-badge chip">
                    <span class="eb-truncate">{{ v }}</span>
                    <button type="button" class="chip-x" (click)="toggle(v)" [attr.aria-label]="'Remove ' + v"><eb-icon name="x" [size]="10" /></button>
                  </li>
                }
              </ul>
            }
            <label class="eb-visually-hidden" [for]="uid + '-search'">Find values</label>
            <input class="eb-input eb-input--sm" [id]="uid + '-search'" type="search" placeholder="Search or type a value, Enter to add"
              [value]="search()" (input)="onSearch($any($event.target).value)" (keydown.enter)="$event.preventDefault(); addTyped()" />
            @if (suggestions().length) {
              <div class="options" role="group" [attr.aria-label]="'Values of ' + f.label">
                @for (v of suggestions(); track $index) {
                  <label class="eb-check opt">
                    <input type="checkbox" [checked]="isChosen(v)" (change)="toggle(v)" />
                    <span class="eb-truncate">{{ v === null ? '(Blank)' : v }}</span>
                  </label>
                }
                @if (truncated()) {
                  <span class="eb-subtle more">More values exist — type to narrow down.</span>
                }
              </div>
            } @else if (valuesMasked()) {
              <span class="eb-subtle">Values of this field are masked for you.</span>
            }
          }
        }
        @if (problem(); as p) {
          @if (emptyMeansAll() && !filter().values.length) {
            <span class="eb-field__hint" role="status">All values</span>
          } @else {
            <span class="eb-field__hint problem" role="status">{{ p }} — not applied yet.</span>
          }
        }
      }
    </div>
  `,
  styles: `
    .fe {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
    }
    .row,
    .between {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
      min-width: 0;
    }
    .between input {
      min-width: 0;
      flex: 1;
    }
    .grow,
    .field-name {
      flex: 1;
      min-width: 0;
    }
    .chips {
      display: flex;
      flex-wrap: wrap;
      gap: var(--eb-space-1);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .chip {
      max-width: 100%;
      gap: var(--eb-space-1);
    }
    .chip-x {
      display: inline-flex;
      padding: 0;
      border: 0;
      background: none;
      color: inherit;
      cursor: pointer;
    }
    .options {
      display: flex;
      flex-direction: column;
      max-height: 180px;
      overflow: auto;
      padding: var(--eb-space-1);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius);
    }
    .opt {
      min-width: 0;
    }
    .more {
      padding: var(--eb-space-1);
    }
    .problem {
      color: var(--eb-warning);
    }
  `,
})
export class FilterEditorComponent {
  private readonly api = inject(DatasetApi);
  protected readonly uid = `eb-filter-${nextId++}`;
  protected readonly periods = RELATIVE_PERIODS;
  protected readonly periodLabels = RELATIVE_PERIOD_LABELS;
  protected readonly String = String;

  readonly fields = input.required<readonly FilterField[]>();
  readonly filter = model.required<QueryFilter>();
  /** Dataset to look values up in; null = typed values only. */
  readonly datasetId = input<number | null>(null);
  readonly fieldLocked = input(false);
  /** Dashboards: a filter without values is simply not applied ("all values"), not an error. */
  readonly emptyMeansAll = input(false);
  /** Accessible label prefix of the × button ("Remove filter on", "Clear filter on"). */
  readonly removeLabel = input('Remove filter on');
  readonly remove = output<void>();

  protected readonly field = computed(() => this.fields().find((f) => f.name === this.filter().field) ?? null, {
    // Parents may rebuild the field list on every change: only a different field counts as a change.
    equal: (a, b) => a === b || (!!a && !!b && a.name === b.name && a.dataType === b.dataType && a.masked === b.masked && a.label === b.label),
  });
  protected readonly operators = computed(() => {
    const f = this.field();
    return f ? operatorsFor(f.dataType, f.masked) : [];
  });
  protected readonly kind = computed(() => {
    const op = this.filter().operator;
    const f = this.field();
    if (op === 'RELATIVE_DATE') return 'relative';
    const a = arity(op);
    if (a === 'one' && f?.dataType === 'BOOLEAN') return 'boolean';
    return a;
  });
  protected readonly htmlType = computed(() => inputType(this.field()?.dataType ?? 'TEXT'));
  protected readonly problem = computed(() => {
    const f = this.field();
    return f ? filterProblem(this.filter(), f.dataType) : 'Choose a field';
  });

  protected readonly search = signal('');
  protected readonly suggestions = signal<CellValue[]>([]);
  protected readonly truncated = signal(false);
  protected readonly valuesMasked = signal(false);
  private readonly lookups = new Subject<{ datasetId: number | null; field: string; prefix: string; enabled: boolean }>();

  constructor() {
    this.lookups
      .pipe(
        debounceTime(200),
        distinctUntilChanged((a, b) => a.datasetId === b.datasetId && a.field === b.field && a.prefix === b.prefix && a.enabled === b.enabled),
        switchMap((q) =>
          q.enabled && q.datasetId !== null
            ? this.api.values(q.datasetId, q.field, q.prefix || null, 50).pipe(catchError(() => of(null)))
            : of(null),
        ),
        map((r) => r ?? { values: [], truncated: false, masked: false }),
        takeUntilDestroyed(inject(DestroyRef)),
      )
      .subscribe((r) => {
        this.suggestions.set(r.values.filter((v) => v !== null || this.kind() === 'many'));
        this.truncated.set(r.truncated);
        this.valuesMasked.set(r.masked);
      });
    // Load values for the field when it or the operator kind changes.
    effect(() => {
      const f = this.field();
      const kind = this.kind();
      const datasetId = this.datasetId();
      untracked(() => {
        this.search.set('');
        this.lookup(f, kind, datasetId, '');
      });
    });
  }

  private lookup(f: FilterField | null, kind: string, datasetId: number | null, prefix: string): void {
    const enabled = !!f && !f.masked && (kind === 'many' || kind === 'one') && (f.dataType === 'TEXT' || f.dataType === 'NUMBER');
    this.lookups.next({ datasetId, field: f?.name ?? '', prefix, enabled });
  }

  protected opLabel(op: FilterOperator, type: FieldDataType): string {
    return operatorLabel(op, type);
  }

  protected display(value: FilterValue | undefined): string {
    if (value === undefined || value === null) return '';
    const type = this.field()?.dataType;
    if (type === 'TIMESTAMP') return String(value).slice(0, 16);
    return String(value);
  }

  protected onSearch(text: string): void {
    this.search.set(text);
    this.lookup(this.field(), this.kind(), this.datasetId(), text.trim());
  }

  setField(name: string): void {
    const f = this.fields().find((x) => x.name === name);
    if (!f) return;
    this.filter.set({ field: name, operator: defaultOperator(f.dataType, f.masked), values: [] });
  }

  setOperator(op: FilterOperator): void {
    this.filter.update((f) => ({ ...f, operator: op, values: valuesForOperator(op, f.values) }));
  }

  setValues(values: FilterValue[]): void {
    this.filter.update((f) => ({ ...f, values }));
  }

  setAt(index: number, raw: string): void {
    const type = this.field()?.dataType ?? 'TEXT';
    const value = coerceValue(raw, type);
    this.filter.update((f) => {
      const values = [...f.values];
      if (value === null) {
        values.splice(index, 1);
      } else {
        values[index] = value;
      }
      return { ...f, values: values.filter((v) => v !== undefined) };
    });
  }

  protected isChosen(value: CellValue): boolean {
    return this.filter().values.some((v) => String(v) === String(value));
  }

  toggle(value: CellValue): void {
    if (value === null) return;
    const type = this.field()?.dataType ?? 'TEXT';
    const typed = coerceValue(value, type);
    if (typed === null) return;
    this.filter.update((f) => {
      const exists = f.values.some((v) => String(v) === String(typed));
      return { ...f, values: exists ? f.values.filter((v) => String(v) !== String(typed)) : [...f.values, typed] };
    });
  }

  addTyped(): void {
    const text = this.search().trim();
    if (!text) return;
    if (!this.isChosen(text)) this.toggle(text);
    this.onSearch('');
  }
}
