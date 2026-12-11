export type UnitSystem = 'METRIC' | 'IMPERIAL';
export type UnitKind = 'temperature' | 'length' | 'volume';

const CM_PER_INCH = 2.54;
const FEET_PER_METRE = 3.28084;
const ML_PER_FL_OZ = 29.5735;
const LITRES_PER_GALLON = 3.78541;

const round = (value: number, digits: number): number => {
  const factor = 10 ** digits;
  return Math.round((value + Number.EPSILON) * factor) / factor;
};

/** One decimal below 10, whole numbers above - keeps converted advice readable. */
const compact = (value: number): number => (Math.abs(value) < 10 ? round(value, 1) : Math.round(value));

export const celsiusToFahrenheit = (c: number): number => Math.round((c * 9) / 5 + 32);
export const cmToInches = (cm: number): number => compact(cm / CM_PER_INCH);
export const metresToFeet = (m: number): number => compact(m * FEET_PER_METRE);
export const mlToFlOz = (ml: number): number => compact(ml / ML_PER_FL_OZ);
export const litresToGallons = (l: number): number => round(l / LITRES_PER_GALLON, 2);

type Formatter = (value: number) => string;

/** [metric, imperial] formatters per kind; length and volume have a small and a large scale. */
const FORMATS: Record<UnitKind, { small: [Formatter, Formatter]; large: [Formatter, Formatter] }> = {
  temperature: {
    small: [v => `${round(v, 1)} °C`, v => `${celsiusToFahrenheit(v)} °F`],
    large: [v => `${round(v, 1)} °C`, v => `${celsiusToFahrenheit(v)} °F`],
  },
  length: {
    small: [v => `${round(v, 1)} cm`, v => `${cmToInches(v)} in`],
    large: [v => `${round(v, 2)} m`, v => `${metresToFeet(v)} ft`],
  },
  volume: {
    small: [v => `${round(v, 1)} ml`, v => `${mlToFlOz(v)} fl oz`],
    large: [v => `${round(v, 2)} l`, v => `${litresToGallons(v)} gal`],
  },
};

/** Format a canonical metric value in the chosen system, e.g. 18 temperature IMPERIAL gives `64 °F`. */
export function formatUnit(value: number | null | undefined, kind: UnitKind, system: UnitSystem, small = true): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '';
  const scale = small ? FORMATS[kind].small : FORMATS[kind].large;
  return scale[system === 'IMPERIAL' ? 1 : 0](value);
}

const NUM = String.raw`\d+(?:[.,]\d+)?`;
const RANGE = String.raw`(${NUM})(?:\s*(?:[–—-]|to)\s*(${NUM}))?`;
const parse = (raw: string): number => Number(raw.replace(',', '.'));

function convertRange(
  match: string, a: string, b: string | undefined, convert: (n: number) => number, suffix: string,
): string {
  const decimalComma = a.includes(',') || (b?.includes(',') ?? false);
  const out = (n: number) => (decimalComma ? String(n).replace('.', ',') : String(n));
  const first = out(convert(parse(a)));
  if (b === undefined) return `${first} ${suffix}`;
  const sep = /to/.test(match) ? ' to ' : '–';
  return `${first}${sep}${out(convert(parse(b)))} ${suffix}`;
}

/**
 * Rewrites metric quantities in free text (AI care advice) to imperial. Metric text is returned
 * untouched; anything that does not match a known pattern is left as written.
 */
export function convertUnitsInText(text: string | null | undefined, system: UnitSystem): string {
  if (!text) return text ?? '';
  if (system !== 'IMPERIAL') return text;
  return text
    .replace(new RegExp(String.raw`${RANGE}\s*°\s*C(?![A-Za-z])`, 'g'),
      (m, a, b) => convertRange(m, a, b, celsiusToFahrenheit, '°F'))
    .replace(new RegExp(String.raw`${RANGE}\s*cm(?![A-Za-z])`, 'g'),
      (m, a, b) => convertRange(m, a, b, cmToInches, 'in'))
    .replace(new RegExp(String.raw`${RANGE}\s*m(?![A-Za-z²³])`, 'g'),
      (m, a, b) => convertRange(m, a, b, metresToFeet, 'ft'))
    .replace(new RegExp(String.raw`${RANGE}\s*(?:ml|mL|ML)(?![A-Za-z])`, 'g'),
      (m, a, b) => convertRange(m, a, b, mlToFlOz, 'fl oz'))
    .replace(new RegExp(String.raw`${RANGE}\s*(?:litres?|liters?|[lL])(?![A-Za-z])`, 'g'),
      (m, a, b) => convertRange(m, a, b, litresToGallons, 'gal'));
}
