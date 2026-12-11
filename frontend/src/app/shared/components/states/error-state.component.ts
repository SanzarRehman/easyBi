import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { errorMessage } from '@core/http/api-error';
import { IconComponent } from '../icon/icon.component';

/** Inline load failure with the server's message and a retry button. */
@Component({
  selector: 'eb-error-state',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="eb-banner eb-banner--danger" role="alert">
    <eb-icon name="alert" />
    <div class="eb-banner__body">
      <div class="eb-banner__title">{{ title() }}</div>
      <div>{{ message() }}</div>
    </div>
    @if (retryable()) {
      <button type="button" class="eb-btn eb-btn--sm" (click)="retry.emit()">
        <eb-icon name="refresh" [size]="14" /> Try again
      </button>
    }
  </div>`,
})
export class ErrorStateComponent {
  readonly error = input<unknown>(null);
  readonly title = input('Could not load this');
  readonly retryable = input(true);
  readonly retry = output<void>();
  readonly message = computed(() => errorMessage(this.error()));
}
