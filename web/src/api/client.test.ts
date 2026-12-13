import { afterEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError, withAs } from './client';
import { mockApi } from '../test/utils';

afterEach(() => vi.unstubAllGlobals());

describe('api client', () => {
  it('sends the CSRF header and JSON on writes', async () => {
    const { calls } = mockApi({ 'POST /api/thing': { ok: true } });
    await api.post('/api/thing', { a: 1 });
    expect(calls[0]?.headers['X-Requested-With']).toBe('credroster');
    expect(calls[0]?.headers['Content-Type']).toBe('application/json');
    expect(calls[0]?.body).toEqual({ a: 1 });
  });

  it('turns an error response into an ApiError carrying the server message', async () => {
    mockApi({ 'GET /api/x': { status: 400, body: { message: 'Enter a valid email address.' } } });
    await expect(api.get('/api/x')).rejects.toMatchObject({
      name: 'ApiError',
      status: 400,
      message: 'Enter a valid email address.',
    });
  });

  it('falls back to a friendly message when the body has none', async () => {
    mockApi({ 'GET /api/x': { status: 403 } });
    const error = (await api.get('/api/x').catch((e) => e)) as ApiError;
    expect(error.status).toBe(403);
    expect(error.message).toBe('You do not have access to that.');
  });

  it('reports an unreachable server as status 0', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('network')));
    await expect(api.get('/api/x')).rejects.toMatchObject({ status: 0 });
  });

  it('returns undefined for 204', async () => {
    mockApi({ 'POST /api/x': { status: 204 } });
    expect(await api.post('/api/x')).toBeUndefined();
  });

  it('keeps acting-as in links', () => {
    expect(withAs('/api/credentials', null)).toBe('/api/credentials');
    expect(withAs('/api/credentials', 'abc')).toBe('/api/credentials?as=abc');
    expect(withAs('/api/x?y=1', 'a b')).toBe('/api/x?y=1&as=a%20b');
  });
});
