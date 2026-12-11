import { Routes } from '@angular/router';

/** Admin → Accuracy: the runs list, one run, and two runs compared (guarded by AI_ADMINS in app.routes). */
export const ACCURACY_ROUTES: Routes = [
  {
    path: '',
    title: 'Accuracy · EasyBI',
    loadComponent: () => import('./accuracy.component').then((m) => m.AccuracyComponent),
  },
  {
    path: 'runs/:id',
    title: 'Eval run · EasyBI',
    data: { breadcrumb: 'Run' },
    loadComponent: () => import('./eval-run.component').then((m) => m.EvalRunComponent),
  },
  {
    path: 'compare',
    title: 'Compare runs · EasyBI',
    data: { breadcrumb: 'Compare' },
    loadComponent: () => import('./eval-compare.component').then((m) => m.EvalCompareComponent),
  },
];
