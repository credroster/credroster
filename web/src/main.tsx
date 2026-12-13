import '@fontsource/ibm-plex-mono/400.css';
import '@fontsource/ibm-plex-sans/400.css';
import '@fontsource/ibm-plex-sans/500.css';
import '@fontsource/ibm-plex-sans/600.css';
import '@mantine/core/styles.css';
import '@mantine/notifications/styles.css';

import { MantineProvider } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { MutationCache, QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router';
import { ApiError } from './api/client';
import { App } from './App';
import { SessionExpiredModal } from './components/SessionExpiredModal';
import { isExpiry, markSessionExpired } from './lib/session';
import { theme } from './theme';

/**
 * A session that ended raises the "session expired" prompt (see {@link SessionExpiredModal}), which explains what
 * happened and sends the person back to sign in. Someone who is simply signed out (after logging out, or never signed
 * in) gets no prompt: the page shows that they are signed out (see {@link isExpiry}).
 */
function signedOut(error: unknown) {
  // Not being signed in is not an error: the page shows the sign-in page.
  if (error instanceof ApiError && error.status === 401 && !isExpiry(error.status, error.sessionExpired)) {
    return;
  }
  // Log every other failed call so the real error is visible in the devtools Console even once the prompt takes over.
  if (error instanceof ApiError) {
    console.error(`[credroster] request failed (HTTP ${error.status}): ${error.message}`, error);
  } else {
    console.error('[credroster] request failed:', error);
  }
  if (error instanceof ApiError && isExpiry(error.status, error.sessionExpired)) {
    markSessionExpired();
  }
}

const queryClient = new QueryClient({
  queryCache: new QueryCache({ onError: signedOut }),
  mutationCache: new MutationCache({ onError: signedOut }),
  defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
});

createRoot(document.getElementById('root')!).render(
  <MantineProvider theme={theme} defaultColorScheme="auto">
    <Notifications position="bottom-right" />
    <SessionExpiredModal />
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </QueryClientProvider>
  </MantineProvider>,
);
