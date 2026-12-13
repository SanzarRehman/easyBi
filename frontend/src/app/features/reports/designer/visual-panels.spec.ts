import { ComponentFixture, TestBed } from '@angular/core/testing';
import { VisualType } from '@core/api/models';
import { VisualOptions, defaultOptions } from '@shared/charts/visual-options';
import { AnalyticsPanelComponent } from './analytics-panel.component';
import { FormatPanelComponent } from './format-panel.component';
import { VisualTypeSettingsComponent } from './visual-type-settings.component';

type Panel = VisualTypeSettingsComponent | AnalyticsPanelComponent;

describe('designer panels of the newer visuals and analytics', () => {
  let el: HTMLElement;
  let emitted: VisualOptions[];
  let fixture: ComponentFixture<Panel>;

  function render<T extends Panel>(component: new (...args: never[]) => T, type: VisualType, options: VisualOptions = defaultOptions(), extra: Record<string, unknown> = {}): T {
    fixture = TestBed.createComponent(component as never) as ComponentFixture<Panel>;
    fixture.componentRef.setInput('type', type);
    fixture.componentRef.setInput('options', options);
    fixture.componentRef.setInput('palette', ['#6d4aff', '#0b98e0']);
    for (const [k, v] of Object.entries(extra)) fixture.componentRef.setInput(k, v);
    emitted = [];
    fixture.componentInstance.optionsChange.subscribe((o) => emitted.push(o));
    fixture.detectChanges();
    el = fixture.nativeElement;
    return fixture.componentInstance as T;
  }

  /** Re-renders with the last emitted options, like the designer does. */
  function rerender(): void {
    fixture.componentRef.setInput('options', emitted.at(-1)!);
    fixture.detectChanges();
  }

  function change(selector: string, value: string | boolean): void {
    const input = el.querySelector(selector) as HTMLInputElement;
    if (typeof value === 'boolean') input.checked = value;
    else input.value = value;
    input.dispatchEvent(new Event('change'));
  }

  function click(selector: string): void {
    (el.querySelector(selector) as HTMLElement).click();
  }

  describe('VisualTypeSettingsComponent', () => {
    it('edits the gauge range, target, measure order and colour bands', () => {
      render(VisualTypeSettingsComponent, 'GAUGE');
      change('#vt-gauge-min', '10');
      expect(emitted.at(-1)!.gauge!.min).toBe(10);
      rerender();
      change('#vt-gauge-max', '');
      expect(emitted.at(-1)!.gauge!.max).toBeNull();
      change('#vt-gauge-target', 'abc');
      expect(emitted.at(-1)!.gauge!.target).toBeNull();
      change('#vt-gauge-target', '75');
      rerender();
      change('#vt-gauge-second', 'max');
      expect(emitted.at(-1)!.gauge).toEqual({ min: 10, max: null, target: 75, secondMeasure: 'max', bands: [] });
      rerender();
      click('[data-test="gauge-add-band"]');
      rerender();
      click('[data-test="gauge-add-band"]');
      rerender();
      expect(emitted.at(-1)!.gauge!.bands.map((b) => b.to)).toEqual([100 / 3, 200 / 3]);
      change('#vt-band-0', '90');
      expect(emitted.at(-1)!.gauge!.bands.map((b) => b.to)).toEqual([200 / 3, 90]); // re-sorted
      rerender();
      (el.querySelector('[data-test="gauge-band-1"] button[aria-label="Remove band 2"]') as HTMLElement).click();
      expect(emitted.at(-1)!.gauge!.bands.length).toBe(1);
    });

    it('edits the funnel order, the waterfall total and colours, and the map kind', () => {
      render(VisualTypeSettingsComponent, 'FUNNEL');
      change('#vt-funnel-sort', 'none');
      expect(emitted.at(-1)!.funnel).toEqual({ sort: 'none' });
      render(VisualTypeSettingsComponent, 'WATERFALL');
      change('[data-test="waterfall-format"] input[type="checkbox"]', false);
      expect(emitted.at(-1)!.waterfall!.total).toBeFalse();
      (el.querySelector('[data-test="waterfall-format"] button[aria-label="Colour #6d4aff"]') as HTMLElement).click();
      expect(emitted.at(-1)!.waterfall!.increase).toBe('#6d4aff');
      render(VisualTypeSettingsComponent, 'MAP');
      change('#vt-map-kind', 'points');
      expect(emitted.at(-1)!.map).toEqual({ kind: 'points' });
      change('#vt-map-kind', 'weird');
      expect(emitted.at(-1)!.map).toEqual({ kind: 'auto' });
      render(VisualTypeSettingsComponent, 'COLUMN');
      expect(el.querySelector('fieldset')).toBeNull();
    });
  });

  describe('AnalyticsPanelComponent', () => {
    const measures = [
      { value: 'amount__sum', label: 'Sum of Amount' },
      { value: 'row_count', label: 'Row count' },
    ];

    it('adds, edits and removes reference lines, keeping the options clean when none are left', () => {
      render(AnalyticsPanelComponent, 'COLUMN', defaultOptions(), { measures });
      change('[data-test="ref-add"]', 'average');
      expect(emitted.at(-1)!.referenceLines).toEqual({ v: 1, lines: [jasmine.objectContaining({ kind: 'average', style: 'dashed' })] });
      rerender();
      change('#ref-measure-0', 'row_count');
      rerender();
      change('#ref-label-0', '  Mean ');
      rerender();
      change('#ref-style-0', 'solid');
      rerender();
      expect(emitted.at(-1)!.referenceLines!.lines[0]).toEqual(jasmine.objectContaining({ measure: 'row_count', label: 'Mean', style: 'solid' }));
      change('#ref-kind-0', 'percentile');
      rerender();
      expect(emitted.at(-1)!.referenceLines!.lines[0]).toEqual(jasmine.objectContaining({ kind: 'percentile', percentile: 90, label: 'Mean', measure: 'row_count' }));
      change('#ref-pct-0', '150');
      expect(emitted.at(-1)!.referenceLines!.lines[0].percentile).toBe(99);
      change('#ref-pct-0', '');
      rerender();
      change('#ref-kind-0', 'band');
      rerender();
      change('#ref-from-0', '5');
      rerender();
      change('#ref-to-0', '9');
      rerender();
      expect(emitted.at(-1)!.referenceLines!.lines[0]).toEqual(jasmine.objectContaining({ kind: 'band', from: 5, to: 9 }));
      change('[data-test="ref-add"]', 'constant');
      rerender();
      change('#ref-value-1', '42');
      rerender();
      expect(emitted.at(-1)!.referenceLines!.lines[1].value).toBe(42);
      click('button[aria-label="Remove line 2"]');
      rerender();
      click('button[aria-label="Remove line 1"]');
      expect('referenceLines' in emitted.at(-1)!).toBeFalse();
      change('[data-test="ref-add"]', 'bogus');
      expect(emitted.length).toBeGreaterThan(0);
    });

    it('offers the X or Y axis for scatter constants', () => {
      const options = { ...defaultOptions(), referenceLines: { v: 1 as const, lines: [{ kind: 'constant' as const, value: 1, percentile: null, from: null, to: null, measure: null, axis: 'value' as const, label: null, color: null, style: 'dashed' as const }] } };
      render(AnalyticsPanelComponent, 'SCATTER', options, { measures });
      change('#ref-axis-0', 'x');
      expect(emitted.at(-1)!.referenceLines!.lines[0].axis).toBe('x');
      render(AnalyticsPanelComponent, 'PIE');
      expect(el.querySelector('[data-test="reference-lines"]')).toBeNull();
      expect(el.querySelector('[data-test="trend-forecast"]')).toBeNull();
    });

    it('turns the trend line and the forecast on and off and edits the forecast', () => {
      const dated = { ...defaultOptions(), wells: { category: [{ field: 'created', timeGrain: 'MONTH' as const }], series: [], values: [{ field: 'amount', aggregation: 'SUM' as const }], lineValues: [] } };
      render(AnalyticsPanelComponent, 'LINE', dated, { series: [{ key: 'N', name: 'N' }, { key: 'S', name: 'S' }] });
      change('[data-test="trend-toggle"]', true);
      expect(emitted.at(-1)!.trendLine).toEqual({ show: true });
      rerender();
      change('[data-test="trend-toggle"]', false);
      expect('trendLine' in emitted.at(-1)!).toBeFalse();
      rerender();
      change('[data-test="forecast-toggle"]', true);
      expect(emitted.at(-1)!.forecast).toEqual(jasmine.objectContaining({ v: 1, show: true, horizon: 6, confidence: 95 }));
      rerender();
      change('#fc-horizon', '120');
      rerender();
      change('#fc-confidence', '80');
      rerender();
      change('#fc-season', 'period');
      rerender();
      change('#fc-period', '4');
      rerender();
      change('#fc-series', 'S');
      rerender();
      expect(emitted.at(-1)!.forecast).toEqual(jasmine.objectContaining({ horizon: 60, confidence: 80, seasonality: 'period', period: 4, series: 'S' }));
      change('#fc-horizon', '');
      rerender();
      change('#fc-period', '');
      rerender();
      change('#fc-season', 'none');
      rerender();
      expect(emitted.at(-1)!.forecast).toEqual(jasmine.objectContaining({ horizon: 6, period: null, seasonality: 'none' }));
      change('[data-test="forecast-toggle"]', false);
      expect('forecast' in emitted.at(-1)!).toBeFalse();
    });

    it('disables the forecast without a time-grained axis', () => {
      render(AnalyticsPanelComponent, 'AREA');
      expect((el.querySelector('[data-test="forecast-toggle"]') as HTMLInputElement).disabled).toBeTrue();
      expect(el.textContent).toContain('A forecast needs a date');
      render(AnalyticsPanelComponent, 'COLUMN');
      expect(el.querySelector('[data-test="forecast-toggle"]')).toBeNull();
      expect(el.querySelector('[data-test="trend-toggle"]')).not.toBeNull();
    });
  });

  describe('FormatPanelComponent with the newer visuals', () => {
    function format(type: VisualType): HTMLElement {
      const f = TestBed.createComponent(FormatPanelComponent);
      f.componentRef.setInput('type', type);
      f.componentRef.setInput('options', defaultOptions());
      f.detectChanges();
      return f.nativeElement;
    }

    it('shows labels without a legend where the visual has none, and the type settings', () => {
      const funnel = format('FUNNEL');
      expect(funnel.querySelector('#fp-legend')).toBeNull();
      expect(funnel.textContent).toContain('Data labels');
      expect(funnel.querySelector('[data-test="funnel-format"]')).not.toBeNull();
      const gauge = format('GAUGE');
      expect(gauge.textContent).not.toContain('Data labels');
      expect(gauge.querySelector('[data-test="gauge-format"]')).not.toBeNull();
      const waterfall = format('WATERFALL');
      expect(waterfall.querySelector('#fp-legend')).not.toBeNull();
      expect(waterfall.querySelector('#fp-x')).not.toBeNull();
      expect(format('LINE').querySelector('[data-test="reference-lines"]')).not.toBeNull();
    });
  });
});
