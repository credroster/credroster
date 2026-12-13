import { describe, expect, it } from 'vitest';
import { formatWhen, parseSettings, settingsToText } from './format';

describe('settings text', () => {
  it('round trips key=value lines', () => {
    const settings = { probeUrl: 'https://x.test/p?a=b', authScheme: 'Bearer' };
    expect(parseSettings(settingsToText(settings))).toEqual(settings);
  });

  it('ignores blank lines and splits on the first equals sign', () => {
    expect(parseSettings('\na = b=c \n\n')).toEqual({ a: 'b=c' });
  });

  it('rejects a line without a key', () => {
    expect(() => parseSettings('novalue')).toThrow('key=value');
    expect(() => parseSettings('=x')).toThrow('key=value');
  });
});

describe('formatWhen', () => {
  it('is empty for missing or invalid timestamps', () => {
    expect(formatWhen(null)).toBe('');
    expect(formatWhen('not a date')).toBe('');
  });

  it('formats a real timestamp', () => {
    expect(formatWhen('2026-10-25T23:49:00Z')).toMatch(/2026/);
  });
});
