import { Injectable, inject } from '@angular/core';
import { DatasetApi } from '@core/api/dataset-api.service';
import { UnverifiedJoin } from '@core/api/graph-models';
import { ApiError, errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { firstValueFrom } from 'rxjs';
import { UnverifiedJoinsData, UnverifiedJoinsDialogComponent } from './unverified-joins-dialog.component';

/** The joins listed by a 409 "Unverified joins" answer to a publish, or null for any other error. */
export function unverifiedJoinsOf(error: unknown): UnverifiedJoin[] | null {
  if (!(error instanceof ApiError) || !error.isConflict) return null;
  const joins = (error.problem as { unverifiedJoins?: unknown } | null)?.unverifiedJoins;
  return Array.isArray(joins) ? (joins as UnverifiedJoin[]) : null;
}

/**
 * Publishes a dataset. When the server answers 409 with unverified joins, the user sees them and can publish again
 * with an acknowledgement; joins a reviewer rejected block publishing. Resolves true once the dataset is published.
 */
@Injectable({ providedIn: 'root' })
export class DatasetPublisher {
  private readonly api = inject(DatasetApi);
  private readonly dialogs = inject(DialogService);
  private readonly toast = inject(ToastService);

  async publish(id: number, datasetName: string): Promise<boolean> {
    try {
      await firstValueFrom(this.api.publish(id, { silent: true }), { defaultValue: undefined });
      return true;
    } catch (error) {
      const joins = unverifiedJoinsOf(error);
      if (!joins?.length) {
        this.toast.error(errorMessage(error), 'Could not publish the dataset');
        return false;
      }
      const ref = this.dialogs.open<boolean, UnverifiedJoinsData, UnverifiedJoinsDialogComponent>(
        UnverifiedJoinsDialogComponent,
        { datasetName, joins },
        { width: '560px', role: 'alertdialog' },
      );
      if ((await firstValueFrom(ref.closed)) !== true) return false;
      try {
        await firstValueFrom(this.api.publish(id, { silent: true }, true), { defaultValue: undefined });
        return true;
      } catch (second) {
        this.toast.error(errorMessage(second), 'Could not publish the dataset');
        return false;
      }
    }
  }
}
