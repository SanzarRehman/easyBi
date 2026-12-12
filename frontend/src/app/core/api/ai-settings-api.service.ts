import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { AiSettingsChannel, AiSettingsSaveResult, AiSettingsUpdate, AiSettingsView, AiTestKind, AiTestResult } from './ai-settings-models';
import { readContext, writeContext } from './http-options';

/**
 * AI channel settings (/api/admin/ai/settings, PLATFORM_ADMIN only): read both channels, save one (applied at once),
 * reset one to the environment, and test one with a tiny request. Errors are shown by the page, not as toasts.
 */
@Injectable({ providedIn: 'root' })
export class AiSettingsApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/admin/ai/settings';

  get(): Observable<AiSettingsView> {
    return this.http.get<AiSettingsView>(this.base, { context: readContext() });
  }

  save(channel: AiSettingsChannel, update: AiSettingsUpdate): Observable<AiSettingsSaveResult> {
    return this.http.put<AiSettingsSaveResult>(`${this.base}/${path(channel)}`, update, { context: writeContext({ silent: true }) });
  }

  reset(channel: AiSettingsChannel): Observable<AiSettingsSaveResult> {
    return this.http.post<AiSettingsSaveResult>(`${this.base}/${path(channel)}/reset`, null, { context: writeContext({ silent: true }) });
  }

  test(channel: AiSettingsChannel, kind: AiTestKind): Observable<AiTestResult> {
    return this.http.post<AiTestResult>(`${this.base}/${path(channel)}/test`, { kind }, { context: writeContext({ silent: true }) });
  }
}

function path(channel: AiSettingsChannel): string {
  return channel.toLowerCase();
}
