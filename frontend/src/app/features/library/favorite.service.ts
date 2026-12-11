import { Injectable, inject } from '@angular/core';
import { LibraryApi } from '@core/api/library-api.service';
import { LibraryType } from '@core/api/models';
import { errorMessage } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { Observable, catchError, map, of } from 'rxjs';

/** Stars and unstars items; a failure is toasted and reported as `false` so callers can roll back. */
@Injectable({ providedIn: 'root' })
export class FavoriteService {
  private readonly api = inject(LibraryApi);
  private readonly toast = inject(ToastService);

  set(type: LibraryType, id: number, name: string, favorite: boolean): Observable<boolean> {
    return this.api.setFavorite(type, id, favorite, { silent: true }).pipe(
      map(() => true),
      catchError((e: unknown) => {
        const what = favorite ? `add “${name}” to favorites` : `remove “${name}” from favorites`;
        this.toast.error(`Couldn't ${what}. ${errorMessage(e)}`);
        return of(false);
      }),
    );
  }
}
