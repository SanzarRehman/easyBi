import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';

export interface ConfirmDialogData {
  title: string;
  message: string;
  confirmLabel?: string;
  cancelLabel?: string;
  danger?: boolean;
}

@Component({
  selector: 'eb-confirm-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-dialog">
    <div class="eb-dialog__header"><h2 id="eb-confirm-title">{{ data.title }}</h2></div>
    <div class="eb-dialog__body">
      <p>{{ data.message }}</p>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close(false)">{{ data.cancelLabel ?? 'Cancel' }}</button>
      <button
        type="button"
        class="eb-btn"
        [class.eb-btn--danger]="data.danger"
        [class.eb-btn--primary]="!data.danger"
        (click)="ref.close(true)"
      >
        {{ data.confirmLabel ?? 'Confirm' }}
      </button>
    </div>
  </div>`,
  host: { 'aria-labelledby': 'eb-confirm-title' },
})
export class ConfirmDialogComponent {
  readonly data = inject<ConfirmDialogData>(DIALOG_DATA);
  readonly ref = inject<DialogRef<boolean>>(DialogRef);
}
