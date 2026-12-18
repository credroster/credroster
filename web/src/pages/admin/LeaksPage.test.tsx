import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, LeakReport } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { LeaksPage } from './LeaksPage';

const admin: Context = {
  orgName: 'Acme',
  orgCode: 'acme',
  userName: 'Root',
  admin: true,
  acting: null,
  contactName: null,
  contactEmail: null,
  openNotices: 0,
  version: '0.1.0',
  sourceUrl: 'https://github.com/credroster/credroster',
  teams: [],
};

const found: LeakReport = {
  credentials: [
    {
      credentialId: 'c1',
      state: 'ACTIVE',
      reason: null,
      specName: 'Deploy key',
      specKey: 'deploy-key',
      source: 'apikey',
      sourceSubject: null,
      ownerId: 'u1',
      ownerName: 'Alice',
      ownerEmail: 'alice@acme.test',
      ownerIdentity: false,
      ownerActive: true,
      revocable: true,
      dependents: [
        {
          id: 't1',
          kind: 'TOKEN',
          application: 'ci',
          status: 'ACTIVE',
          expiry: '2027-01-01T00:00:00Z',
          lastReadAt: null,
          recentReads: 4,
        },
      ],
    },
  ],
  token: null,
};

function page() {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="leaks" element={<LeaksPage />} />
        </Route>
      </Route>
    </Routes>,
    '/admin/leaks',
  );
}

afterEach(() => vi.unstubAllGlobals());

describe('report a leak', () => {
  it('finds the credential, shows who reads it, and revokes it with a next step', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'POST /api/admin/leaks': found,
      'POST /api/credentials/c1/revoke': { id: 'c1' },
    });
    page();
    await userEvent.type(await screen.findByLabelText(/leaked value/i), 'leaked-key-1');
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }));

    const match = await screen.findByRole('region', { name: 'Credential Deploy key' });
    expect(within(match).getByText('Alice')).toBeInTheDocument();
    expect(within(match).getByText('ci')).toBeInTheDocument();
    expect(calls.find((c) => c.key === 'POST /api/admin/leaks')?.body).toEqual({ value: 'leaked-key-1' });
    // The field is cleared once looked up.
    expect(screen.getByLabelText(/leaked value/i)).toHaveValue('');

    await userEvent.click(within(match).getByRole('button', { name: 'Revoke' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Revoke' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/credentials/c1/revoke')).toBe(true));
    expect(await within(match).findByText(/Ask Alice to add a new value for Deploy key/)).toBeInTheDocument();
  });

  it('says so when the value is unknown', async () => {
    mockApi({ 'GET /api/context': admin, 'POST /api/admin/leaks': { credentials: [], token: null } });
    page();
    await userEvent.type(await screen.findByLabelText(/leaked value/i), 'whatever');
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }));
    expect(await screen.findByText('Not a value Credroster knows')).toBeInTheDocument();
  });

  it('recognises an exchange token and revokes it', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'POST /api/admin/leaks': {
        credentials: [],
        token: { tokenId: 't9', application: 'deploy', status: 'ACTIVE', ownerId: 'u1', ownerName: 'Alice' },
      },
      'POST /api/tokens/t9/revoke': { status: 204 },
    });
    page();
    await userEvent.type(await screen.findByLabelText(/leaked value/i), 'cst_x');
    await userEvent.click(screen.getByRole('button', { name: 'Look up' }));
    const match = await screen.findByRole('region', { name: 'Exchange token' });
    await userEvent.click(within(match).getByRole('button', { name: 'Revoke token' }));
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Revoke token' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/tokens/t9/revoke')).toBe(true));
    expect(await within(match).findByText(/creates a new exchange token for deploy/)).toBeInTheDocument();
  });
});
