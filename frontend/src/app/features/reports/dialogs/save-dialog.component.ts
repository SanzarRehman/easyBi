import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';

export interface SaveDialogData {
  name: string;
  isNew: boolean;
  publishAfter?: boolean;
}

export interface SaveDialogResult {
  name: string;
  note: string;
}

/** Name (for a new report) and an optional version note. Closes with the result, or undefined on cancel. */
@Component({
  selector: 'eb-report-save-dialog',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); submit()" aria-labelledby="save-title">
    <div class="eb-dialog__header">
      <h2 id="save-title">{{ data.isNew ? 'Save report' : data.publishAfter ? 'Save and publish' : 'Save a new version' }}</h2>
    </div>
    <div class="eb-dialog__body eb-stack">
      @if (data.isNew) {
        <div class="eb-field">
          <label for="save-name">Name</label>
          <input id="save-name" class="eb-input" required maxlength="200" [value]="name()" (input)="name.set($any($event.target).value)" />
        </div>
      }
      <div class="eb-field">
        <label for="save-note">What changed? <span class="eb-subtle">(optional)</span></label>
        <input id="save-note" class="eb-input" maxlength="500" [value]="note()" (input)="note.set($any($event.target).value)" />
      </div>
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="!name().trim()">{{ data.publishAfter ? 'Save and publish' : 'Save' }}</button>
    </div>
  </form>`,
})
export class SaveDialogComponent {
  protected readonly ref = inject<DialogRef<SaveDialogResult>>(DialogRef);
  protected readonly data = inject<SaveDialogData>(DIALOG_DATA);
  protected readonly name = signal(this.data.name);
  protected readonly note = signal('');

  submit(): void {
    if (!this.name().trim()) return;
    this.ref.close({ name: this.name().trim(), note: this.note().trim() });
  }
}
