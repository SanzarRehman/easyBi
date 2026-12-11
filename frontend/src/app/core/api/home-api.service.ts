import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { HomeView } from './models';
import { readContext } from './http-options';

/** The personalised Home page (/api/home). */
@Injectable({ providedIn: 'root' })
export class HomeApi {
  private readonly http = inject(HttpClient);

  get(): Observable<HomeView> {
    return this.http.get<HomeView>('/api/home', { context: readContext() });
  }
}
