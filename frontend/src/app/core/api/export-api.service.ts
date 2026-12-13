import { HttpClient, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { DashboardExportRequest, DownloadedFile, ReportExportRequest } from './delivery-models';
import { writeContext } from './http-options';

/**
 * Excel exports made on the server with the caller's security (row policies, hidden and masked columns), the same
 * filters as the screen, and a row cap. Every export is audited. Errors raise a toast.
 */
@Injectable({ providedIn: 'root' })
export class ExportApi {
  private readonly http = inject(HttpClient);

  reportXlsx(id: number, request: ReportExportRequest = {}): Observable<DownloadedFile> {
    return this.download(`/api/reports/${id}/export.xlsx`, request, 'report.xlsx');
  }

  /** The whole dashboard (one sheet per visual), or one tile with `tileId`. */
  dashboardXlsx(id: number, request: DashboardExportRequest = {}): Observable<DownloadedFile> {
    return this.download(`/api/dashboards/${id}/export.xlsx`, request, 'dashboard.xlsx');
  }

  private download(url: string, body: unknown, fallback: string): Observable<DownloadedFile> {
    return this.http
      .post(url, body, { observe: 'response', responseType: 'blob', context: writeContext() })
      .pipe(map((response: HttpResponse<Blob>) => ({
        fileName: fileNameOf(response.headers.get('Content-Disposition')) ?? fallback,
        blob: response.body ?? new Blob([]),
      })));
  }
}

/** The file name of a Content-Disposition header (RFC 5987 `filename*` first). */
export function fileNameOf(header: string | null): string | null {
  if (!header) return null;
  const extended = /filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)/.exec(header);
  if (extended) {
    try {
      return decodeURIComponent(extended[1].trim());
    } catch {
      // fall through to the plain name
    }
  }
  const plain = /filename\s*=\s*"?([^";]+)"?/.exec(header);
  return plain ? plain[1].trim() : null;
}
