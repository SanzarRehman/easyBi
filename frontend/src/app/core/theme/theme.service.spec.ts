import { DOCUMENT } from '@angular/common';
import { TestBed } from '@angular/core/testing';
import { PERSISTENT_STORAGE } from '../browser';
import { ThemeService } from './theme.service';

describe('ThemeService', () => {
  let stored: Record<string, string>;

  function create(initial?: string): ThemeService {
    stored = initial ? { 'easybi.theme': initial } : {};
    TestBed.configureTestingModule({
      providers: [
        {
          provide: PERSISTENT_STORAGE,
          useValue: { getItem: (k: string) => stored[k] ?? null, setItem: (k: string, v: string) => (stored[k] = v) },
        },
      ],
    });
    return TestBed.inject(ThemeService);
  }

  afterEach(() => TestBed.inject(DOCUMENT).documentElement.setAttribute('data-theme', 'light'));

  it('starts light and applies the theme to <html>', () => {
    const service = create();
    TestBed.flushEffects();
    expect(service.theme()).toBe('light');
    expect(TestBed.inject(DOCUMENT).documentElement.getAttribute('data-theme')).toBe('light');
  });

  it('restores a stored dark theme and toggles back', () => {
    const service = create('dark');
    TestBed.flushEffects();
    expect(TestBed.inject(DOCUMENT).documentElement.getAttribute('data-theme')).toBe('dark');
    service.toggle();
    TestBed.flushEffects();
    expect(service.theme()).toBe('light');
    expect(stored['easybi.theme']).toBe('light');
  });

  it('ignores garbage in storage', () => {
    expect(create('purple').theme()).toBe('light');
  });
});
