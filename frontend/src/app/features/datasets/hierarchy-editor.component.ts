import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { IconComponent } from '@shared/components/icon/icon.component';
import { Draft } from './dataset-draft';
import {
  MAX_HIERARCHIES,
  MAX_HIERARCHY_NAME,
  MAX_LEVELS,
  MIN_LEVELS,
  addHierarchy,
  addLevel,
  hierarchyProblem,
  levelOptions,
  moveLevel,
  removeHierarchy,
  removeLevel,
  renameHierarchy,
  setLevel,
} from './hierarchy-draft';

/**
 * The dataset builder's hierarchies card: named drill paths of 2 to 6 dimension fields, coarsest first (Category →
 * Subcategory → Product). Reports and dashboard tiles grouped by a level drill down and up along them. Works on the
 * whole draft (`draftChange`), so the builder's live validation checks every edit.
 */
@Component({
  selector: 'eb-hierarchy-editor',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="eb-card hierarchies" aria-labelledby="ds-hierarchies" data-test="hierarchies">
      <div class="eb-card__header">
        <eb-icon name="layers" />
        <h2 id="ds-hierarchies">Hierarchies <span class="eb-subtle eb-num">{{ list().length }}</span></h2>
        <span class="eb-spacer"></span>
        @if (editable()) {
          <button type="button" class="eb-btn eb-btn--sm" [disabled]="!canAdd()" [title]="addHint()" (click)="change(add(draft()))" data-test="add-hierarchy">
            <eb-icon name="plus" [size]="14" /> Add hierarchy
          </button>
        }
      </div>
      <div class="eb-card__body eb-stack">
        @for (h of list(); track $index; let i = $index) {
          <div class="hierarchy" [attr.data-hierarchy]="i">
            <div class="row">
              <label class="eb-visually-hidden" [for]="'h-name-' + i">Hierarchy name</label>
              <input class="eb-input eb-input--sm name" [id]="'h-name-' + i" [value]="h.name" [attr.maxlength]="maxName" [disabled]="!editable()" (change)="change(rename(draft(), i, $any($event.target).value))" />
              @if (editable()) {
                <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" (click)="change(remove(draft(), i))" [attr.aria-label]="'Remove hierarchy ' + h.name"><eb-icon name="trash" [size]="14" /></button>
              }
            </div>
            <ol class="levels" [attr.aria-label]="'Levels of ' + h.name + ', coarsest first'">
              @for (l of h.levels; track $index; let j = $index) {
                <li class="level">
                  <span class="eb-subtle eb-num">{{ j + 1 }}</span>
                  <label class="eb-visually-hidden" [for]="'h-' + i + '-' + j">Level {{ j + 1 }} of {{ h.name }}</label>
                  <select class="eb-select eb-input--sm" [id]="'h-' + i + '-' + j" [disabled]="!editable()" (change)="change(set(draft(), i, j, $any($event.target).value))">
                    @if (!labels().has(l)) {
                      <option [value]="l" selected>{{ l }} (not available)</option>
                    }
                    @for (o of options(); track o.name) {
                      <option [value]="o.name" [selected]="o.name === l">{{ o.label }}</option>
                    }
                  </select>
                  @if (editable()) {
                    <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [disabled]="j === 0" (click)="change(move(draft(), i, j, -1))" [attr.aria-label]="'Move ' + label(l) + ' up'"><eb-icon name="arrow-up" [size]="14" /></button>
                    <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [disabled]="j === h.levels.length - 1" (click)="change(move(draft(), i, j, 1))" [attr.aria-label]="'Move ' + label(l) + ' down'"><eb-icon name="arrow-down" [size]="14" /></button>
                    <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm eb-btn--icon" [disabled]="h.levels.length <= minLevels" (click)="change(dropLevel(draft(), i, j))" [attr.aria-label]="'Remove level ' + label(l)"><eb-icon name="x" [size]="14" /></button>
                  }
                </li>
              }
            </ol>
            @if (editable() && h.levels.length < maxLevels && h.levels.length < options().length) {
              <button type="button" class="eb-btn eb-btn--ghost eb-btn--sm" (click)="change(addLevel(draft(), i))" data-test="add-level"><eb-icon name="plus" [size]="14" /> Add level</button>
            }
            @if (problem(i); as p) {
              <p class="problem" role="alert"><eb-icon name="alert" [size]="12" /> {{ p }}</p>
            }
          </div>
        } @empty {
          <p class="eb-subtle none">
            No hierarchies yet.
            @if (editable()) {
              Add one such as Category → Subcategory → Product: visuals grouped by a level can drill down to the next one.
            }
          </p>
        }
      </div>
    </section>
  `,
  styles: `
    .hierarchy {
      display: grid;
      gap: var(--eb-space-2);
      padding: var(--eb-space-3);
      border: 1px solid var(--eb-border);
      border-radius: var(--eb-radius-md);
    }
    .row,
    .level {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
    }
    .name {
      flex: 1;
      max-width: 320px;
      font-weight: var(--eb-fw-medium);
    }
    .levels {
      display: grid;
      gap: var(--eb-space-1);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .level select {
      min-width: 220px;
    }
    .problem {
      margin: 0;
      color: var(--eb-danger);
      font-size: var(--eb-fs-sm);
    }
    .none {
      margin: 0;
    }
  `,
})
export class HierarchyEditorComponent {
  readonly draft = input.required<Draft>();
  readonly editable = input(true);
  readonly draftChange = output<Draft>();

  protected readonly maxName = MAX_HIERARCHY_NAME;
  protected readonly maxLevels = MAX_LEVELS;
  protected readonly minLevels = MIN_LEVELS;
  protected readonly add = addHierarchy;
  protected readonly remove = removeHierarchy;
  protected readonly rename = renameHierarchy;
  protected readonly set = setLevel;
  protected readonly move = moveLevel;
  protected readonly addLevel = addLevel;
  protected readonly dropLevel = removeLevel;

  protected readonly list = computed(() => this.draft().hierarchies ?? []);
  protected readonly options = computed(() => levelOptions(this.draft()));
  protected readonly labels = computed(() => new Map(this.options().map((o) => [o.name, o.label] as const)));
  protected readonly canAdd = computed(() => this.list().length < MAX_HIERARCHIES && this.options().length >= MIN_LEVELS);
  protected readonly addHint = computed(() =>
    this.options().length < MIN_LEVELS ? 'Include at least two dimension fields first' : this.list().length >= MAX_HIERARCHIES ? `At most ${MAX_HIERARCHIES} hierarchies` : '',
  );

  protected label(name: string): string {
    return this.labels().get(name) ?? name;
  }

  protected problem(index: number): string | null {
    const list = this.list();
    return hierarchyProblem(list[index], list, this.options());
  }

  protected change(next: Draft): void {
    if (next !== this.draft()) this.draftChange.emit(next);
  }
}
