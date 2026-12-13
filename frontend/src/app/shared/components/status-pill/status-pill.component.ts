import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { IconComponent } from '../icon/icon.component';
import { IconName } from '../icon/icons';
import { SpinnerComponent } from '../states/spinner.component';

type Tone = 'success' | 'danger' | 'info' | 'neutral' | 'warning';

const TONES: Record<string, { tone: Tone; icon: IconName | null; label: string }> = {
  RUNNING: { tone: 'info', icon: null, label: 'Running' },
  SUCCEEDED: { tone: 'success', icon: 'check-circle', label: 'Succeeded' },
  FAILED: { tone: 'danger', icon: 'x-circle', label: 'Failed' },
  CANCELLED: { tone: 'neutral', icon: 'x', label: 'Cancelled' },
  BUDGET_REACHED: { tone: 'warning', icon: 'alert', label: 'Budget reached' },
  ADDED: { tone: 'success', icon: 'plus', label: 'Added' },
  CHANGED: { tone: 'warning', icon: 'edit', label: 'Changed' },
  REMOVED: { tone: 'danger', icon: 'trash', label: 'Removed' },
  ACTIVE: { tone: 'success', icon: 'check-circle', label: 'Active' },
  OK: { tone: 'success', icon: 'check-circle', label: 'OK' },
  SOURCE_CHANGED: { tone: 'warning', icon: 'alert', label: 'Source changed' },
  ERROR: { tone: 'danger', icon: 'x-circle', label: 'Error' },
  QUEUED: { tone: 'neutral', icon: 'clock', label: 'Queued' },
  DONE: { tone: 'success', icon: 'check-circle', label: 'Done' },
  SKIPPED: { tone: 'warning', icon: 'alert', label: 'Skipped' },
  PARTIAL: { tone: 'warning', icon: 'alert', label: 'Partly built' },
};

/** Status label with icon + colour (never colour alone). RUNNING shows a spinner. */
@Component({
  selector: 'eb-status-pill',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="eb-badge" [class]="'eb-badge eb-badge--' + info().tone">
    @if (status() === 'RUNNING') {
      <eb-spinner [size]="10" />
    } @else if (info().icon) {
      <eb-icon [name]="info().icon!" [size]="11" [stroke]="2.4" />
    }
    {{ info().label }}
  </span>`,
})
export class StatusPillComponent {
  readonly status = input.required<string>();
  readonly info = computed(
    () => TONES[this.status()] ?? { tone: 'neutral' as Tone, icon: null, label: this.status() },
  );
}
