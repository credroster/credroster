import { afterEach, describe, expect, it, vi } from 'vitest';
import { uuidv4 } from './uuid';

const V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

afterEach(() => vi.unstubAllGlobals());

describe('uuidv4', () => {
  it('returns a valid v4 uuid', () => {
    expect(uuidv4()).toMatch(V4);
    expect(uuidv4()).not.toEqual(uuidv4());
  });

  it('works in an insecure context where crypto.randomUUID is missing', () => {
    // Plain http:// gives a crypto with getRandomValues but no randomUUID (which would throw).
    vi.stubGlobal('crypto', {
      getRandomValues: (arr: Uint8Array) => {
        for (let i = 0; i < arr.length; i++) arr[i] = (i * 37 + 11) & 0xff;
        return arr;
      },
    });
    expect(uuidv4()).toMatch(V4);
  });

  it('still produces a valid uuid with no crypto at all', () => {
    vi.stubGlobal('crypto', undefined);
    expect(uuidv4()).toMatch(V4);
  });
});
