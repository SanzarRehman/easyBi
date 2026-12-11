import { Component } from '@angular/core';
import { TestBed, fakeAsync, flush } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Role } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { MetadataShellComponent } from './metadata-shell.component';
import { saveWithLink } from './save-file';
import { MetadataIoMenuComponent } from './shortcut/metadata-io-menu.component';
import { fakeAuth } from './testing/metadata-fixtures';

@Component({ template: '' })
class BlankComponent {}

@Component({
  imports: [MetadataIoMenuComponent],
  template: `<eb-metadata-io-menu [artifact]="artifact" />`,
})
class MenuHostComponent {
  artifact: 'GLOSSARY' | 'RELATIONSHIPS' = 'GLOSSARY';
}

describe('Metadata import & export shell, menu and download', () => {
  function configure(roles: Role[]): void {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'metadata', component: MetadataShellComponent, children: [{ path: '**', component: BlankComponent }] },
          { path: '**', component: BlankComponent },
        ]),
        { provide: AuthService, useValue: fakeAuth(roles) },
      ],
    });
  }

  async function tabs(roles: Role[]): Promise<string[]> {
    configure(roles);
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/metadata/export');
    return Array.from((harness.routeNativeElement as HTMLElement).querySelectorAll('nav a')).map((a) => a.textContent!.trim());
  }

  it('shows Import and History tabs to stewards only', async () => {
    expect(await tabs(['ANALYST'])).toEqual(['Export']);
    TestBed.resetTestingModule();
    expect(await tabs(['DATA_STEWARD'])).toEqual(['Export', 'Import', 'History']);
  });

  function openMenu(roles: Role[], artifact: 'GLOSSARY' | 'RELATIONSHIPS' = 'GLOSSARY'): HTMLElement {
    configure(roles);
    const fixture = TestBed.createComponent(MenuHostComponent);
    fixture.componentInstance.artifact = artifact;
    fixture.detectChanges();
    const trigger = fixture.nativeElement.querySelector('[data-test="metadata-io-menu"]') as HTMLButtonElement | null;
    trigger?.click();
    fixture.detectChanges();
    return document.body;
  }
  const items = () => Array.from(document.querySelectorAll('.eb-menu [data-test^="mio-"]')).map((b) => b.getAttribute('data-test'));

  it('links readers to the export card and stewards to the import wizard and history', fakeAsync(() => {
    openMenu(['ANALYST']);
    expect(items()).toEqual(['mio-export']);
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    document.querySelector<HTMLButtonElement>('[data-test="mio-export"]')!.click();
    expect(navigate).toHaveBeenCalledWith(['/metadata', 'export'], { queryParams: { artifact: 'GLOSSARY' } });
    flush();
  }));

  it('gives stewards Import and History for relationships', fakeAsync(() => {
    openMenu(['DATA_STEWARD'], 'RELATIONSHIPS');
    expect(items()).toEqual(['mio-export', 'mio-import', 'mio-history']);
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    document.querySelector<HTMLButtonElement>('[data-test="mio-import"]')!.click();
    expect(navigate).toHaveBeenCalledWith(['/metadata', 'import'], { queryParams: { artifact: 'RELATIONSHIPS' } });
    flush();
  }));

  it('shows nothing to viewers', () => {
    configure(['VIEWER']);
    const fixture = TestBed.createComponent(MenuHostComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-test="metadata-io-menu"]')).toBeNull();
  });

  it('saves a blob through a temporary download link', fakeAsync(() => {
    const created = spyOn(URL, 'createObjectURL').and.returnValue('blob:test');
    const revoked = spyOn(URL, 'revokeObjectURL');
    const clicked = spyOn(HTMLAnchorElement.prototype, 'click');
    saveWithLink(new Blob(['x']), 'glossary.xlsx');
    expect(created).toHaveBeenCalled();
    const link = clicked.calls.mostRecent().object as HTMLAnchorElement;
    expect(link.download).toBe('glossary.xlsx');
    expect(link.href).toBe('blob:test');
    expect(link.isConnected).toBeFalse();
    flush();
    expect(revoked).toHaveBeenCalledWith('blob:test');
  }));
});
