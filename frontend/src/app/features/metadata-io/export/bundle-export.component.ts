import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { BUNDLE_SECTIONS, BundleExportRequest, BundleSection } from '@core/api/metadata-io-models';
import { WorkspaceView } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { parseKeys } from '../metadata-meta';

export const SECTION_LABELS: Record<BundleSection, { label: string; hint: string }> = {
  GLOSSARY: { label: 'Glossary', hint: 'Domains, terms and mappings' },
  VIRTUAL_TABLES: { label: 'Custom SQL tables', hint: 'Name, description and SQL' },
  WORKSPACES: { label: 'Spaces', hint: 'Name, description, look' },
  DATASETS: { label: 'Datasets', hint: 'Tables, joins, fields, calculations' },
  REPORTS: { label: 'Reports', hint: 'Visual and query' },
  DASHBOARDS: { label: 'Dashboards', hint: 'Tiles and filters' },
  ACCESS: { label: 'Access rules', hint: 'Attributes, row and column policies' },
};

/** The key of a space (bundles refer to spaces by key). */
export function workspaceKey(w: WorkspaceView): string | null {
  return w.key || null;
}

/**
 * Environment bundle export: which sections (Access rules only for those who may export them), every visible space
 * or a chosen few (picked from the list, or typed as keys), with or without members.
 */
@Component({
  selector: 'eb-bundle-export',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<fieldset class="group">
      <legend>Sections</legend>
      <div class="checks">
        @for (s of sections(); track s) {
          <label class="eb-check">
            <input type="checkbox" [checked]="chosen().includes(s)" (change)="toggle(s)" [attr.data-test]="'section-' + s" />
            <span>{{ labels[s].label }} <span class="eb-subtle">· {{ labels[s].hint }}</span></span>
          </label>
        }
      </div>
    </fieldset>

    <fieldset class="group">
      <legend>Spaces</legend>
      <label class="eb-check"><input type="radio" name="bundle-spaces" [checked]="!pick()" (change)="pick.set(false)" /> Every space I can see</label>
      <label class="eb-check"><input type="radio" name="bundle-spaces" [checked]="pick()" (change)="pick.set(true)" data-test="pick-spaces" /> Only these spaces</label>
      @if (pick()) {
        <div class="spaces" role="group" aria-label="Spaces to export">
          @for (w of keyed(); track w.id) {
            <label class="eb-check">
              <input type="checkbox" [checked]="picked().includes(w.key)" (change)="togglePicked(w.key)" />
              <span>{{ w.name }} <code class="eb-mono eb-subtle">{{ w.key }}</code></span>
            </label>
          } @empty {
            <p class="eb-subtle">No spaces to choose from.</p>
          }
        </div>
        <div class="eb-field">
          <label for="bundle-keys">More space keys</label>
          <input id="bundle-keys" class="eb-input" [value]="typed()" (input)="typed.set($any($event.target).value)" placeholder="sales_team, finance" />
          <span class="eb-field__hint">For spaces that are not listed, such as ones you do not belong to.</span>
        </div>
      }
    </fieldset>

    <label class="eb-check members"><input type="checkbox" [checked]="members()" (change)="members.set(!members())" data-test="bundle-members" /> Include members (only of spaces you administer)</label>

    @if (problem(); as p) {
      <p class="eb-field__error" role="alert">{{ p }}</p>
    }
    <div class="actions">
      <button type="button" class="eb-btn eb-btn--primary" [disabled]="busy() || !!problem()" (click)="submit()" data-test="export-bundle">
        @if (busy()) {
          <eb-spinner [size]="14" />
        } @else {
          <eb-icon name="download" [size]="14" />
        }
        Download bundle (.json)
      </button>
    </div>`,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-3);
    }
    .group {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
      margin: 0;
      padding: 0;
      border: 0;
    }
    legend {
      margin-bottom: var(--eb-space-2);
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-medium);
      color: var(--eb-text-2);
    }
    .checks {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
      gap: var(--eb-space-2);
    }
    .spaces {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      max-height: 180px;
      overflow: auto;
      padding: var(--eb-space-2);
      border: 1px solid var(--eb-border-subtle);
      border-radius: var(--eb-radius);
    }
    .actions {
      display: flex;
      justify-content: flex-end;
    }
  `,
})
export class BundleExportComponent {
  readonly workspaces = input<WorkspaceView[]>([]);
  readonly canExportAccess = input(false);
  readonly canExportVirtualTables = input(false);
  readonly busy = input(false);
  readonly export = output<BundleExportRequest>();

  protected readonly labels = SECTION_LABELS;
  protected readonly sections = computed(() =>
    BUNDLE_SECTIONS.filter((s) => (s !== 'ACCESS' || this.canExportAccess()) && (s !== 'VIRTUAL_TABLES' || this.canExportVirtualTables())),
  );
  protected readonly unchecked = signal<BundleSection[]>([]);
  protected readonly chosen = computed(() => this.sections().filter((s) => !this.unchecked().includes(s)));
  protected readonly pick = signal(false);
  protected readonly picked = signal<string[]>([]);
  protected readonly typed = signal('');
  protected readonly members = signal(false);

  protected readonly keys = computed(() => [...new Set([...this.picked(), ...parseKeys(this.typed())])]);
  protected readonly problem = computed(() => {
    if (!this.chosen().length) return 'Choose at least one section.';
    if (this.pick() && !this.keys().length) return 'Choose at least one space, or export every space.';
    return null;
  });

  /** The spaces to pick from, each with its key. */
  protected readonly keyed = computed(() =>
    this.workspaces().flatMap((w) => {
      const key = workspaceKey(w);
      return key ? [{ id: w.id, name: w.name, key }] : [];
    }),
  );

  toggle(section: BundleSection): void {
    this.unchecked.update((u) => (u.includes(section) ? u.filter((s) => s !== section) : [...u, section]));
  }

  togglePicked(key: string): void {
    this.picked.update((p) => (p.includes(key) ? p.filter((k) => k !== key) : [...p, key]));
  }

  submit(): void {
    if (this.problem() || this.busy()) return;
    this.export.emit({ sections: this.chosen(), workspaces: this.pick() ? this.keys() : [], includeMembers: this.members() });
  }
}
