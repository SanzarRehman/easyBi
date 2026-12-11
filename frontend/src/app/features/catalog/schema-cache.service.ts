import { Injectable, inject } from '@angular/core';
import { CatalogApi } from '@core/api/catalog-api.service';
import { SchemaView } from '@core/api/models';
import { Observable, catchError, shareReplay, throwError } from 'rxjs';

/** The schema list changes only with a scan: fetched once per session and shared (cleared on error). */
@Injectable({ providedIn: 'root' })
export class SchemaCache {
  private readonly api = inject(CatalogApi);
  private cached: Observable<SchemaView[]> | null = null;

  schemas(): Observable<SchemaView[]> {
    if (!this.cached) {
      this.cached = this.api.schemas().pipe(
        catchError((e) => {
          this.cached = null;
          return throwError(() => e);
        }),
        shareReplay({ bufferSize: 1, refCount: false }),
      );
    }
    return this.cached;
  }

  invalidate(): void {
    this.cached = null;
  }
}
