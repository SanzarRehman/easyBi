import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';

export interface ReviewNoteData {
  title: string;
  message: string;
  confirmLabel: string;
  danger?: boolean;
  /** Placeholder of the note box. */
  placeholder?: string;
}

/** Asks for an optional review note (reject, bulk approve or reject). Closes with the note ('' when empty), or undefined on cancel. */
@Component({
  selector: 'eb-review-note-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); ref.close(note().trim())" aria-labelledby="review-note-title">
    <div class="eb-dialog__header"><h2 id="review-note-title">{{ data.title }}</h2></div>
    <div class="eb-dialog__body eb-stack">
      <p>{{ data.message }}</p>
      <div class="eb-field">
        <label for="review-note">Note (optional)</label>
        <textarea
          id="review-note"
          class="eb-textarea"
          rows="3"
          maxlength="500"
          [placeholder]="data.placeholder ?? ''"
          [value]="note()"
          (input)="note.set($any($event.target).value)"
        ></textarea>
      </div>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close(undefined)">Cancel</button>
      <button type="submit" class="eb-btn" [class.eb-btn--danger]="data.danger" [class.eb-btn--primary]="!data.danger">{{ data.confirmLabel }}</button>
    </div>
  </form>`,
})
export class ReviewNoteDialogComponent {
  readonly data = inject<ReviewNoteData>(DIALOG_DATA);
  readonly ref = inject<DialogRef<string | undefined>>(DialogRef);
  protected readonly note = signal('');
}
