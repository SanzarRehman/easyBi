import { ComponentFixture, TestBed } from '@angular/core/testing';
import { DomainView } from '@core/api/glossary-models';
import { DOMAINS } from '../testing/glossary-fixtures';
import { DomainTreeComponent } from './domain-tree.component';

describe('DomainTreeComponent', () => {
  let fixture: ComponentFixture<DomainTreeComponent>;
  let el: HTMLElement;
  let events: string[];

  function render(canManage: boolean, selected: number | null = null, domains: DomainView[] = DOMAINS): void {
    fixture = TestBed.createComponent(DomainTreeComponent);
    fixture.componentRef.setInput('domains', domains);
    fixture.componentRef.setInput('selected', selected);
    fixture.componentRef.setInput('canManage', canManage);
    events = [];
    const c = fixture.componentInstance;
    c.select.subscribe((id) => events.push(`select:${id}`));
    c.create.subscribe((id) => events.push(`create:${id}`));
    c.rename.subscribe((d) => events.push(`rename:${d.id}`));
    c.move.subscribe((d) => events.push(`move:${d.id}`));
    c.remove.subscribe((d) => events.push(`remove:${d.id}`));
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  const domainButtons = () => Array.from(el.querySelectorAll<HTMLButtonElement>('[data-test="domain"]'));

  it('nests domains with totals that include sub-domains and marks the current one', () => {
    render(false, 2);
    expect(domainButtons().map((b) => [b.querySelector('.name')!.textContent, b.querySelector('.count')!.textContent])).toEqual([
      ['Finance', '5'],
      ['Revenue', '3'],
      ['Operations', '0'],
    ]);
    expect(domainButtons()[1].getAttribute('aria-current')).toBe('true');
    expect(el.querySelector('[data-test="new-domain"]')).toBeNull();
    expect(el.querySelector('[data-test="domain-menu"]')).toBeNull();
  });

  it('selects a domain or all terms', () => {
    render(false);
    expect(el.querySelector('.pick')!.getAttribute('aria-current')).toBe('true');
    domainButtons()[0].click();
    (el.querySelector('.pick') as HTMLButtonElement).click();
    expect(events).toEqual(['select:1', 'select:null']);
  });

  it('gives stewards a new-domain button and a menu per domain', () => {
    render(true);
    el.querySelector<HTMLButtonElement>('[data-test="new-domain"]')!.click();
    const trigger = el.querySelectorAll<HTMLButtonElement>('[data-test="domain-menu"]')[1];
    expect(trigger.getAttribute('aria-label')).toBe('Actions for domain Revenue');
    for (const label of ['New sub-domain', 'Rename', 'Move', 'Delete']) {
      trigger.click();
      fixture.detectChanges();
      const item = Array.from(document.querySelectorAll<HTMLButtonElement>('.eb-menu__item')).find((b) => b.textContent!.includes(label))!;
      item.click();
      fixture.detectChanges();
    }
    expect(events).toEqual(['create:null', 'create:2', 'rename:2', 'move:2', 'remove:2']);
  });

  it('explains an empty list', () => {
    render(true, null, []);
    expect(el.textContent).toContain('No domains yet. Group terms by business area.');
  });
});
