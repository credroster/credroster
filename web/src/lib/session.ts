/** Where the person was before signing in, kept per tab so they return to the exact page afterwards. */
const RETURN_KEY = 'credroster:returnTo';

let expired = false;
let alive = false;
const listeners = new Set<() => void>();

/** Records that this page has had a working session: a signed-in API call succeeded. */
export function markSessionAlive(): void {
  alive = true;
}

/**
 * Whether a 401 means the session expired, so the "session expired" prompt should show. It does when this page had a
 * working session that has now ended, or when the server says the browser's session cookie names a session that
 * ended ({@code sessionExpired}, the first visit after it ended in the background). It does not after a logout, or
 * for someone who was never signed in: they see the signed-out page instead.
 */
export function isExpiry(status: number, sessionExpired: boolean): boolean {
  return status === 401 && (alive || sessionExpired);
}

/** For tests: forget this page's session state. */
export function resetSessionState(): void {
  alive = false;
  expired = false;
}

/**
 * Marks the session as ended so the app can prompt the person to sign in again. Called from the global API error
 * handler on a 401 that {@link isExpiry} says is an expiry. Idempotent: once expired, extra calls do nothing until the
 * page reloads.
 */
export function markSessionExpired(): void {
  if (expired) return;
  expired = true;
  for (const listener of listeners) listener();
}

export function subscribeSessionExpiry(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function isSessionExpired(): boolean {
  return expired;
}

/**
 * Remembers the current page, then sends the person to sign in. After the identity provider sends them back they
 * return to that page (see {@link consumeReturnTo}). sessionStorage survives the round trip to the provider and back
 * in the same tab, so no server-side return path is needed.
 */
export function goSignIn(): void {
  const here = window.location.pathname + window.location.search;
  try {
    sessionStorage.setItem(RETURN_KEY, here);
  } catch {
    // Storage disabled (private window, blocked cookies): we lose only the exact-page return, not the sign-in itself.
  }
  window.location.assign('/login/start');
}

/**
 * The page saved by {@link goSignIn}, read once and then cleared. Only a same-origin absolute path is returned, so a
 * tampered value can never send the person off-site.
 */
export function consumeReturnTo(): string | null {
  let saved: string | null = null;
  try {
    saved = sessionStorage.getItem(RETURN_KEY);
    if (saved !== null) sessionStorage.removeItem(RETURN_KEY);
  } catch {
    return null;
  }
  // Reject protocol-relative ("//evil.com") and non-absolute values; only in-app paths are allowed.
  if (!saved || !saved.startsWith('/') || saved.startsWith('//')) return null;
  return saved;
}
