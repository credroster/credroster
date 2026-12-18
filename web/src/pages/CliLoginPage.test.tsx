import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context } from '../api/types';
import { OrgLayout } from '../app/OrgLayout';
import { captureNavigation, mockApi, renderApp } from '../test/utils';
import { CliLoginPage, loopbackCallback } from './CliLoginPage';

const context: Context = {
  orgName: 'Example',
  orgCode: 'example',
  userName: 'Alice',
  admin: false,
  acting: null,

  contactName: null,
  contactEmail: null,
  openNotices: 0,
  version: '0.1.0',
  sourceUrl: 'https://github.com/credroster/credroster',
  teams: [],
};

const challenge = 'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM';

function page(query: string) {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="cli-login" element={<CliLoginPage />} />
      </Route>
    </Routes>,
    `/cli-login?${query}`,
  );
}

function api() {
  return mockApi({
    'GET /api/context': context,
    'GET /api/admin/notices': [],
    'GET /api/cli-sessions': { sessions: [], hours: 12 },
    'POST /api/cli-sessions/authorize': { code: 'csc_abc', hours: 12 },
  });
}

afterEach(() => vi.unstubAllGlobals());

describe('CLI login', () => {
  it('sends the code back to the CLI on this machine after approval', async () => {
    const nav = captureNavigation();
    const { calls } = api();
    page(`challenge=${challenge}&state=s1&port=53111&client=credroster%20CLI%20on%20laptop`);
    // The name from the link is shown as the client's own claim, not as who is asking.
    expect(await screen.findByText('It calls itself: credroster CLI on laptop')).toBeInTheDocument();
    expect(screen.getByText(/A command-line client wants to read your credentials/)).toBeInTheDocument();
    expect(await screen.findByText(/for 12 hours/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Approve' }));
    expect(await screen.findByText('Signed in')).toBeInTheDocument();
    expect(calls.find((c) => c.key === 'POST /api/cli-sessions/authorize')?.body).toEqual({
      challenge,
      client: 'credroster CLI on laptop',
    });
    expect(nav.assign).toHaveBeenCalledWith('http://127.0.0.1:53111/callback?code=csc_abc&state=s1');
    nav.restore();
  });

  it('shows the code to paste when the CLI is not listening', async () => {
    api();
    page(`challenge=${challenge}`);
    await userEvent.click(await screen.findByRole('button', { name: 'Approve' }));
    expect(await screen.findByText('csc_abc')).toBeInTheDocument();
    expect(screen.getByText('Never send this code to anyone')).toBeInTheDocument();
  });

  it('tells the CLI when the person cancels', async () => {
    const nav = captureNavigation();
    const { calls } = api();
    page(`challenge=${challenge}&state=s1&port=53111`);
    await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }));
    expect(nav.assign).toHaveBeenCalledWith('http://127.0.0.1:53111/callback?error=denied&state=s1');
    expect(calls.some((c) => c.key === 'POST /api/cli-sessions/authorize')).toBe(false);
    nav.restore();
  });

  it('refuses an incomplete link', async () => {
    api();
    page('challenge=short');
    expect(await screen.findByText('This link is incomplete')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });
});

describe('loopbackCallback', () => {
  it('only ever points at this machine, on an unprivileged port', () => {
    expect(loopbackCallback('53111', { code: 'c', state: 's' })).toBe('http://127.0.0.1:53111/callback?code=c&state=s');
    expect(loopbackCallback('80', { code: 'c' })).toBeNull();
    expect(loopbackCallback('evil.example.com', { code: 'c' })).toBeNull();
    expect(loopbackCallback('70000', { code: 'c' })).toBeNull();
  });
});
