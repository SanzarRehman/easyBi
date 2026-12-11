import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { BreadcrumbService } from './breadcrumb.service';

@Component({ template: '' })
class BlankComponent {}

describe('BreadcrumbService', () => {
  let service: BreadcrumbService;
  let router: Router;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          {
            path: 'admin/access',
            data: { breadcrumb: 'Data access' },
            children: [
              { path: 'attributes', component: BlankComponent, data: { breadcrumb: 'User attributes' } },
              { path: 'plain', component: BlankComponent },
            ],
          },
          { path: 'home', component: BlankComponent, data: { breadcrumb: 'Home' } },
        ]),
      ],
    });
    service = TestBed.inject(BreadcrumbService);
    router = TestBed.inject(Router);
  });

  it('builds crumbs from route data; the last one is not a link', async () => {
    await router.navigateByUrl('/admin/access/attributes');
    expect(service.crumbs()).toEqual([
      { label: 'Data access', url: '/admin/access' },
      { label: 'User attributes', url: null },
    ]);
  });

  it('routes without a label add nothing', async () => {
    await router.navigateByUrl('/admin/access/plain');
    expect(service.crumbs()).toEqual([{ label: 'Data access', url: null }]);
  });

  it('pages can replace the crumbs until the next navigation', async () => {
    await router.navigateByUrl('/home');
    service.set([{ label: 'Catalog', url: '/catalog' }, { label: 'orders', url: null }]);
    expect(service.crumbs().map((c) => c.label)).toEqual(['Catalog', 'orders']);
    await router.navigateByUrl('/admin/access/attributes');
    expect(service.crumbs().map((c) => c.label)).toEqual(['Data access', 'User attributes']);
  });
});
