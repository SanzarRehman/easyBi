import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { GlossaryApi } from '@core/api/glossary-api.service';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { of, throwError } from 'rxjs';
import { TermChipsComponent, termChips } from './term-chips.component';
import { fakeAuth, mapping, termForObject } from './testing/glossary-fixtures';

describe('termChips', () => {
  it('keeps approved terms once, with the columns and fields they come through', () => {
    const chips = termChips([
      termForObject({ termId: 7, name: 'Net revenue' }),
      termForObject({ termId: 7, name: 'Net revenue', mapping: mapping({ targetType: 'COLUMN', label: 's.orders.net' }) }),
      termForObject({ termId: 7, name: 'Net revenue', mapping: mapping({ targetType: 'COLUMN', label: 's.orders.net' }) }),
      termForObject({ termId: 8, name: 'Amount', certified: false, mapping: mapping({ targetType: 'DATASET_FIELD', field: 'amount' }) }),
      termForObject({ termId: 9, name: 'Old', status: 'DEPRECATED' }),
      termForObject({ termId: 10, name: 'Draft', status: 'DRAFT' }),
    ]);
    expect(chips.map((c) => [c.termId, c.name, c.parts])).toEqual([
      [8, 'Amount', ['amount']],
      [7, 'Net revenue', ['net']],
    ]);
  });
});

describe('TermChipsComponent', () => {
  let fixture: ComponentFixture<TermChipsComponent>;
  let api: jasmine.SpyObj<GlossaryApi>;

  function render(roles: Role[]): HTMLElement {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: GlossaryApi, useValue: api }, { provide: AuthService, useValue: fakeAuth(roles) }],
    });
    fixture = TestBed.createComponent(TermChipsComponent);
    fixture.componentRef.setInput('type', 'TABLE');
    fixture.componentRef.setInput('targetId', 85);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  beforeEach(() => {
    api = jasmine.createSpyObj<GlossaryApi>('GlossaryApi', ['termsFor']);
    api.termsFor.and.returnValue(of([termForObject(), termForObject({ termId: 8, name: 'Order', certified: false, definition: 'A purchase.' })]));
  });

  it('shows a chip per approved term, linking to it, with the definition as a tooltip', fakeAsync(() => {
    const el = render(['ANALYST']);
    expect(api.termsFor).toHaveBeenCalledWith('TABLE', 85);
    const chips = Array.from(el.querySelectorAll<HTMLAnchorElement>('[data-test="term-chip"]'));
    expect(chips.map((c) => c.textContent!.trim())).toEqual(['Net revenue', 'Order']);
    expect(chips[0].getAttribute('href')).toBe('/glossary/terms/7');
    const tip = el.querySelector(`#${chips[1].getAttribute('aria-describedby')}`)!;
    expect(tip.getAttribute('role')).toBe('tooltip');
    expect(tip.textContent).toBe('A purchase.');
    expect(chips[0].querySelector('eb-icon')).not.toBeNull();
    expect(chips[1].querySelector('eb-icon')).toBeNull();
  }));

  it('is hidden for viewers, without asking the server', fakeAsync(() => {
    const el = render(['VIEWER']);
    expect(api.termsFor).not.toHaveBeenCalled();
    expect(el.querySelector('.terms')).toBeNull();
  }));

  it('is hidden on 403 and when nothing is mapped', fakeAsync(() => {
    api.termsFor.and.returnValue(throwError(() => new ApiError(403, 'Forbidden')));
    expect(render(['ANALYST']).querySelector('.terms')).toBeNull();
  }));

  it('is hidden when no approved term is mapped', fakeAsync(() => {
    api.termsFor.and.returnValue(of([termForObject({ status: 'IN_REVIEW' })]));
    expect(render(['DATA_STEWARD']).querySelector('.terms')).toBeNull();
  }));
});
