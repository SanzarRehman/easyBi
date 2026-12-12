import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CatalogApi } from '@core/api/catalog-api.service';
import { MetadataIoApi } from '@core/api/metadata-io-api.service';
import { DownloadedFile } from '@core/api/metadata-io-models';
import { Role, SchemaView, WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { AuthService } from '@core/auth/auth.service';
import { ApiError } from '@core/http/api-error';
import { ToastService } from '@core/notify/toast.service';
import { Observable, of, throwError } from 'rxjs';
import { SAVE_FILE } from '../save-file';
import { fakeAuth } from '../testing/metadata-fixtures';
import { workspaceKey } from './bundle-export.component';
import { connectionOptions } from './connection-scope.component';
import { ExportPageComponent } from './export-page.component';

const SCHEMAS: SchemaView[] = [
  { id: 1, name: 'sales', comment: null, tables: 4, views: 0, connectionId: 7, connectionName: 'Sales DB', connectionKey: 'sales_db' },
  { id: 2, name: 'public', comment: null, tables: 2, views: 1, connectionId: 7, connectionName: 'Sales DB', connectionKey: 'sales_db' },
  { id: 3, name: 'hr', comment: null, tables: 1, views: 0, connectionId: 9, connectionName: 'Analytics' },
  { id: 4, name: 'orphan', comment: null, tables: 1, views: 0, connectionId: null },
];

function space(id: number, name: string, key?: string): WorkspaceView {
  return { id, name, key, description: null, createdBy: 'bi.admin', createdAt: '2026-01-01T00:00:00Z', myRole: 'ADMIN', memberCount: 1 };
}

const file = (fileName: string): Observable<DownloadedFile> => of({ blob: new Blob(['x']), fileName });

describe('ExportPageComponent', () => {
  let fixture: ComponentFixture<ExportPageComponent>;
  let el: HTMLElement;
  let api: jasmine.SpyObj<MetadataIoApi>;
  let catalog: jasmine.SpyObj<CatalogApi>;
  let save: jasmine.Spy;
  let toast: jasmine.SpyObj<ToastService>;

  beforeEach(() => {
    api = jasmine.createSpyObj<MetadataIoApi>('MetadataIoApi', ['exportGlossary', 'exportCatalog', 'exportRelationships', 'exportKnowledge', 'exportBundle']);
    api.exportGlossary.and.callFake((format) => file(`glossary.${format}`));
    api.exportCatalog.and.returnValue(file('catalog-sales_db.xlsx'));
    api.exportRelationships.and.returnValue(file('relationships.csv'));
    api.exportBundle.and.returnValue(file('easybi-bundle.json'));
    api.exportKnowledge.and.returnValue(file('easybi-knowledge-sales_db.json'));
    catalog = jasmine.createSpyObj<CatalogApi>('CatalogApi', ['schemas']);
    catalog.schemas.and.returnValue(of(SCHEMAS));
    save = jasmine.createSpy('save');
    toast = jasmine.createSpyObj<ToastService>('ToastService', ['success', 'error']);
  });

  function render(roles: Role[], artifact: string | null = null): void {
    const workspaces = jasmine.createSpyObj<WorkspaceApi>('WorkspaceApi', ['list']);
    workspaces.list.and.returnValue(of([space(1, 'Sales Team', 'sales_team'), space(2, 'Renamed', 'finance'), space(3, 'No key yet')]));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: MetadataIoApi, useValue: api },
        { provide: CatalogApi, useValue: catalog },
        { provide: WorkspaceApi, useValue: workspaces },
        { provide: AuthService, useValue: fakeAuth(roles) },
        { provide: ToastService, useValue: toast },
        { provide: SAVE_FILE, useValue: save },
      ],
    });
    fixture = TestBed.createComponent(ExportPageComponent);
    fixture.componentRef.setInput('artifact', artifact);
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    el = fixture.nativeElement;
  }
  const q = <T extends HTMLElement = HTMLElement>(sel: string) => el.querySelector<T>(sel)!;
  const card = (a: string) => q(`[data-test="export-card-${a}"]`);
  function select(sel: string, value: string): void {
    const s = q<HTMLSelectElement>(sel);
    s.value = value;
    s.dispatchEvent(new Event('change'));
    fixture.detectChanges();
  }
  function click(test: string): void {
    q<HTMLButtonElement>(`[data-test="${test}"]`).click();
    fixture.detectChanges();
  }

  it('groups catalog schemas by connection', () => {
    expect(connectionOptions(SCHEMAS)).toEqual([
      { id: 9, name: 'Analytics', key: null, schemas: ['hr'] },
      { id: 7, name: 'Sales DB', key: 'sales_db', schemas: ['public', 'sales'] },
    ]);
    expect(connectionOptions([{ ...SCHEMAS[0], connectionName: null }])[0].name).toBe('Connection 7');
    expect(workspaceKey(space(1, 'Sales Team', 'sales_team'))).toBe('sales_team');
    expect(workspaceKey(space(1, 'Sales Team'))).toBeNull();
  });

  it('downloads the glossary as XLSX or CSV with the server file name', fakeAsync(() => {
    render(['ANALYST']);
    click('export-glossary');
    expect(api.exportGlossary).toHaveBeenCalledWith('xlsx');
    expect(save).toHaveBeenCalledWith(jasmine.any(Blob), 'glossary.xlsx');
    expect(toast.success).toHaveBeenCalledWith('Downloaded glossary.xlsx');
    click('glossary-csv');
    click('export-glossary');
    expect(api.exportGlossary).toHaveBeenCalledWith('csv');
    expect(save).toHaveBeenCalledWith(jasmine.any(Blob), 'glossary.csv');
    click('glossary-xlsx');
    click('export-glossary');
    expect(api.exportGlossary.calls.mostRecent().args).toEqual(['xlsx']);
  }));

  it('exports catalog annotations of one connection by its key, optionally one schema', fakeAsync(() => {
    render(['ANALYST']);
    const button = q<HTMLButtonElement>('[data-test="export-catalog"]');
    expect(button.disabled).toBeTrue();
    select('#catalog-connection', '7');
    expect(Array.from(q<HTMLSelectElement>('#catalog-schema').options).map((o) => o.text)).toEqual(['All schemas', 'public', 'sales']);
    select('#catalog-schema', 'sales');
    click('export-catalog');
    expect(api.exportCatalog).toHaveBeenCalledWith('sales_db', 'sales');
    expect(save).toHaveBeenCalledWith(jasmine.any(Blob), 'catalog-sales_db.xlsx');
    select('#catalog-schema', '');
    click('export-catalog');
    expect(api.exportCatalog).toHaveBeenCalledWith('sales_db', null);

    select('#catalog-connection', '9');
    click('export-catalog');
    expect(card('CATALOG').querySelector('[data-test="export-error"]')!.textContent).toContain('has no catalog to export yet');
    select('#catalog-connection', '');
    fixture.componentInstance.exportCatalog();
    fixture.detectChanges();
    expect(card('CATALOG').querySelector('[data-test="export-error"]')!.textContent).toContain('Choose a connection');
  }));

  it('exports a knowledge pack of one connection for stewards only', fakeAsync(() => {
    render(['DATA_STEWARD']);
    expect(q<HTMLButtonElement>('[data-test="export-knowledge"]').disabled).toBeTrue();
    fixture.componentInstance.exportKnowledge();
    fixture.detectChanges();
    expect(card('KNOWLEDGE').querySelector('[data-test="export-error"]')!.textContent).toContain('Choose a connection');
    select('#knowledge-connection', '7');
    select('#knowledge-schema', 'sales');
    click('export-knowledge');
    expect(api.exportKnowledge).toHaveBeenCalledWith('sales_db', 'sales');
    expect(save).toHaveBeenCalledWith(jasmine.any(Blob), 'easybi-knowledge-sales_db.json');
    expect(card('KNOWLEDGE').querySelector('[data-test="knowledge-stewards-only"]')).toBeNull();
  }));

  it('tells analysts who can export knowledge packs', fakeAsync(() => {
    render(['ANALYST']);
    expect(card('KNOWLEDGE').querySelector('[data-test="knowledge-stewards-only"]')).not.toBeNull();
    expect(card('KNOWLEDGE').querySelector('[data-test="export-knowledge"]')).toBeNull();
    expect(card('KNOWLEDGE').querySelector('#knowledge-connection')).toBeNull();
  }));

  it('exports relationships of every connection or one, by state', fakeAsync(() => {
    render(['ANALYST']);
    click('export-relationships');
    expect(api.exportRelationships).toHaveBeenCalledWith({ connection: null, schema: null, state: 'VERIFIED' });
    select('#rel-connection', '7');
    select('#rel-schema', 'public');
    select('#rel-state', 'ALL');
    click('export-relationships');
    expect(api.exportRelationships).toHaveBeenCalledWith({ connection: 'sales_db', schema: 'public', state: 'ALL' });
    select('#rel-state', 'nonsense');
    expect((fixture.componentInstance as unknown as { relState: () => string }).relState()).toBe('VERIFIED');
  }));

  it('shows a refused or too large export on its card', fakeAsync(() => {
    render(['ANALYST']);
    api.exportRelationships.and.returnValue(throwError(() => new ApiError(400, 'The export would have 200000 rows', { detail: 'The export would have 200000 rows' })));
    click('export-relationships');
    expect(card('RELATIONSHIPS').querySelector('[role="alert"]')!.textContent).toContain('200000 rows');
    expect(save).not.toHaveBeenCalled();
    api.exportGlossary.and.returnValue(throwError(() => new ApiError(403, 'Forbidden')));
    click('export-glossary');
    expect(card('GLOSSARY').querySelector('[role="alert"]')!.textContent).toContain('You do not have permission to export this.');
    api.exportGlossary.and.returnValue(file('glossary.xlsx'));
    click('export-glossary');
    expect(card('GLOSSARY').querySelector('[role="alert"]')).toBeNull();
  }));

  it('offers the access section of a bundle only to platform and data admins, custom SQL also to BI developers', fakeAsync(() => {
    render(['DATA_STEWARD']);
    expect(card('BUNDLE').querySelector('[data-test="section-ACCESS"]')).toBeNull();
    expect(card('BUNDLE').querySelector('[data-test="section-VIRTUAL_TABLES"]')).toBeNull();
    expect(card('BUNDLE').textContent).toContain('Only platform administrators can import a bundle.');
    click('export-bundle');
    expect(api.exportBundle).toHaveBeenCalledWith({ sections: ['GLOSSARY', 'WORKSPACES', 'DATASETS', 'REPORTS', 'DASHBOARDS'], workspaces: [], includeMembers: false });
    TestBed.resetTestingModule();
    render(['DATA_ADMIN']);
    expect(card('BUNDLE').querySelector('[data-test="section-ACCESS"]')).not.toBeNull();
    expect(card('BUNDLE').querySelector('[data-test="section-VIRTUAL_TABLES"]')!.parentElement!.textContent).toContain('Custom SQL tables');
    TestBed.resetTestingModule();
    render(['BI_DEVELOPER']);
    expect(card('BUNDLE').querySelector('[data-test="section-ACCESS"]')).toBeNull();
    click('export-bundle');
    expect(api.exportBundle.calls.mostRecent().args[0].sections).toEqual(['GLOSSARY', 'VIRTUAL_TABLES', 'WORKSPACES', 'DATASETS', 'REPORTS', 'DASHBOARDS']);
  }));

  it('exports a bundle of chosen sections and spaces, with members', fakeAsync(() => {
    render(['PLATFORM_ADMIN']);
    expect(card('BUNDLE').textContent).not.toContain('Only platform administrators');
    for (const s of ['GLOSSARY', 'VIRTUAL_TABLES', 'DATASETS', 'REPORTS', 'DASHBOARDS', 'ACCESS']) click(`section-${s}`);
    click('pick-spaces');
    expect(card('BUNDLE').textContent).toContain('sales_team');
    expect(card('BUNDLE').textContent).toContain('finance');
    expect(card('BUNDLE').textContent).not.toContain('No key yet');
    const button = q<HTMLButtonElement>('[data-test="export-bundle"]');
    expect(button.disabled).toBeTrue();
    expect(card('BUNDLE').querySelector('[role="alert"]')!.textContent).toContain('Choose at least one space');
    const boxes = card('BUNDLE').querySelectorAll<HTMLInputElement>('[aria-label="Spaces to export"] input');
    boxes[0].click();
    boxes[1].click();
    boxes[1].click();
    const keys = q<HTMLInputElement>('#bundle-keys');
    keys.value = 'ops, sales_team';
    keys.dispatchEvent(new Event('input'));
    click('bundle-members');
    click('export-bundle');
    expect(api.exportBundle).toHaveBeenCalledWith({ sections: ['WORKSPACES'], workspaces: ['sales_team', 'ops'], includeMembers: true });
    expect(save).toHaveBeenCalledWith(jasmine.any(Blob), 'easybi-bundle.json');

    click('section-WORKSPACES');
    expect(card('BUNDLE').querySelector('[role="alert"]')!.textContent).toContain('Choose at least one section');
    click('section-WORKSPACES');
    (card('BUNDLE').querySelectorAll<HTMLInputElement>('input[name="bundle-spaces"]')[0]).click();
    fixture.detectChanges();
    click('export-bundle');
    expect(api.exportBundle.calls.mostRecent().args[0].workspaces).toEqual([]);
  }));

  it('marks and focuses the card named by ?artifact=', fakeAsync(() => {
    render(['ANALYST'], 'RELATIONSHIPS');
    flush();
    expect(card('RELATIONSHIPS').classList).toContain('is-target');
    expect(card('GLOSSARY').classList).not.toContain('is-target');
    expect(document.activeElement).toBe(card('RELATIONSHIPS'));
  }));

  it('shows load errors with a retry', fakeAsync(() => {
    catalog.schemas.and.returnValue(throwError(() => new ApiError(500, 'Down')));
    render(['ANALYST']);
    expect(card('CATALOG').textContent).toContain('Could not load the connections');
  }));
});
