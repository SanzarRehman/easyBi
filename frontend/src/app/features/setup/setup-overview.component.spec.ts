import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SetupOverview } from '@core/api/setup-models';
import { overview, schema } from './setup-fixtures';
import { SCHEMAS_PER_CARD, SetupOverviewComponent } from './setup-overview.component';

describe('SetupOverviewComponent', () => {
  let fixture: ComponentFixture<SetupOverviewComponent>;
  let el: HTMLElement;

  function render(o: SetupOverview): void {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    fixture = TestBed.createComponent(SetupOverviewComponent);
    fixture.componentRef.setInput('overview', o);
    fixture.detectChanges();
    el = fixture.nativeElement;
  }

  it('lists connections with their schemas, what needs work first', () => {
    render(overview());
    const cards = el.querySelectorAll('[data-test="setup-connection"]');
    expect(cards.length).toBe(2);
    expect(cards[0].textContent).toContain('Sales DB');
    expect(cards[0].textContent).toContain('1 of 2 schemas ready');
    const rows = cards[0].querySelectorAll<HTMLAnchorElement>('[data-test="setup-schema"]');
    expect(rows[0].textContent).toContain('sales');
    expect(rows[0].textContent).toContain('Next: Describe with AI');
    expect(rows[0].getAttribute('href')).toBe('/setup/4/9');
    expect(rows[1].textContent).toContain('Ready');
    expect(cards[0].querySelector('[data-test="setup-open"]')!.getAttribute('href')).toBe('/setup/4');
    expect(cards[1].querySelector('[data-test="no-schemas"]')!.textContent).toContain('No data imported yet');
    expect(el.querySelector('[data-test="ai-off"]')).toBeNull();
  });

  it('caps the schemas per card and shows connection problems', () => {
    const o = overview();
    o.connections[0].schemas = Array.from({ length: SCHEMAS_PER_CARD + 2 }, (_, i) => schema({ id: 100 + i, name: `s${i}` }));
    o.connections[0].connection = { ...o.connections[0].connection, status: 'DISABLED' };
    o.connections[1].connection = { ...o.connections[1].connection, imported: false, category: 'ONLINE', status: 'ERROR' };
    render(o);
    expect(el.querySelectorAll('[data-test="setup-connection"]')[0].querySelectorAll('[data-test="setup-schema"]').length).toBe(SCHEMAS_PER_CARD);
    expect(el.textContent).toContain('and 2 more');
    expect(el.textContent).toContain('Disabled');
    expect(el.textContent).toContain('Error');
    expect(el.textContent).toContain('Not scanned yet');
  });

  it('says when the metadata AI is off, with the settings link for platform admins', () => {
    render(overview({ ai: { describe: false, ask: true } }));
    expect(el.querySelector('[data-test="ai-off"] a')!.getAttribute('href')).toBe('/admin/ai-settings');
    render(overview({ ai: { describe: false, ask: true }, permissions: { canManage: false, canConfigureAi: false } }));
    expect(el.querySelector('[data-test="ai-off"] a')).toBeNull();
    expect(el.querySelector('[data-test="ai-off"]')!.textContent).toContain('platform administrator');
  });

  it('without connections: Get data for admins, a note for stewards', () => {
    render(overview({ connections: [] }));
    expect(el.textContent).toContain('No connections yet');
    expect(el.querySelector('a[href="/data/get"]')).not.toBeNull();
    render(overview({ connections: [], permissions: { canManage: false, canConfigureAi: false } }));
    expect(el.textContent).toContain('Ask an administrator');
    expect(el.querySelector('a[href="/data/get"]')).toBeNull();
  });
});
