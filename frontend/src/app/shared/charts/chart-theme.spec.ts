import { chartPalette, echartsTheme, sequentialPalette } from './chart-theme';

describe('chart theme', () => {
  const tokens: Record<string, string> = {
    '--eb-chart-1': '#111111',
    '--eb-chart-2': '#222222',
    '--eb-chart-seq-1': '#eeeeee',
    '--eb-chart-ink': '#000000',
    '--eb-chart-ink-2': '#666666',
  };
  const read = (name: string) => tokens[name] ?? '';

  it('reads the categorical and sequential palettes from tokens, in order', () => {
    expect(chartPalette(read)).toEqual(['#111111', '#222222']);
    expect(sequentialPalette(read)).toEqual(['#eeeeee']);
  });

  it('builds an ECharts theme from the tokens', () => {
    const theme = echartsTheme(read) as { color: string[]; textStyle: { color: string } };
    expect(theme.color).toEqual(['#111111', '#222222']);
    expect(theme.textStyle.color).toBe('#000000');
  });

  it('reads the real stylesheet tokens by default', () => {
    expect(chartPalette().length).toBe(8);
    expect(chartPalette()[0]).toMatch(/^#/);
  });
});
