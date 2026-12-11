import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { SpaceColor, SpaceIcon, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { errorMessage } from '@core/http/api-error';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { SpaceAppearancePickerComponent } from './space-appearance-picker.component';

/** Edit a space's name, description, colour and icon (workspace ADMIN). Closes with true when saved. */
@Component({
  selector: 'eb-workspace-edit-dialog',
  imports: [ReactiveFormsModule, SpinnerComponent, SpaceAppearancePickerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" [formGroup]="form" (ngSubmit)="save()" novalidate aria-labelledby="ws-edit-title">
    <div class="eb-dialog__header"><h2 id="ws-edit-title">Edit space</h2></div>
    <div class="eb-dialog__body eb-stack">
      <div class="eb-field">
        <label for="ws-edit-name">Name</label>
        <input id="ws-edit-name" class="eb-input" formControlName="name" maxlength="120" [attr.aria-invalid]="form.controls.name.touched && form.controls.name.invalid" />
        @if (form.controls.name.touched && form.controls.name.invalid) {
          <span class="eb-field__error">Give the space a name.</span>
        }
      </div>
      <div class="eb-field">
        <label for="ws-edit-description">Description <span class="eb-subtle">(optional)</span></label>
        <textarea id="ws-edit-description" class="eb-textarea" formControlName="description" maxlength="1000" rows="2"></textarea>
      </div>
      <eb-space-appearance-picker idPrefix="ws-edit" [(color)]="color" [(icon)]="icon" [previewName]="name()" />
      @if (error()) {
        <p class="eb-field__error" role="alert">{{ error() }}</p>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close()">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="saving()">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        Save changes
      </button>
    </div>
  </form>`,
})
export class WorkspaceEditDialogComponent {
  protected readonly ref = inject<DialogRef<boolean>>(DialogRef);
  private readonly space = inject<WorkspaceView>(DIALOG_DATA);
  private readonly api = inject(WorkspaceApi);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly color = signal<SpaceColor | null>(this.space.color ?? null);
  protected readonly icon = signal<SpaceIcon | null>(this.space.icon ?? null);
  protected readonly form = inject(FormBuilder).nonNullable.group({
    name: [this.space.name, [Validators.required, Validators.maxLength(120), Validators.pattern(/\S/)]],
    description: [this.space.description ?? '', [Validators.maxLength(1000)]],
  });
  protected readonly name = toSignal(this.form.controls.name.valueChanges, { initialValue: this.space.name });

  save(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    const { name, description } = this.form.getRawValue();
    const update = { name: name.trim(), description: description.trim() || null, color: this.color(), icon: this.icon() };
    // Silent: a duplicate name (409) and other refusals are shown here, next to the form.
    this.api.update(this.space.id, update, { silent: true }).subscribe({
      next: () => this.ref.close(true),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
