import { TestBed } from '@angular/core/testing';
import { CountryCollection, WorldMapService, buildCountryIndex, matchCountry, normalizeCountryKey } from './world-map';

const GEO: CountryCollection = {
  type: 'FeatureCollection',
  features: [
    { properties: { name: 'United Kingdom', iso2: 'GB', iso3: 'GBR', alt: ['United Kingdom of Great Britain and Northern Ireland'] } },
    { properties: { name: 'Czechia', iso2: 'CZ', iso3: 'CZE', alt: ['Czech Republic'] } },
    { properties: { name: 'Bosnia and Herz.', iso2: 'BA', iso3: 'BIH', alt: ['Bosnia and Herzegovina'] } },
    { properties: { name: 'N. Cyprus' } },
  ],
};

describe('world map', () => {
  const index = buildCountryIndex(GEO);

  it('normalises names: case, accents, punctuation, "&" and a leading "the"', () => {
    expect(normalizeCountryKey('  Côte d’Ivoire ')).toBe('cote divoire');
    expect(normalizeCountryKey('The Netherlands')).toBe('netherlands');
    expect(normalizeCountryKey('Bosnia & Herzegovina')).toBe('bosnia and herzegovina');
    expect(normalizeCountryKey('U.S.A.')).toBe('usa');
  });

  it('matches ISO codes, names, alternative names and everyday aliases', () => {
    expect(matchCountry('gb', index)).toBe('United Kingdom');
    expect(matchCountry('GBR', index)).toBe('United Kingdom');
    expect(matchCountry('UK', index)).toBe('United Kingdom');
    expect(matchCountry('england', index)).toBe('United Kingdom');
    expect(matchCountry('czech republic', index)).toBe('Czechia');
    expect(matchCountry('Bosnia & Herzegovina', index)).toBe('Bosnia and Herz.');
    expect(matchCountry('bosnia', index)).toBe('Bosnia and Herz.');
    expect(matchCountry('n cyprus', index)).toBe('N. Cyprus');
    expect(matchCountry('Narnia', index)).toBeNull();
    expect(matchCountry(null, index)).toBeNull();
    expect(matchCountry(true, index)).toBeNull();
    expect(matchCountry('...', index)).toBeNull();
    expect(index.names.length).toBe(4);
  });

  it('loads and registers the map once, and retries after a failure', async () => {
    const service = TestBed.inject(WorldMapService);
    const fetchGeo = jasmine.createSpy('fetch').and.returnValues(Promise.reject(new Error('offline')), Promise.resolve(GEO));
    const register = jasmine.createSpy('register').and.returnValue(Promise.resolve());
    service.fetchGeo = fetchGeo;
    service.register = register;
    await expectAsync(service.load()).toBeRejected();
    const [a, b] = await Promise.all([service.load(), service.load()]);
    expect(a).toBe(b);
    expect(matchCountry('CZ', a)).toBe('Czechia');
    expect(fetchGeo).toHaveBeenCalledTimes(2);
    expect(register).toHaveBeenCalledOnceWith(GEO);
  });

  it('registers the bundled file with ECharts by default', async () => {
    const service = new WorldMapService();
    await service.register(GEO);
    const echarts = await import('echarts');
    expect(echarts.getMap('eb-world')).toBeTruthy();
  });
});
