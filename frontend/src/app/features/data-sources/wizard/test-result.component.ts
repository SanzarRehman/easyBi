import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { TestResult } from '@core/api/connection-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { formatMillis } from '../connector-meta';

/** Outcome of "Test connection" (a live region: the result is announced when it arrives). */
@Component({
  selector: 'eb-test-result',
  imports: [IconComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="result" role="status" aria-live="polite" aria-atomic="true">
    @if (testing()) {
      <p class="line"><eb-spinner [size]="14" /> Connecting…</p>
    } @else if (result()) {
      @let r = result()!;
      @if (r.ok) {
        <div class="eb-banner eb-banner--success" data-test="test-ok">
          <eb-icon name="check-circle" />
          <div class="eb-banner__body">
            <div class="eb-banner__title">Connected in {{ millis(r.millis) }}</div>
            @if (r.serverVersion) {
              <div class="eb-mono version">{{ r.serverVersion }}</div>
            }
            @if (r.message) {
              <div>{{ r.message }}</div>
            }
          </div>
        </div>
      } @else {
        <div class="eb-banner eb-banner--danger" data-test="test-failed">
          <eb-icon name="x-circle" />
          <div class="eb-banner__body">
            <div class="eb-banner__title">Could not connect</div>
            <div>{{ r.message || 'The connection test failed.' }}</div>
          </div>
        </div>
      }
    } @else if (error()) {
      @let message = error();
      <div class="eb-banner eb-banner--danger" data-test="test-error">
        <eb-icon name="alert" />
        <div class="eb-banner__body">
          <div class="eb-banner__title">The test could not run</div>
          <div>{{ message }}</div>
        </div>
      </div>
    }
  </div>`,
  styles: `
    .line {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      margin: 0;
      color: var(--eb-text-2);
    }
    .version {
      font-size: var(--eb-fs-sm);
      overflow-wrap: anywhere;
    }
  `,
})
export class TestResultComponent {
  readonly result = input<TestResult | null>(null);
  readonly error = input<string | null>(null);
  readonly testing = input(false);
  protected readonly millis = formatMillis;
}
