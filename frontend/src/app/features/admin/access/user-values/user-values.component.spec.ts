import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { AccessApi } from '@core/api/access-api.service';
import { Attribute } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { UsersApi } from '@core/api/users-api.service';
import { ToastService } from '@core/notify/toast.service';
import { of } from 'rxjs';
import { UserValuesComponent } from './user-values.component';

describe('UserValuesComponent', () => {
  let fixture: ComponentFixture<UserValuesComponent>;
  let access: jasmine.SpyObj<AccessApi>;
  const attributes: Attribute[] = [
    { id: 1, name: 'region', description: null, sourceType: 'CLAIM', claimPath: 'groups', valuePrefix: '/regions/', updatedAt: '' },
    { id: 4, name: 'department', description: null, sourceType: 'MANUAL', claimPath: null, valuePrefix: null, updatedAt: '' },
  ];

  beforeEach(async () => {
    access = jasmine.createSpyObj<AccessApi>('AccessApi', ['attributes', 'userValues', 'setUserValues']);
    access.attributes.and.returnValue(of(attributes));
    access.userValues.and.returnValue(of({ userId: 3, username: 'north.analyst', valuesByAttribute: { '1': ['NORTH'], '4': ['Sales'] } }));
    access.setUserValues.and.returnValue(of(undefined));
    TestBed.configureTestingModule({
      providers: [
        { provide: AccessApi, useValue: access },
        { provide: AuthService, useValue: { hasAnyRole: () => false } },
        { provide: UsersApi, useValue: { directory: () => of([]) } },
        { provide: Router, useValue: { navigate: jasmine.createSpy('navigate') } },
      ],
    });
    fixture = TestBed.createComponent(UserValuesComponent);
    fixture.componentRef.setInput('user', '3');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  it('shows claim values read-only and manual values editable', () => {
    const el = fixture.nativeElement as HTMLElement;
    expect(access.userValues).toHaveBeenCalledWith(3);
    expect(el.querySelector('[aria-label="region values"]')!.textContent).toContain('NORTH');
    const textarea = el.querySelector('#uv-text-4') as HTMLTextAreaElement;
    expect(textarea.value).toBe('Sales');
    expect(el.querySelector('#uv-text-1')).toBeNull();
  });

  it('saves edited manual values', async () => {
    const el = fixture.nativeElement as HTMLElement;
    const textarea = el.querySelector('#uv-text-4') as HTMLTextAreaElement;
    const save = () => Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.includes('Save values'))!;
    expect(save().disabled).toBeTrue();
    textarea.value = 'Sales\nFinance, Sales';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(save().disabled).toBeFalse();
    save().click();
    expect(access.setUserValues).toHaveBeenCalledWith(3, 4, ['Sales', 'Finance']);
    expect(TestBed.inject(ToastService).toasts().at(-1)?.message).toContain('department');
    TestBed.inject(ToastService).clear();
  });
});
