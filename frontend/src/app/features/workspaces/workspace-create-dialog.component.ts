import { DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { SpaceColor, SpaceIcon } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { errorMessage } from '@core/http/api-error';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { SpaceAppearancePickerComponent } from './space-appearance-picker.component';

/** New workspace form: name, description, optional colour and icon. Closes with the new workspace id. */
@Component({
  selector: 'eb-workspace-create-dialog',
  imports: [ReactiveFormsModule, SpinnerComponent, SpaceAppearancePickerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" [formGroup]="form" (ngSubmit)="save()" novalidate aria-labelledby="ws-create-title">
    <div class="eb-dialog__header"><h2 id="ws-create-title">New workspace</h2></div>
    <div class="eb-dialog__body eb-stack">
      <div class="eb-field">
        <label for="ws-name">Name</label>
        <input id="ws-name" class="eb-input" formControlName="name" maxlength="120" [attr.aria-invalid]="form.controls.name.touched && form.controls.name.invalid" />
        @if (form.controls.name.touched && form.controls.name.invalid) {
          <span class="eb-field__error">Give the workspace a name.</span>
        }
      </div>
      <div class="eb-field">
        <label for="ws-description">Description <span class="eb-subtle">(optional)</span></label>
        <textarea id="ws-description" class="eb-textarea" formControlName="description" maxlength="1000" rows="2"></textarea>
      </div>
      <eb-space-appearance-picker idPrefix="ws-create" [(color)]="color" [(icon)]="icon" [previewName]="name()" />
      <p class="eb-muted">You become the workspace's first administrator.</p>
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
        Create workspace
      </button>
    </div>
  </form>`,
})
export class WorkspaceCreateDialogComponent {
  protected readonly ref = inject<DialogRef<number>>(DialogRef);
  private readonly api = inject(WorkspaceApi);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly color = signal<SpaceColor | null>(null);
  protected readonly icon = signal<SpaceIcon | null>(null);
  protected readonly form = inject(FormBuilder).nonNullable.group({
    name: ['', [Validators.required, Validators.maxLength(120), Validators.pattern(/\S/)]],
    description: ['', [Validators.maxLength(1000)]],
  });
  protected readonly name = toSignal(this.form.controls.name.valueChanges, { initialValue: '' });

  save(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    const { name, description } = this.form.getRawValue();
    this.api.create(name.trim(), description.trim() || null, { silent: true }, { color: this.color(), icon: this.icon() }).subscribe({
      next: (id) => this.ref.close(id),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
