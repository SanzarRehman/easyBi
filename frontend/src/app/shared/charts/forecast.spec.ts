import {
  MIN_POINTS,
  autocorrelation,
  detectSeason,
  fillGaps,
  fitParams,
  forecastSeries,
  holtFit,
  holtWintersFit,
  leastSquares,
  leastSquaresXY,
  varianceFactor,
  zScore,
} from './forecast';

/** A deterministic pseudo-random series in [-1, 1] (linear congruential generator). */
function noise(n: number, seed = 7): number[] {
  let x = seed;
  return Array.from({ length: n }, () => {
    x = (x * 1103515245 + 12345) % 2147483648;
    return (x / 2147483648) * 2 - 1;
  });
}

describe('forecast maths', () => {
  // Expected numbers from an independent implementation of the same equations and initial state.
  it("matches known Holt's linear trend results", () => {
    const y = [12, 15, 14, 18, 21, 19, 24, 26];
    const r = forecastSeries(y, { horizon: 3, confidence: 95, season: null, params: { alpha: 0.5, beta: 0.3, gamma: 0 } });
    expect(r.method).toBe('holt');
    expect(r.forecast[0]).toBeCloseTo(27.736932125, 9);
    expect(r.forecast[1]).toBeCloseTo(29.7802505, 9);
    expect(r.forecast[2]).toBeCloseTo(31.823568875, 9);
    expect(r.sigma).toBeCloseTo(2.2514853782481414, 9);
    expect(r.fitted[0]).toBeNull();
    expect(r.warning).toBeNull();
  });

  it('matches known Holt-Winters additive results', () => {
    const q = [10, 20, 30, 15, 12, 23, 33, 17, 15, 25, 36, 20, 17, 28, 38, 22];
    const r = forecastSeries(q, { horizon: 5, confidence: 80, season: 4, params: { alpha: 0.4, beta: 0.2, gamma: 0.3 } });
    expect(r.method).toBe('holt-winters');
    expect(r.season).toBe(4);
    const expected = [19.779387185274658, 30.136957018287276, 40.203230689152406, 24.62758308242126, 22.182070037051503];
    r.forecast.forEach((f, i) => expect(f).toBeCloseTo(expected[i], 9));
    expect(r.sigma).toBeCloseTo(0.5562934527186805, 9);
    expect(r.fitted.slice(0, 4)).toEqual([null, null, null, null]);
  });

  it('continues an exact line and an exact trend plus season without error', () => {
    const line = [3, 5, 7, 9, 11];
    const h = forecastSeries(line, { horizon: 2, confidence: 95, season: null });
    expect(h.forecast[0]).toBeCloseTo(13, 9);
    expect(h.forecast[1]).toBeCloseTo(15, 9);
    expect(h.sigma).toBeCloseTo(0, 9);
    const season = [5, -3, 1, -3];
    const series = Array.from({ length: 12 }, (_, t) => 100 + 2 * t + season[t % 4]);
    const hw = forecastSeries(series, { horizon: 4, confidence: 95, season: 4 });
    [124 + 5, 126 - 3, 128 + 1, 130 - 3].forEach((v, i) => expect(hw.forecast[i]).toBeCloseTo(v, 6));
    expect(hw.upper[0] - hw.lower[0]).toBeCloseTo(0, 6);
    expect(holtWintersFit(series, 4, 0.5, 0.5, 0.5).sse).toBeCloseTo(0, 9);
  });

  it('widens the prediction interval with the horizon, more at 95% than at 80%', () => {
    const y = [12, 15, 14, 18, 21, 19, 24, 26, 25, 29, 31, 30];
    const r95 = forecastSeries(y, { horizon: 6, confidence: 95, season: null });
    const r80 = forecastSeries(y, { horizon: 6, confidence: 80, season: null });
    const widths = r95.upper.map((u, i) => u - r95.lower[i]);
    for (let i = 1; i < widths.length; i++) expect(widths[i]).toBeGreaterThan(widths[i - 1]);
    expect(widths[0]).toBeGreaterThan(r80.upper[0] - r80.lower[0]);
    r95.forecast.forEach((f, i) => {
      expect(r95.lower[i]).toBeLessThan(f);
      expect(r95.upper[i]).toBeGreaterThan(f);
    });
    expect(zScore(95)).toBeCloseTo(1.96, 2);
    expect(zScore(80)).toBeCloseTo(1.2816, 3);
  });

  it('adds the seasonal variance term once a forecast passes a full season', () => {
    const p = { alpha: 0.3, beta: 0.1, gamma: 0.2 };
    expect(varianceFactor(1, p, 4)).toBe(1);
    expect(varianceFactor(4, p, 4)).toBeCloseTo(varianceFactor(4, p, null), 12);
    expect(varianceFactor(5, p, 4)).toBeGreaterThan(varianceFactor(5, p, null));
  });

  it("falls back to Holt's trend with fewer than two seasons, and to a flat line below 4 points", () => {
    const short = [10, 12, 14, 13, 15, 17];
    const r = forecastSeries(short, { horizon: 2, confidence: 95, season: 4 });
    expect(r.method).toBe('holt');
    expect(r.season).toBeNull();
    expect(r.warning).toContain('Fewer than two seasons');
    expect(r.params.gamma).toBe(0);
    const tiny = forecastSeries([4, 6, 8], { horizon: 3, confidence: 95, season: null });
    expect(tiny.method).toBe('flat');
    expect(tiny.forecast).toEqual([6, 6, 6]);
    expect(tiny.warning).toContain('Only 3 points');
    expect(tiny.upper[2] - tiny.lower[2]).toBeGreaterThan(tiny.upper[0] - tiny.lower[0]);
    expect(forecastSeries([5], { horizon: 1, confidence: 80, season: null }).warning).toContain('Only 1 point:');
    expect(forecastSeries([], { horizon: 2, confidence: 80, season: null }).warning).toBe('No data to forecast.');
    expect(MIN_POINTS).toBe(4);
  });

  it('fits the smoothing parameters by the smallest one-step errors', () => {
    const y = [12, 15, 14, 18, 21, 19, 24, 26, 25, 29];
    const best = fitParams(y, null);
    const bestSse = holtFit(y, best.alpha, best.beta).sse;
    for (const a of [0.1, 0.5, 0.9]) for (const b of [0.1, 0.5, 0.9]) expect(holtFit(y, a, b).sse).toBeGreaterThanOrEqual(bestSse - 1e-9);
    const season = [5, -3, 1, -3];
    const q = Array.from({ length: 16 }, (_, t) => 50 + t + season[t % 4] + noise(16)[t] * 0.3);
    const hw = fitParams(q, 4);
    expect(hw.gamma).toBeGreaterThan(0);
  });

  it('detects the calendar season from the autocorrelation of the detrended series', () => {
    const monthly = Array.from({ length: 36 }, (_, t) => 100 + t + 10 * Math.sin((2 * Math.PI * t) / 12));
    expect(detectSeason(monthly, [12])).toBe(12);
    expect(detectSeason(monthly.slice(0, 20), [12])).toBeNull(); // fewer than two seasons
    expect(detectSeason(noise(48).map((v) => v * 5 + 20), [12])).toBeNull();
    const line = Array.from({ length: 30 }, (_, t) => 3 * t);
    expect(detectSeason(line, [7, 12])).toBeNull();
    const weekly = Array.from({ length: 28 }, (_, t) => [5, 6, 6, 7, 9, 2, 1][t % 7]);
    expect(detectSeason(weekly, [7])).toBe(7);
    expect(autocorrelation([1, 1, 1], 1)).toBe(0);
    expect(autocorrelation([1, 2, 3], 5)).toBe(0);
  });

  it('fits least squares lines and fills gaps', () => {
    expect(leastSquares([1, 3, null, 7])).toEqual({ slope: 2, intercept: 1 });
    expect(leastSquares([5])).toBeNull();
    expect(leastSquaresXY([
      [2, 2],
      [2, 3],
    ])).toBeNull();
    const fit = leastSquaresXY([
      [0, 1],
      [1, 2],
      [2, 2],
      [3, 4],
    ])!;
    expect(fit.slope).toBeCloseTo(0.9, 9);
    expect(fit.intercept).toBeCloseTo(0.9, 9);
    expect(fillGaps([null, 2, null, null, 8, null])).toEqual([2, 2, 4, 6, 8, 8]);
    expect(fillGaps([null, null])).toBeNull();
  });
});
