import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { TabItem, TabsComponent } from './tabs.component';

@Component({
  imports: [TabsComponent],
  template: `<eb-tabs [tabs]="tabs" [(selected)]="selected" idPrefix="t" />`,
})
class HostComponent {
  tabs: TabItem[] = [
    { id: 'a', label: 'Alpha', count: 3 },
    { id: 'b', label: 'Beta' },
    { id: 'c', label: 'Gamma' },
  ];
  selected = signal('a');
}

describe('TabsComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  const tabs = () => Array.from(fixture.nativeElement.querySelectorAll('[role="tab"]')) as HTMLButtonElement[];

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
  });

  it('renders an ARIA tab list with one tabbable tab', () => {
    expect(tabs().map((t) => t.getAttribute('aria-selected'))).toEqual(['true', 'false', 'false']);
    expect(tabs().map((t) => t.tabIndex)).toEqual([0, -1, -1]);
    expect(tabs()[0].getAttribute('aria-controls')).toBe('t-panel-a');
    expect(tabs()[0].textContent).toContain('3');
  });

  it('selects on click', () => {
    tabs()[1].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selected()).toBe('b');
  });

  it('moves with arrow keys, Home and End, wrapping around', () => {
    const list = fixture.nativeElement.querySelector('[role="tablist"]') as HTMLElement;
    const press = (key: string) => {
      list.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }));
      fixture.detectChanges();
      return fixture.componentInstance.selected();
    };
    expect(press('ArrowLeft')).toBe('c');
    expect(press('ArrowRight')).toBe('a');
    expect(press('End')).toBe('c');
    expect(press('Home')).toBe('a');
    expect(press('x')).toBe('a');
    expect(document.activeElement).toBe(tabs()[0]);
  });
});
