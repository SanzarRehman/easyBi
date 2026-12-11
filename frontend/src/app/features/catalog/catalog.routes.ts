import { Routes } from '@angular/router';

export const CATALOG_ROUTES: Routes = [
  {
    path: '',
    title: 'Data catalog · EasyBI',
    loadComponent: () => import('./browser/catalog-browser.component').then((m) => m.CatalogBrowserComponent),
  },
  {
    path: 'schemas/:schemaId',
    title: 'Data catalog · EasyBI',
    loadComponent: () => import('./browser/catalog-browser.component').then((m) => m.CatalogBrowserComponent),
  },
  {
    path: 'search',
    title: 'Catalog search · EasyBI',
    data: { breadcrumb: 'Search' },
    loadComponent: () => import('./search/catalog-search.component').then((m) => m.CatalogSearchComponent),
  },
  {
    path: 'tables/:tableId',
    title: 'Table · EasyBI',
    loadComponent: () => import('./table/table-detail.component').then((m) => m.TableDetailComponent),
  },
];
