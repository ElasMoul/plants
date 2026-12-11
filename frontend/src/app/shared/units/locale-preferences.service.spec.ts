import { Injector } from '@angular/core';
import { of, throwError } from 'rxjs';
import { UserPreferences } from '@plantpal/shared-core';
import { LocalePreferencesService, activeLocale, detectTimeZone } from './locale-preferences.service';
import { LocaleDatePipe, LocaleNumberPipe, UnitPipe } from './unit.pipes';

const prefs = (over: Partial<UserPreferences>): UserPreferences => ({ ...over }) as UserPreferences;

function serviceWith(user: Partial<Record<'getPreferences' | 'updateTimeZone', jest.Mock>>) {
  const injector = { get: jest.fn(() => user) } as unknown as Injector;
  return new LocalePreferencesService(injector);
}

describe('LocalePreferencesService (PLA-132)', () => {
  const zone = detectTimeZone();

  it('starts metric with no stored zone', () => {
    const service = serviceWith({});
    expect(service.unitSystem()).toBe('METRIC');
    expect(service.timeZone()).toBeNull();
  });

  it('applies the effective unit system, then the stored one, then metric', () => {
    const service = serviceWith({ updateTimeZone: jest.fn(() => of({ data: prefs({ timeZone: zone ?? undefined }) })) });
    service.apply(prefs({ effectiveUnitSystem: 'IMPERIAL', unitSystem: 'METRIC', timeZone: zone ?? undefined }));
    expect(service.unitSystem()).toBe('IMPERIAL');
    service.apply(prefs({ unitSystem: 'IMPERIAL', timeZone: zone ?? undefined }));
    expect(service.unitSystem()).toBe('IMPERIAL');
    service.apply(prefs({ timeZone: zone ?? undefined }));
    expect(service.unitSystem()).toBe('METRIC');
  });

  it('does not send the zone again when the stored one matches the browser', () => {
    const updateTimeZone = jest.fn();
    const service = serviceWith({ updateTimeZone });
    service.apply(prefs({ timeZone: zone ?? undefined }));
    expect(updateTimeZone).not.toHaveBeenCalled();
    expect(service.timeZone()).toBe(zone);
  });

  it('stores the browser zone when it differs from the saved one', () => {
    const updateTimeZone = jest.fn(() => of({ data: prefs({ timeZone: 'Africa/Casablanca' }) }));
    const service = serviceWith({ updateTimeZone });
    service.apply(prefs({ timeZone: 'Pacific/Not_A_Real_Zone' }));
    if (zone) {
      expect(updateTimeZone).toHaveBeenCalledWith(zone);
      expect(service.timeZone()).toBe('Africa/Casablanca');
    }
  });

  it('keeps the browser zone when the saved answer has none, and ignores a failed save', () => {
    const service = serviceWith({ updateTimeZone: jest.fn(() => of({ data: prefs({}) })) });
    service.apply(prefs({ timeZone: 'Pacific/Not_A_Real_Zone' }));
    if (zone) expect(service.timeZone()).toBe(zone);
    const failing = serviceWith({ updateTimeZone: jest.fn(() => throwError(() => new Error('offline'))) });
    expect(() => failing.apply(prefs({ timeZone: 'Pacific/Not_A_Real_Zone' }))).not.toThrow();
  });

  it('loads the preferences and survives a failed load', () => {
    const getPreferences = jest.fn(() => of({ data: prefs({ unitSystem: 'IMPERIAL', timeZone: zone ?? undefined }) }));
    const service = serviceWith({ getPreferences, updateTimeZone: jest.fn() });
    service.load();
    expect(service.unitSystem()).toBe('IMPERIAL');
    const failing = serviceWith({ getPreferences: jest.fn(() => throwError(() => new Error('401'))) });
    expect(() => failing.load()).not.toThrow();
    expect(failing.unitSystem()).toBe('METRIC');
  });

  it('gives a locale for the active language', () => {
    expect(activeLocale()).toMatch(/^[a-z]{2}/);
  });
});

describe('unit pipes (PLA-132)', () => {
  it('format through the service signals', () => {
    const service = serviceWith({});
    expect(new UnitPipe(service).transform(18, 'temperature')).toBe('18 °C');
    service.unitSystem.set('IMPERIAL');
    expect(new UnitPipe(service).transform(18, 'temperature')).toBe('64 °F');
    expect(new UnitPipe(service).transform(2, 'length', false)).toBe('6.6 ft');
    expect(new UnitPipe(service).transform(2, 'volume', false)).toBe('0.53 gal');
    expect(new LocaleDatePipe(service).transform(null)).toBe('');
    expect(new LocaleDatePipe(service).transform('2026-01-02T10:00:00Z', 'shortDate')).not.toBe('');
    expect(new LocaleNumberPipe().transform(1.5)).not.toBe('');
    expect(new LocaleNumberPipe().transform(null)).toBe('');
  });
});
