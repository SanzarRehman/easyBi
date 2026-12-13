import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MailSettingsView } from '@core/api/delivery-models';
import { MailApi } from '@core/api/mail-api.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { DialogService } from '@shared/components/dialog/dialog.service';
import { of, throwError } from 'rxjs';
import { MailSettingsComponent, toUpdate } from './mail-settings.component';
import { UserEmailDialogComponent } from './user-email-dialog.component';

function view(patch: Partial<MailSettingsView> = {}): MailSettingsView {
  return {
    fields: {
      host: { value: 'smtp.example.com', environment: null, source: 'UI' },
      port: { value: null, environment: 587, source: 'ENVIRONMENT' },
      username: { value: null, environment: null, source: 'DEFAULT' },
      from: { value: null, environment: 'bi@example.com', source: 'ENVIRONMENT' },
      tls: { value: null, environment: 'STARTTLS', source: 'ENVIRONMENT' },
    },
    password: { passwordSet: true, source: 'UI', environmentPasswordSet: false },
    effective: { enabled: true, host: 'smtp.example.com', port: 587, username: null, from: 'bi@example.com', tls: 'STARTTLS' },
    savedInUi: true,
    updatedBy: 'admin',
    updatedAt: '2026-12-13T08:00:00Z',
    tlsModes: ['NONE', 'STARTTLS', 'SSL'],
    secretKeyConfigured: true,
    ...patch,
  };
}

describe('MailSettingsComponent', () => {
  let fixture: ComponentFixture<MailSettingsComponent>;
  let api: jasmine.SpyObj<MailApi>;
  let toast: jasmine.SpyObj<ToastService>;
  let dialogs: { confirm: jasmine.Spy };
  let el: HTMLElement;

  async function render(v: MailSettingsView = view()): Promise<void> {
    api = jasmine.createSpyObj<MailApi>('MailApi', ['get', 'save', 'reset', 'test']);
    api.get.and.returnValue(of(v));
    api.save.and.callFake(() => of(view()));
    api.reset.and.returnValue(of(view({ savedInUi: false, effective: { ...v.effective, enabled: false, host: null } })));
    api.test.and.returnValue(of({ ok: true, to: 'admin@example.com', millis: 40, message: 'Sent.' }));
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
    dialogs = { confirm: jasmine.createSpy('confirm').and.resolveTo(true) };
    TestBed.configureTestingModule({
      providers: [
        { provide: MailApi, useValue: api },
        { provide: ToastService, useValue: toast },
        { provide: DialogService, useValue: dialogs },
      ],
    });
    fixture = TestBed.createComponent(MailSettingsComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  function button(test: string): HTMLButtonElement {
    return el.querySelector<HTMLButtonElement>(`[data-test=${test}]`)!;
  }

  it('shows the effective server, saved values and environment placeholders, never the password', async () => {
    await render();
    expect(el.querySelector('[data-test=mail-state]')!.textContent).toContain('On · smtp.example.com:587');
    expect(el.querySelector<HTMLInputElement>('#mail-host')!.value).toBe('smtp.example.com');
    expect(el.querySelector<HTMLInputElement>('#mail-from')!.placeholder).toBe('Environment: bi@example.com');
    expect(el.querySelector<HTMLInputElement>('#mail-username')!.placeholder).toBe('Environment: not set');
    expect(el.querySelector('[data-test=mail-password]')!.textContent).toContain('saved in the app');
    expect(el.querySelector('[data-test=password-input]')).toBeNull();
  });

  it('saves blank fields as "use the environment" and a typed password', async () => {
    await render();
    button('password-replace').click();
    fixture.detectChanges();
    const pw = el.querySelector<HTMLInputElement>('[data-test=password-input]')!;
    pw.value = 's3cret';
    pw.dispatchEvent(new Event('input'));
    button('mail-save').click();
    expect(api.save).toHaveBeenCalledWith({ host: 'smtp.example.com', port: null, username: null, from: null, tls: null, password: 's3cret', passwordAction: null });
    expect(toast.success).toHaveBeenCalledWith('Email settings saved. Email is on.');
  });

  it('removes the password or falls back to the environment one', async () => {
    await render();
    button('password-clear').click();
    fixture.detectChanges();
    expect(el.textContent).toContain('No password will be used');
    button('mail-save').click();
    expect(api.save.calls.mostRecent().args[0].passwordAction).toBe('CLEAR');
  });

  it('shows save errors, test results and resets after confirming', async () => {
    await render();
    api.save.and.returnValue(throwError(() => new ApiError(400, 'Enter the SMTP password again')));
    button('mail-save').click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test=mail-error]')!.textContent).toContain('password again');
    button('mail-test').click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test=test-result]')!.textContent).toContain('Test email sent to admin@example.com');
    api.test.and.returnValue(of({ ok: false, to: 'admin@example.com', millis: 5, message: 'The SMTP server did not accept the email: auth' }));
    button('mail-test').click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test=test-result]')!.textContent).toContain('did not accept');
    api.test.and.returnValue(throwError(() => new ApiError(409, 'Your account has no email address.')));
    button('mail-test').click();
    fixture.detectChanges();
    expect(el.querySelector('[data-test=mail-error]')!.textContent).toContain('no email address');
    button('mail-reset').click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.reset).toHaveBeenCalled();
    expect(el.querySelector('[data-test=mail-state]')!.textContent).toContain('Off');
  });

  it('cannot test without a host and cannot store a password without a secret key', async () => {
    await render(view({ effective: { enabled: false, host: null, port: 587, username: null, from: 'noreply@easybi.local', tls: 'STARTTLS' }, secretKeyConfigured: false, savedInUi: false, password: { passwordSet: false, source: 'ENVIRONMENT', environmentPasswordSet: false } }));
    expect(button('mail-test').disabled).toBeTrue();
    expect(button('password-replace').disabled).toBeTrue();
    expect(el.textContent).toContain('EASYBI_MAIL_PASSWORD');
    expect(button('mail-reset')).toBeNull();
  });

  it('builds update requests', () => {
    expect(toUpdate({ host: ' h ', port: '25', username: '', from: '', tls: 'NONE' }, '', 'ENVIRONMENT')).toEqual({ host: 'h', port: 25, username: null, from: null, tls: 'NONE', password: null, passwordAction: 'ENVIRONMENT' });
    expect(toUpdate({ host: '', port: '', username: 'u', from: 'a@b.c', tls: '' }, '', 'KEEP').passwordAction).toBeNull();
  });
});

describe('UserEmailDialogComponent', () => {
  let ref: jasmine.SpyObj<DialogRef<boolean>>;
  let api: jasmine.SpyObj<MailApi>;
  let fixture: ComponentFixture<UserEmailDialogComponent>;
  let el: HTMLElement;

  beforeEach(() => {
    ref = jasmine.createSpyObj<DialogRef<boolean>>('DialogRef', ['close']);
    api = jasmine.createSpyObj<MailApi>('MailApi', ['setUserEmail']);
    api.setUserEmail.and.returnValue(of(undefined));
    TestBed.configureTestingModule({
      providers: [
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: { user: { id: 4, username: 'ana', displayName: 'Ana' } } },
        { provide: MailApi, useValue: api },
      ],
    });
    fixture = TestBed.createComponent(UserEmailDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  function type(value: string): void {
    const input = el.querySelector<HTMLInputElement>('#user-email')!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    el.querySelector<HTMLButtonElement>('[data-test=save-email]')!.click();
    fixture.detectChanges();
  }

  it('saves an address, or clears it when blank', () => {
    expect(el.textContent).toContain('Email address of Ana');
    type('ana@example.com');
    expect(api.setUserEmail).toHaveBeenCalledWith(4, 'ana@example.com', { silent: true });
    expect(ref.close).toHaveBeenCalledWith(true);
    type('  ');
    expect(api.setUserEmail.calls.mostRecent().args[1]).toBeNull();
  });

  it('refuses invalid addresses and shows server errors', () => {
    type('not an address');
    expect(api.setUserEmail).not.toHaveBeenCalled();
    expect(el.textContent).toContain('Enter one email address.');
    api.setUserEmail.and.returnValue(throwError(() => new ApiError(404, 'User not found')));
    type('ana@example.com');
    expect(el.querySelector('[role=alert]')!.textContent).toContain('User not found');
  });
});
