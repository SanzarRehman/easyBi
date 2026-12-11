import { ChangeDetectionStrategy, Component, computed, inject, input, model } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { SpaceColor, SpaceIcon } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SPACE_COLOR_LABELS, SPACE_ICONS, spaceCover, spaceIcon } from '@shared/spaces/space-style';
import { catchError, of } from 'rxjs';
import { DEFAULT_APPEARANCE, SPACE_ICON_LABELS, spaceInk } from './space-format';

/**
 * Colour and icon of a space: a live preview plus two radio groups (fieldset + legend). Both are optional;
 * "Default" (null) uses the brand gradient and the spaces icon. Options come from GET /api/workspaces/appearance.
 */
@Component({
  selector: 'eb-space-appearance-picker',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="preview" [style.background]="cover()" aria-hidden="true">
      <span class="tile" [style.color]="ink()"><eb-icon [name]="glyph()" [size]="20" [stroke]="2" /></span>
      <span class="preview-name">{{ previewName() || 'New workspace' }}</span>
    </div>

    <fieldset class="group">
      <legend>Color <span class="eb-subtle">(optional)</span></legend>
      <div class="options">
        <label class="swatch" title="Default">
          <input type="radio" [name]="idPrefix() + '-color'" [checked]="color() === null" (change)="color.set(null)" />
          <span class="dot" style="background: var(--eb-brand-gradient)"></span>
          <span class="eb-visually-hidden">Default</span>
        </label>
        @for (c of choices().colors; track c) {
          <label class="swatch" [title]="colorLabels[c]">
            <input type="radio" [name]="idPrefix() + '-color'" [value]="c" [checked]="color() === c" (change)="color.set(c)" />
            <span class="dot" [style.background]="coverOf(c)"></span>
            <span class="eb-visually-hidden">{{ colorLabels[c] }}</span>
          </label>
        }
      </div>
    </fieldset>

    <fieldset class="group">
      <legend>Icon <span class="eb-subtle">(optional)</span></legend>
      <div class="options">
        <label class="glyph" title="Default">
          <input type="radio" [name]="idPrefix() + '-icon'" [checked]="icon() === null" (change)="icon.set(null)" />
          <span class="box"><eb-icon name="spaces" [size]="18" /></span>
          <span class="eb-visually-hidden">Default</span>
        </label>
        @for (i of choices().icons; track i) {
          <label class="glyph" [title]="iconLabels[i]">
            <input type="radio" [name]="idPrefix() + '-icon'" [value]="i" [checked]="icon() === i" (change)="icon.set(i)" />
            <span class="box"><eb-icon [name]="iconNames[i]" [size]="18" /></span>
            <span class="eb-visually-hidden">{{ iconLabels[i] }}</span>
          </label>
        }
      </div>
    </fieldset>`,
  styleUrl: './space-appearance-picker.component.scss',
})
export class SpaceAppearancePickerComponent {
  private readonly api = inject(WorkspaceApi);

  readonly color = model<SpaceColor | null>(null);
  readonly icon = model<SpaceIcon | null>(null);
  readonly previewName = input('');
  /** Keeps radio group names unique when two pickers are on a page. */
  readonly idPrefix = input('space');

  protected readonly colorLabels = SPACE_COLOR_LABELS;
  protected readonly iconLabels = SPACE_ICON_LABELS;
  protected readonly iconNames = SPACE_ICONS;
  protected readonly options = rxResource({
    loader: () => this.api.appearance().pipe(catchError(() => of(DEFAULT_APPEARANCE))),
  });
  protected readonly choices = computed(() => this.options.value() ?? DEFAULT_APPEARANCE);

  protected readonly cover = computed(() => spaceCover({ color: this.color() }));
  protected readonly ink = computed(() => spaceInk({ color: this.color() }));
  protected readonly glyph = computed(() => spaceIcon({ icon: this.icon() }));

  protected coverOf(color: SpaceColor): string {
    return spaceCover({ color });
  }
}
