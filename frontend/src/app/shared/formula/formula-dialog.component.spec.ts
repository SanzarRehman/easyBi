import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { ApiFieldError } from '@core/api/models';
import { Observable, of } from 'rxjs';
import { FormulaCheck, FormulaDraft } from './formula-checks';
import { FormulaDialogComponent, FormulaDialogData, errorTarget } from './formula-dialog.component';

function err(patch: Partial<ApiFieldError>): ApiFieldError {
  return { code: 'X', message: 'Bad', path: null, field: null, position: null, length: null, ...patch };
}

const OK_ROW: FormulaCheck = { dataType: 'NUMBER', kind: 'ROW', errors: [], note: null };
const OK_AGG: FormulaCheck = { dataType: 'NUMBER', kind: 'AGGREGATE', errors: [], note: null };

describe('errorTarget', () => {
  it('routes errors to the control they belong to', () => {
    expect(errorTarget(err({ path: 'calculatedFields[0].name' }))).toBe('name');
    expect(errorTarget(err({ code: 'NAME_CONFLICT' }))).toBe('name');
    expect(errorTarget(err({ code: 'INVALID_NAME' }))).toBe('name');
    expect(errorTarget(err({ path: 'calculatedFields[0].role' }))).toBe('role');
    expect(errorTarget(err({ code: 'AGGREGATE_AS_DIMENSION' }))).toBe('role');
    expect(errorTarget(err({ path: 'calculatedFields[0].aggregation' }))).toBe('aggregation');
    expect(errorTarget(err({ code: 'INVALID_AGGREGATION' }))).toBe('aggregation');
    expect(errorTarget(err({ path: 'calculatedFields[0].expression' }))).toBe('formula');
    expect(errorTarget(err({}))).toBe('formula');
  });
});

describe('FormulaDialogComponent', () => {
  let fixture: ComponentFixture<FormulaDialogComponent>;
  let el: HTMLElement;
  let ref: { close: jasmine.Spy };
  let check: jasmine.Spy<(d: FormulaDraft) => Observable<FormulaCheck>>;

  function create(patch: Partial<FormulaDialogData> = {}, answer: FormulaCheck = OK_ROW): void {
    ref = { close: jasmine.createSpy('close') };
    check = jasmine.createSpy('check').and.callFake(() => of(answer));
    const data: FormulaDialogData = {
      mode: 'dataset',
      formula: null,
      takenNames: ['revenue', 'margin'],
      fields: [{ name: 'revenue', label: 'Revenue', dataType: 'NUMBER' }],
      check,
      ...patch,
    };
    TestBed.configureTestingModule({
      imports: [FormulaDialogComponent],
      providers: [
        { provide: DialogRef, useValue: ref },
        { provide: DIALOG_DATA, useValue: data },
      ],
    });
    fixture = TestBed.createComponent(FormulaDialogComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
  }

  const input = (id: string) => el.querySelector<HTMLInputElement>(`#${id}`)!;
  const save = () => el.querySelector<HTMLButtonElement>('[data-test="formula-save"]')!;
  const preview = () => el.querySelector('[data-test="formula-preview"]')!.textContent!.replace(/\s+/g, ' ').trim();

  function setInput(id: string, value: string): void {
    const i = input(id);
    i.value = value;
    i.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function select(id: string, value: string): void {
    const s = el.querySelector<HTMLSelectElement>(`#${id}`)!;
    s.value = value;
    s.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }

  function typeFormula(text: string): void {
    const area = el.querySelector<HTMLTextAreaElement>('#formula-expression')!;
    area.value = text;
    area.setSelectionRange(text.length, text.length);
    area.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  function settle(): void {
    tick(400);
    fixture.detectChanges();
  }

  it('derives the name from the label and checks the formula after a pause', fakeAsync(() => {
    create();
    expect(el.querySelector('h2')!.textContent).toBe('New calculated field');
    expect(preview()).toBe('Write a formula to check it.');
    setInput('formula-label', 'Revenue');
    expect(input('formula-name').value).toBe('revenue_2');
    typeFormula('[revenue] * 2');
    expect(preview()).toBe('Checking…');
    tick(200);
    typeFormula('[revenue] * 3');
    settle();
    expect(check).toHaveBeenCalledTimes(1);
    expect(check.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({ name: 'revenue_2', expression: '[revenue] * 3' }));
    expect(preview()).toContain('Number');
    expect(preview()).toContain('Row formula');
    expect(save().disabled).toBeFalse();
    expect(save().textContent!.trim()).toBe('Add');
  }));

  it('checks the name it is given', fakeAsync(() => {
    create();
    setInput('formula-label', 'Margin');
    setInput('formula-name', 'Bad Name');
    expect(el.querySelector('[data-test="formula-name-error"]')!.textContent).toContain('Start with a letter');
    setInput('formula-name', 'margin');
    expect(el.querySelector('[data-test="formula-name-error"]')!.textContent).toContain("'margin' is already used");
    setInput('formula-name', '');
    expect(el.querySelector('[data-test="formula-name-error"]')!.textContent).toContain('Give it a name.');
    // The label no longer drives the name once it was edited.
    setInput('formula-label', 'Something');
    expect(input('formula-name').value).toBe('');
    settle();
    expect(check).not.toHaveBeenCalled();
  }));

  it('underlines formula errors and routes the others to their control', fakeAsync(() => {
    create({}, {
      dataType: null,
      kind: null,
      note: null,
      errors: [
        err({ message: 'Unknown field revenu', path: 'calculatedFields[0].expression', position: 0, length: 8 }),
        err({ message: 'An aggregate cannot be a dimension', code: 'AGGREGATE_AS_DIMENSION' }),
        err({ message: 'Not this aggregation', code: 'INVALID_AGGREGATION' }),
        err({ message: 'Name clash', code: 'NAME_CONFLICT' }),
      ],
    });
    setInput('formula-label', 'Total');
    typeFormula('[revenu]');
    settle();
    expect(el.querySelector('[data-test="formula-error-span"]')!.textContent).toBe('[revenu]');
    expect(el.querySelectorAll('[data-test="formula-error"]').length).toBe(1);
    expect(el.querySelector('[data-test="formula-name-error"]')!.textContent).toContain('Name clash');
    const errors = [...el.querySelectorAll('.eb-field__error')].map((e) => e.textContent!.trim());
    expect(errors).toContain('An aggregate cannot be a dimension');
    expect(errors).toContain('Not this aggregation');
    expect(preview()).toContain('Fix the formula');
    expect(save().disabled).toBeTrue();
    fixture.componentInstance.submit();
    expect(ref.close).not.toHaveBeenCalled();
  }));

  it('explains an unchecked formula', fakeAsync(() => {
    create({}, { dataType: null, kind: null, errors: [], note: 'the dataset has no tables yet' });
    setInput('formula-label', 'Total');
    typeFormula('1');
    settle();
    expect(preview()).toContain('Not checked: the dataset has no tables yet');
  }));

  it('saves a dataset formula with description, role, aggregation and format', fakeAsync(() => {
    create();
    setInput('formula-label', ' Net ');
    typeFormula('[revenue] - 1');
    setInput('formula-description', ' After costs ');
    select('formula-role', 'MEASURE');
    select('formula-aggregation', 'AVG');
    select('formula-format', 'CURRENCY');
    settle();
    // Choices the user made survive a formula change; automatic ones stay automatic.
    typeFormula('[revenue] - 2');
    settle();
    save().click();
    expect(ref.close).toHaveBeenCalledWith({
      name: 'net',
      label: 'Net',
      description: 'After costs',
      expression: '[revenue] - 2',
      role: 'MEASURE',
      aggregation: 'AVG',
      format: 'CURRENCY',
    });
  }));

  it('resets role and aggregation to automatic when they were not chosen here', fakeAsync(() => {
    create({ formula: { name: 'net', label: 'Net', description: null, expression: 'SUM([revenue])', role: 'MEASURE', aggregation: 'SUM', format: null } }, OK_AGG);
    settle();
    expect(el.querySelector('h2')!.textContent).toBe('Edit calculated field');
    expect(input('formula-name').readOnly).toBeTrue();
    expect(el.querySelector<HTMLSelectElement>('#formula-aggregation')!.disabled).toBeTrue();
    expect(preview()).toContain('Aggregate');
    typeFormula('SUM([revenue]) * 2');
    settle();
    fixture.componentInstance.setName('other');
    save().click();
    expect(ref.close).toHaveBeenCalledWith(jasmine.objectContaining({ name: 'net', role: null, aggregation: null, expression: 'SUM([revenue]) * 2' }));
  }));

  it('keeps report formulas to label, name, formula and format', fakeAsync(() => {
    create({ mode: 'query' });
    expect(el.querySelector('h2')!.textContent).toBe('New formula for this report');
    expect(el.querySelector('#formula-role')).toBeNull();
    expect(el.querySelector('#formula-description')).toBeNull();
    setInput('formula-label', 'Share');
    typeFormula('SUM([revenue]) / 2');
    select('formula-format', 'PERCENT');
    settle();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(ref.close).toHaveBeenCalledWith({ name: 'share', label: 'Share', description: null, expression: 'SUM([revenue]) / 2', role: null, aggregation: null, format: 'PERCENT' });
  }));

  it('closes without a result on cancel', () => {
    create();
    [...el.querySelectorAll<HTMLButtonElement>('button')].find((b) => b.textContent!.trim() === 'Cancel')!.click();
    expect(ref.close).toHaveBeenCalledWith();
  });
});
