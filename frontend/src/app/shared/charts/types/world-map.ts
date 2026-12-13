// The world map of the MAP visual: country outlines bundled with the app (public/assets/geo/world-countries.json,
// Natural Earth, public domain), fetched only when a map first renders and registered with ECharts as WORLD_MAP.
// No tile servers, no keys. Countries are matched by English name, alternative name, ISO-2 or ISO-3 code, tolerant
// of case, accents and punctuation.

import { Injectable } from '@angular/core';
import { CellValue } from '@core/api/models';

export const WORLD_MAP = 'eb-world';
export const WORLD_URL = 'assets/geo/world-countries.json';

interface CountryProperties {
  name: string;
  iso2?: string;
  iso3?: string;
  alt?: string[];
}

export interface CountryCollection {
  type: 'FeatureCollection';
  features: { properties: CountryProperties }[];
}

export interface CountryIndex {
  /** Normalised name or code → the feature's `name` (the region name ECharts uses). */
  lookup: ReadonlyMap<string, string>;
  /** Every feature name. */
  names: readonly string[];
}

/** Everyday names the data often uses, by ISO-3 code. */
const ALIASES: Readonly<Record<string, string>> = {
  usa: 'USA',
  us: 'USA',
  'united states of america': 'USA',
  uk: 'GBR',
  'great britain': 'GBR',
  britain: 'GBR',
  england: 'GBR',
  scotland: 'GBR',
  wales: 'GBR',
  'northern ireland': 'GBR',
  'korea republic of': 'KOR',
  korea: 'KOR',
  'korea democratic peoples republic of': 'PRK',
  dprk: 'PRK',
  'czech republic': 'CZE',
  'ivory coast': 'CIV',
  drc: 'COD',
  'dr congo': 'COD',
  'democratic republic of congo': 'COD',
  'congo brazzaville': 'COG',
  'congo kinshasa': 'COD',
  'viet nam': 'VNM',
  'iran islamic republic of': 'IRN',
  'lao pdr': 'LAO',
  'russian federation': 'RUS',
  turkiye: 'TUR',
  holland: 'NLD',
  uae: 'ARE',
  bosnia: 'BIH',
  macedonia: 'MKD',
  swaziland: 'SWZ',
  eswatini: 'SWZ',
  burma: 'MMR',
  'east timor': 'TLS',
  'cape verde': 'CPV',
  'vatican city': 'VAT',
  'holy see': 'VAT',
  macau: 'MAC',
  'tanzania united republic of': 'TZA',
  'bolivia plurinational state of': 'BOL',
  'venezuela bolivarian republic of': 'VEN',
  'moldova republic of': 'MDA',
  'syrian arab republic': 'SYR',
};

/** Lower case, accents and punctuation removed, "&" as "and", a leading "the" dropped. */
export function normalizeCountryKey(text: string): string {
  return text
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/['’.]/g, '')
    .replace(/[^a-z0-9]+/g, ' ')
    .trim()
    .replace(/^the /, '');
}

/** The lookup of a feature collection: codes first, then names, then alternative names, then the aliases. */
export function buildCountryIndex(geo: CountryCollection): CountryIndex {
  const lookup = new Map<string, string>();
  const byIso3 = new Map<string, string>();
  const put = (key: string | undefined, name: string) => {
    const k = key ? normalizeCountryKey(key) : '';
    if (k && !lookup.has(k)) lookup.set(k, name);
  };
  const props = geo.features.map((f) => f.properties).filter((p) => p && typeof p.name === 'string');
  for (const p of props) {
    put(p.iso2, p.name);
    put(p.iso3, p.name);
    if (p.iso3) byIso3.set(p.iso3.toUpperCase(), p.name);
  }
  for (const p of props) put(p.name, p.name);
  for (const p of props) (p.alt ?? []).forEach((a) => put(a, p.name));
  for (const [alias, iso3] of Object.entries(ALIASES)) {
    const name = byIso3.get(iso3);
    if (name) put(alias, name);
  }
  return { lookup, names: props.map((p) => p.name) };
}

/** The map region a value names, or null. */
export function matchCountry(value: CellValue, index: CountryIndex): string | null {
  if (value === null || value === undefined || typeof value === 'boolean') return null;
  const key = normalizeCountryKey(String(value));
  return key ? (index.lookup.get(key) ?? null) : null;
}

/** Loads and registers the world map once per app (concurrent callers share the request). */
@Injectable({ providedIn: 'root' })
export class WorldMapService {
  private loading: Promise<CountryIndex> | null = null;

  /** Overridable in tests: how the file is fetched and how the map is registered with ECharts. */
  fetchGeo: () => Promise<CountryCollection> = () =>
    fetch(WORLD_URL).then((r) => {
      if (!r.ok) throw new Error(`The world map could not be loaded (${r.status})`);
      return r.json() as Promise<CountryCollection>;
    });
  register: (geo: CountryCollection) => Promise<void> = (geo) =>
    import('echarts').then((echarts) => echarts.registerMap(WORLD_MAP, geo as unknown as Parameters<typeof echarts.registerMap>[1]));

  load(): Promise<CountryIndex> {
    if (!this.loading) {
      this.loading = this.fetchGeo()
        .then((geo) => this.register(geo).then(() => buildCountryIndex(geo)))
        .catch((e) => {
          this.loading = null;
          throw e;
        });
    }
    return this.loading;
  }
}
