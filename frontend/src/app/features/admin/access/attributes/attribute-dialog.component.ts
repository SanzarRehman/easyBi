import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AccessApi } from '@core/api/access-api.service';
import { Attribute, AttributeRequest, AttributeSource } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { Observable } from 'rxjs';

export const ATTRIBUTE_NAME = /^[a-z][a-z0-9_]{0,59}$/;

/** Create or edit a user attribute. Names are fixed once created (the backend refuses renames). */
@Component({
  selector: 'eb-attribute-dialog',
  imports: [ReactiveFormsModule, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" [formGroup]="form" (ngSubmit)="save()" novalidate aria-labelledby="attr-title">
    <div class="eb-dialog__header">
      <h2 id="attr-title">{{ existing ? 'Edit attribute “' + existing.name + '”' : 'New user attribute' }}</h2>
    </div>
    <div class="eb-dialog__body eb-stack">
      @if (!existing) {
        <div class="eb-field">
          <label for="attr-name">Name</label>
          <input id="attr-name" class="eb-input eb-mono" formControlName="name" placeholder="region" autocomplete="off"
            [attr.aria-invalid]="form.controls.name.touched && form.controls.name.invalid" aria-describedby="attr-name-hint" />
          <span id="attr-name-hint" class="eb-field__hint">Lower-case letters, digits and _; starts with a letter. Cannot be changed later.</span>
        </div>
      }
      <div class="eb-field">
        <label for="attr-desc">Description <span class="eb-subtle">(optional)</span></label>
        <input id="attr-desc" class="eb-input" formControlName="description" maxlength="500" placeholder="Sales region of the user" />
      </div>
      <fieldset class="source">
        <legend class="eb-field__label">Where values come from</legend>
        <label class="eb-check option">
          <input type="radio" formControlName="sourceType" value="CLAIM" />
          <span><strong>Identity provider claim</strong><br /><span class="eb-muted">Read from the user's token (Keycloak) at each sign-in.</span></span>
        </label>
        <label class="eb-check option">
          <input type="radio" formControlName="sourceType" value="MANUAL" />
          <span><strong>Set in EasyBI</strong><br /><span class="eb-muted">An administrator assigns values per user under “User values”.</span></span>
        </label>
      </fieldset>
      @if (source() === 'CLAIM') {
        <div class="eb-form-grid">
          <div class="eb-field">
            <label for="attr-claim">Claim name or path</label>
            <input id="attr-claim" class="eb-input eb-mono" formControlName="claimPath" placeholder="groups" maxlength="200"
              [attr.aria-invalid]="form.controls.claimPath.touched && !form.controls.claimPath.value.trim()" />
            <span class="eb-field__hint">Dots for nested claims, e.g. <code>org.region</code>.</span>
          </div>
          <div class="eb-field">
            <label for="attr-prefix">Value prefix <span class="eb-subtle">(optional)</span></label>
            <input id="attr-prefix" class="eb-input eb-mono" formControlName="valuePrefix" placeholder="/regions/" maxlength="200" />
            <span class="eb-field__hint">Keeps only values starting with it, minus the prefix: <code>/regions/NORTH</code> → <code>NORTH</code>.</span>
          </div>
        </div>
      }
      @if (error()) {
        <p class="eb-field__error" role="alert">{{ error() }}</p>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close(false)">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--primary" [disabled]="saving()">
        @if (saving()) {
          <eb-spinner [size]="12" />
        }
        Save
      </button>
    </div>
  </form>`,
  styles: `
    .source {
      margin: 0;
      padding: 0;
      border: 0;
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-2);
    }
    .option {
      align-items: flex-start;
      input {
        margin-top: 3px;
      }
    }
  `,
})
export class AttributeDialogComponent {
  protected readonly existing = inject<Attribute | null>(DIALOG_DATA);
  protected readonly ref = inject<DialogRef<boolean>>(DialogRef);
  private readonly api = inject(AccessApi);
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly form = inject(FormBuilder).nonNullable.group({
    name: [this.existing?.name ?? '', [Validators.required, Validators.pattern(ATTRIBUTE_NAME)]],
    description: [this.existing?.description ?? ''],
    sourceType: [(this.existing?.sourceType ?? 'CLAIM') as AttributeSource],
    claimPath: [this.existing?.claimPath ?? ''],
    valuePrefix: [this.existing?.valuePrefix ?? ''],
  });
  protected readonly source = toSignal(this.form.controls.sourceType.valueChanges, { initialValue: this.form.controls.sourceType.value });

  save(): void {
    const v = this.form.getRawValue();
    if (this.form.controls.name.invalid) {
      this.form.markAllAsTouched();
      this.error.set('The name must start with a lower-case letter and use only a-z, 0-9 and _.');
      return;
    }
    if (v.sourceType === 'CLAIM' && !v.claimPath.trim()) {
      this.form.controls.claimPath.markAsTouched();
      this.error.set('Enter the claim that holds the values.');
      return;
    }
    const body: AttributeRequest = {
      name: v.name,
      description: v.description.trim() || null,
      sourceType: v.sourceType,
      claimPath: v.sourceType === 'CLAIM' ? v.claimPath.trim() : null,
      valuePrefix: v.sourceType === 'CLAIM' ? v.valuePrefix.trim() || null : null,
    };
    const call: Observable<unknown> = this.existing
      ? this.api.updateAttribute(this.existing.id, body, { silent: true })
      : this.api.createAttribute(body, { silent: true });
    this.saving.set(true);
    this.error.set(null);
    call.subscribe({
      next: () => this.ref.close(true),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
