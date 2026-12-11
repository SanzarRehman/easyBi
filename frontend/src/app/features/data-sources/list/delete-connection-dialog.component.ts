import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView } from '@core/api/connection-models';
import { ApiError, errorMessage } from '@core/http/api-error';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';

export interface DeleteConnectionData {
  connection: ConnectionView;
}

/**
 * Deletes a connection. When datasets use it (known from `datasetCount`, or learned from a 409) deleting needs
 * `force`, and the user must type the connection's name to confirm. Closes with true once deleted.
 */
@Component({
  selector: 'eb-delete-connection-dialog',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<form class="eb-dialog" (submit)="$event.preventDefault(); confirm()" aria-labelledby="delete-conn-title" novalidate>
    <div class="eb-dialog__header"><h2 id="delete-conn-title">Delete “{{ c.name }}”?</h2></div>
    <div class="eb-dialog__body eb-stack">
      <p>
        EasyBI forgets its settings and secrets and removes its tables from the catalog.
        @if (c.category !== 'DATABASE') {
          Imported tables and their data are deleted.
        } @else {
          The database itself is not changed.
        }
      </p>
      @if (needsForce()) {
        <div class="eb-banner eb-banner--danger" data-test="delete-in-use">
          <eb-icon name="alert" />
          <div class="eb-banner__body">
            <div class="eb-banner__title">
              @if (c.datasetCount > 0) {
                {{ c.datasetCount }} {{ c.datasetCount === 1 ? 'dataset uses' : 'datasets use' }} this connection
              } @else {
                Datasets use this connection
              }
            </div>
            <div>They, and the reports and dashboards built on them, stop working.</div>
          </div>
        </div>
        <div class="eb-field">
          <label for="delete-conn-confirm">Type <strong>{{ c.name }}</strong> to confirm</label>
          <input id="delete-conn-confirm" class="eb-input" autocomplete="off" spellcheck="false" [value]="typed()" (input)="typed.set($any($event.target).value)" />
        </div>
      }
      @if (error(); as message) {
        <div class="eb-banner eb-banner--danger" role="alert">
          <eb-icon name="alert" />
          <div class="eb-banner__body">{{ message }}</div>
        </div>
      }
    </div>
    <div class="eb-dialog__footer">
      <button type="button" class="eb-btn" (click)="ref.close(false)">Cancel</button>
      <button type="submit" class="eb-btn eb-btn--danger" [disabled]="deleting() || !confirmed()" data-test="confirm-delete">
        @if (deleting()) {
          <eb-spinner [size]="12" />
        }
        {{ needsForce() ? 'Delete anyway' : 'Delete connection' }}
      </button>
    </div>
  </form>`,
})
export class DeleteConnectionDialogComponent {
  protected readonly ref = inject<DialogRef<boolean>>(DialogRef);
  private readonly api = inject(ConnectionApi);
  protected readonly c = inject<DeleteConnectionData>(DIALOG_DATA).connection;

  protected readonly typed = signal('');
  protected readonly deleting = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly needsForce = signal(this.c.datasetCount > 0);
  protected readonly confirmed = computed(() => !this.needsForce() || this.typed().trim() === this.c.name.trim());

  confirm(): void {
    if (this.deleting() || !this.confirmed()) return;
    this.deleting.set(true);
    this.error.set(null);
    this.api.delete(this.c.id, this.needsForce(), { silent: true }).subscribe({
      next: () => this.ref.close(true),
      error: (e: unknown) => {
        this.deleting.set(false);
        if (e instanceof ApiError && e.status === 409 && !this.needsForce() && this.c.editable) {
          // Datasets started using it since the list was loaded: ask for the typed confirmation.
          this.needsForce.set(true);
          setTimeout(() => document.getElementById('delete-conn-confirm')?.focus());
          return;
        }
        this.error.set(errorMessage(e));
      },
    });
  }
}
