// Router setup for shell specs (imported by specs only): every path renders an empty page.
import { Component } from '@angular/core';
import { Routes } from '@angular/router';

@Component({ template: '' })
export class BlankPageComponent {}

export const SHELL_TEST_ROUTES: Routes = [{ path: '**', component: BlankPageComponent }];
