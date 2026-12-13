import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { VisualType } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import {
  BarsItem,
  CF_GREEN,
  CF_KIND_LABELS,
  CF_RED,
  CF_VERSION,
  CfBound,
  CfItem,
  CfKind,
  CfRule,
  ConditionalFormatting,
  IconsItem,
  KpiRule,
  MAX_CF_ITEMS,
  MAX_CF_RULES,
  RULE_OPS,
  RuleOp,
  RulesItem,
  ScaleItem,
  newItem,
} from '@shared/charts/conditional-format';
import { CfColorComponent } from './cf-color.component';

export interface CfMeasureChoice {
  /** Result column name. */
  value: string;
  label: string;
}

const KINDS: readonly CfKind[] = ['scale', 'rules', 'bars', 'icons'];

/**
 * Conditional formatting in the designer's Format tab: for TABLE and MATRIX a list of formats per measure (colour
 * scale, rules, data bars, icons), for KPI a colour by target. Every change is emitted at once, so the visual
 * previews it live; nothing here changes the query.
 */
@Component({
  selector: 'eb-cf-panel',
  imports: [IconComponent, CfColorComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<fieldset class="cf" data-test="cf-panel">
    <legend>Conditional formatting</legend>
    @if (type() === 'KPI') {
      <label class="eb-check"><input type="checkbox" [checked]="!!kpi()" (change)="toggleKpi($any($event.target).checked)" data-test="cf-kpi-toggle" /> Colour by target</label>
      @if (kpi(); as k) {
        <div class="eb-field">
          <label for="cf-kpi-target">Target</label>
          <input id="cf-kpi-target" class="eb-input eb-input--sm" type="number" [value]="k.target" (change)="setKpi({ target: number($any($event.target).value) ?? 0 })" />
        </div>
        <span class="sub">At or above target</span>
        <eb-cf-color label="At or above target" [value]="k.above" [palette]="palette()" (valueChange)="setKpi({ above: $event ?? k.above })" />
        <span class="sub">Below target</span>
        <eb-cf-color label="Below target" [value]="k.below" [palette]="palette()" (valueChange)="setKpi({ below: $event ?? k.below })" />
      }
    } @else if (!measures().length) {
      <p class="eb-subtle hint">Add values to format them.</p>
    } @else {
      @for (item of items(); track $index; let i = $index) {
        <div class="item" [attr.data-test]="'cf-item-' + i">
          <div class="item__head">
            <span class="kind">{{ kindLabel(item.kind) }}</span>
            <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [attr.aria-label]="'Remove ' + kindLabel(item.kind)" (click)="remove(i)">
              <eb-icon name="x" [size]="14" />
            </button>
          </div>
          <label class="eb-visually-hidden" [for]="'cf-measure-' + i">Value to format</label>
          <select class="eb-select eb-input--sm" [id]="'cf-measure-' + i" (change)="update(i, { measure: $any($event.target).value })">
            @if (!known(item.measure)) {
              <option value="" selected disabled>Pick a value…</option>
            }
            @for (m of measures(); track m.value) {
              <option [value]="m.value" [selected]="m.value === item.measure">{{ m.label }}</option>
            }
          </select>
          @switch (item.kind) {
            @case ('scale') {
              @let sc = asScale(item);
              <div class="row">
                <span class="sub">Lowest</span>
                <eb-cf-color label="Lowest colour" [value]="sc.colors[0]" [palette]="palette()" (valueChange)="setColor(i, 0, $event)" />
              </div>
              <label class="eb-check"><input type="checkbox" [checked]="!!sc.mid" (change)="toggleMid(i, $any($event.target).checked)" /> Middle colour</label>
              @if (sc.mid) {
                <div class="row">
                  <span class="sub">Middle</span>
                  <eb-cf-color label="Middle colour" [value]="sc.colors[1]" [palette]="palette()" (valueChange)="setColor(i, 1, $event)" />
                </div>
              }
              <div class="row">
                <span class="sub">Highest</span>
                <eb-cf-color label="Highest colour" [value]="sc.colors[sc.colors.length - 1]" [palette]="palette()" (valueChange)="setColor(i, sc.colors.length - 1, $event)" />
              </div>
              <div class="pair">
                <div class="eb-field">
                  <label [for]="'cf-min-' + i">Lowest at</label>
                  <input class="eb-input eb-input--sm" type="number" [id]="'cf-min-' + i" placeholder="Auto" [value]="sc.min.value ?? ''" (change)="setBound(i, 'min', $any($event.target).value)" />
                </div>
                <div class="eb-field">
                  <label [for]="'cf-max-' + i">Highest at</label>
                  <input class="eb-input eb-input--sm" type="number" [id]="'cf-max-' + i" placeholder="Auto" [value]="sc.max.value ?? ''" (change)="setBound(i, 'max', $any($event.target).value)" />
                </div>
              </div>
            }
            @case ('rules') {
              @let ru = asRules(item);
              @for (r of ru.rules; track $index; let j = $index) {
                <div class="rule" [attr.data-test]="'cf-rule-' + j">
                  <div class="pair">
                    <label class="eb-visually-hidden" [for]="'cf-op-' + i + '-' + j">Condition</label>
                    <select class="eb-select eb-input--sm" [id]="'cf-op-' + i + '-' + j" (change)="setRule(i, j, { op: $any($event.target).value })">
                      @for (o of ops; track o.value) {
                        <option [value]="o.value" [selected]="o.value === r.op">{{ o.label }}</option>
                      }
                    </select>
                    @if (valueCount(r.op) >= 1) {
                      <input class="eb-input eb-input--sm" type="number" aria-label="Value" [value]="r.value ?? ''" (change)="setRule(i, j, { value: number($any($event.target).value) })" />
                    }
                    @if (valueCount(r.op) === 2) {
                      <input class="eb-input eb-input--sm" type="number" aria-label="And" [value]="r.value2 ?? ''" (change)="setRule(i, j, { value2: number($any($event.target).value) })" />
                    }
                    <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" aria-label="Remove rule" (click)="removeRule(i, j)"><eb-icon name="x" [size]="12" /></button>
                  </div>
                  <span class="sub">Background</span>
                  <eb-cf-color label="Background" [allowNone]="true" [value]="r.background" [palette]="palette()" (valueChange)="setRule(i, j, { background: $event })" />
                  <span class="sub">Font</span>
                  <eb-cf-color label="Font colour" [allowNone]="true" [value]="r.font" [palette]="palette()" (valueChange)="setRule(i, j, { font: $event })" />
                </div>
              }
              @if (ru.rules.length < maxRules) {
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="addRule(i)"><eb-icon name="plus" [size]="14" /> Add rule</button>
              }
              <p class="eb-subtle hint">The first rule that matches is used.</p>
            }
            @case ('bars') {
              @let ba = asBars(item);
              <div class="row">
                <span class="sub">Positive</span>
                <eb-cf-color label="Positive bars" [value]="ba.positive" [palette]="palette()" (valueChange)="update(i, { positive: $event ?? ba.positive })" />
              </div>
              <div class="row">
                <span class="sub">Negative</span>
                <eb-cf-color label="Negative bars" [value]="ba.negative" [palette]="palette()" (valueChange)="update(i, { negative: $event ?? ba.negative })" />
              </div>
              <label class="eb-check"><input type="checkbox" [checked]="ba.showValue" (change)="update(i, { showValue: $any($event.target).checked })" /> Show the value</label>
            }
            @case ('icons') {
              @let ic = asIcons(item);
              <div class="eb-field">
                <label [for]="'cf-set-' + i">Icons</label>
                <select class="eb-select eb-input--sm" [id]="'cf-set-' + i" (change)="update(i, { set: $any($event.target).value })">
                  <option value="arrows" [selected]="ic.set === 'arrows'">Arrows (up, flat, down)</option>
                  <option value="dots" [selected]="ic.set === 'dots'">Traffic lights</option>
                </select>
              </div>
              <div class="pair">
                <div class="eb-field">
                  <label [for]="'cf-low-' + i">Low at or below</label>
                  <input class="eb-input eb-input--sm" type="number" [id]="'cf-low-' + i" placeholder="Auto" [value]="ic.lower ?? ''" (change)="update(i, { lower: number($any($event.target).value) })" />
                </div>
                <div class="eb-field">
                  <label [for]="'cf-high-' + i">High at or above</label>
                  <input class="eb-input eb-input--sm" type="number" [id]="'cf-high-' + i" placeholder="Auto" [value]="ic.upper ?? ''" (change)="update(i, { upper: number($any($event.target).value) })" />
                </div>
              </div>
              <label class="eb-check"><input type="checkbox" [checked]="ic.reverse" (change)="update(i, { reverse: $any($event.target).checked })" /> Lower is better</label>
            }
          }
        </div>
      }
      @if (items().length < maxItems) {
        <label class="eb-visually-hidden" for="cf-add">Add conditional formatting</label>
        <select id="cf-add" class="eb-select eb-input--sm" (change)="add($any($event.target).value); $any($event.target).value = ''" data-test="cf-add">
          <option value="" selected>+ Add formatting…</option>
          @for (k of kinds; track k) {
            <option [value]="k">{{ kindLabel(k) }}</option>
          }
        </select>
      }
      <p class="eb-subtle hint">Applies to values, not to totals. A dark background gets a light font automatically.</p>
    }
  </fieldset>`,
  styles: `
    .cf {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      margin: 0;
      padding: 0 0 var(--eb-space-3);
      border: 0;
      border-bottom: 1px solid var(--eb-border-subtle);
    }
    legend {
      padding: 0;
      margin-bottom: var(--eb-space-2);
      font-weight: var(--eb-fw-semibold);
      font-size: var(--eb-fs-sm);
      color: var(--eb-text-2);
    }
    .item,
    .rule {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
    }
    .item {
      padding: var(--eb-space-2);
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius);
    }
    .rule + .rule {
      padding-top: var(--eb-space-1);
      border-top: 1px dashed var(--eb-border-subtle);
    }
    .item__head {
      display: flex;
      align-items: center;
      justify-content: space-between;
    }
    .kind {
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-semibold);
    }
    .row {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      .sub {
        width: 56px;
      }
    }
    .sub {
      font-size: var(--eb-fs-xs);
      color: var(--eb-text-2);
    }
    .pair {
      display: flex;
      align-items: flex-end;
      gap: var(--eb-space-1);
      > * {
        flex: 1;
        min-width: 0;
      }
      > button {
        flex: 0 0 auto;
      }
    }
    .hint {
      margin: 0;
      font-size: var(--eb-fs-xs);
    }
  `,
})
export class ConditionalFormatPanelComponent {
  readonly type = input.required<VisualType>();
  readonly value = input<ConditionalFormatting | null | undefined>(null);
  readonly measures = input<readonly CfMeasureChoice[]>([]);
  readonly palette = input<readonly string[]>([]);
  readonly valueChange = output<ConditionalFormatting | null>();

  protected readonly kinds = KINDS;
  protected readonly ops = RULE_OPS;
  protected readonly maxItems = MAX_CF_ITEMS;
  protected readonly maxRules = MAX_CF_RULES;
  protected readonly items = computed(() => this.value()?.items ?? []);
  protected readonly kpi = computed(() => this.value()?.kpi ?? null);

  protected asScale(item: CfItem): ScaleItem {
    return item as ScaleItem;
  }

  protected asRules(item: CfItem): RulesItem {
    return item as RulesItem;
  }

  protected asBars(item: CfItem): BarsItem {
    return item as BarsItem;
  }

  protected asIcons(item: CfItem): IconsItem {
    return item as IconsItem;
  }

  protected kindLabel(kind: CfKind): string {
    return CF_KIND_LABELS[kind];
  }

  protected known(measure: string): boolean {
    return this.measures().some((m) => m.value === measure);
  }

  protected valueCount(op: RuleOp): number {
    return RULE_OPS.find((o) => o.value === op)?.values ?? 1;
  }

  /** A number from an input, or null when blank or not a number. */
  protected number(text: string): number | null {
    if (text === null || text === undefined || String(text).trim() === '') return null;
    const n = Number(text);
    return Number.isFinite(n) ? n : null;
  }

  private emit(items: CfItem[], kpi: KpiRule | null): void {
    this.valueChange.emit(items.length || kpi ? { v: CF_VERSION, items, kpi } : null);
  }

  add(kind: string): void {
    if (!KINDS.includes(kind as CfKind)) return;
    const measure = this.measures()[0]?.value;
    if (!measure) return;
    const accent = this.palette()[0];
    this.emit([...this.items(), newItem(kind as CfKind, measure, accent)], this.kpi());
  }

  remove(index: number): void {
    this.emit(
      this.items().filter((_, i) => i !== index),
      this.kpi(),
    );
  }

  update(index: number, patch: Partial<CfItem>): void {
    this.emit(
      this.items().map((item, i) => (i === index ? ({ ...item, ...patch } as CfItem) : item)),
      this.kpi(),
    );
  }

  setColor(index: number, at: number, color: string | null): void {
    const item = this.items()[index] as ScaleItem;
    if (!color || item?.kind !== 'scale') return;
    const colors = [...item.colors];
    colors[at] = color;
    this.update(index, { colors });
  }

  toggleMid(index: number, on: boolean): void {
    const item = this.items()[index] as ScaleItem;
    if (item?.kind !== 'scale') return;
    const [lo, hi] = [item.colors[0], item.colors[item.colors.length - 1]];
    this.update(index, on ? { mid: { type: 'auto', value: null }, colors: [lo, '#f2b552', hi] } : { mid: null, colors: [lo, hi] });
  }

  setBound(index: number, which: 'min' | 'max', text: string): void {
    const value = this.number(text);
    const bound: CfBound = value === null ? { type: 'auto', value: null } : { type: 'number', value };
    this.update(index, { [which]: bound } as Partial<ScaleItem>);
  }

  addRule(index: number): void {
    const item = this.items()[index];
    if (item?.kind !== 'rules') return;
    this.update(index, { rules: [...item.rules, { op: 'lt', value: 0, value2: null, background: null, font: CF_RED }] });
  }

  setRule(index: number, ruleIndex: number, patch: Partial<CfRule>): void {
    const item = this.items()[index];
    if (item?.kind !== 'rules') return;
    this.update(index, { rules: item.rules.map((r, j) => (j === ruleIndex ? { ...r, ...patch } : r)) });
  }

  removeRule(index: number, ruleIndex: number): void {
    const item = this.items()[index];
    if (item?.kind !== 'rules') return;
    this.update(index, { rules: item.rules.filter((_, j) => j !== ruleIndex) });
  }

  toggleKpi(on: boolean): void {
    this.emit(this.items(), on ? { target: 0, above: CF_GREEN, below: CF_RED } : null);
  }

  setKpi(patch: Partial<KpiRule>): void {
    const k = this.kpi();
    if (k) this.emit(this.items(), { ...k, ...patch });
  }
}
