import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RoutineView } from '@core/api/models';
import { RoutineApi } from '@core/api/routine-api.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { StatusPillComponent } from '@shared/components/status-pill/status-pill.component';
import { AgoPipe, DateTimePipe } from '@shared/pipes/format.pipes';
import { describeCondition, describeSchedule, formatMillis, formatValue } from './routine-text';

export interface RoutineHistoryData {
  routine: RoutineView;
}

export const HISTORY_TITLE_ID = 'routine-history-title';

/** Right-hand drawer with a routine's last runs, newest first (opened by DialogService at the right edge). */
@Component({
  selector: 'eb-routine-history',
  imports: [IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, StatusPillComponent, AgoPipe, DateTimePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './routine-history.component.html',
  styleUrl: './routine-history.component.scss',
})
export class RoutineHistoryComponent {
  protected readonly ref = inject<DialogRef<void>>(DialogRef);
  protected readonly data = inject<RoutineHistoryData>(DIALOG_DATA);
  private readonly api = inject(RoutineApi);

  protected readonly titleId = HISTORY_TITLE_ID;
  protected readonly schedule = describeSchedule(this.data.routine.schedule);
  protected readonly condition = describeCondition(this.data.routine.condition);
  protected readonly millis = formatMillis;
  protected readonly value = formatValue;
  protected readonly runs = rxResource({ loader: () => this.api.runs(this.data.routine.id) });
}
