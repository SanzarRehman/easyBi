import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed, fakeAsync, flush } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AiStatusService } from '@core/ai/ai-status.service';
import { fakeAiStatus } from '@core/ai/testing/fake-ai-status';
import { CatalogApi } from '@core/api/catalog-api.service';
import { GraphApi, ProfileApi } from '@core/api/graph-api.service';
import { Role, TableDetail } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { VirtualTableApi } from '@core/api/virtual-table-api.service';
import { virtualTable } from '@features/virtual-tables/testing/virtual-fixtures';
import { ECHARTS, impact, lineage, tableProfile } from '@features/graph/testing/graph-fixtures';
import { shellAuth } from '@layout/testing/shell-fakes';
import { of } from 'rxjs';
import { SchemaCache } from '../schema-cache.service';
import { TableDetailComponent } from './table-detail.component';

const DETAIL: TableDetail = {
  table: { id: 21, schema: 'bpa_final_1', name: 'act_business_calendar', objectType: 'TABLE', comment: null, aiDescription: null, rowEstimate: 5, columnCount: 1 },
  canonicalId: 'primary/bpa_final_1/act_business_calendar',
  status: 'ACTIVE',
  viewDefinition: null,
  sizeBytes: 8192,
  aiStatus: null,
  discoveredAt: null,
  updatedAt: null,
  lastScannedAt: null,
  columns: [{ id: 300, name: 'timezone', ordinal: 1, dataType: 'varchar', nullable: true, defaultValue: null, comment: null, aiDescription: null, primaryKey: false, foreignKey: false }],
  constraints: [],
  indexes: [],
  referencedBy: [],
};

/** The wave 6 tabs of the table page: Lineage for every catalog reader, Profile only for stewards and admins. */
describe('TableDetailComponent graph tabs', () => {
  let fixture: ComponentFixture<TableDetailComponent>;
  let el: HTMLElement;
  let detail: TableDetail;
  let virtualList: jasmine.Spy;

  beforeEach(() => {
    detail = DETAIL;
    virtualList = jasmine.createSpy('list').and.returnValue(of([virtualTable({ id: 4, catalogTableId: 99 }), virtualTable({ id: 5, catalogTableId: 21 })]));
  });

  function render(roles: Role[], tab?: string): void {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        ECHARTS,
        { provide: CatalogApi, useValue: { table: () => of(detail) } },
        { provide: VirtualTableApi, useValue: { list: virtualList } },
        { provide: SchemaCache, useValue: { schemas: () => of([]) } },
        { provide: AiStatusService, useValue: fakeAiStatus() },
        { provide: AuthService, useValue: shellAuth(roles) },
        { provide: GraphApi, useValue: { lineage: () => of(lineage()), impact: () => of(impact()) } },
        { provide: ProfileApi, useValue: { table: () => of(tableProfile()), jobs: () => of([]) } },
      ],
    });
    fixture = TestBed.createComponent(TableDetailComponent);
    fixture.componentRef.setInput('tableId', '21');
    if (tab) fixture.componentRef.setInput('tab', tab);
    el = fixture.nativeElement;
    for (let i = 0; i < 3; i++) {
      fixture.detectChanges();
      flush();
    }
  }
  const tabLabels = () => Array.from(el.querySelectorAll('[role="tab"]')).map((t) => t.textContent!.trim());

  it('stewards get Lineage and Profile tabs', fakeAsync(() => {
    render(['DATA_STEWARD'], 'profile');
    expect(tabLabels().some((t) => t.startsWith('Lineage'))).toBeTrue();
    expect(tabLabels().some((t) => t.startsWith('Profile'))).toBeTrue();
    expect(el.querySelector('eb-profile-panel')).not.toBeNull();
    expect(el.textContent).toContain('Column profile');
  }));

  it('analysts get Lineage but no Profile tab, even through the URL', fakeAsync(() => {
    render(['ANALYST'], 'profile');
    expect(tabLabels().some((t) => t.startsWith('Lineage'))).toBeTrue();
    expect(tabLabels().some((t) => t.startsWith('Profile'))).toBeFalse();
    expect(el.querySelector('eb-profile-panel')).toBeNull();
    fixture.componentRef.setInput('tab', 'lineage');
    fixture.detectChanges();
    flush();
    fixture.detectChanges();
    expect(el.querySelector('eb-table-lineage')).not.toBeNull();
    expect(el.textContent).toContain('Impact');
  }));

  it('links the relationships tab to the full relationship list', fakeAsync(() => {
    render(['ANALYST'], 'relationships');
    expect(el.querySelector('[data-test="table-relationships-link"]')!.getAttribute('href')).toBe('/catalog/relationships?state=ALL&tableId=21');
  }));

  it('a custom SQL table has no Profile tab, a badge and a link to its SQL', fakeAsync(() => {
    detail = { ...DETAIL, table: { ...DETAIL.table, schema: 'easybi_virtual', name: 'open_tasks', objectType: 'VIRTUAL', connectionId: 7 } };
    render(['DATA_STEWARD'], 'profile');
    expect(tabLabels().some((t) => t.startsWith('Profile'))).toBeFalse();
    expect(el.querySelector('eb-profile-panel')).toBeNull();
    expect(el.querySelector('[data-test="custom-sql-badge"]')).not.toBeNull();
    expect(virtualList).toHaveBeenCalledWith(7);
    expect(el.querySelector('[data-test="custom-sql-link"]')!.getAttribute('href')).toBe('/catalog/custom-sql/5');
  }));

  it('analysts see the badge of a custom SQL table but not its SQL', fakeAsync(() => {
    detail = { ...DETAIL, table: { ...DETAIL.table, schema: 'easybi_virtual', objectType: 'VIRTUAL' } };
    render(['ANALYST']);
    expect(el.querySelector('[data-test="custom-sql-badge"]')).not.toBeNull();
    expect(virtualList).not.toHaveBeenCalled();
    expect(el.querySelector('[data-test="custom-sql-link"]')).toBeNull();
  }));
});
