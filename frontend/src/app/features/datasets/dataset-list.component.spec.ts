import { signal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { DatasetApi } from '@core/api/dataset-api.service';
import { DatasetListItem, Role, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { hasAnyRole } from '@core/auth/roles';
import { PERSISTENT_STORAGE } from '@core/browser';
import { ApiError } from '@core/http/api-error';
import { WorkspaceContext } from '@shared/workspace/workspace-context.service';
import { Observable, of, throwError } from 'rxjs';
import { DatasetListComponent } from './dataset-list.component';

function ws(id: number, myRole: WorkspaceView['myRole']): WorkspaceView {
  return { id, name: `WS ${id}`, description: null, createdBy: 'a', createdAt: '', myRole, memberCount: 1 };
}

const item: DatasetListItem = {
  id: 2,
  workspaceId: 5,
  workspaceName: 'WS 5',
  name: 'Tasks',
  description: 'All open tasks',
  status: 'PUBLISHED',
  baseTableId: 94,
  baseTable: 'bpa.task',
  tableCount: 2,
  fieldCount: 54,
  createdBy: 'a',
  createdAt: '2026-01-01T00:00:00Z',
  updatedBy: 'bi.admin',
  updatedAt: '2026-01-01T00:00:00Z',
};

describe('DatasetListComponent', () => {
  let fixture: ComponentFixture<DatasetListComponent>;
  let api: jasmine.SpyObj<DatasetApi>;
  let listResponse: () => Observable<DatasetListItem[]>;
  let store: Record<string, string>;

  function setup(roles: Role[], workspaces: WorkspaceView[]): HTMLElement {
    const userRoles = signal<readonly Role[]>(roles);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: DatasetApi, useValue: api },
        { provide: WorkspaceApi, useValue: { list: () => of(workspaces) } },
        { provide: AuthService, useValue: { roles: userRoles, hasAnyRole: (r: readonly Role[]) => hasAnyRole(userRoles(), r) } },
        {
          provide: PERSISTENT_STORAGE,
          useValue: { getItem: (k: string) => store[k] ?? null, setItem: (k: string, v: string) => (store[k] = v), removeItem: (k: string) => delete store[k] },
        },
      ],
    });
    fixture = TestBed.createComponent(DatasetListComponent);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  beforeEach(() => {
    store = {};
    api = jasmine.createSpyObj<DatasetApi>('DatasetApi', ['list']);
    listResponse = () => of([item]);
    api.list.and.callFake(() => listResponse());
  });

  it('lists datasets with status, counts and links', fakeAsync(() => {
    const el = setup(['PLATFORM_ADMIN'], [ws(5, 'ADMIN')]);
    expect(api.list).toHaveBeenCalledWith(null, null);
    const row = el.querySelector('tbody tr')!;
    expect(row.textContent).toContain('Tasks');
    expect(row.textContent).toContain('Published');
    expect(row.textContent).toContain('bpa.task');
    expect(row.querySelector('a[href="/datasets/2"]')).not.toBeNull();
    expect(row.querySelector('a[href="/reports/new?datasetId=2"]')).not.toBeNull();
    expect(el.textContent).toContain('New dataset');
  }));

  it('filters by the chosen workspace and remembers it', fakeAsync(() => {
    const el = setup(['ANALYST'], [ws(5, 'CONTRIBUTOR'), ws(6, 'VIEWER')]);
    const select = el.querySelector('#ds-workspace') as HTMLSelectElement;
    select.value = '6';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(api.list).toHaveBeenCalledWith(6, null);
    expect(store['easybi.workspace']).toBe('6');
    // A viewer of workspace 6 may not create datasets or reports there.
    expect(el.textContent).not.toContain('New dataset');
    expect(el.querySelector('a[href="/reports/new?datasetId=2"]')).not.toBeNull(); // the row is in workspace 5
    TestBed.inject(WorkspaceContext).set(5);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(el.textContent).toContain('New dataset');
  }));

  it('hides creation from viewers and from users without catalog access', fakeAsync(() => {
    const el = setup(['VIEWER'], [ws(5, 'ADMIN')]);
    expect(el.textContent).not.toContain('New dataset');
    expect(el.textContent).not.toContain('Base table');
  }));

  it('searches after typing pauses', fakeAsync(() => {
    const el = setup(['PLATFORM_ADMIN'], [ws(5, 'ADMIN')]);
    const input = el.querySelector('#ds-search') as HTMLInputElement;
    input.value = ' tas ';
    input.dispatchEvent(new Event('input'));
    tick(300);
    fixture.detectChanges();
    tick();
    expect(api.list).toHaveBeenCalledWith(null, 'tas');
  }));

  it('shows an empty state and an error state', fakeAsync(() => {
    listResponse = () => of([]);
    const el = setup(['PLATFORM_ADMIN'], [ws(5, 'ADMIN')]);
    expect(el.textContent).toContain('No datasets yet');
    listResponse = () => throwError(() => new ApiError(500, 'Boom'));
    TestBed.inject(WorkspaceContext).set(5);
    fixture.detectChanges();
    tick();
    fixture.detectChanges();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Boom');
  }));
});
