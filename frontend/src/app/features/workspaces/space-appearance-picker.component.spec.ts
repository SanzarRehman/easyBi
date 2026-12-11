import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { SpaceAppearance, SpaceColor, SpaceIcon } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { ApiError } from '@core/http/api-error';
import { Observable, of, throwError } from 'rxjs';
import { SpaceAppearancePickerComponent } from './space-appearance-picker.component';

@Component({
  imports: [SpaceAppearancePickerComponent],
  template: `<eb-space-appearance-picker idPrefix="t" [(color)]="color" [(icon)]="icon" [previewName]="name()" />`,
})
class HostComponent {
  readonly color = signal<SpaceColor | null>(null);
  readonly icon = signal<SpaceIcon | null>(null);
  readonly name = signal('');
}

describe('SpaceAppearancePickerComponent', () => {
  async function render(appearance: Observable<SpaceAppearance>) {
    TestBed.configureTestingModule({ providers: [{ provide: WorkspaceApi, useValue: { appearance: () => appearance } }] });
    const fixture = TestBed.createComponent(HostComponent);
    await stable(fixture);
    return { fixture, host: fixture.componentInstance, el: fixture.nativeElement as HTMLElement };
  }

  async function stable(fixture: { detectChanges(): void; whenStable(): Promise<unknown> }): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  const radios = (el: HTMLElement, group: 'color' | 'icon') => Array.from(el.querySelectorAll<HTMLInputElement>(`input[name="t-${group}"]`));
  const labelOf = (input: HTMLInputElement) => input.parentElement!.textContent!.trim();
  const legends = (el: HTMLElement) => Array.from(el.querySelectorAll('legend')).map((l) => l.textContent!.trim());

  it('offers the server options plus Default, as labelled radio groups', async () => {
    const { el } = await render(of({ colors: ['BLUE', 'RED'], icons: ['CHART'] }));
    expect(legends(el)).toEqual(['Color (optional)', 'Icon (optional)']);
    expect(radios(el, 'color').map(labelOf)).toEqual(['Default', 'Blue', 'Red']);
    expect(radios(el, 'icon').map(labelOf)).toEqual(['Default', 'Chart']);
    expect(radios(el, 'color')[0].checked).toBeTrue();
    expect(radios(el, 'icon')[0].checked).toBeTrue();
  });

  it('falls back to every option when the list cannot be loaded', async () => {
    const { el } = await render(throwError(() => new ApiError(500, 'boom')));
    expect(radios(el, 'color').length).toBe(9);
    expect(radios(el, 'icon').length).toBe(13);
  });

  it('writes the choice back and updates the preview', async () => {
    const { fixture, host, el } = await render(of({ colors: ['BLUE', 'RED'], icons: ['CHART', 'ROCKET'] }));
    host.name.set('Finance');
    radios(el, 'color')[2].click();
    radios(el, 'icon')[2].click();
    fixture.detectChanges();
    expect(host.color()).toBe('RED');
    expect(host.icon()).toBe('ROCKET');
    const preview = el.querySelector<HTMLElement>('.preview')!;
    expect(preview.textContent).toContain('Finance');
    expect(preview.style.background).toContain('linear-gradient');

    radios(el, 'color')[0].click();
    fixture.detectChanges();
    expect(host.color()).toBeNull();
  });

  it('shows the current values as checked', async () => {
    TestBed.configureTestingModule({ providers: [{ provide: WorkspaceApi, useValue: { appearance: () => of({ colors: ['BLUE', 'RED'], icons: ['CHART'] }) } }] });
    const fixture = TestBed.createComponent(HostComponent);
    fixture.componentInstance.color.set('RED');
    fixture.componentInstance.icon.set('CHART');
    await stable(fixture);
    const el = fixture.nativeElement as HTMLElement;
    expect(radios(el, 'color').find((r) => r.checked)!.value).toBe('RED');
    expect(radios(el, 'icon').find((r) => r.checked)!.value).toBe('CHART');
  });
});
