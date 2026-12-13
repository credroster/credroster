import { screen } from '@testing-library/react';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { mockApi, renderApp } from '../test/utils';
import { OrgLayout } from './OrgLayout';

function app(path: string) {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route index element={<p>credentials</p>} />
      </Route>
    </Routes>,
    path,
  );
}

describe('someone who is not signed in', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('sees the landing page with a sign-in button, not "signed out"', async () => {
    mockApi({ 'GET /api/context': { status: 401, body: { message: 'Unauthorized' } } });
    app('/');
    expect(await screen.findByRole('heading', { name: 'Credroster' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /sign in/i })).toHaveAttribute('href', '/login/start');
    expect(screen.queryByText(/signed out/i)).not.toBeInTheDocument();
  });

  it('still sees "No access" for an organization they may not enter', async () => {
    mockApi({ 'GET /api/context': { status: 403, body: { message: 'You do not have access to this organization.' } } });
    app('/');
    expect(await screen.findByRole('heading', { name: 'No access' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /sign in/i })).not.toBeInTheDocument();
  });
});
