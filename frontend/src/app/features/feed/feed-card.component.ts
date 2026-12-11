import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { FeedItem } from '@core/api/models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import {
  SEVERITY_LABELS,
  SEVERITY_TONES,
  TYPE_ICONS,
  TYPE_LABELS,
  briefingLines,
  describeChange,
  formatChange,
  formatMetricValue,
  refreshConnection,
} from './feed-items';

/**
 * One feed item. Clicking anywhere in an unread card (links included) or its "Mark as read" button emits
 * `markRead`; the feed screen decides what to do with repeated clicks.
 */
@Component({
  selector: 'eb-feed-card',
  imports: [RouterLink, IconComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './feed-card.component.html',
  styleUrl: './feed-card.component.scss',
})
export class FeedCardComponent {
  readonly item = input.required<FeedItem>();
  readonly markRead = output<FeedItem>();

  protected readonly typeLabels = TYPE_LABELS;
  protected readonly icon = computed(() => TYPE_ICONS[this.item().type]);
  protected readonly tone = computed(() => SEVERITY_TONES[this.item().severity]);
  protected readonly severityLabel = computed(() => SEVERITY_LABELS[this.item().severity]);
  protected readonly briefing = computed(() => this.item().type === 'DAILY_BRIEFING');
  protected readonly lines = computed(() => (this.briefing() ? briefingLines(this.item().body) : []));
  /** DATA_REFRESH_FAILED: the connection to open (by name; '' = the whole list). */
  protected readonly connection = computed(() => refreshConnection(this.item()));
  protected readonly titleId = computed(() => `feed-item-${this.item().id}`);
  protected readonly metric = computed(() => {
    const m = this.item().metric;
    if (!m) return null;
    return {
      label: m.label,
      current: formatMetricValue(m.current),
      previous: m.previous === null ? null : formatMetricValue(m.previous),
      change: formatChange(m.changePct),
      changeWords: describeChange(m.changePct),
      period: m.period,
    };
  });

  protected onClick(): void {
    if (!this.item().read) this.markRead.emit(this.item());
  }
}
