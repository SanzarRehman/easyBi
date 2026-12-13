import { ChangeDetectionStrategy, Component, computed, input, model, signal } from '@angular/core';
import { DeliveryRecipient } from '@core/api/models';
import { PickedUser, UserPickerComponent } from '@shared/catalog/user-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';

/** A chosen recipient; `hasEmail` is known for saved recipients only. */
export interface RecipientChip {
  userId: number;
  label: string;
  hasEmail?: boolean;
}

export function toChip(r: DeliveryRecipient): RecipientChip {
  return { userId: r.userId, label: r.displayName || r.username, hasEmail: r.hasEmail };
}

/** At most this many recipients (the server's default limit for subscriptions). */
export const MAX_RECIPIENTS = 50;

/**
 * The people who receive an email: chips with a remove button, and a user picker to add more. Only EasyBI users;
 * the server checks that each can open the item and that the caller may add others.
 */
@Component({
  selector: 'eb-recipients-field',
  imports: [UserPickerComponent, IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <ul class="chips" [attr.aria-label]="label()" data-test="recipients">
      @for (r of recipients(); track r.userId) {
        <li class="chip" [class.chip--warn]="r.hasEmail === false" [title]="r.hasEmail === false ? 'No email address is known for ' + r.label : r.label">
          @if (r.hasEmail === false) {
            <eb-icon name="alert" [size]="12" />
          }
          <span class="eb-truncate">{{ r.label }}</span>
          <button type="button" class="chip__x" (click)="remove(r.userId)" [attr.aria-label]="'Remove ' + r.label" [disabled]="recipients().length === 1">
            <eb-icon name="x" [size]="12" />
          </button>
        </li>
      }
    </ul>
    @if (missingEmail()) {
      <p class="eb-field__hint warn" data-test="missing-email">People marked with a warning have no email address yet; they are skipped until an administrator sets one.</p>
    }
    @if (recipients().length < max) {
      <div class="add">
        <eb-user-picker [inputId]="inputId()" [(value)]="pickedId" (picked)="picked.set($event)" [excludeIds]="ids()" placeholder="Add a person…" />
        <button type="button" class="eb-btn eb-btn--sm" (click)="add()" [disabled]="pickedId() === null" data-test="add-recipient"><eb-icon name="plus" [size]="14" /> Add</button>
      </div>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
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
      display: inline-flex;
      align-items: center;
      gap: 4px;
      max-width: 220px;
      padding: 2px 4px 2px 10px;
      border-radius: 999px;
      background: var(--eb-accent-subtle);
      color: var(--eb-text);
      font-size: var(--eb-fs-sm);
    }
    .chip--warn {
      background: var(--eb-warning-bg);
    }
    .chip__x {
      display: inline-flex;
      padding: 2px;
      border: 0;
      border-radius: 999px;
      background: none;
      color: inherit;
      cursor: pointer;
      &:disabled {
        opacity: 0.4;
        cursor: default;
      }
    }
    .add {
      display: flex;
      gap: var(--eb-space-2);
      align-items: flex-end;
      eb-user-picker {
        flex: 1;
      }
    }
    .warn {
      margin: 0;
    }
  `,
})
export class RecipientsFieldComponent {
  readonly recipients = model.required<RecipientChip[]>();
  readonly label = input('Recipients');
  readonly inputId = input('recipient-picker');
  protected readonly max = MAX_RECIPIENTS;
  protected readonly pickedId = signal<number | null>(null);
  protected readonly picked = signal<PickedUser | null>(null);
  protected readonly ids = computed(() => this.recipients().map((r) => r.userId));
  protected readonly missingEmail = computed(() => this.recipients().some((r) => r.hasEmail === false));

  add(): void {
    const id = this.pickedId();
    if (id === null || this.ids().includes(id)) return;
    const user = this.picked();
    const label = user && user.id === id ? user.displayName || user.username : `User ${id}`;
    this.recipients.update((list) => [...list, { userId: id, label }]);
    this.pickedId.set(null);
    this.picked.set(null);
  }

  remove(userId: number): void {
    if (this.recipients().length <= 1) return;
    this.recipients.update((list) => list.filter((r) => r.userId !== userId));
  }
}
