import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { UsersApi } from '@core/api/users-api.service';
import { AuthService } from '@core/auth/auth.service';
import { of } from 'rxjs';
import { RecipientChip, RecipientsFieldComponent, toChip } from './recipients-field.component';

@Component({
  imports: [RecipientsFieldComponent],
  template: `<eb-recipients-field [(recipients)]="list" />`,
})
class HostComponent {
  readonly list = signal<RecipientChip[]>([{ userId: 1, label: 'Admin' }]);
}

describe('RecipientsFieldComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let el: HTMLElement;

  beforeEach(async () => {
    const users = jasmine.createSpyObj<UsersApi>('UsersApi', ['list', 'directory']);
    users.list.and.returnValue(of([
      { id: 1, username: 'admin', displayName: 'Admin', enabled: true, roles: [], createdAt: '' },
      { id: 4, username: 'ana', displayName: 'Ana', enabled: true, roles: [], createdAt: '' },
    ]));
    TestBed.configureTestingModule({
      providers: [
        { provide: UsersApi, useValue: users },
        { provide: AuthService, useValue: { hasAnyRole: () => true } },
      ],
    });
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  it('adds a picked person and removes them again, never the last one', () => {
    const remove = () => el.querySelectorAll<HTMLButtonElement>('.chip__x');
    expect(remove()[0].disabled).toBeTrue();
    const select = el.querySelector<HTMLSelectElement>('select')!;
    expect(Array.from(select.options).map((o) => o.value)).toEqual(['', '4']);
    select.value = '4';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('[data-test=add-recipient]')!.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.list()).toEqual([{ userId: 1, label: 'Admin' }, { userId: 4, label: 'Ana' }]);
    remove()[1].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.list().map((r) => r.userId)).toEqual([1]);
  });

  it('marks people without an address', () => {
    fixture.componentInstance.list.set([toChip({ userId: 1, username: 'admin', displayName: null, hasEmail: false })]);
    fixture.detectChanges();
    expect(el.querySelector('.chip--warn')!.textContent).toContain('admin');
    expect(el.querySelector('[data-test=missing-email]')).toBeTruthy();
  });
});
