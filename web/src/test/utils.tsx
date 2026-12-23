import { MantineProvider, mergeThemeOverrides } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter } from 'react-router';
import { vi } from 'vitest';
import { theme } from '../theme';

/**
 * The app's theme, except that menus, selects and tooltips stay shown when their target looks detached. jsdom gives
 * every element a zero-size box, so Mantine's check could hide an open menu (display: none) depending on when its
 * position was worked out, and a test looking for a menu item would fail now and then.
 */
const testTheme = mergeThemeOverrides(theme, {
  components: {
    Popover: { defaultProps: { hideDetached: false } },
    Tooltip: { defaultProps: { hideDetached: false } },
  },
});

/** Renders with everything the real app provides. */
export function renderApp(ui: ReactElement, route = '/') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <MantineProvider theme={testTheme}>
      <Notifications />
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[route]}>{ui}</MemoryRouter>
      </QueryClientProvider>
    </MantineProvider>,
  );
}

type Handler = unknown | ((body: unknown) => unknown);
export interface Reply {
  status?: number;
  body?: unknown;
}

/**
 * Replaces fetch with a small router: keys are "METHOD /path" (query string included). A value is the JSON body, or
 * a {status, body} reply, or a function of the request body returning either. Unknown calls fail the test.
 */
export function mockApi(routes: Record<string, Handler | Reply>) {
  const calls: { key: string; body: unknown; headers: Record<string, string> }[] = [];
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const method = init?.method ?? 'GET';
    const key = `${method} ${String(input)}`;
    const body = init?.body ? JSON.parse(String(init.body)) : undefined;
    calls.push({ key, body, headers: (init?.headers ?? {}) as Record<string, string> });
    if (!(key in routes)) {
      throw new Error(`Unexpected request: ${key}`);
    }
    let reply = routes[key];
    if (typeof reply === 'function') reply = (reply as (b: unknown) => unknown)(body);
    const isReply = typeof reply === 'object' && reply !== null && ('status' in reply || 'body' in reply);
    const { status = 200, body: payload } = isReply ? (reply as Reply) : { status: 200, body: reply };
    return new Response(payload === undefined ? null : JSON.stringify(payload), {
      status: payload === undefined && status === 200 ? 204 : status,
      headers: { 'Content-Type': 'application/json' },
    });
  });
  vi.stubGlobal('fetch', fetchMock);
  return { calls, fetchMock };
}

/** jsdom cannot navigate; capture assign() instead. */
export function captureNavigation() {
  const assign = vi.fn();
  const original = window.location;
  Object.defineProperty(window, 'location', { value: { ...original, assign, pathname: '/' }, writable: true });
  return { assign, restore: () => Object.defineProperty(window, 'location', { value: original, writable: true }) };
}
