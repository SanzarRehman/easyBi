import { TestBed } from '@angular/core/testing';
import { RelationshipApi } from '@core/api/graph-api.service';
import { AuthService } from '@core/auth/auth.service';
import { PendingRelationships } from '@core/graph/pending-relationships.service';
import { ApiError } from '@core/http/api-error';
import { shellAuth } from '@layout/testing/shell-fakes';
import { of, throwError } from 'rxjs';
import { distances, flowEnds, lineageLayers, lineageOption, neighbourhoodOption, nodeKind, nodeLink, nodeTitle, graphTooltip } from './graph-chart';
import {
  confidencePct,
  evidenceLines,
  humanize,
  isGraphUnavailable,
  lineageType,
  noteLabel,
} from './graph-labels';
import { COLUMN, DASHBOARD, DATASET, PROCDEF, REPORT, SCHEMA, TASK, VIEW, hood, lineage, node } from './testing/graph-fixtures';

const COLORS = { palette: ['#1', '#2', '#3', '#4', '#5', '#6', '#7', '#8'], ink: '#ink', accent: '#acc' };

describe('graph labels', () => {
  it('formats confidence, evidence and keys', () => {
    expect(confidencePct(0.754)).toBe('75%');
    expect(confidencePct(null)).toBe('—');
    expect(evidenceLines(null)).toEqual([]);
    expect(evidenceLines({ rule: 'SAME_NAME_KEY', typesIdentical: true, cols: ['a', 'b'], nested: { x: 1 }, empty: '', none: null })).toEqual([
      'Rule: SAME_NAME_KEY',
      'Types identical: true',
      'Cols: a, b',
      'Nested: {"x":1}',
    ]);
    expect(humanize('competingTargets')).toBe('Competing targets');
    expect(humanize('SCHEMA_ACCESS')).toBe('Schema access');
  });

  it('maps route segments, notes and graph errors', () => {
    expect(lineageType('report')).toBe('REPORT');
    expect(lineageType('nope')).toBeNull();
    expect(lineageType(undefined)).toBeNull();
    expect(noteLabel('POLICY').label).toBe('Policy');
    expect(noteLabel('NEW_NOTE')).toEqual({ label: 'NEW_NOTE', hint: '' });
    expect(isGraphUnavailable(new ApiError(503, 'down'))).toBeTrue();
    expect(isGraphUnavailable(new ApiError(500, 'x'))).toBeFalse();
    expect(isGraphUnavailable('x')).toBeFalse();
  });
});

describe('graph chart', () => {
  it('names, links and classifies nodes', () => {
    expect(nodeKind(VIEW)).toBe('View');
    expect(nodeKind(TASK)).toBe('Table');
    expect(nodeTitle(TASK)).toBe('s.act_ru_task');
    expect(nodeTitle(DATASET)).toBe('Tasks');
    expect(nodeLink(TASK)).toEqual({ path: ['/catalog/tables', 94] });
    expect(nodeLink(COLUMN)).toEqual({ path: ['/catalog/tables', 94], query: { column: 'proc_def_id_' } });
    expect(nodeLink(node('column:x', 'Column', 3, 'c'))).toBeNull();
    expect(nodeLink(DATASET)).toEqual({ path: ['/datasets', 12] });
    expect(nodeLink(REPORT)).toEqual({ path: ['/reports', 15] });
    expect(nodeLink(DASHBOARD)).toEqual({ path: ['/dashboards', 7] });
    expect(nodeLink(SCHEMA)).toBeNull();
    expect(nodeLink(node('db', 'Database', 1, 'db'))).toBeNull();
  });

  it('draws containment edges along the data flow', () => {
    expect(flowEnds({ type: 'CONTAINS_VISUAL', from: 'd', to: 'r', properties: {} })).toEqual({ source: 'r', target: 'd' });
    expect(flowEnds({ type: 'USED_BY_REPORT', from: 'ds', to: 'r', properties: {} })).toEqual({ source: 'ds', target: 'r' });
  });

  it('lays lineage out in columns: upstream left, downstream right', () => {
    const l = lineage();
    expect(distances(TASK.uid, l.edges).get(REPORT.uid)).toBe(2);
    const layers = lineageLayers(l);
    expect(layers.get(TASK.uid)).toBe(0);
    expect(layers.get(PROCDEF.uid)).toBe(-2);
    expect(layers.get(DATASET.uid)).toBe(1);
    expect(layers.get(DASHBOARD.uid)).toBe(3);
    // A node with no path still gets a column on its side.
    const lonely = lineageLayers(lineage({ upstream: [VIEW], downstream: [], edges: [] }));
    expect(lonely.get(VIEW.uid)).toBe(-1);

    const option = lineageOption(l, COLORS) as { series: { data: { id: string; x: number; y: number; symbolSize: number }[]; links: { source: string; target: string; lineStyle: { type: string } }[] }[] };
    const data = option.series[0].data;
    expect(data.length).toBe(5);
    expect(data.find((d) => d.id === TASK.uid)!.symbolSize).toBe(22);
    expect(data.find((d) => d.id === PROCDEF.uid)!.x).toBeLessThan(0);
    expect(option.series[0].links.find((k) => k.target === DASHBOARD.uid)).toBeTruthy();
    expect(option.series[0].links.every((k) => k.lineStyle.type === 'solid')).toBeTrue();
    // The root listed again upstream is drawn once.
    const dup = lineageOption(lineage({ upstream: [TASK, PROCDEF] }), COLORS) as typeof option;
    expect(dup.series[0].data.length).toBe(5);
  });

  it('builds a force neighbourhood with the root pinned and unverified links dashed', () => {
    const option = neighbourhoodOption(hood({ nodes: [TASK, PROCDEF, COLUMN, SCHEMA] }), COLORS) as {
      series: { data: { id: string; fixed?: boolean; category: number }[]; links: { value: string; lineStyle: { type: string } }[] }[];
      tooltip: { formatter: (p: unknown) => string };
    };
    const s = option.series[0];
    expect(s.data.length).toBe(4);
    expect(s.data[0].fixed).toBeTrue();
    expect(s.links[0].lineStyle.type).toBe('dashed');
    expect(s.links[0].value).toContain('proc_def_id_ → id_');
    expect(s.links[0].value).toContain('pending review');
    expect(option.tooltip.formatter({ dataType: 'edge', data: { value: 'x' } })).toBe('x');
    expect(option.tooltip.formatter({ dataType: 'node', name: 'n', value: 'Table' })).toBe('Table: n');
    expect(option.tooltip.formatter({ dataType: 'edge' })).toBe('');
    expect(option.tooltip.formatter({})).toBe(': ');
    // Unknown kinds fall into the last category.
    const other = neighbourhoodOption(hood({ nodes: [node('x', 'Mystery', 1, 'x')], edges: [] }), { ...COLORS, palette: [] }) as typeof option;
    expect(other.series[0].data[1].category).toBe(7);
  });
});

describe('PendingRelationships', () => {
  it('loads once for catalog readers, refreshes and sets', () => {
    const pendingCount = jasmine.createSpy('pendingCount').and.returnValue(of(12));
    const auth = shellAuth(['DATA_STEWARD']);
    TestBed.configureTestingModule({ providers: [{ provide: RelationshipApi, useValue: { pendingCount } }, { provide: AuthService, useValue: auth }] });
    const service = TestBed.inject(PendingRelationships);
    service.ensureLoaded();
    service.ensureLoaded();
    expect(pendingCount).toHaveBeenCalledTimes(1);
    expect(service.count()).toBe(12);
    service.set(-3);
    expect(service.count()).toBe(0);
    pendingCount.and.returnValue(throwError(() => new ApiError(500, 'x')));
    service.refresh();
    expect(service.count()).toBe(0);
    auth.setRoles(['VIEWER']);
    service.set(4);
    service.refresh();
    expect(service.count()).toBe(0);
    expect(pendingCount).toHaveBeenCalledTimes(2);
  });
});

describe('graphTooltip', () => {
  it('escapes user-chosen node names and edge labels, since ECharts renders tooltips as HTML', () => {
    expect(graphTooltip({ dataType: 'node', name: '<img src=x onerror=alert(1)>', value: 'Report' })).toBe(
      'Report: &lt;img src=x onerror=alert(1)&gt;',
    );
    expect(graphTooltip({ dataType: 'edge', data: { value: '<b>"uses"</b>' } })).toBe('&lt;b&gt;&quot;uses&quot;&lt;/b&gt;');
    expect(graphTooltip({ dataType: 'node', name: 'sales.orders', value: 'Table' })).toBe('Table: sales.orders');
    expect(graphTooltip({})).toBe(': ');
  });
});
