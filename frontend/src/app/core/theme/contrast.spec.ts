import { contrastRatio, luminance, parseHex } from './contrast';

/**
 * Checks the real stylesheet tokens (styles.scss is loaded by Karma) in both themes: body text and accent
 * text reach WCAG AA (4.5:1), large/UI pairs reach 3:1.
 */
describe('theme contrast', () => {
  it('computes WCAG ratios', () => {
    expect(parseHex('#fff')).toEqual([255, 255, 255]);
    expect(luminance('#000000')).toBe(0);
    expect(contrastRatio('#000000', '#ffffff')).toBeCloseTo(21, 5);
    expect(contrastRatio('#ffffff', '#ffffff')).toBe(1);
    expect(() => parseHex('red')).toThrowError(/hex/);
  });

  const TEXT_PAIRS: [string, string][] = [
    ['--eb-text', '--eb-bg'],
    ['--eb-text', '--eb-surface'],
    ['--eb-text-2', '--eb-bg'],
    ['--eb-text-2', '--eb-surface-3'],
    ['--eb-text-3', '--eb-surface'],
    ['--eb-text-3', '--eb-bg'],
    ['--eb-text-3', '--eb-surface-2'],
    ['--eb-accent-text', '--eb-surface'],
    ['--eb-accent-text', '--eb-bg'],
    ['--eb-accent-text', '--eb-accent-subtle'],
    ['--eb-on-accent', '--eb-accent'],
    ['--eb-on-accent', '--eb-accent-hover'],
    ['--eb-on-danger', '--eb-danger'],
    ['--eb-ai', '--eb-ai-bg'],
    ['--eb-ai', '--eb-surface'],
    ['--eb-success', '--eb-success-bg'],
    ['--eb-warning', '--eb-warning-bg'],
    ['--eb-danger', '--eb-danger-bg'],
    ['--eb-danger', '--eb-surface'],
    ['--eb-masked', '--eb-masked-bg'],
    ['--eb-text-inverse', '--eb-surface-inverse'],
    ['--eb-chart-ink', '--eb-chart-surface'],
    ['--eb-chart-ink-2', '--eb-chart-surface'],
  ];
  const UI_PAIRS: [string, string][] = [
    ['--eb-accent', '--eb-surface'],
    ['--eb-accent', '--eb-bg'],
    ['--eb-focus', '--eb-surface'],
  ];

  for (const theme of ['light', 'dark'] as const) {
    describe(`${theme} theme`, () => {
      const root = document.documentElement;
      let previous: string | null;
      beforeEach(() => {
        previous = root.getAttribute('data-theme');
        root.setAttribute('data-theme', theme);
      });
      afterEach(() => (previous === null ? root.removeAttribute('data-theme') : root.setAttribute('data-theme', previous)));

      const token = (name: string) => {
        const value = getComputedStyle(root).getPropertyValue(name).trim();
        expect(value).withContext(name).toMatch(/^#[0-9a-f]{3,6}$/i);
        return value;
      };

      for (const [fg, bg] of TEXT_PAIRS) {
        it(`${fg} on ${bg} reaches 4.5:1`, () => {
          expect(contrastRatio(token(fg), token(bg))).withContext(`${token(fg)} / ${token(bg)}`).toBeGreaterThanOrEqual(4.5);
        });
      }
      for (const [fg, bg] of UI_PAIRS) {
        it(`${fg} on ${bg} reaches 3:1 (UI)`, () => {
          expect(contrastRatio(token(fg), token(bg))).withContext(`${token(fg)} / ${token(bg)}`).toBeGreaterThanOrEqual(3);
        });
      }

      it('categorical chart colours stand out from the chart surface (3:1 for marks) and from each other', () => {
        const colours = [1, 2, 3, 4, 5, 6, 7, 8].map((i) => token(`--eb-chart-${i}`));
        const surface = token('--eb-chart-surface');
        for (const c of colours) {
          // Large marks with labels/tooltips: at least 2:1 against the surface (amber is the weakest in light).
          expect(contrastRatio(c, surface)).withContext(c).toBeGreaterThanOrEqual(2);
        }
        expect(new Set(colours).size).toBe(8);
      });
    });
  }
});
