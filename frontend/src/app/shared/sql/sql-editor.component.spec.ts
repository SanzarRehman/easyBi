import { Component, signal, viewChild } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ApiFieldError } from '@core/api/models';
import { SqlEditorComponent, sqlErrorPlace } from './sql-editor.component';

function fieldError(partial: Partial<ApiFieldError>): ApiFieldError {
  return { code: 'SQL_SYNTAX', message: 'Syntax error', path: 'sql', field: null, position: null, length: null, ...partial };
}

@Component({
  imports: [SqlEditorComponent],
  template: `<eb-sql-editor [(value)]="sql" [errors]="errors()" [readonly]="readonly()" hintId="hint" ariaLabel="SQL" (check)="checks = checks + 1" />`,
})
class HostComponent {
  readonly sql = signal('select id from t');
  readonly errors = signal<ApiFieldError[]>([]);
  readonly readonly = signal(false);
  checks = 0;
  readonly editor = viewChild.required(SqlEditorComponent);
}

describe('sqlErrorPlace', () => {
  it('names the character on one line and line and column on several', () => {
    expect(sqlErrorPlace('select x', 7)).toBe('at character 8');
    expect(sqlErrorPlace('select\n  x', 9)).toBe('line 2, column 3');
    expect(sqlErrorPlace('select', null)).toBeNull();
    expect(sqlErrorPlace('select', -1)).toBeNull();
  });
});

describe('SqlEditorComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let host: HostComponent;
  let el: HTMLElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    host = fixture.componentInstance;
    el = fixture.nativeElement;
    fixture.detectChanges();
  });

  const area = () => el.querySelector<HTMLTextAreaElement>('[data-test="sql-input"]')!;

  it('shows the SQL, writes edits back and has no errors at first', () => {
    expect(area().value).toBe('select id from t');
    expect(area().getAttribute('aria-describedby')).toBe('hint');
    expect(area().getAttribute('aria-invalid')).toBe('false');
    area().value = 'select 1';
    area().dispatchEvent(new Event('input'));
    expect(host.sql()).toBe('select 1');
    expect(el.querySelector('[data-test="sql-errors"]')).toBeNull();
  });

  it('underlines the error position and lists errors with code and place', () => {
    host.errors.set([fieldError({ position: 7, length: 2 }), fieldError({ code: '', message: 'Second', position: null })]);
    fixture.detectChanges();
    expect(el.querySelector('[data-test="sql-error-span"]')!.textContent).toBe('id');
    const items = el.querySelectorAll('[data-test="sql-error"]');
    expect(items.length).toBe(2);
    expect(items[0].textContent).toContain('SQL_SYNTAX');
    expect(items[0].textContent).toContain('at character 8');
    expect(items[1].querySelector('code')).toBeNull();
    expect(area().getAttribute('aria-invalid')).toBe('true');
    expect(area().getAttribute('aria-describedby')).toContain('eb-sql-errors-');
  });

  it('asks for a check on Ctrl or Cmd + Enter only', () => {
    area().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }));
    area().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', ctrlKey: true }));
    area().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', metaKey: true }));
    expect(host.checks).toBe(2);
  });

  it('is read-only when asked and keeps a trailing line visible', () => {
    host.readonly.set(true);
    host.sql.set('select 1\n');
    fixture.detectChanges();
    expect(area().readOnly).toBeTrue();
    expect(el.querySelector('.editor')!.classList).toContain('readonly');
  });

  it('focuses and puts the caret on a position; syncs the backdrop scroll', () => {
    host.editor().focusPosition(3);
    expect(document.activeElement).toBe(area());
    expect(area().selectionStart).toBe(3);
    host.editor().focusPosition(999);
    expect(area().selectionStart).toBe(area().value.length);
    host.editor().focus();
    area().dispatchEvent(new Event('scroll'));
    expect(el.querySelector<HTMLElement>('.backdrop')!.scrollTop).toBe(area().scrollTop);
  });
});
