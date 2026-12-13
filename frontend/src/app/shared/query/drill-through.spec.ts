import { TestBed } from '@angular/core/testing';
import { DrillThroughTarget, ResultColumn } from '@core/api/models';
import { ReportApi } from '@core/api/report-api.service';
import { of, throwError } from 'rxjs';
import { ChartPoint } from '../charts/chart-points';
import { drillThroughFilters, drillThroughItems, encodeUrlFilters, parseUrlFilters, targetOfChoice, targetsFor } from './drill-through';
import { DrillThroughNavService } from './drill-through-nav.service';
import { DrillThroughTargetsService } from './drill-through-targets.service';

function column(field: string, masked = false): ResultColumn {
  return { name: field, label: field, role: 'DIMENSION', dataType: 'TEXT', format: 'TEXT', masked, field, aggregation: null, timeGrain: null };
}

function target(patch: Partial<DrillThroughTarget> = {}): DrillThroughTarget {
  return { reportId: 9, name: 'Orders by customer', description: null, datasetId: 2, visualType: 'TABLE', fields: ['status'], keepAllFilters: true, ...patch };
}

const POINT: ChartPoint = { label: 'OPEN', values: [{ column: column('status'), value: 'OPEN' }, { column: column('region'), value: 'North' }] };

describe('drill-through', () => {
  it('offers the targets whose fields the point carries (not masked values)', () => {
    const other = target({ reportId: 10, name: 'By city', fields: ['city'] });
    expect(targetsFor([target(), other], POINT).map((t) => t.reportId)).toEqual([9]);
    expect(drillThroughItems([target()], POINT)).toEqual([{ id: 'drillthrough:9', label: 'Drill through → Orders by customer', icon: 'external' }]);
    const masked: ChartPoint = { label: 'x', values: [{ column: column('status', true), value: '***' }] };
    expect(targetsFor([target()], masked)).toEqual([]);
    expect(targetOfChoice([target()], 'drillthrough:9')?.name).toBe('Orders by customer');
    expect(targetOfChoice([target()], 'drillthrough:1')).toBeNull();
    expect(targetOfChoice([target()], 'details')).toBeNull();
  });

  it('filters the target by the clicked values, plus the source filters on other fields when it keeps them', () => {
    const source = [
      { field: 'status', operator: 'IN' as const, values: ['CLOSED'] },
      { field: 'region', operator: 'EQ' as const, values: ['South'] },
    ];
    expect(drillThroughFilters(target(), POINT, source)).toEqual([
      { field: 'status', operator: 'IN', values: ['OPEN'] },
      { field: 'region', operator: 'EQ', values: ['South'] },
    ]);
    expect(drillThroughFilters(target({ keepAllFilters: false }), POINT, source)).toEqual([{ field: 'status', operator: 'IN', values: ['OPEN'] }]);
  });

  it('round-trips filters through the URL and drops anything malformed', () => {
    const filters = [{ field: 'status', operator: 'IN' as const, values: ['OPEN', 3, true] }];
    expect(parseUrlFilters(encodeUrlFilters(filters))).toEqual(filters);
    expect(parseUrlFilters(null)).toEqual([]);
    expect(parseUrlFilters('{nope')).toEqual([]);
    expect(parseUrlFilters('{"field":"a"}')).toEqual([]);
    const text = JSON.stringify([
      null,
      { field: '', operator: 'EQ', values: [] },
      { field: 'a', operator: 'DROP TABLE', values: [] },
      { field: 'a', operator: 'EQ', values: [{ x: 1 }] },
      { field: 'a', operator: 'EQ', values: 'x' },
      { field: 'ok', operator: 'IS_NULL', values: [] },
    ]);
    expect(parseUrlFilters(text)).toEqual([{ field: 'ok', operator: 'IS_NULL', values: [] }]);
  });

  it('keeps the trail of sources and restores a source once, on the way back', () => {
    const nav = new DrillThroughNavService();
    expect(nav.back()).toBeNull();
    nav.push({ key: 'dashboard:1', url: '/dashboards/1?page=p2', label: 'Sales', state: { a: 1 } });
    nav.push({ key: 'report:4', url: '/reports/4', label: 'Orders', state: { b: 2 } });
    expect(nav.origin()?.label).toBe('Orders');
    expect(nav.back()?.url).toBe('/reports/4');
    expect(nav.restore('dashboard:1')).toBeNull();
    expect(nav.restore<{ b: number }>('report:4')).toEqual({ b: 2 });
    expect(nav.restore('report:4')).toBeNull();
    expect(nav.origin()?.key).toBe('dashboard:1');
    nav.clear();
    expect(nav.origin()).toBeNull();
  });

  it('fetches targets once per report and treats a failure as none', () => {
    const api = jasmine.createSpyObj<ReportApi>('ReportApi', ['drillThroughTargets']);
    api.drillThroughTargets.and.callFake((id: number) => (id === 1 ? of([target()]) : throwError(() => new Error('no'))));
    TestBed.configureTestingModule({ providers: [DrillThroughTargetsService, { provide: ReportApi, useValue: api }] });
    const service = TestBed.inject(DrillThroughTargetsService);
    service.load([1, 1, 2], 7, 'LATEST');
    service.load([1], 7, 'LATEST');
    expect(api.drillThroughTargets).toHaveBeenCalledTimes(2);
    expect(service.of(1, 7, 'LATEST').length).toBe(1);
    expect(service.of(2, 7, 'LATEST')).toEqual([]);
    expect(service.of(1, 7, 'PUBLISHED')).toEqual([]);
    expect(service.of(null, 7, 'LATEST')).toEqual([]);
  });
});
