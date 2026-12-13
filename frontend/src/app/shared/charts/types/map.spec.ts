import { buildChartOption, seriesNames } from '../chart-options';
import { chartNotes } from '../chart-notes';
import { chartPoints, highlightOption, markIndex } from '../chart-points';
import { normalizeOptions } from '../visual-options';
import { MAX_BUBBLE, MIN_BUBBLE, bubbleSize, filledRegions, mapLayout, mapNotes, mapOption, mapPoints } from './map';
import { AnyOption, chartInput, col, measure, result, wellsOf } from './testing/type-fixtures';
import { CountryCollection, WORLD_MAP, buildCountryIndex } from './world-map';

const GEO: CountryCollection = {
  type: 'FeatureCollection',
  features: [
    { properties: { name: 'United States of America', iso2: 'US', iso3: 'USA', alt: ['United States'] } },
    { properties: { name: 'France', iso2: 'FR', iso3: 'FRA' } },
    { properties: { name: "Côte d'Ivoire", iso2: 'CI', iso3: 'CIV', alt: ['Ivory Coast'] } },
  ],
};
const INDEX = buildCountryIndex(GEO);
const country = col('country', { label: 'Country' });
const sales = measure('sales__sum', { label: 'Sales' });
const lat = col('lat', { label: 'Latitude', dataType: 'NUMBER' });
const lon = col('lng', { label: 'Longitude', dataType: 'NUMBER' });
const city = col('city', { label: 'City' });

const COUNTRIES = result(
  [country, sales],
  [
    ['us', 10],
    ['USA', 5],
    ['france', 7],
    ['cote d’ivoire', 2],
    ['Atlantis', 1],
    ['Lemuria', 1],
    ['Mu', 1],
    ['Hyperborea', 1],
    [null, 4],
  ],
);
const CITIES = result(
  [city, lat, lon, sales],
  [
    ['Paris', 48.86, 2.35, 100],
    ['Austin', 30.27, -97.74, 25],
    ['Nowhere', 120, 10, 5],
    ['Blank', null, 1, 5],
  ],
);

describe('map visual', () => {
  it('fills countries matched by code or name, summing spellings, and lists the rest', () => {
    const i = chartInput('MAP', COUNTRIES, {}, { geo: INDEX });
    const layout = mapLayout(i.result, i.options, wellsOf(i));
    expect(layout.mode).toBe('filled');
    const { regions, unmatched } = filledRegions(i.result, layout, INDEX);
    expect(regions.map((r) => [r.name, r.value, r.raws])).toEqual([
      ['United States of America', 15, ['us', 'USA']],
      ['France', 7, ['france']],
      ["Côte d'Ivoire", 2, ['cote d’ivoire']],
    ]);
    expect(unmatched).toEqual(['Atlantis', 'Lemuria', 'Mu', 'Hyperborea']);
    expect(chartNotes(i)).toEqual(['4 locations not found on the map: Atlantis, Lemuria, Mu, …']);
    const o = mapOption(i, wellsOf(i)) as AnyOption;
    const s = o['series'][0];
    expect(s.type).toBe('map');
    expect(s.map).toBe(WORLD_MAP);
    expect(s.data[0]).toEqual({ name: 'United States of America', value: 15, pointIndex: 0 });
    expect(o['visualMap']).toEqual(jasmine.objectContaining({ min: 2, max: 15 }));
    expect(o['tooltip'].formatter({ name: 'France', value: 7 })).toBe('<strong>France</strong>: 7');
  });

  it('cross-filters a country by every spelling that matched it, and fades the others', () => {
    const i = chartInput('MAP', COUNTRIES, {}, { geo: INDEX });
    const points = chartPoints(i);
    expect(points[0][0]!.values.map((v) => v.value)).toEqual(['us', 'USA']);
    const option = buildChartOption(i)!;
    const faded = highlightOption(option, points, [{ country: 'france' }]) as AnyOption;
    expect(faded['series'][0].data[0].itemStyle.opacity).toBe(0.25);
    expect(faded['series'][0].data[1].itemStyle).toBeUndefined();
    expect(markIndex({ name: 'Brazil' }, 7)).toBe(7);
  });

  it('draws bubbles by latitude and longitude, sized by value, skipping invalid coordinates', () => {
    const i = chartInput('MAP', CITIES, {}, { geo: INDEX });
    const layout = mapLayout(i.result, i.options, wellsOf(i));
    expect([layout.mode, layout.latitude, layout.longitude, layout.label]).toEqual(['points', 1, 2, 0]);
    const { points, invalid } = mapPoints(i.result, layout);
    expect(points.map((p) => p.label)).toEqual(['Paris', 'Austin']);
    expect(invalid).toBe(2);
    const o = mapOption(i, wellsOf(i)) as AnyOption;
    expect(o['geo'].map).toBe(WORLD_MAP);
    const s = o['series'][0];
    expect(s.coordinateSystem).toBe('geo');
    expect(s.data[0]).toEqual({ name: 'Paris', value: [2.35, 48.86, 100], pointIndex: 0, symbolSize: MAX_BUBBLE });
    expect(s.data[1].symbolSize).toBeCloseTo(MIN_BUBBLE + (MAX_BUBBLE - MIN_BUBBLE) * 0.5, 9);
    expect(o['tooltip'].formatter({ dataIndex: 1 })).toBe('<strong>Austin</strong><br>Sales: 25');
    expect(o['tooltip'].formatter({ dataIndex: 9 })).toBe('');
    expect(chartNotes(i)).toEqual(['2 rows without a valid latitude and longitude are not shown.']);
    const pts = chartPoints(i);
    expect(pts[0][1]!.values.map((v) => v.value)).toEqual([30.27, -97.74, 'Austin']);
    expect(bubbleSize(null, 10)).toBe(MIN_BUBBLE);
    expect(bubbleSize(5, 0)).toBe(MIN_BUBBLE);
  });

  it('follows the chosen map kind and explains what a point map needs', () => {
    const forcedPoints = chartInput('MAP', COUNTRIES, normalizeOptions({ map: { kind: 'points' } }), { geo: INDEX });
    expect(mapNotes(forcedPoints, wellsOf(forcedPoints))).toEqual(['A point map needs latitude and longitude fields (numbers) in Location.']);
    expect(mapPoints(forcedPoints.result, mapLayout(forcedPoints.result, forcedPoints.options, wellsOf(forcedPoints))).invalid).toBe(9);
    const forcedFilled = chartInput('MAP', CITIES, normalizeOptions({ map: { kind: 'filled' } }), { geo: INDEX });
    const layout = mapLayout(forcedFilled.result, forcedFilled.options, wellsOf(forcedFilled));
    expect([layout.mode, layout.location]).toEqual(['filled', 0]);
    // Unnamed number fields: the first two are latitude and longitude.
    const plain = result([col('a', { dataType: 'NUMBER' }), col('b', { dataType: 'NUMBER' }), sales], [[1, 2, 3]]);
    const auto = chartInput('MAP', plain, {}, { geo: INDEX });
    expect(mapLayout(plain, auto.options, wellsOf(auto))).toEqual(jasmine.objectContaining({ mode: 'points', latitude: 0, longitude: 1, label: null }));
  });

  it('waits for the world map, and reports a masked location', () => {
    const waiting = chartInput('MAP', COUNTRIES);
    expect(buildChartOption(waiting)).toEqual({});
    expect(chartPoints(waiting)).toEqual([]);
    expect(chartNotes(waiting)).toEqual([]);
    const masked = chartInput('MAP', result([{ ...country, masked: true }, sales], [['U***', 1]]), {}, { geo: INDEX });
    expect(chartNotes(masked)).toEqual(['The location field is masked for you, so no country can be placed.']);
    expect((mapOption(masked, wellsOf(masked)) as AnyOption)['series'][0].data).toEqual([]);
    const noLocation = chartInput('MAP', result([sales], [[1]]), {}, { geo: INDEX });
    expect(chartPoints(noLocation)).toEqual([]);
    expect(filledRegions(noLocation.result, mapLayout(noLocation.result, noLocation.options, wellsOf(noLocation)), INDEX).regions).toEqual([]);
    expect(seriesNames('MAP', waiting.options, COUNTRIES)).toEqual([]);
  });
});
