import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';

export interface NoteDialogData {
  title: string;
  confirmLabel: string;
  /** Field label (default "What changed?", optional). */
  label?: string;
  /** Start value (default empty). */
  value?: string;
  /** Maximum length (default 500). */
  maxLength?: number;
  /** A value is needed to confirm (e.g. a page name). */
  required?: boolean;
}

/** Asks for an optional version note (or another short text). Closes with the text ('' allowed unless `required`) or undefined on cancel. */
@Component({
  selector: 'eb-note-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); ref.close(note().trim())" aria-labelledby="note-title">
    <div class="eb-dialog__header"><h2 id="note-title">{{ data.title }}</h2></div>
    <div class="eb-dialog__body">
      <div class="eb-field">
        <label for="version-note">
          {{ data.label ?? 'What changed?' }}
          @if (!data.required) {
            <span class="eb-subtle">(optional)</span>
          }
        </label>
        <input id="version-note" class="eb-input" [attr.maxlength]="data.maxLength ?? 500" [value]="note()" (input)="note.set($any($event.target).value)" />
      </div>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="data.required && !note().trim()">{{ data.confirmLabel }}</button>
    </div>
  </form>`,
})
export class NoteDialogComponent {
  protected readonly ref = inject<DialogRef<string>>(DialogRef);
  protected readonly data = inject<NoteDialogData>(DIALOG_DATA);
  protected readonly note = signal(this.data.value ?? '');
}
