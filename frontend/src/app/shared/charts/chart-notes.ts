// Short notes shown under a chart: locations a map could not place, treemap rows without an area, a forecast that
// cannot be drawn or fell back to a simpler model. Pure.

import { resolveWells } from '../query/query-builder';
import { analyticsNotes } from './chart-analytics';
import { ChartInput, HTML_VISUALS } from './chart-options';
import { mapNotes } from './types/map';
import { treemapNotes } from './types/treemap';

export function chartNotes(input: ChartInput): string[] {
  if (HTML_VISUALS.includes(input.type) || !input.result.rows.length) return [];
  const wells = resolveWells(input.type, input.options.wells, input.result);
  switch (input.type) {
    case 'MAP':
      return mapNotes(input, wells);
    case 'TREEMAP':
      return treemapNotes(input, wells);
    default:
      return analyticsNotes(input, wells);
  }
}
