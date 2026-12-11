import { Injectable, inject } from '@angular/core';
import { ConnectionApi } from '@core/api/connection-api.service';
import { ConnectionView } from '@core/api/connection-models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { Observable, catchError, firstValueFrom, map, of, tap } from 'rxjs';
import { formatMillis } from './connector-meta';
import { DeleteConnectionData, DeleteConnectionDialogComponent } from './list/delete-connection-dialog.component';

/** Row actions shared by the connections list and the connection page; each tells the user how it went. */
@Injectable({ providedIn: 'root' })
export class ConnectionActions {
  private readonly api = inject(ConnectionApi);
  private readonly toast = inject(ToastService);
  private readonly dialogs = inject(DialogService);

  /** Tests the saved connection; emits the connection with the new test outcome (or unchanged on error). */
  test(c: ConnectionView): Observable<ConnectionView> {
    return this.api.testSaved(c.id).pipe(
      tap((r) =>
        r.ok
          ? this.toast.success(`Connected in ${formatMillis(r.millis)}${r.serverVersion ? ` · ${r.serverVersion}` : ''}.`, c.name)
          : this.toast.error(r.message || 'The connection test failed.', `${c.name}: could not connect`),
      ),
      map((r) => ({ ...c, lastTestOk: r.ok, lastTestedAt: new Date().toISOString(), lastError: r.ok ? null : r.message })),
      catchError((e: unknown) => {
        this.toast.error(errorMessage(e), `${c.name}: the test could not run`);
        return of(c);
      }),
    );
  }

  /** Starts a catalog scan; emits the scan job id, or null when it could not start (the toast says why). */
  scan(c: ConnectionView): Observable<number | null> {
    return this.api.scan(c.id, null, { silent: true }).pipe(
      tap((id) => this.toast.success(`Scan #${id} started. Follow it under Metadata scans.`, c.name)),
      catchError((e: unknown) => {
        this.toast.error(errorMessage(e), `${c.name}: the scan did not start`);
        return of(null);
      }),
    );
  }

  /** Enables or disables; emits the saved connection (errors are toasted by the interceptor and rethrown). */
  setEnabled(c: ConnectionView, enabled: boolean): Observable<ConnectionView> {
    return this.api.update(c.id, { status: enabled ? 'ACTIVE' : 'DISABLED' }).pipe(
      tap((saved) => this.toast.success(enabled ? `“${saved.name}” is enabled.` : `“${saved.name}” is disabled. Reports on it stop until it is enabled again.`)),
    );
  }

  /** Asks (with the dataset count, typed name when in use) and deletes; resolves true when deleted. */
  async delete(c: ConnectionView): Promise<boolean> {
    const ref = this.dialogs.open<boolean, DeleteConnectionData>(DeleteConnectionDialogComponent, { connection: c }, { width: '480px', role: 'alertdialog' });
    const deleted = (await firstValueFrom(ref.closed)) === true;
    if (deleted) this.toast.success(`“${c.name}” deleted.`);
    return deleted;
  }
}
