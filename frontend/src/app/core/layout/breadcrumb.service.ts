import { Injectable, computed, inject, signal } from '@angular/core';
import { ActivatedRouteSnapshot, NavigationEnd, NavigationStart, Router } from '@angular/router';
import { filter } from 'rxjs';

export interface Breadcrumb {
  label: string;
  url: string | null;
}

/**
 * Breadcrumbs for the top bar. Static labels come from route data `{ breadcrumb: 'Label' }`; a page can add or
 * replace the last crumbs with names it only knows after loading (`set([...])`, e.g. the table name). Dynamic
 * crumbs are cleared at the start of every navigation.
 */
@Injectable({ providedIn: 'root' })
export class BreadcrumbService {
  private readonly router = inject(Router);
  private readonly fromRoutes = signal<Breadcrumb[]>([]);
  private readonly dynamic = signal<Breadcrumb[] | null>(null);

  readonly crumbs = computed(() => this.dynamic() ?? this.fromRoutes());

  constructor() {
    this.router.events.pipe(filter((e) => e instanceof NavigationStart)).subscribe(() => this.dynamic.set(null));
    this.router.events
      .pipe(filter((e) => e instanceof NavigationEnd))
      .subscribe(() => this.fromRoutes.set(BreadcrumbService.build(this.router.routerState.snapshot.root)));
  }

  /** Replace the breadcrumbs for the current page. */
  set(crumbs: Breadcrumb[]): void {
    this.dynamic.set(crumbs);
  }

  static build(root: ActivatedRouteSnapshot): Breadcrumb[] {
    const crumbs: Breadcrumb[] = [];
    const segments: string[] = [];
    let route: ActivatedRouteSnapshot | null = root;
    while (route) {
      segments.push(...route.url.map((s) => s.path));
      const label = route.routeConfig?.data?.['breadcrumb'] as string | undefined;
      const url = '/' + segments.join('/');
      if (label && crumbs.at(-1)?.url !== url) {
        crumbs.push({ label, url });
      }
      route = route.firstChild;
    }
    if (crumbs.length) {
      crumbs[crumbs.length - 1] = { ...crumbs[crumbs.length - 1], url: null };
    }
    return crumbs;
  }
}
