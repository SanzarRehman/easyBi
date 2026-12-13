import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { QueryResult, VisualSpec } from '@core/api/models';
import { provideEchartsCore } from 'ngx-echarts';
import { ChartComponent, PointClick } from './chart.component';
import { CountryIndex, WorldMapService, buildCountryIndex } from './types/world-map';

function result(columns: QueryResult['columns'], rows: QueryResult['rows']): QueryResult {
  return {
    datasetId: 1,
    columns,
    rows,
    rowCount: rows.length,
    truncated: false,
    warnings: [],
    appliedSecurity: { rowFilters: [], maskedFields: [], noRows: false, noRowsReason: null },
    sql: null,
    elapsedMillis: 1,
    executedAt: '',
  };
}

const country = { name: 'country', label: 'Country', role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked: false, field: 'country', aggregation: null, timeGrain: null } as const;
const sales = { name: 'sales__sum', label: 'Sales', role: 'MEASURE', dataType: 'NUMBER', format: 'NUMBER', masked: false, field: 'sales', aggregation: 'SUM', timeGrain: null } as const;
const product = { ...country, name: 'product', label: 'Product', field: 'product' };
const BY_COUNTRY = result([country, sales], [['FR', 3], ['Narnia', 1]]);
const INDEX: CountryIndex = buildCountryIndex({ type: 'FeatureCollection', features: [{ properties: { name: 'France', iso2: 'FR', iso3: 'FRA' } }] });

@Component({
  imports: [ChartComponent],
  template: `<eb-chart [visual]="visual()" [result]="result()" [interactive]="true" (pointClick)="clicks.push($event)" />`,
})
class HostComponent {
  visual = signal<VisualSpec>({ type: 'MAP', options: {} });
  result = signal<QueryResult | null>(BY_COUNTRY);
  clicks: PointClick[] = [];
}

describe('ChartComponent with the newer visuals', () => {
  let fixture: ComponentFixture<HostComponent>;
  let load: jasmine.Spy;
  let resolveLoad: (index: CountryIndex) => void;
  let rejectLoad: (e: Error) => void;

  beforeEach(() => {
    load = jasmine.createSpy('load').and.callFake(
      () =>
        new Promise<CountryIndex>((resolve, reject) => {
          resolveLoad = resolve;
          rejectLoad = reject;
        }),
    );
    TestBed.configureTestingModule({
      providers: [provideEchartsCore({ echarts: () => import('echarts') }), { provide: WorldMapService, useValue: { load } }],
    });
    fixture = TestBed.createComponent(HostComponent);
  });

  const note = () => (fixture.nativeElement as HTMLElement).querySelector('[data-test="chart-note"]')?.textContent?.trim();
  const chart = () => fixture.debugElement.query(By.directive(ChartComponent)).componentInstance as unknown as Record<string, (e: unknown) => void>;

  it('loads the world map once, then notes the locations it could not place', async () => {
    fixture.detectChanges();
    expect(load).toHaveBeenCalledTimes(1);
    expect(note()).toBe('Loading the map…');
    resolveLoad(INDEX);
    await fixture.whenStable();
    fixture.detectChanges();
    expect(note()).toBe('1 location not found on the map: Narnia');
    chart()['onChartClick']({ componentType: 'series', seriesIndex: 0, dataIndex: 5, data: { name: 'France', pointIndex: 0 }, event: { event: new MouseEvent('click') } });
    expect(fixture.componentInstance.clicks[0].point.label).toBe('FR');
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('says so when the map cannot be loaded', async () => {
    fixture.detectChanges();
    rejectLoad(new Error('offline'));
    await fixture.whenStable();
    fixture.detectChanges();
    expect(note()).toBe('The world map could not be loaded.');
  });

  it('does not load the map for other visuals and clicks treemap nodes by their point index', () => {
    fixture.componentInstance.visual.set({ type: 'TREEMAP', options: {} });
    fixture.componentInstance.result.set(result([country, product, sales], [['FR', 'Toys', 3], ['FR', 'Games', 5]]));
    fixture.detectChanges();
    expect(load).not.toHaveBeenCalled();
    expect(note()).toBeUndefined();
    chart()['onChartClick']({ componentType: 'series', seriesIndex: 0, dataIndex: 0, data: { name: 'Toys', pointIndex: 2 }, event: { event: new MouseEvent('click') } });
    expect(fixture.componentInstance.clicks[0].point.label).toBe('FR · Toys');
  });
});
