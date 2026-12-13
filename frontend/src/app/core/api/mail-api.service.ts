import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { MailSettingsUpdate, MailSettingsView, MailStatus, MailTestResult } from './delivery-models';
import { WriteOptions, readContext, writeContext } from './http-options';

/**
 * Email: whether it is on (everyone), the SMTP settings (PLATFORM_ADMIN; the password is never returned) and the
 * test email, which goes to the administrator's own address.
 */
@Injectable({ providedIn: 'root' })
export class MailApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/admin/mail/settings';

  status(): Observable<MailStatus> {
    return this.http.get<MailStatus>('/api/mail/status', { context: readContext() });
  }

  get(): Observable<MailSettingsView> {
    return this.http.get<MailSettingsView>(this.base, { context: readContext() });
  }

  save(update: MailSettingsUpdate): Observable<MailSettingsView> {
    return this.http.put<MailSettingsView>(this.base, update, { context: writeContext({ silent: true }) });
  }

  reset(): Observable<MailSettingsView> {
    return this.http.post<MailSettingsView>(`${this.base}/reset`, null, { context: writeContext({ silent: true }) });
  }

  test(): Observable<MailTestResult> {
    return this.http.post<MailTestResult>(`${this.base}/test`, null, { context: writeContext({ silent: true }) });
  }

  /** Sets (or with null clears) the address EasyBI emails a user at; else the identity provider's address applies. */
  setUserEmail(userId: number, email: string | null, options?: WriteOptions): Observable<void> {
    return this.http.put<void>(`/api/admin/users/${userId}/email`, { email }, { context: writeContext(options) });
  }
}
