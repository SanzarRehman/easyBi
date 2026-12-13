// Round axis bounds: the nearest 1, 2, 2.5 or 5 times a power of ten above or below a value.

/** A round number at or above v (1, 2, 2.5, 5 times a power of ten). */
export function niceUp(v: number): number {
  if (v === 0 || !Number.isFinite(v)) return v;
  if (v < 0) return -niceDown(-v);
  const exp = Math.pow(10, Math.floor(Math.log10(v)));
  const step = [1, 2, 2.5, 5, 10].find((s) => s * exp >= v - 1e-12) ?? 10;
  return step * exp;
}

/** A round number at or below v. */
export function niceDown(v: number): number {
  if (v === 0 || !Number.isFinite(v)) return v;
  if (v < 0) return -niceUp(-v);
  const exp = Math.pow(10, Math.floor(Math.log10(v)));
  const step = [10, 5, 2.5, 2, 1].find((s) => s * exp <= v + 1e-12) ?? 1;
  return step * exp;
}
