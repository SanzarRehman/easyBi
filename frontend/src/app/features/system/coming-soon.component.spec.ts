import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ComingSoonComponent } from './coming-soon.component';

describe('ComingSoonComponent', () => {
  function render(inputs: Record<string, string> = {}): HTMLElement {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(ComingSoonComponent);
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('renders the title, text and icon from route data', () => {
    const el = render({ title: 'Feed', text: 'What changed in your data', icon: 'activity' });
    expect(el.querySelector('h1')!.textContent).toBe('Feed');
    expect(el.querySelector('p')!.textContent).toBe('What changed in your data');
    expect(el.querySelector('.eb-badge')!.textContent).toContain('Coming soon');
    expect(el.querySelector('eb-icon')).not.toBeNull();
  });

  it('has defaults and links back to Home and the Library', () => {
    const el = render();
    expect(el.querySelector('h1')!.textContent).toBe('Coming soon');
    const links = Array.from(el.querySelectorAll('a')).map((a) => a.getAttribute('href'));
    expect(links).toEqual(['/', '/library']);
  });
});
