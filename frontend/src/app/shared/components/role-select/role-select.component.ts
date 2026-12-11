import { ChangeDetectionStrategy, Component, input, model } from '@angular/core';
import { ALL_ROLES, Role } from '@core/api/models';
import { ROLE_LABELS } from '@core/auth/roles';

/** Checkbox group for choosing platform roles (exempt roles, user roles). */
@Component({
  selector: 'eb-role-select',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<fieldset class="group" [disabled]="disabled()">
    <legend class="eb-field__label">{{ legend() }}</legend>
    <div class="options">
      @for (role of roles(); track role) {
        <label class="eb-check">
          <input type="checkbox" [checked]="value().includes(role)" (change)="toggle(role)" />
          {{ labels[role] }}
        </label>
      }
    </div>
    @if (hint()) {
      <span class="eb-field__hint">{{ hint() }}</span>
    }
  </fieldset>`,
  styles: `
    .group {
      margin: 0;
      padding: 0;
      border: 0;
      min-width: 0;
    }
    legend {
      padding: 0;
      margin-bottom: var(--eb-space-1);
    }
    .options {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
      gap: var(--eb-space-1) var(--eb-space-3);
    }
  `,
})
export class RoleSelectComponent {
  readonly value = model<Role[]>([]);
  readonly legend = input('Roles');
  readonly hint = input<string | null>(null);
  readonly disabled = input(false);
  readonly roles = input<readonly Role[]>(ALL_ROLES);
  protected readonly labels = ROLE_LABELS;

  toggle(role: Role): void {
    const current = this.value();
    this.value.set(
      current.includes(role) ? current.filter((r) => r !== role) : ALL_ROLES.filter((r) => r === role || current.includes(r)),
    );
  }
}
