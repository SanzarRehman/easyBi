import { TestBed } from '@angular/core/testing';
import { LogoComponent } from './logo.component';

describe('LogoComponent', () => {
  function render(inputs: Record<string, unknown> = {}): HTMLElement {
    const fixture = TestBed.createComponent(LogoComponent);
    for (const [k, v] of Object.entries(inputs)) fixture.componentRef.setInput(k, v);
    fixture.detectChanges();
    return fixture.nativeElement;
  }

  it('is an image named EasyBI showing the mark only by default', () => {
    const el = render();
    expect(el.getAttribute('role')).toBe('img');
    expect(el.getAttribute('aria-label')).toBe('EasyBI');
    expect(el.getAttribute('aria-hidden')).toBeNull();
    expect(el.querySelector('svg.mark')!.getAttribute('width')).toBe('32');
    expect(el.querySelector('.word')).toBeNull();
    expect(el.classList).not.toContain('is-wordmark');
  });

  it('shows the wordmark at the given size', () => {
    const el = render({ variant: 'wordmark', size: 40 });
    expect(el.classList).toContain('is-wordmark');
    expect(el.querySelector('.word')!.textContent!.replace(/\s/g, '')).toBe('EasyBI');
    expect((el.querySelector('.word') as HTMLElement).style.fontSize).toBe('25px');
    expect(el.querySelector('svg')!.getAttribute('height')).toBe('40');
  });

  it('is hidden from assistive technology when decorative', () => {
    const el = render({ decorative: true });
    expect(el.getAttribute('role')).toBeNull();
    expect(el.getAttribute('aria-label')).toBeNull();
    expect(el.getAttribute('aria-hidden')).toBe('true');
  });

  it('uses gradient ids unique to each instance', () => {
    const ids = (el: HTMLElement) => Array.from(el.querySelectorAll('linearGradient')).map((g) => g.id);
    const a = ids(render());
    const b = ids(render());
    expect(a.length).toBe(2);
    expect(a.some((id) => b.includes(id))).toBeFalse();
    const first = render();
    const fillId = first.querySelector('linearGradient')!.id;
    expect(first.querySelector('rect')!.getAttribute('fill')).toBe(`url(#${fillId})`);
  });
});
