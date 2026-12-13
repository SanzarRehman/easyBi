import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ConnectionSetup, SetupOverview, SetupSchema } from '@core/api/setup-models';
import { IconComponent } from '@shared/components/icon/icon.component';
import { IconName } from '@shared/components/icon/icons';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { CountPipe } from '@shared/pipes/format.pipes';
import { STEP_META, progressPercent } from './setup-steps';

/** Schemas listed per connection card before "and N more". */
export const SCHEMAS_PER_CARD = 6;

/** /setup without a connection: every connection, how many of its schemas are ready, and where each one stands. */
@Component({
  selector: 'eb-setup-overview',
  imports: [RouterLink, IconComponent, EmptyStateComponent, CountPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './setup-overview.component.html',
  styleUrl: './setup-overview.component.scss',
})
export class SetupOverviewComponent {
  readonly overview = input.required<SetupOverview>();

  protected readonly perCard = SCHEMAS_PER_CARD;
  protected readonly percent = progressPercent;

  protected icon(c: ConnectionSetup): IconName {
    return c.connection.category === 'FILE' ? 'file' : c.connection.category === 'ONLINE' ? 'cloud' : 'database';
  }

  protected nextLabel(s: SetupSchema): string {
    return s.ready ? 'Ready' : `Next: ${STEP_META[s.next].title}`;
  }

  /** Schemas with tables first, ready ones last, so what needs work is on top. */
  protected ordered(c: ConnectionSetup): SetupSchema[] {
    return [...c.schemas].sort((a, b) => Number(a.tables === 0) - Number(b.tables === 0) || Number(a.ready) - Number(b.ready) || a.name.localeCompare(b.name));
  }
}
