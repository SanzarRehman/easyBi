import { provideHttpClient, withInterceptors, withXsrfConfiguration } from '@angular/common/http';
import { ApplicationConfig, inject, provideAppInitializer, provideZoneChangeDetection } from '@angular/core';
import { provideRouter, withComponentInputBinding, withInMemoryScrolling, withRouterConfig } from '@angular/router';
import { provideEchartsCore } from 'ngx-echarts';
import { routes } from './app.routes';
import { AuthService } from '@core/auth/auth.service';
import { apiErrorInterceptor } from '@core/http/api-error.interceptor';

export const appConfig: ApplicationConfig = {
  providers: [
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideRouter(
      routes,
      withComponentInputBinding(),
      withInMemoryScrolling({ scrollPositionRestoration: 'top' }),
      withRouterConfig({ paramsInheritanceStrategy: 'always' }),
    ),
    // Spring Security's cookie-to-header CSRF: cookie XSRF-TOKEN, header X-XSRF-TOKEN (Angular's defaults, made
    // explicit). The token is attached to same-origin writes only.
    provideHttpClient(
      withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' }),
      withInterceptors([apiErrorInterceptor]),
    ),
    // Session bootstrap (CSRF cookie, sign-in mode, current user) before the first route is resolved.
    provideAppInitializer(() => inject(AuthService).bootstrap()),
    // Apache ECharts, loaded lazily the first time a chart renders (next wave: charts, dashboards).
    provideEchartsCore({ echarts: () => import('echarts') }),
  ],
};
