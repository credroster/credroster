import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError } from '../api/client';
import { isExpiry, resetSessionState } from './session';

function respond(status: number, body: unknown, headers: Record<string, string> = {}) {
  return vi.fn().mockResolvedValue(
    new Response(body === null ? null : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json', ...headers },
    }),
  );
}

async function failureOf(call: Promise<unknown>): Promise<ApiError> {
  try {
    await call;
  } catch (e) {
    return e as ApiError;
  }
  throw new Error('the call did not fail');
}

describe('when a 401 counts as an expired session', () => {
  beforeEach(() => resetSessionState());
  afterEach(() => vi.unstubAllGlobals());

  it('is not an expiry for someone who was never signed in, or just logged out', async () => {
    vi.stubGlobal('fetch', respond(401, { message: 'Unauthorized' }));
    const error = await failureOf(api.get('/api/context'));
    expect(error.status).toBe(401);
    expect(error.sessionExpired).toBe(false);
    expect(isExpiry(error.status, error.sessionExpired)).toBe(false);
  });

  it('is an expiry on the first visit after the session ended in the background', async () => {
    vi.stubGlobal('fetch', respond(401, { message: 'Unauthorized' }, { 'X-Session-Expired': 'true' }));
    const error = await failureOf(api.get('/api/context'));
    expect(error.sessionExpired).toBe(true);
    expect(isExpiry(error.status, error.sessionExpired)).toBe(true);
  });

  it('is an expiry when this page had a working session that ended', async () => {
    vi.stubGlobal('fetch', respond(200, { orgName: 'Example' }));
    await api.get('/api/context');
    vi.stubGlobal('fetch', respond(401, { message: 'Unauthorized' }));
    const error = await failureOf(api.get('/api/credentials'));
    expect(isExpiry(error.status, error.sessionExpired)).toBe(true);
  });

  it('does not count /api/session, which answers the signed-out too', async () => {
    vi.stubGlobal('fetch', respond(200, { authenticated: false }));
    await api.get('/api/session');
    vi.stubGlobal('fetch', respond(401, { message: 'Unauthorized' }));
    const error = await failureOf(api.get('/api/context'));
    expect(isExpiry(error.status, error.sessionExpired)).toBe(false);
  });

  it('is never an expiry for other errors', () => {
    expect(isExpiry(403, true)).toBe(false);
    expect(isExpiry(500, false)).toBe(false);
  });
});
