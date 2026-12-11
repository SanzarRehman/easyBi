import { Injectable, inject } from '@angular/core';
import { DatasetApi } from '@core/api/dataset-api.service';
import { Dataset } from '@core/api/models';
import { Observable, catchError, forkJoin, map, of, shareReplay } from 'rxjs';

/**
 * Dataset definitions behind dashboard tiles (field labels and types for the filter bar), fetched once per
 * dataset. Provided per dashboard screen. A dataset the user cannot read is skipped, not an error.
 */
@Injectable()
export class DatasetMetaService {
  private readonly api = inject(DatasetApi);
  private readonly cache = new Map<number, Observable<Dataset | null>>();

  load(ids: readonly number[]): Observable<Dataset[]> {
    if (!ids.length) return of([]);
    return forkJoin(ids.map((id) => this.one(id))).pipe(map((list) => list.filter((d): d is Dataset => d !== null)));
  }

  private one(id: number): Observable<Dataset | null> {
    let cached = this.cache.get(id);
    if (!cached) {
      cached = this.api.get(id).pipe(
        catchError(() => of(null)),
        shareReplay(1),
      );
      this.cache.set(id, cached);
    }
    return cached;
  }
}
