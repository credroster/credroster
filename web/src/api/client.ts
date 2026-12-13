import { markSessionAlive } from '../lib/session';

/** The server sets this on a 401 when the browser sent a session cookie that no longer names a live session. */
const SESSION_EXPIRED_HEADER = 'X-Session-Expired';

/** A failed API call. {@code message} is safe to show the person. */
export class ApiError extends Error {
  readonly status: number;
  /** A 401 for a session that ended, as opposed to someone who was not signed in. */
  readonly sessionExpired: boolean;

  constructor(status: number, message: string, sessionExpired = false) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.sessionExpired = sessionExpired;
  }
}

/** /api/session answers everyone, signed in or not, so its success says nothing about having a session. */
function provesSession(path: string): boolean {
  return !path.startsWith('/api/session');
}

function failure(response: Response, message: string | undefined): ApiError {
  return new ApiError(
    response.status,
    message ?? fallbackMessage(response.status),
    response.status === 401 && response.headers.get(SESSION_EXPIRED_HEADER) === 'true',
  );
}

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE';

async function request<T>(method: Method, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    // Required by the server on every state-changing call: a page on another site cannot add it.
    'X-Requested-With': 'credroster',
  };
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }

  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      credentials: 'same-origin',
    });
  } catch {
    throw new ApiError(0, 'Credroster could not be reached. Check your connection and try again.');
  }

  if (response.status === 204) {
    if (provesSession(path)) markSessionAlive();
    return undefined as T;
  }

  const text = await response.text();
  let data: unknown = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = null;
    }
  }

  if (!response.ok) {
    throw failure(response, (data as { message?: string } | null)?.message);
  }
  if (provesSession(path)) markSessionAlive();
  return data as T;
}

/** Downloads a file the server streams (an export) and hands it to the browser to save under the name it gives. */
async function download(path: string): Promise<void> {
  const headers: Record<string, string> = { 'X-Requested-With': 'credroster' };
  let response: Response;
  try {
    response = await fetch(path, { method: 'GET', headers, credentials: 'same-origin' });
  } catch {
    throw new ApiError(0, 'Credroster could not be reached. Check your connection and try again.');
  }
  if (!response.ok) {
    let message: string | undefined;
    try {
      message = ((await response.json()) as { message?: string }).message;
    } catch {
      message = undefined;
    }
    throw failure(response, message);
  }
  markSessionAlive();
  const disposition = response.headers.get('Content-Disposition') ?? '';
  const name = /filename="([^"]+)"/.exec(disposition)?.[1] ?? 'download';
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = url;
  link.download = name;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}

function fallbackMessage(status: number): string {
  if (status === 401) return 'You are signed out.';
  if (status === 403) return 'You do not have access to that.';
  if (status === 404) return 'That could not be found.';
  return 'Something went wrong. Try again.';
}

export interface Api {
  get<T>(path: string): Promise<T>;
  post<T>(path: string, body?: unknown): Promise<T>;
  put<T>(path: string, body: unknown): Promise<T>;
  del<T>(path: string): Promise<T>;
  /** Saves the file a GET returns (an export). */
  download(path: string): Promise<void>;
}

export const api: Api = {
  get: <T>(path: string) => request<T>('GET', path),
  post: <T>(path: string, body: unknown = {}) => request<T>('POST', path, body),
  put: <T>(path: string, body: unknown) => request<T>('PUT', path, body),
  del: <T>(path: string) => request<T>('DELETE', path),
  download: (path: string) => download(path),
};

/** Appends {@code ?as=<id>} when an admin is acting as an identity. */
export function withAs(path: string, as: string | null | undefined): string {
  if (!as) return path;
  return `${path}${path.includes('?') ? '&' : '?'}as=${encodeURIComponent(as)}`;
}
