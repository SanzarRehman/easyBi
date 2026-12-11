import { TestBed } from '@angular/core/testing';
import { DescriptionComponent } from './description.component';

describe('DescriptionComponent', () => {
  function render(inputs: { comment?: string | null; ai?: string | null; status?: string | null; showEmpty?: boolean }): HTMLElement {
    const fixture = TestBed.createComponent(DescriptionComponent);
    Object.entries(inputs).forEach(([k, v]) => fixture.componentRef.setInput(k, v));
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('labels unreviewed AI text as a suggestion, next to the database comment', () => {
    const el = render({ comment: 'Runtime tasks', ai: 'Open user tasks', status: 'SUGGESTED' });
    expect(el.querySelector('.db')!.textContent).toContain('Runtime tasks');
    expect(el.querySelector('[data-test="ai-suggestion"]')).not.toBeNull();
    expect(el.querySelector('.ai-text')!.textContent).toContain('Open user tasks');
  });

  it('treats AI text with no known status as unreviewed', () => {
    const el = render({ ai: 'Open user tasks' });
    expect(el.querySelector('[data-test="ai-suggestion"]')).not.toBeNull();
  });

  it('marks approved AI text as reviewed', () => {
    const el = render({ ai: 'Open user tasks', status: 'APPROVED' });
    expect(el.querySelector('[data-test="ai-reviewed"]')).not.toBeNull();
    expect(el.querySelector('[data-test="ai-suggestion"]')).toBeNull();
  });

  it('never shows rejected AI text', () => {
    const el = render({ ai: 'Wrong guess', status: 'REJECTED', showEmpty: true });
    expect(el.textContent).not.toContain('Wrong guess');
    expect(el.textContent).toContain('No description');
  });
});
