import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { CatalogApi } from '@core/api/catalog-api.service';
import { Role, SearchResult, UserView } from '@core/api/models';
import { UsersApi } from '@core/api/users-api.service';
import { AuthService } from '@core/auth/auth.service';
import { hasAnyRole } from '@core/auth/roles';
import { Observable, of, throwError } from 'rxjs';
import { ApiError } from '@core/http/api-error';
import { PickedTable, TablePickerComponent } from './table-picker.component';
import { PickedUser, UserPickerComponent } from './user-picker.component';

const users: UserView[] = [
  { id: 3, username: 'north.analyst', displayName: 'Nora North', enabled: true, roles: ['ANALYST'], createdAt: '' },
  { id: 1, username: 'admin', displayName: null, enabled: false, roles: ['PLATFORM_ADMIN'], createdAt: '' },
];

@Component({
  imports: [UserPickerComponent],
  template: `<eb-user-picker [(value)]="value" [excludeIds]="exclude" (picked)="picked = $event" />`,
})
class UserHostComponent {
  value = signal<number | null>(null);
  exclude: number[] = [];
  picked: PickedUser | null = null;
}

describe('UserPickerComponent', () => {
  let usersApi: { list: () => Observable<UserView[]>; directory: jasmine.Spy };

  beforeEach(() => {
    usersApi = {
      list: () => of(users),
      directory: jasmine.createSpy('directory').and.callFake((q: string) =>
        of(users.filter((u) => !q || u.username.includes(q)).map(({ id, username, displayName }) => ({ id, username, displayName }))),
      ),
    };
  });

  function render(roles: Role[], exclude: number[] = []): ComponentFixture<UserHostComponent> {
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { hasAnyRole: (r: readonly Role[]) => hasAnyRole(roles, r) } },
        { provide: UsersApi, useValue: usersApi },
      ],
    });
    const fixture = TestBed.createComponent(UserHostComponent);
    fixture.componentInstance.exclude = exclude;
    fixture.detectChanges();
    return fixture;
  }

  it('platform admins choose from a sorted list of users', async () => {
    const fixture = render(['PLATFORM_ADMIN'], []);
    await fixture.whenStable();
    fixture.detectChanges();
    const select = fixture.nativeElement.querySelector('select') as HTMLSelectElement;
    const options = Array.from(select.options).map((o) => o.textContent!.trim());
    expect(options[1]).toContain('admin (admin) — disabled');
    expect(options[2]).toContain('Nora North (north.analyst)');
    select.value = '3';
    select.dispatchEvent(new Event('change'));
    expect(fixture.componentInstance.value()).toBe(3);
    expect(fixture.componentInstance.picked?.username).toBe('north.analyst');
  });

  it('leaves out excluded users', async () => {
    const fixture = render(['PLATFORM_ADMIN'], [3]);
    await fixture.whenStable();
    fixture.detectChanges();
    const select = fixture.nativeElement.querySelector('select') as HTMLSelectElement;
    expect(select.options.length).toBe(2);
  });

  it('others search the people directory by name', fakeAsync(() => {
    const fixture = render(['DATA_ADMIN'], [1]);
    tick(300);
    fixture.detectChanges();
    expect(usersApi.directory).toHaveBeenCalledWith('', 20);
    const search = fixture.nativeElement.querySelector('input[type="search"]') as HTMLInputElement;
    search.value = 'north';
    search.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    tick(300);
    fixture.detectChanges();
    expect(usersApi.directory).toHaveBeenCalledWith('north', 20);
    const select = fixture.nativeElement.querySelector('select') as HTMLSelectElement;
    const options = Array.from(select.options).map((o) => o.textContent!.trim());
    expect(options).toEqual(['Choose a user…', 'Nora North (north.analyst)']);
    select.value = '3';
    select.dispatchEvent(new Event('change'));
    expect(fixture.componentInstance.value()).toBe(3);
    expect(fixture.componentInstance.picked?.username).toBe('north.analyst');
  }));

  it('falls back to typing a user id when the directory is refused', fakeAsync(() => {
    usersApi.directory.and.returnValue(throwError(() => new ApiError(403, 'No')));
    const fixture = render(['VIEWER']);
    tick(300);
    fixture.detectChanges();
    const input = fixture.nativeElement.querySelector('input[type="number"]') as HTMLInputElement;
    expect(fixture.nativeElement.textContent).toContain("enter the user's id");
    input.value = '7';
    input.dispatchEvent(new Event('change'));
    expect(fixture.componentInstance.value()).toBe(7);
    input.value = 'abc';
    input.dispatchEvent(new Event('change'));
    expect(fixture.componentInstance.value()).toBeNull();
  }));

  it('says when the search fails', fakeAsync(() => {
    usersApi.directory.and.returnValue(throwError(() => new ApiError(500, 'boom')));
    const fixture = render(['ANALYST']);
    tick(300);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Could not search people.');
  }));
});

@Component({
  imports: [TablePickerComponent],
  template: `<eb-table-picker [(value)]="value" [connectionId]="connectionId()" [excludeTypes]="exclude()" />`,
})
class TableHostComponent {
  value = signal<PickedTable | null>(null);
  connectionId = signal<number | null>(null);
  exclude = signal<string[]>([]);
}

describe('TablePickerComponent', () => {
  let fixture: ComponentFixture<TableHostComponent>;
  let search: jasmine.Spy;
  const result: SearchResult = {
    query: 'cal',
    tables: [
      { id: 21, schema: 'bpa_final_1', name: 'act_business_calendar', objectType: 'TABLE', description: null, rowEstimate: null, columnCount: 9, score: 1 },
      { id: 146, schema: 'bpa_final_2', name: 'act_business_calendar', objectType: 'TABLE', description: null, rowEstimate: null, columnCount: 9, score: 1 },
    ],
    columns: [],
  };

  beforeEach(() => {
    search = jasmine.createSpy('search').and.returnValue(of(result));
    TestBed.configureTestingModule({ providers: [{ provide: CatalogApi, useValue: { search } }] });
    fixture = TestBed.createComponent(TableHostComponent);
    fixture.detectChanges();
  });

  const input = () => fixture.nativeElement.querySelector('input[role="combobox"]') as HTMLInputElement;
  const type = (text: string) => {
    input().value = text;
    input().dispatchEvent(new Event('input'));
    fixture.detectChanges();
  };
  const key = (k: string) => {
    input().dispatchEvent(new KeyboardEvent('keydown', { key: k }));
    fixture.detectChanges();
  };

  it('does not search for fewer than two characters', fakeAsync(() => {
    type('c');
    tick(300);
    expect(search).not.toHaveBeenCalled();
  }));

  it('searches as you type and picks with the keyboard', fakeAsync(() => {
    type('calendar');
    tick(300);
    fixture.detectChanges();
    expect(search).toHaveBeenCalledWith('calendar', 20, null);
    const options = fixture.nativeElement.querySelectorAll('[role="option"]');
    expect(options.length).toBe(2);
    expect(input().getAttribute('aria-expanded')).toBe('true');
    key('ArrowDown');
    expect(input().getAttribute('aria-activedescendant')).toContain('-1');
    key('Enter');
    expect(fixture.componentInstance.value()).toEqual({ id: 146, schema: 'bpa_final_2', name: 'act_business_calendar' });
    expect(fixture.nativeElement.querySelector('.picked').textContent).toContain('bpa_final_2.act_business_calendar');
  }));

  it('searches one connection and leaves out excluded object types', fakeAsync(() => {
    search.and.returnValue(of({ ...result, tables: [result.tables[0], { ...result.tables[1], objectType: 'VIRTUAL' }] }));
    fixture.componentInstance.connectionId.set(7);
    fixture.componentInstance.exclude.set(['VIRTUAL']);
    fixture.detectChanges();
    type('calendar');
    tick(300);
    fixture.detectChanges();
    expect(search).toHaveBeenCalledWith('calendar', 20, 7);
    expect(fixture.nativeElement.querySelectorAll('[role="option"]').length).toBe(1);
  }));

  it('picks with the mouse, closes with Escape, and can be cleared', fakeAsync(() => {
    type('calendar');
    tick(300);
    fixture.detectChanges();
    key('Escape');
    expect(fixture.nativeElement.querySelector('[role="listbox"]')).toBeNull();
    type('calendars');
    tick(300);
    fixture.detectChanges();
    (fixture.nativeElement.querySelector('[role="option"]') as HTMLElement).click();
    fixture.detectChanges();
    expect(fixture.componentInstance.value()?.id).toBe(21);
    (fixture.nativeElement.querySelector('.picked button') as HTMLButtonElement).click();
    fixture.detectChanges();
    tick();
    expect(fixture.componentInstance.value()).toBeNull();
  }));
});
