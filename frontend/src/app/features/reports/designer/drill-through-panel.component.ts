import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { DrillThroughSettings, MAX_DRILL_THROUGH_FIELDS } from '@shared/charts/visual-options';
import { IconComponent } from '@shared/components/icon/icon.component';

/** A field the drill-through can take from the clicked point. */
export interface DrillThroughFieldChoice {
  name: string;
  label: string;
}

/**
 * Makes the report a drill-through target (stored as `visual.options.drillThrough`): other reports' points in the same
 * workspace offer "Drill through → <this report>" when they carry one of these fields, and open it filtered to the
 * clicked values (plus their own filters when "Keep all filters" is on). Emits null to stop being a target.
 */
@Component({
  selector: 'eb-drill-through-panel',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h3 class="sub">Drill-through</h3>
    <label class="eb-check">
      <input type="checkbox" [checked]="!!settings()" [disabled]="!canEdit() || !fields().length" (change)="toggle($any($event.target).checked)" data-test="drillthrough-enable" />
      Use as a drill-through target
    </label>
    @if (settings(); as s) {
      <p class="eb-subtle hint">Other reports in this workspace can open this one filtered to a clicked point's values of these fields.</p>
      <ul class="fields" aria-label="Drill-through fields">
        @for (f of s.fields; track f; let i = $index) {
          <li class="field">
            <label class="eb-visually-hidden" [for]="'dt-field-' + i">Drill-through field {{ i + 1 }}</label>
            <select class="eb-select eb-input--sm" [id]="'dt-field-' + i" [disabled]="!canEdit()" (change)="setField(i, $any($event.target).value)">
              @if (!labels().has(f)) {
                <option [value]="f" selected>{{ f }} (not available)</option>
              }
              @for (c of fields(); track c.name) {
                <option [value]="c.name" [selected]="c.name === f" [disabled]="c.name !== f && s.fields.includes(c.name)">{{ c.label }}</option>
              }
            </select>
            @if (canEdit()) {
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="removeField(i)" [attr.aria-label]="'Remove ' + label(f)"><eb-icon name="x" [size]="14" /></button>
            }
          </li>
        }
      </ul>
      @if (canEdit() && unused().length && s.fields.length < max) {
        <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="addField()" data-test="drillthrough-add"><eb-icon name="plus" [size]="14" /> Add field</button>
      }
      <label class="eb-check">
        <input type="checkbox" [checked]="s.keepAllFilters" [disabled]="!canEdit()" (change)="emit({ fields: s.fields, keepAllFilters: $any($event.target).checked })" data-test="drillthrough-keep" />
        Keep all filters from the source
      </label>
    }
  `,
  styles: `
    .sub {
      margin: var(--eb-space-4) 0 var(--eb-space-2);
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-semibold);
    }
    .hint {
      margin: var(--eb-space-1) 0;
      font-size: var(--eb-fs-xs);
    }
    .fields {
      display: grid;
      gap: var(--eb-space-1);
      margin: 0 0 var(--eb-space-2);
      padding: 0;
      list-style: none;
    }
    .field {
      display: flex;
      align-items: center;
      gap: var(--eb-space-1);
      select {
        flex: 1;
        min-width: 0;
      }
    }
  `,
})
export class DrillThroughPanelComponent {
  readonly settings = input<DrillThroughSettings | null | undefined>(null);
  /** The report dataset's fields a point can carry (dimension-like, not hidden). */
  readonly fields = input<readonly DrillThroughFieldChoice[]>([]);
  readonly canEdit = input(true);
  readonly settingsChange = output<DrillThroughSettings | null>();

  protected readonly max = MAX_DRILL_THROUGH_FIELDS;
  protected readonly labels = computed(() => new Map(this.fields().map((f) => [f.name, f.label] as const)));
  protected readonly unused = computed(() => this.fields().filter((f) => !(this.settings()?.fields ?? []).includes(f.name)));

  protected label(name: string): string {
    return this.labels().get(name) ?? name;
  }

  protected toggle(on: boolean): void {
    const first = this.fields()[0];
    this.emit(on && first ? { fields: [first.name], keepAllFilters: true } : null);
  }

  protected setField(index: number, name: string): void {
    const s = this.settings();
    if (s) this.emit({ ...s, fields: s.fields.map((f, i) => (i === index ? name : f)) });
  }

  protected addField(): void {
    const s = this.settings();
    const next = this.unused()[0];
    if (s && next) this.emit({ ...s, fields: [...s.fields, next.name] });
  }

  /** Removing the last field stops the report being a target. */
  protected removeField(index: number): void {
    const s = this.settings();
    if (!s) return;
    const fields = s.fields.filter((_, i) => i !== index);
    this.emit(fields.length ? { ...s, fields } : null);
  }

  protected emit(settings: DrillThroughSettings | null): void {
    this.settingsChange.emit(settings);
  }
}
