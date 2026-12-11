// ECharts `graph` series for lineage (layered, left to right) and neighbourhoods (force layout). Pure functions:
// colours come in as a palette (chartPalette()) so the charts follow the theme, and the specs need no DOM.
import type { EChartsOption } from 'echarts';
import { GraphEdge, GraphNode, LineageResult, Neighbourhood } from '@core/api/graph-models';
import { escapeHtml } from '@shared/charts/chart-options';

export const NODE_KINDS = ['Table', 'View', 'Column', 'Dataset', 'Report', 'Dashboard', 'Schema', 'Database'] as const;

/** A view is a Table node whose objectType says so. */
export function nodeKind(node: GraphNode): string {
  const type = String(node.properties?.['objectType'] ?? '');
  if (node.kind === 'Table' && /VIEW/.test(type)) return 'View';
  return node.kind;
}

/** The page that shows a node, or null (schemas, databases). */
export function nodeLink(node: GraphNode): { path: (string | number)[]; query?: Record<string, string> } | null {
  if (node.id === null || node.id === undefined) return null;
  switch (node.kind) {
    case 'Table':
      return { path: ['/catalog/tables', node.id] };
    case 'Column': {
      const tableId = node.properties?.['tableId'];
      return typeof tableId === 'number' ? { path: ['/catalog/tables', tableId], query: { column: node.name } } : null;
    }
    case 'Dataset':
      return { path: ['/datasets', node.id] };
    case 'Report':
      return { path: ['/reports', node.id] };
    case 'Dashboard':
      return { path: ['/dashboards', node.id] };
    default:
      return null;
  }
}

/** "schema.table" for tables, the name otherwise. */
export function nodeTitle(node: GraphNode): string {
  const schema = node.properties?.['schema'];
  return node.kind === 'Table' && typeof schema === 'string' && schema ? `${schema}.${node.name}` : node.name;
}

/** Edge types drawn against their stored direction, so arrows follow the data (table → view, report → dashboard). */
const REVERSED = new Set(['CONTAINS_VISUAL', 'DEPENDS_ON']);

export function flowEnds(edge: GraphEdge): { source: string; target: string } {
  return REVERSED.has(edge.type) ? { source: edge.to, target: edge.from } : { source: edge.from, target: edge.to };
}

/** Undirected hop distance from the root to every reachable node. */
export function distances(root: string, edges: readonly GraphEdge[]): Map<string, number> {
  const adjacent = new Map<string, string[]>();
  for (const e of edges) {
    adjacent.set(e.from, [...(adjacent.get(e.from) ?? []), e.to]);
    adjacent.set(e.to, [...(adjacent.get(e.to) ?? []), e.from]);
  }
  const result = new Map<string, number>([[root, 0]]);
  const queue = [root];
  while (queue.length) {
    const uid = queue.shift()!;
    for (const next of adjacent.get(uid) ?? []) {
      if (!result.has(next)) {
        result.set(next, result.get(uid)! + 1);
        queue.push(next);
      }
    }
  }
  return result;
}

/** Column per node: upstream at negative layers, the root at 0, downstream at positive ones. */
export function lineageLayers(result: LineageResult): Map<string, number> {
  const dist = distances(result.root.uid, result.edges);
  const layers = new Map<string, number>([[result.root.uid, 0]]);
  for (const n of result.upstream) if (n.uid !== result.root.uid) layers.set(n.uid, -Math.max(1, dist.get(n.uid) ?? 1));
  for (const n of result.downstream) if (n.uid !== result.root.uid) layers.set(n.uid, Math.max(1, dist.get(n.uid) ?? 1));
  return layers;
}

const LAYER_GAP = 220;
const ROW_GAP = 64;

function category(kind: string): number {
  const i = (NODE_KINDS as readonly string[]).indexOf(kind);
  return i < 0 ? NODE_KINDS.length - 1 : i;
}

function categories(palette: readonly string[]) {
  return NODE_KINDS.map((name, i) => ({ name, itemStyle: { color: palette[i % Math.max(1, palette.length)] } }));
}

function edgeStyle(edge: GraphEdge, ink: string) {
  const state = edge.properties?.['state'];
  const unverified = state !== undefined && state !== 'VERIFIED';
  return { color: ink, width: unverified ? 1 : 1.5, type: unverified ? ('dashed' as const) : ('solid' as const), opacity: 0.7 };
}

function edgeLabel(edge: GraphEdge): string {
  const p = edge.properties ?? {};
  const cols = Array.isArray(p['sourceColumns']) && Array.isArray(p['targetColumns']) ? ` (${(p['sourceColumns'] as string[]).join(', ')} → ${(p['targetColumns'] as string[]).join(', ')})` : '';
  const state = typeof p['state'] === 'string' ? ` · ${String(p['state']).toLowerCase().replace('_', ' ')}` : '';
  return `${edge.type.toLowerCase().replace(/_/g, ' ')}${cols}${state}`;
}

export interface ChartColors {
  palette: readonly string[];
  /** Edge and label ink. */
  ink: string;
  /** Ring around the root node. */
  accent: string;
}

function nodeDatum(node: GraphNode, root: string, colors: ChartColors) {
  const kind = nodeKind(node);
  const isRoot = node.uid === root;
  return {
    id: node.uid,
    name: nodeTitle(node),
    value: kind,
    category: category(kind),
    symbolSize: isRoot ? 22 : kind === 'Column' ? 10 : 14,
    itemStyle: isRoot ? { borderColor: colors.accent, borderWidth: 3 } : undefined,
    label: { show: true, position: 'right' as const, color: colors.ink, fontSize: 11, fontWeight: isRoot ? ('bold' as const) : ('normal' as const) },
  };
}

function links(edges: readonly GraphEdge[], known: Set<string>, colors: ChartColors) {
  return edges
    .filter((e) => known.has(e.from) && known.has(e.to))
    .map((e) => ({ ...flowEnds(e), value: edgeLabel(e), lineStyle: edgeStyle(e, colors.ink) }));
}

/** Tooltip text for a node or edge, escaped: ECharts inserts it as HTML. */
export function graphTooltip(p: unknown): string {
  const item = p as { dataType?: string; name?: string; value?: unknown; data?: { value?: unknown } };
  return escapeHtml(item.dataType === 'edge' ? String(item.data?.value ?? '') : `${String(item.value ?? '')}: ${item.name ?? ''}`);
}

function base(colors: ChartColors): EChartsOption {
  return {
    animationDuration: 300,
    tooltip: {
      trigger: 'item',
      // ECharts renders tooltip strings as HTML, and node names are user-chosen (report, dataset, dashboard names).
      formatter: (p: unknown) => graphTooltip(p),
    },
    legend: { show: true, bottom: 0, data: [...NODE_KINDS] },
    color: [...colors.palette],
  };
}

/** Each uid once (ECharts refuses duplicate node ids), the first occurrence wins. */
export function uniqueNodes(nodes: readonly GraphNode[]): GraphNode[] {
  const seen = new Set<string>();
  return nodes.filter((n) => !seen.has(n.uid) && !!seen.add(n.uid));
}

/** Upstream on the left, downstream on the right, one column per hop. */
export function lineageOption(result: LineageResult, colors: ChartColors): EChartsOption {
  const layers = lineageLayers(result);
  const nodes = uniqueNodes([result.root, ...result.upstream, ...result.downstream]);
  const byLayer = new Map<number, GraphNode[]>();
  for (const n of nodes) {
    const layer = layers.get(n.uid) ?? 0;
    byLayer.set(layer, [...(byLayer.get(layer) ?? []), n]);
  }
  const data = nodes.map((n) => {
    const layer = layers.get(n.uid) ?? 0;
    const column = byLayer.get(layer)!;
    const row = column.indexOf(n);
    return { ...nodeDatum(n, result.root.uid, colors), x: layer * LAYER_GAP, y: (row - (column.length - 1) / 2) * ROW_GAP };
  });
  return {
    ...base(colors),
    series: [
      {
        type: 'graph',
        layout: 'none',
        roam: true,
        draggable: false,
        edgeSymbol: ['none', 'arrow'],
        edgeSymbolSize: 7,
        categories: categories(colors.palette),
        data,
        links: links(result.edges, new Set(nodes.map((n) => n.uid)), colors),
        emphasis: { focus: 'adjacency' },
      },
    ],
  } as EChartsOption;
}

/** Everything around the root within the chosen hops, laid out by force; the root is pinned in the middle. */
export function neighbourhoodOption(result: Neighbourhood, colors: ChartColors): EChartsOption {
  const nodes = uniqueNodes([result.root, ...result.nodes]);
  const data = nodes.map((n) => {
    const d = nodeDatum(n, result.root.uid, colors);
    return n.uid === result.root.uid ? { ...d, fixed: true, x: 0, y: 0 } : d;
  });
  return {
    ...base(colors),
    series: [
      {
        type: 'graph',
        layout: 'force',
        roam: true,
        draggable: true,
        force: { repulsion: 220, edgeLength: [60, 140], gravity: 0.08 },
        edgeSymbol: ['none', 'arrow'],
        edgeSymbolSize: 6,
        categories: categories(colors.palette),
        data,
        links: links(result.edges, new Set(nodes.map((n) => n.uid)), colors),
        emphasis: { focus: 'adjacency' },
      },
    ],
  } as EChartsOption;
}
