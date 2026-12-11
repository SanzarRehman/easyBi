import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { DOMAINS, domain } from '../testing/glossary-fixtures';
import { DomainDialogComponent, DomainDialogData } from './domain-dialog.component';

describe('DomainDialogComponent', () => {
  let fixture: ComponentFixture<DomainDialogComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<GlossaryApi>;
  let ref: { close: jasmine.Spy };

  function render(data: DomainDialogData): void {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['createDomain', 'updateDomain']);
    ref = { close: jasmine.createSpy('close') };
    TestBed.configureTestingModule({
      providers: [
        { provide: GlossaryApi, useValue: api },
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
      ],
    });
    fixture = TestBed.createComponent(DomainDialogComponent);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  function set(selector: string, value: string, event = 'input'): void {
    const input = el.querySelector<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event(event));
    fixture.detectChanges();
  }
  const submit = () => {
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
  };
  const options = () => Array.from(el.querySelectorAll<HTMLOptionElement>('#domain-parent option')).map((o) => o.textContent!.trim());

  it('creates a domain under the pre-selected parent, with an optional key', () => {
    render({ mode: 'create', domains: DOMAINS, parentId: 1 });
    expect(el.querySelector('h2')!.textContent).toBe('New domain');
    expect(el.querySelector<HTMLSelectElement>('#domain-parent')!.value).toBe('1');
    submit();
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('Give the domain a name.');
    const saved = domain({ id: 9, name: 'Billing' });
    api.createDomain.and.returnValue(of(saved));
    set('#domain-name', ' Billing ');
    set('#domain-key', 'billing');
    set('#domain-description', 'Invoices');
    submit();
    expect(api.createDomain).toHaveBeenCalledWith({ name: 'Billing', description: 'Invoices', ownerId: null, parentId: 1, key: 'billing' }, { silent: true });
    expect(ref.close).toHaveBeenCalledWith(saved);
  });

  it('renames a domain and keeps its parent, owner and key', () => {
    const revenue = { ...DOMAINS[1], owner: { id: 4, username: 'sam', displayName: null } };
    render({ mode: 'rename', domains: DOMAINS, domain: revenue });
    expect(el.querySelector('h2')!.textContent).toBe('Rename domain “Revenue”');
    expect(el.querySelector('#domain-key')).toBeNull();
    expect(el.querySelector('#domain-parent')).toBeNull();
    api.updateDomain.and.returnValue(of(revenue));
    set('#domain-name', 'Income');
    submit();
    expect(api.updateDomain).toHaveBeenCalledWith(2, { name: 'Income', description: null, ownerId: 4, parentId: 1 }, { silent: true });
  });

  it('moves a domain anywhere except under itself, and shows server conflicts inline', () => {
    render({ mode: 'move', domains: DOMAINS, domain: DOMAINS[0] });
    expect(el.querySelector('#domain-name')).toBeNull();
    expect(options()).toEqual(['None (top level)', 'Operations']);
    api.updateDomain.and.returnValue(throwError(() => new ApiError(409, 'A domain named Finance already exists there')));
    set('#domain-parent', '3', 'change');
    submit();
    expect(api.updateDomain).toHaveBeenCalledWith(1, { name: 'Finance', description: null, ownerId: null, parentId: 3 }, { silent: true });
    expect(el.querySelector('[role="alert"]')!.textContent).toContain('A domain named Finance already exists there');
    expect(ref.close).not.toHaveBeenCalled();
    set('#domain-parent', '', 'change');
    api.updateDomain.and.returnValue(of(DOMAINS[0]));
    submit();
    expect(api.updateDomain.calls.mostRecent().args[1].parentId).toBeNull();
  });
});
