import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { VirtualTableApi } from '@core/api/virtual-table-api.service';
import { AuthService } from '@core/auth/auth.service';
import { Role } from '@core/api/models';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { fakeAuth, virtualTable } from './testing/virtual-fixtures';
import { VirtualTableListComponent } from './virtual-table-list.component';
import { VirtualTablesPageComponent } from './virtual-tables-page.component';

describe('VirtualTableListComponent and page', () => {
  let api: jasmine.SpyObj<VirtualTableApi>;
  let el: HTMLElement;

  function setup(roles: Role[]): void {
    api = jasmine.createSpyObj<VirtualTableApi>('VirtualTableApi', ['list']);
    api.list.and.returnValue(
      of([
        virtualTable({ id: 6, name: 'weekly_sales', description: null, connectionName: 'Shop DB', warnings: ['sales.orders'], datasetCount: 2, checkedAt: null }),
        virtualTable(),
      ]),
    );
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: VirtualTableApi, useValue: api }, { provide: AuthService, useValue: fakeAuth(roles) }] });
  }

  function renderList(connectionId: number | null, filter = ''): ComponentFixture<VirtualTableListComponent> {
    const fixture = TestBed.createComponent(VirtualTableListComponent);
    fixture.componentRef.setInput('connectionId', connectionId);
    fixture.componentRef.setInput('filter', filter);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
    return fixture;
  }
  const rows = () => Array.from(el.querySelectorAll<HTMLElement>('[data-test="vt-row"]')).map((r) => r.dataset['name']);

  it("lists one connection's tables by name with status, warnings and a New button for authors", fakeAsync(() => {
    setup(['DATA_ADMIN']);
    renderList(7);
    expect(api.list).toHaveBeenCalledWith(7);
    expect(rows()).toEqual(['open_tasks', 'weekly_sales']);
    expect(el.querySelector('a[data-test="vt-new"]')!.getAttribute('href')).toBe('/catalog/custom-sql/new?connectionId=7');
    expect(el.querySelector('[data-name="weekly_sales"] [data-test="vt-warning-badge"]')!.textContent).toContain('1 policy warning');
    expect(el.querySelector('[data-name="open_tasks"] a')!.getAttribute('href')).toBe('/catalog/custom-sql/5');
    expect(el.querySelector('thead')!.textContent).not.toContain('Connection');
  }));

  it('readers get no New button; every connection adds a Connection column; the filter narrows', fakeAsync(() => {
    setup(['BI_DEVELOPER']);
    const fixture = renderList(null);
    expect(el.querySelector('[data-test="vt-new"]')).toBeNull();
    expect(el.querySelector('thead')!.textContent).toContain('Connection');
    expect(el.textContent).toContain('Shop DB');
    fixture.componentRef.setInput('filter', 'shop');
    fixture.detectChanges();
    expect(rows()).toEqual(['weekly_sales']);
    fixture.componentRef.setInput('filter', 'still open');
    fixture.detectChanges();
    expect(rows()).toEqual(['open_tasks']);
    fixture.componentRef.setInput('filter', 'nothing');
    fixture.detectChanges();
    expect(el.textContent).toContain('Data administrators create them.');
  }));

  it('shows the empty state for authors and an error that can be retried', fakeAsync(() => {
    setup(['PLATFORM_ADMIN']);
    api.list.and.returnValue(of([]));
    const fixture = renderList(7);
    expect(el.textContent).toContain('Write a SELECT');
    fixture.componentInstance.reload();
    fixture.detectChanges();
    flush();
    expect(api.list).toHaveBeenCalledTimes(2);
    api.list.and.returnValue(throwError(() => new ApiError(500, 'x')));
    renderList(7);
    expect(el.textContent).toContain('Could not load the custom SQL tables');
  }));

  it('the page shows the policy warning, a filter and New for authors only', fakeAsync(() => {
    setup(['DATA_ADMIN']);
    let fixture: ComponentFixture<VirtualTablesPageComponent> = TestBed.createComponent(VirtualTablesPageComponent);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
    expect(el.querySelector('h1')!.textContent).toContain('Custom SQL tables');
    expect(el.querySelector('[role="note"]')!.textContent).toContain('do not apply inside it');
    expect(el.querySelector('a[data-test="vt-new-page"]')!.getAttribute('href')).toBe('/catalog/custom-sql/new');
    const input = el.querySelector<HTMLInputElement>('#vt-filter')!;
    input.value = 'weekly';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(rows()).toEqual(['weekly_sales']);

    TestBed.resetTestingModule();
    setup(['AUDITOR']);
    fixture = TestBed.createComponent(VirtualTablesPageComponent);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-test="vt-new-page"]')).toBeNull();
  }));
});
