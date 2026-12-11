// Chart colours come from the --eb-chart-* tokens so charts follow the light / dark theme. Use with ngx-echarts:
//   <div echarts [options]="options" [theme]="theme()"></div>   where theme = computed(() => (themeService.theme(), echartsTheme()))
// The categorical order is CVD-checked: keep it, and fold to "Other" past 8 series (3 for scatter / maps).

export const CATEGORICAL_TOKENS = [1, 2, 3, 4, 5, 6, 7, 8].map((i) => `--eb-chart-${i}`);
export const SEQUENTIAL_TOKENS = [1, 2, 3, 4, 5, 6, 7].map((i) => `--eb-chart-seq-${i}`);

type TokenReader = (name: string) => string;

function documentTokens(): TokenReader {
  const style = getComputedStyle(document.documentElement);
  return (name) => style.getPropertyValue(name).trim();
}

export function chartPalette(read: TokenReader = documentTokens()): string[] {
  return CATEGORICAL_TOKENS.map(read).filter(Boolean);
}

export function sequentialPalette(read: TokenReader = documentTokens()): string[] {
  return SEQUENTIAL_TOKENS.map(read).filter(Boolean);
}

/** An ECharts theme object built from the current tokens (call again after a theme switch). */
export function echartsTheme(read: TokenReader = documentTokens()): Record<string, unknown> {
  const ink = read('--eb-chart-ink');
  const ink2 = read('--eb-chart-ink-2');
  const grid = read('--eb-chart-grid');
  const axis = read('--eb-chart-axis');
  const font = read('--eb-font-sans');
  const axisStyle = {
    axisLine: { show: true, lineStyle: { color: axis } },
    axisTick: { show: false },
    axisLabel: { color: ink2, fontSize: 11 },
    splitLine: { show: true, lineStyle: { color: grid, width: 1 } },
    nameTextStyle: { color: ink2 },
  };
  return {
    color: chartPalette(read),
    backgroundColor: 'transparent',
    textStyle: { fontFamily: font, color: ink },
    title: { textStyle: { color: ink, fontWeight: 600, fontSize: 14 }, subtextStyle: { color: ink2 } },
    legend: { textStyle: { color: ink2, fontSize: 12 }, icon: 'roundRect', itemWidth: 10, itemHeight: 10 },
    tooltip: {
      backgroundColor: read('--eb-surface'),
      borderColor: read('--eb-border'),
      textStyle: { color: read('--eb-text'), fontSize: 12 },
      extraCssText: 'box-shadow: var(--eb-shadow-md); border-radius: 10px;',
    },
    categoryAxis: { ...axisStyle, splitLine: { show: false } },
    valueAxis: { ...axisStyle, axisLine: { show: false } },
    timeAxis: { ...axisStyle, splitLine: { show: false } },
    // Data labels without the outline ECharts adds by default (it smears on dark surfaces).
    line: { symbol: 'circle', symbolSize: 5, lineStyle: { width: 2 }, label: { textBorderWidth: 0 } },
    bar: { itemStyle: { borderRadius: [4, 4, 0, 0] }, label: { textBorderWidth: 0 } },
    visualMap: { inRange: { color: sequentialPalette(read) } },
  };
}
