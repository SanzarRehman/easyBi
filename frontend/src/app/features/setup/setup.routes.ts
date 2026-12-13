import { Routes } from '@angular/router';

const page = () => import('./setup-page.component').then((m) => m.SetupPageComponent);

/** /setup: every connection; /setup/:connectionId/:schemaId? the steps of one schema (stewards, see app.routes). */
export const SETUP_ROUTES: Routes = [
  { path: '', pathMatch: 'full', title: 'Set up data · EasyBI', loadComponent: page },
  { path: ':connectionId', title: 'Set up data · EasyBI', loadComponent: page },
  { path: ':connectionId/:schemaId', title: 'Set up data · EasyBI', loadComponent: page },
];
