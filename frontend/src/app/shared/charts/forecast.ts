// Forecasting and trend maths for charts, as pure functions (no DOM, no ECharts).
//
// Holt-Winters additive (level, trend, season; ETS(A,A,A)) when there are at least two full seasons; Holt's linear
// trend (ETS(A,A,N)) with fewer, or without seasonality; a flat line at the average, with a warning, below 4 points.
// Smoothing parameters are fitted by a grid search minimising the squared one-step-ahead errors. Prediction intervals
// use the ETS variance formulas (Hyndman et al., "Forecasting with Exponential Smoothing", ch. 6), so they widen
// with the horizon.

export type ForecastMethod = 'holt-winters' | 'holt' | 'flat';

export interface SmoothingParams {
  alpha: number;
  beta: number;
  gamma: number;
}

export interface ForecastOptions {
  horizon: number;
  /** Prediction interval coverage in percent. */
  confidence: 80 | 95;
  /** Season length in periods; null = no seasonality. */
  season: number | null;
  /** Fixed smoothing parameters (tests, reproducibility); fitted when absent. */
  params?: SmoothingParams;
}

export interface ForecastResult {
  method: ForecastMethod;
  season: number | null;
  forecast: number[];
  lower: number[];
  upper: number[];
  /** One-step-ahead fitted values of the input (null where the model had no prediction yet). */
  fitted: (number | null)[];
  params: SmoothingParams;
  /** Standard deviation of the one-step-ahead errors. */
  sigma: number;
  warning: string | null;
}

export const MIN_POINTS = 4;
const GRID = [0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9];
const Z: Record<80 | 95, number> = { 80: 1.2815515655446004, 95: 1.959963984540054 };

export function zScore(confidence: 80 | 95): number {
  return Z[confidence];
}

function mean(values: readonly number[]): number {
  return values.reduce((a, b) => a + b, 0) / values.length;
}

interface Fit {
  level: number;
  trend: number;
  /** Seasonal components by phase (t mod m); empty without seasonality. */
  season: number[];
  sse: number;
  errors: number;
  fitted: (number | null)[];
}

/** Holt's linear trend: level from the first value, trend from the first difference. */
export function holtFit(values: readonly number[], alpha: number, beta: number): Fit {
  let level = values[0];
  let trend = values[1] - values[0];
  let sse = 0;
  const fitted: (number | null)[] = [null];
  for (let t = 1; t < values.length; t++) {
    const prediction = level + trend;
    fitted.push(prediction);
    const error = values[t] - prediction;
    sse += error * error;
    const previous = level;
    level = alpha * values[t] + (1 - alpha) * (level + trend);
    trend = beta * (level - previous) + (1 - beta) * trend;
  }
  return { level, trend, season: [], sse, errors: values.length - 1, fitted };
}

/**
 * Holt-Winters additive with season length m (needs at least 2m values). Initial state at the end of the first season:
 * trend from the means of the first two seasons, level = the first season's mean moved to its last period, seasonal
 * components = the first season's deviations from that line, so a series that is exactly trend + season is fitted
 * without error.
 */
export function holtWintersFit(values: readonly number[], m: number, alpha: number, beta: number, gamma: number): Fit {
  const first = mean(values.slice(0, m));
  const second = mean(values.slice(m, 2 * m));
  let trend = (second - first) / m;
  const centre = (m - 1) / 2;
  let level = first + trend * (m - 1 - centre);
  const season = Array.from({ length: m }, (_, i) => values[i] - (first + trend * (i - centre)));
  const fitted: (number | null)[] = Array.from({ length: m }, () => null);
  let sse = 0;
  for (let t = m; t < values.length; t++) {
    const phase = t % m;
    const prediction = level + trend + season[phase];
    fitted.push(prediction);
    const error = values[t] - prediction;
    sse += error * error;
    const previous = level;
    level = alpha * (values[t] - season[phase]) + (1 - alpha) * (level + trend);
    trend = beta * (level - previous) + (1 - beta) * trend;
    season[phase] = gamma * (values[t] - level) + (1 - gamma) * season[phase];
  }
  return { level, trend, season, sse, errors: values.length - m, fitted };
}

/** The parameters on the grid with the smallest squared one-step errors (first found wins ties). */
export function fitParams(values: readonly number[], season: number | null): SmoothingParams {
  let best: SmoothingParams = { alpha: 0.5, beta: 0.1, gamma: 0 };
  let bestSse = Infinity;
  for (const alpha of GRID) {
    for (const beta of GRID) {
      if (season === null) {
        const { sse } = holtFit(values, alpha, beta);
        if (sse < bestSse - 1e-9) {
          bestSse = sse;
          best = { alpha, beta, gamma: 0 };
        }
        continue;
      }
      for (const gamma of GRID) {
        const { sse } = holtWintersFit(values, season, alpha, beta, gamma);
        if (sse < bestSse - 1e-9) {
          bestSse = sse;
          best = { alpha, beta, gamma };
        }
      }
    }
  }
  return best;
}

/** Variance multiplier of the h-step forecast (times sigma²): ETS(A,A,N), plus the seasonal term for ETS(A,A,A). */
export function varianceFactor(h: number, p: SmoothingParams, season: number | null): number {
  const { alpha, beta, gamma } = p;
  let v = 1 + (h - 1) * (alpha * alpha + alpha * beta * h + (beta * beta * h * (2 * h - 1)) / 6);
  if (season) {
    const k = Math.floor((h - 1) / season);
    v += gamma * k * (2 * alpha + gamma + beta * season * (k + 1));
  }
  return v;
}

function flat(values: readonly number[], options: ForecastOptions): ForecastResult {
  const n = values.length;
  const avg = n ? mean(values) : 0;
  const sigma = n > 1 ? Math.sqrt(values.reduce((s, v) => s + (v - avg) * (v - avg), 0) / (n - 1)) : 0;
  const z = zScore(options.confidence);
  const forecast = Array.from({ length: options.horizon }, () => avg);
  const width = forecast.map((_, i) => z * sigma * Math.sqrt(1 + (i + 1) / Math.max(1, n)));
  return {
    method: 'flat',
    season: null,
    forecast,
    lower: forecast.map((f, i) => f - width[i]),
    upper: forecast.map((f, i) => f + width[i]),
    fitted: values.map(() => avg),
    params: { alpha: 0, beta: 0, gamma: 0 },
    sigma,
    warning: n ? `Only ${n} point${n === 1 ? '' : 's'}: the forecast is a flat line at the average.` : 'No data to forecast.',
  };
}

/** Forecasts `horizon` periods after the last value. Non-finite values are not allowed (fill gaps first). */
export function forecastSeries(values: readonly number[], options: ForecastOptions): ForecastResult {
  const horizon = Math.max(0, Math.round(options.horizon));
  const opts = { ...options, horizon };
  if (values.length < MIN_POINTS) return flat(values, opts);
  const requested = options.season && options.season >= 2 ? Math.round(options.season) : null;
  const season = requested && values.length >= 2 * requested ? requested : null;
  const warning = requested && !season ? `Fewer than two seasons of ${requested} periods: forecast without seasonality.` : null;
  const params = options.params ?? fitParams(values, season);
  const fit = season ? holtWintersFit(values, season, params.alpha, params.beta, params.gamma) : holtFit(values, params.alpha, params.beta);
  const sigma = Math.sqrt(fit.sse / Math.max(1, fit.errors));
  const z = zScore(options.confidence);
  const n = values.length;
  const forecast: number[] = [];
  const lower: number[] = [];
  const upper: number[] = [];
  for (let h = 1; h <= horizon; h++) {
    const seasonal = season ? fit.season[(n - 1 + h) % season] : 0;
    const f = fit.level + h * fit.trend + seasonal;
    const width = z * sigma * Math.sqrt(varianceFactor(h, params, season));
    forecast.push(f);
    lower.push(f - width);
    upper.push(f + width);
  }
  return {
    method: season ? 'holt-winters' : 'holt',
    season,
    forecast,
    lower,
    upper,
    fitted: fit.fitted,
    params: season ? params : { ...params, gamma: 0 },
    sigma,
    warning,
  };
}

/** Residuals of a least-squares line through the values (x = index). */
function detrend(values: readonly number[]): number[] {
  const line = leastSquares(values);
  return line ? values.map((v, i) => v - (line.intercept + line.slope * i)) : [...values];
}

/** Autocorrelation of the values at `lag` (0 when undefined). */
export function autocorrelation(values: readonly number[], lag: number): number {
  const n = values.length;
  if (lag <= 0 || lag >= n) return 0;
  const avg = mean(values);
  let num = 0;
  let den = 0;
  for (let t = 0; t < n; t++) {
    den += (values[t] - avg) * (values[t] - avg);
    if (t + lag < n) num += (values[t] - avg) * (values[t + lag] - avg);
  }
  return den === 0 ? 0 : num / den;
}

/** Season lengths worth trying for a time grain (the calendar's own cycles first). */
export const GRAIN_SEASONS: Readonly<Record<string, readonly number[]>> = {
  DAY: [7],
  WEEK: [52],
  MONTH: [12],
  QUARTER: [4],
  YEAR: [],
};

/** Below this autocorrelation of the detrended series a candidate season is not seasonality. */
export const SEASON_THRESHOLD = 0.3;

/**
 * The season length among `candidates` with the strongest autocorrelation of the detrended values, when it is at
 * least SEASON_THRESHOLD and the series covers two seasons; else null.
 */
export function detectSeason(values: readonly number[], candidates: readonly number[]): number | null {
  const residuals = detrend(values);
  let best: number | null = null;
  let bestScore = SEASON_THRESHOLD;
  for (const m of candidates) {
    if (m < 2 || values.length < 2 * m) continue;
    const score = autocorrelation(residuals, m);
    if (score >= bestScore) {
      bestScore = score;
      best = m;
    }
  }
  return best;
}

export interface LeastSquares {
  slope: number;
  intercept: number;
}

/** Ordinary least squares y = intercept + slope * x over the points; null with fewer than 2 distinct x. */
export function leastSquaresXY(points: readonly (readonly [number, number])[]): LeastSquares | null {
  let n = 0;
  let sx = 0;
  let sy = 0;
  let sxx = 0;
  let sxy = 0;
  for (const [x, y] of points) {
    if (!Number.isFinite(x) || !Number.isFinite(y)) continue;
    n++;
    sx += x;
    sy += y;
    sxx += x * x;
    sxy += x * y;
  }
  if (n < 2) return null;
  const den = n * sxx - sx * sx;
  if (Math.abs(den) < 1e-12) return null;
  const slope = (n * sxy - sx * sy) / den;
  return { slope, intercept: (sy - slope * sx) / n };
}

/** Ordinary least squares y = intercept + slope * index over the non-null values; null with fewer than 2. */
export function leastSquares(values: readonly (number | null)[]): LeastSquares | null {
  const points: [number, number][] = [];
  values.forEach((y, x) => {
    if (y !== null && Number.isFinite(y)) points.push([x, y]);
  });
  return leastSquaresXY(points);
}

/** Fills nulls inside the series by straight lines between neighbours; leading / trailing nulls copy the nearest. */
export function fillGaps(values: readonly (number | null)[]): number[] | null {
  const known = values.map((v, i) => (v === null || !Number.isFinite(v) ? -1 : i)).filter((i) => i >= 0);
  if (!known.length) return null;
  return values.map((v, i) => {
    if (v !== null && Number.isFinite(v)) return v;
    const after = known.find((k) => k > i);
    const before = [...known].reverse().find((k) => k < i);
    if (before === undefined) return values[after!] as number;
    if (after === undefined) return values[before] as number;
    const a = values[before] as number;
    const b = values[after] as number;
    return a + ((b - a) * (i - before)) / (after - before);
  });
}
