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
    path: 'relationships',
    title: 'Relationships · EasyBI',
    data: { breadcrumb: 'Relationships' },
    loadComponent: () => import('@features/graph/relationships/relationships.component').then((m) => m.RelationshipsComponent),
  },
  {
    path: 'graph',
    title: 'Graph · EasyBI',
    data: { breadcrumb: 'Graph' },
    loadComponent: () => import('@features/graph/explorer/graph-page.component').then((m) => m.GraphPageComponent),
  },
  {
    path: 'lineage/:type/:id',
    title: 'Lineage · EasyBI',
    loadComponent: () => import('@features/graph/lineage/lineage-page.component').then((m) => m.LineagePageComponent),
  },
  {
    path: 'tables/:tableId',
    title: 'Table · EasyBI',
    loadComponent: () => import('./table/table-detail.component').then((m) => m.TableDetailComponent),
  },
];
