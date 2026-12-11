import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { DashboardApi } from '@core/api/dashboard-api.service';
import { WorkspaceView } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { SpinnerComponent } from '@shared/components/states/spinner.component';

export interface DashboardCreateData {
  /** Workspaces the user may create dashboards in. */
  workspaces: WorkspaceView[];
  workspaceId: number | null;
}

/** New (empty) dashboard: name, description, workspace. Closes with the new dashboard id. */
@Component({
  selector: 'eb-dashboard-create-dialog',
  imports: [ReactiveFormsModule, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" [formGroup]="form" (ngSubmit)="save()" novalidate aria-labelledby="dash-create-title">
    <div class="eb-dialog__header"><h2 id="dash-create-title">New dashboard</h2></div>
    <div class="eb-dialog__body eb-stack">
      <div class="eb-field">
        <label for="dash-name">Name</label>
        <input id="dash-name" class="eb-input" formControlName="name" maxlength="200" [attr.aria-invalid]="form.controls.name.touched && form.controls.name.invalid" />
        @if (form.controls.name.touched && form.controls.name.invalid) {
          <span class="eb-field__error">Give the dashboard a name.</span>
        }
      </div>
      <div class="eb-field">
        <label for="dash-ws">Workspace</label>
        <select id="dash-ws" class="eb-select" formControlName="workspaceId">
          @for (ws of data.workspaces; track ws.id) {
            <option [ngValue]="ws.id">{{ ws.name }}</option>
          }
        </select>
      </div>
      <div class="eb-field">
        <label for="dash-description">Description <span class="eb-subtle">(optional)</span></label>
        <textarea id="dash-description" class="eb-textarea" formControlName="description" maxlength="2000" rows="3"></textarea>
      </div>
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
        Create and edit
      </button>
    </div>
  </form>`,
})
export class DashboardCreateDialogComponent {
  protected readonly ref = inject<DialogRef<number>>(DialogRef);
  protected readonly data = inject<DashboardCreateData>(DIALOG_DATA);
  private readonly api = inject(DashboardApi);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly form = inject(FormBuilder).nonNullable.group({
    name: ['', [Validators.required, Validators.maxLength(200), Validators.pattern(/\S/)]],
    description: [''],
    workspaceId: [this.initialWorkspace(), Validators.required],
  });

  private initialWorkspace(): number {
    const ids = this.data.workspaces.map((w) => w.id);
    return this.data.workspaceId !== null && ids.includes(this.data.workspaceId) ? this.data.workspaceId : ids[0];
  }

  save(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const { name, description, workspaceId } = this.form.getRawValue();
    this.saving.set(true);
    this.error.set(null);
    this.api
      .create(
        { workspaceId, name: name.trim(), description: description.trim() || null, layout: { tiles: [] }, filters: [], note: 'Created' },
        { silent: true },
      )
      .subscribe({
        next: (id) => this.ref.close(id),
        error: (e: unknown) => {
          this.saving.set(false);
          this.error.set(errorMessage(e));
        },
      });
  }
}
