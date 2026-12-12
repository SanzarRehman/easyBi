import { ApiError } from '@core/http/api-error';
import { BLOCKING_REASONS, METRIC_TILES, REASON_TEXT, deltaPoints, isAiOff, pct, percentOf } from './ai-admin-meta';
import { BREAKDOWN_SERIES, breakdownOption, breakdownRows } from './eval-breakdown-chart.component';
import { prettyJson } from './eval-result-drawer.component';
import { metrics } from './testing/ai-admin-fixtures';

describe('AI admin meta', () => {
  it('explains every reason, and rebuilding helps only when nothing is embedded yet', () => {
    expect(Object.keys(REASON_TEXT).length).toBe(6);
    expect(REASON_TEXT.AI_DISABLED.text).toContain('EASYBI_AI_ENABLED');
    expect(REASON_TEXT.AI_DISABLED.text).toContain('EASYBI_AI_METADATA_ENABLED');
    expect(REASON_TEXT.REINDEX_REQUIRED.text).toContain('Rebuild');
    expect(BLOCKING_REASONS).not.toContain('NOT_EMBEDDED');
    expect(BLOCKING_REASONS).not.toContain('REINDEX_REQUIRED');
  });

  it('formats percentages and shares', () => {
    expect(pct(0.8567)).toBe('85.7%');
    expect(pct(1)).toBe('100%');
    expect(pct(null)).toBe('—');
    expect(pct(undefined)).toBe('—');
    expect(pct(Number.NaN)).toBe('—');
    expect(percentOf(1, 3)).toBe(33);
    expect(percentOf(5, 0)).toBe(0);
    expect(percentOf(9, 3)).toBe(100);
  });

  it('gives deltas in percentage points', () => {
    expect(deltaPoints(0.5, 0.542)).toEqual({ text: '+4.2 pts', sign: 1 });
    expect(deltaPoints(0.5, 0.4)).toEqual({ text: '-10 pts', sign: -1 });
    expect(deltaPoints(0.5, 0.5)).toEqual({ text: '0 pts', sign: 0 });
    expect(deltaPoints(null, 0.5)).toBeNull();
    expect(deltaPoints(0.5, undefined)).toBeNull();
  });

  it('knows a 503 means AI is off', () => {
    expect(isAiOff(new ApiError(503, 'off'))).toBeTrue();
    expect(isAiOff(new ApiError(500, 'x'))).toBeFalse();
    expect(isAiOff(new Error('x'))).toBeFalse();
  });

  it('shows the six headline metrics', () => {
    expect(METRIC_TILES.map((t) => t.label)).toEqual(['Table recall@k', 'Tables in the answer', 'Definition score', 'Exact match', 'Execution success', 'Result match']);
  });
});

describe('eval breakdown', () => {
  it('orders difficulties EASY, MEDIUM, HARD then others, and categories by size', () => {
    const m = (questions: number) => metrics({ questions });
    expect(breakdownRows({ HARD: m(1), EXPERT: m(1), EASY: m(2), MEDIUM: m(3) }, 'difficulty').map((r) => r.group)).toEqual(['EASY', 'MEDIUM', 'HARD', 'EXPERT']);
    expect(breakdownRows({ b: m(1), a: m(1), c: m(5) }, 'category').map((r) => r.group)).toEqual(['c', 'a', 'b']);
    expect(breakdownRows(null, 'category')).toEqual([]);
  });

  it('draws one bar per score and group, in percent', () => {
    const option = breakdownOption([{ group: 'EASY', metrics: metrics({ questions: 2, exactMatchRate: null }) }]) as {
      yAxis: { data: string[] };
      series: { name: string; data: (number | null)[] }[];
      tooltip: { valueFormatter: (v: unknown) => string };
    };
    expect(option.yAxis.data).toEqual(['EASY (2)']);
    expect(option.series.map((s) => s.name)).toEqual(BREAKDOWN_SERIES.map((s) => s.label));
    expect(option.series[0].data).toEqual([75]);
    expect(option.series[2].data).toEqual([null]);
    expect(option.tooltip.valueFormatter(75)).toBe('75%');
    expect(option.tooltip.valueFormatter('x')).toBe('—');
  });
});

describe('prettyJson', () => {
  it('pretty-prints, and copes with nothing and with cycles', () => {
    expect(prettyJson({ a: 1 })).toBe('{\n  "a": 1\n}');
    expect(prettyJson(null)).toBeNull();
    expect(prettyJson(undefined)).toBeNull();
    const cyclic: Record<string, unknown> = {};
    cyclic['self'] = cyclic;
    expect(prettyJson(cyclic)).toBe('[object Object]');
  });
});
