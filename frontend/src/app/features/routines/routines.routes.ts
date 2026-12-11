import { Routes } from '@angular/router';

/** /routines (?open=<id> opens that routine's run history). */
export const ROUTINE_ROUTES: Routes = [
  {
    path: '',
    title: 'Routines · EasyBI',
    loadComponent: () => import('./routines.component').then((m) => m.RoutinesComponent),
  },
];
