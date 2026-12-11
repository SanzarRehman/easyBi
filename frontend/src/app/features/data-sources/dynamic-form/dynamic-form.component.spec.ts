import { Component, computed, signal } from '@angular/core';
import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { FieldDescriptor } from '@core/api/connection-models';
import { field } from '../testing/connection-fixtures';
import { DynamicFormComponent } from './dynamic-form.component';
import { FormValues, SecretStates, initialValues, secretStates, validate } from './field-rules';

const FIELDS: FieldDescriptor[] = [
  field({ name: 'host', label: 'Host', required: true, help: 'Server name' }),
  field({ name: 'port', label: 'Port', kind: 'number', defaultValue: 5432, min: 1, max: 65535 }),
  field({ name: 'mode', label: 'Mode', kind: 'select', required: true, defaultValue: 'A', options: [{ value: 'A', label: 'Alpha' }, { value: 'B', label: 'Beta' }] }),
  field({ name: 'level', label: 'Level', kind: 'select', options: [{ value: 'hi', label: 'High' }] }),
  field({ name: 'onlyB', label: 'Only for B', showWhen: { field: 'mode', equals: ['B'] } }),
  field({ name: 'secure', label: 'Secure', kind: 'boolean', defaultValue: true }),
  field({ name: 'notes', label: 'Notes', kind: 'textarea' }),
  field({ name: 'schemas', label: 'Schemas', kind: 'list' }),
  field({ name: 'headers', label: 'Headers', kind: 'keyvalue' }),
  field({ name: 'file', label: 'File', kind: 'file', required: true, help: '.csv or .txt' }),
  field({ name: 'password', label: 'Password', kind: 'password', secret: true }),
  field({ name: 'token', label: 'Token', kind: 'password', secret: true, required: true }),
  field({ name: 'timeout', label: 'Timeout', kind: 'number', min: 1, max: 10, advanced: true }),
];

@Component({
  imports: [DynamicFormComponent],
  template: `<eb-dynamic-form [fields]="fields" [(values)]="values" [(secrets)]="secrets" [errors]="errors()" [showErrors]="show()" [disabled]="disabled()" idPrefix="t" />`,
})
class HostComponent {
  fields = FIELDS;
  values = signal<FormValues>(initialValues(FIELDS));
  secrets = signal<SecretStates>(secretStates(FIELDS, { password: true, token: true }));
  errors = computed(() => validate(this.fields, this.values(), this.secrets()));
  show = signal(false);
  disabled = signal(false);
}

describe('DynamicFormComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let host: HostComponent;
  let el: HTMLElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    host = fixture.componentInstance;
    fixture.detectChanges();
    el = fixture.nativeElement;
  });

  const q = <T extends Element = HTMLElement>(selector: string) => el.querySelector<T & HTMLElement>(selector);
  const fieldEl = (name: string) => q(`[data-field="${name}"]`);
  function type(selector: string, value: string, event = 'input'): void {
    const input = q<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }
  const button = (text: string, root: ParentNode = el) => Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find((b) => b.textContent!.trim().startsWith(text))!;

  it('renders every kind with a labelled control', () => {
    expect(q('label[for="t-host"]')!.textContent).toContain('Host');
    expect(q('label[for="t-host"] .req')).not.toBeNull();
    expect(q<HTMLInputElement>('#t-host')!.type).toBe('text');
    const port = q<HTMLInputElement>('#t-port')!;
    expect(port.type).toBe('number');
    expect(port.min).toBe('1');
    expect(port.max).toBe('65535');
    expect(port.value).toBe('5432');
    expect(Array.from(q<HTMLSelectElement>('#t-mode')!.options).map((o) => o.textContent!.trim())).toEqual(['Alpha', 'Beta']);
    expect(q<HTMLSelectElement>('#t-mode')!.value).toBe('A');
    expect(Array.from(q<HTMLSelectElement>('#t-level')!.options).map((o) => o.textContent!.trim())).toEqual(['—', 'High']);
    expect(q<HTMLInputElement>('#t-secure')!.getAttribute('role')).toBe('switch');
    expect(q<HTMLInputElement>('#t-secure')!.checked).toBeTrue();
    expect(q('textarea#t-notes')).not.toBeNull();
    expect(q('#t-schemas-lines')!.textContent).toContain('One value per line');
    expect(fieldEl('headers')!.querySelector('eb-keyvalue-editor')).not.toBeNull();
    expect(q<HTMLInputElement>('#t-file')!.accept).toBe('.csv,.txt');
    expect(fieldEl('onlyB')).toBeNull();
  });

  it('links help text and shows errors only once a field is left or after submit', () => {
    expect(q('#t-host')!.getAttribute('aria-describedby')).toBe('t-host-help');
    expect(q('#t-host-error')).toBeNull();
    q('#t-host')!.dispatchEvent(new Event('blur'));
    fixture.detectChanges();
    expect(q('#t-host-error')!.textContent).toContain('Host is required.');
    expect(q('#t-host')!.getAttribute('aria-invalid')).toBe('true');
    expect(q('#t-host')!.getAttribute('aria-describedby')).toBe('t-host-help t-host-error');
    expect(q('#t-file-error')).toBeNull();
    host.show.set(true);
    fixture.detectChanges();
    expect(q('#t-file-error')!.textContent).toContain('Choose a file.');
  });

  it('writes typed values back in input shape', () => {
    type('#t-host', 'db.local');
    type('#t-port', '6543');
    type('#t-notes', 'a note');
    type('#t-schemas', 'public\nsales');
    q<HTMLInputElement>('#t-secure')!.click();
    fixture.detectChanges();
    type('#t-level', 'hi', 'change');
    expect(host.values()['host']).toBe('db.local');
    expect(host.values()['port']).toBe('6543');
    expect(host.values()['notes']).toBe('a note');
    expect(host.values()['schemas']).toBe('public\nsales');
    expect(host.values()['secure']).toBeFalse();
    expect(host.values()['level']).toBe('hi');
  });

  it('shows dependent fields when their condition holds', () => {
    type('#t-mode', 'B', 'change');
    expect(fieldEl('onlyB')).not.toBeNull();
    type('#t-mode', 'A', 'change');
    expect(fieldEl('onlyB')).toBeNull();
  });

  it('edits key-value rows', fakeAsync(() => {
    button('Add header').click();
    fixture.detectChanges();
    flush();
    expect(document.activeElement).toBe(q('#t-headers-key-0'));
    type('#t-headers-key-0', 'X-Tenant');
    const valueInput = fieldEl('headers')!.querySelectorAll<HTMLInputElement>('input')[1];
    valueInput.value = 'acme';
    valueInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(host.values()['headers']).toEqual([{ key: 'X-Tenant', value: 'acme' }]);
    q<HTMLButtonElement>('[aria-label="Remove Headers X-Tenant"]')!.click();
    fixture.detectChanges();
    expect(host.values()['headers']).toEqual([]);
  }));

  it('keeps the picked file', () => {
    const input = q<HTMLInputElement>('#t-file')!;
    const data = new DataTransfer();
    data.items.add(new File(['a,b'], 'sales.csv'));
    input.files = data.files;
    input.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect((host.values()['file'] as File).name).toBe('sales.csv');
    expect(fieldEl('file')!.textContent).toContain('sales.csv');
  });

  it('stored secrets show "Set" with Change, Keep current, Clear and Undo', fakeAsync(() => {
    const pw = fieldEl('password')!;
    expect(pw.querySelector('[data-test="secret-set"]')!.textContent).toContain('Set');
    expect(pw.querySelector('input')).toBeNull();
    // A required secret cannot be cleared, only changed.
    expect(button('Clear', fieldEl('token')!)).toBeUndefined();

    button('Change', pw).click();
    fixture.detectChanges();
    flush();
    expect(host.secrets()['password']).toEqual({ stored: true, mode: 'change' });
    expect(document.activeElement).toBe(q('#t-password'));
    type('#t-password', 's3cret');
    expect(host.values()['password']).toBe('s3cret');

    button('Keep current', pw).click();
    fixture.detectChanges();
    flush();
    expect(host.secrets()['password'].mode).toBe('keep');
    expect(host.values()['password']).toBe('');
    expect(document.activeElement).toBe(q('#t-password-change'));

    button('Clear', pw).click();
    fixture.detectChanges();
    flush();
    expect(pw.textContent).toContain('Removed on save');
    button('Undo', pw).click();
    fixture.detectChanges();
    flush();
    expect(host.secrets()['password'].mode).toBe('keep');
  }));

  it('a secret that is not stored is a plain password input', () => {
    host.secrets.set(secretStates(FIELDS));
    fixture.detectChanges();
    const pw = q<HTMLInputElement>('#t-password')!;
    expect(pw.type).toBe('password');
    expect(pw.autocomplete).toBe('new-password');
  });

  it('folds advanced settings and opens the fold when one of them has an error', () => {
    const details = q<HTMLDetailsElement>('details.advanced')!;
    expect(details.open).toBeFalse();
    expect(details.querySelector('summary')!.textContent).toContain('Advanced settings');
    expect(details.querySelector('[data-field="timeout"]')).not.toBeNull();
    details.open = true;
    details.dispatchEvent(new Event('toggle'));
    details.open = false;
    details.dispatchEvent(new Event('toggle'));
    host.values.update((v) => ({ ...v, timeout: '99' }));
    host.show.set(true);
    fixture.detectChanges();
    fixture.detectChanges();
    expect(q<HTMLDetailsElement>('details.advanced')!.open).toBeTrue();
    expect(q('#t-timeout-error')!.textContent).toContain('from 1 to 10');
  });

  it('disables every control when disabled', () => {
    host.disabled.set(true);
    fixture.detectChanges();
    expect(q<HTMLInputElement>('#t-host')!.disabled).toBeTrue();
    expect(q<HTMLSelectElement>('#t-mode')!.disabled).toBeTrue();
    expect(button('Change', fieldEl('password')!).disabled).toBeTrue();
  });
});
