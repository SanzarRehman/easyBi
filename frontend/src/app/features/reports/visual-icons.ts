import { VisualType } from '@core/api/models';
import { IconName } from '@shared/components/icon/icons';

/** Icon of each visual type (visual picker, report lists). */
export const VISUAL_ICONS: Record<VisualType, IconName> = {
  TABLE: 'table',
  BAR: 'chart-bar',
  COLUMN: 'chart-column',
  LINE: 'chart-line',
  AREA: 'chart-area',
  PIE: 'chart-pie',
  DONUT: 'chart-donut',
  KPI: 'chart-kpi',
  STACKED_BAR: 'chart-stacked',
  SCATTER: 'chart-scatter',
  COMBO: 'chart-combo',
  MATRIX: 'chart-matrix',
  GAUGE: 'chart-gauge',
  FUNNEL: 'chart-funnel',
  TREEMAP: 'chart-treemap',
  WATERFALL: 'chart-waterfall',
  HEATMAP: 'chart-heatmap',
  MAP: 'chart-map',
};
