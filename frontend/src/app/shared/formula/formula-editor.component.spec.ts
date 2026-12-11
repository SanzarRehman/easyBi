import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ApiFieldError } from '@core/api/models';
import { FormulaEditorComponent } from './formula-editor.component';
import { FormulaField } from './formula-language';

const FIELDS: FormulaField[] = [
  { name: 'revenue', label: 'Revenue', dataType: 'NUMBER' },
  { name: 'region', label: 'Region', dataType: 'TEXT' },
  { name: 'created', label: 'Created', dataType: 'TIMESTAMP' },
  { name: 'margin', label: 'Margin', dataType: 'NUMBER', calculated: true },
  { name: 'odd', label: 'Odd', dataType: null },
];

function error(message: string, position: number | null, length: number | null): ApiFieldError {
  return { code: 'X', message, path: null, field: null, position, length };
}

@Component({
  imports: [FormulaEditorComponent],
  template: `<eb-formula-editor [(value)]="value" [fields]="fields" [errors]="errors()" [disabled]="disabled()" inputId="f-in" ariaLabel="Formula" hintId="hint" />`,
})
class HostComponent {
  value = '';
  fields = FIELDS;
  readonly errors = signal<ApiFieldError[]>([]);
  readonly disabled = signal(false);
}

describe('FormulaEditorComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let host: HostComponent;
  let el: HTMLElement;

  const area = () => el.querySelector<HTMLTextAreaElement>('[data-test="formula-input"]')!;
  const options = () => [...el.querySelectorAll<HTMLElement>('[data-test="formula-suggestions"] li')];
  const editor = () => fixture.debugElement.children[0].componentInstance as FormulaEditorComponent;

  function type(text: string, caret = text.length): void {
    const a = area();
    a.value = text;
    a.setSelectionRange(caret, caret);
    a.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function key(k: string, init: KeyboardEventInit = {}): KeyboardEvent {
    const event = new KeyboardEvent('keydown', { key: k, bubbles: true, cancelable: true, ...init });
    area().dispatchEvent(event);
    fixture.detectChanges();
    return event;
  }

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    host = fixture.componentInstance;
    el = fixture.nativeElement;
    fixture.detectChanges();
  });

  it('is an accessible combobox with a hint', () => {
    expect(area().id).toBe('f-in');
    expect(area().getAttribute('role')).toBe('combobox');
    expect(area().getAttribute('aria-label')).toBe('Formula');
    expect(area().getAttribute('aria-expanded')).toBe('false');
    expect(area().getAttribute('aria-describedby')).toContain('hint');
    expect(el.querySelector('.help')!.textContent).toContain('for fields');
  });

  it('suggests fields after [ and inserts the chosen one', () => {
    type('SUM([re');
    // Prefix matches first, then the ones that only contain the text.
    expect(options().map((o) => o.querySelector('.s-label')!.textContent)).toEqual(['Revenue', 'Region', 'Created']);
    expect(area().getAttribute('aria-expanded')).toBe('true');
    expect(area().getAttribute('aria-activedescendant')).toMatch(/-0$/);
    key('ArrowDown');
    expect(options()[1].classList).toContain('active');
    key('Enter');
    expect(host.value).toBe('SUM([region]');
    expect(area().value).toBe('SUM([region]');
    expect(options().length).toBe(0);
  });

  it('marks formulas and types in the field list', () => {
    type('[');
    expect(options().length).toBe(5);
    expect(options()[3].textContent).toContain('fx margin');
    expect(options()[3].querySelector('eb-icon')).not.toBeNull();
  });

  it('suggests functions while typing a word, with signature help', () => {
    type('co');
    const labels = options().map((o) => o.querySelector('.s-label')!.textContent);
    expect(labels).toEqual(['COALESCE(a, b, …)', 'CONCAT(a, b, …)', 'COUNT([field]) or COUNT()', 'COUNT_DISTINCT(x)']);
    expect(options()[2].textContent).toContain('aggregate');
    expect(el.querySelector('.sig')!.textContent).toBe('COALESCE(a, b, …)');
    key('ArrowUp');
    expect(el.querySelector('.sig')!.textContent).toBe('COUNT_DISTINCT(x)');
    key('Tab');
    expect(host.value).toBe('COUNT_DISTINCT(');
  });

  it('accepts a suggestion with the mouse', () => {
    type('tod');
    const option = options()[0];
    option.dispatchEvent(new MouseEvent('mouseenter'));
    option.dispatchEvent(new MouseEvent('mousedown', { cancelable: true }));
    fixture.detectChanges();
    expect(host.value).toBe('TODAY()');
  });

  it('shows the signature of the call the caret is in', () => {
    type('ROUND([revenue], ', 17);
    expect(options().length).toBe(0);
    expect(el.querySelector('.sig')!.textContent).toBe('ROUND(x, digits)');
  });

  it('closes the list on Escape without closing the dialog around it', () => {
    type('su');
    const event = key('Escape');
    expect(event.defaultPrevented).toBeTrue();
    expect(options().length).toBe(0);
    type('sum');
    expect(options().length).toBe(1);
    area().dispatchEvent(new Event('blur'));
    fixture.detectChanges();
    expect(options().length).toBe(0);
  });

  it('lists every function on Ctrl+Space and ignores keys while closed', () => {
    type('1 + ');
    expect(key('ArrowDown').defaultPrevented).toBeFalse();
    key(' ', { ctrlKey: true });
    expect(options().length).toBeGreaterThan(20);
    key('Enter');
    expect(host.value).toBe('1 + IF(');
  });

  it('refreshes the context when the caret moves', () => {
    type('[rev] + ab');
    expect(options().length).toBe(1);
    area().setSelectionRange(2, 2);
    area().dispatchEvent(new KeyboardEvent('keyup', { key: 'ArrowLeft' }));
    fixture.detectChanges();
    expect(options()[0].textContent).toContain('Revenue');
    area().dispatchEvent(new KeyboardEvent('keyup', { key: 'a' }));
    area().dispatchEvent(new Event('click'));
    fixture.detectChanges();
    expect(options()[0].textContent).toContain('Revenue');
  });

  it('underlines the error span and lists the message with its place', () => {
    host.value = 'SUM([revenu])';
    host.errors.set([error('Unknown field revenu', 4, 8)]);
    fixture.detectChanges();
    const mark = el.querySelector('[data-test="formula-error-span"]')!;
    expect(mark.textContent).toBe('[revenu]');
    expect(mark.getAttribute('title')).toBe('Unknown field revenu');
    expect(el.querySelector('.editor')!.classList).toContain('has-error');
    expect(area().getAttribute('aria-invalid')).toBe('true');
    expect(el.querySelector('[data-test="formula-error"]')!.textContent).toContain('Unknown field revenu (at character 5)');
    expect(area().getAttribute('aria-describedby')).toContain('eb-formula-errors-');
  });

  it('gives a line and column in a multi-line formula, and nothing without a position', () => {
    host.value = 'SUM(\n  [x]\n)\n';
    host.errors.set([error('Unknown field x', 7, 3), error('Something else', null, null)]);
    fixture.detectChanges();
    const items = [...el.querySelectorAll('[data-test="formula-error"]')].map((e) => e.textContent!.trim());
    expect(items[0]).toContain('(line 2, column 3)');
    expect(items[1]).toBe('Something else');
    expect(el.querySelector('.backdrop')!.textContent).toContain('[x]');
  });

  it('shows no suggestions when disabled', () => {
    host.disabled.set(true);
    fixture.detectChanges();
    editor().refresh();
    expect(area().disabled).toBeTrue();
    expect(options().length).toBe(0);
  });

  it('keeps the overlay scrolled with the textarea and can take focus', () => {
    area().dispatchEvent(new Event('scroll'));
    editor().focus();
    expect(document.activeElement).toBe(area());
    editor().accept(99);
    expect(host.value).toBe('');
  });
});
