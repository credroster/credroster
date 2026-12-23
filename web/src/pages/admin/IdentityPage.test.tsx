import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, Credential, Identity, TrustPolicy } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { IdentityPage } from './IdentityPage';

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
const spec = {
  id: 's1',
  name: 'Deploy key',
  key: 'deploy-key',
  source: 'apikey',
  description: null,
  instructions: null,
  scopes: [],
  allowUnverified: true,
  revokeReplaced: true,
};
const identity: Identity = {
  id: 'i1',
  name: 'api-deploy',
  active: true,
  createdAt: '2026-11-16T10:00:00Z',
  credentials: 1,
  trustPolicies: 1,
  activeTokens: 0,
  warnings: [
    {
      code: 'CREDENTIAL_UNREAD',
      message: 'Nothing can read Deploy key: no enabled trust policy and no active exchange token covers it.',
      policyId: null,
      specId: 's1',
    },
  ],
};
const credential: Credential = {
  id: 'c1',
  specId: 's1',
  specName: 'Deploy key',
  source: 'apikey',
  state: 'ACTIVE',
  reason: null,
  verification: 'ATTESTED',
  sourceSubject: null,
  lastValidatedAt: '2026-11-16T10:00:00Z',
  expiry: null,
  pending: false,
  revealable: true,
  revocable: true,
  createdAt: '2026-11-16T09:00:00Z',
  replaced: false,
  sourceRevocation: null,
  flaggedIn: null,
  destinationHeld: false,
  destinationHosts: [],
  checking: false,
  recheckable: false,
};
const policy = (over: Partial<TrustPolicy> = {}): TrustPolicy => ({
  id: 'p1',
  name: 'api-main',
  issuer: 'https://token.actions.githubusercontent.com',
  audience: 'x',
  claims: { repository: 'acme/api', ref: 'refs/heads/main' },
  userId: 'i1',
  specIds: ['s1'],
  maxTokenAgeMinutes: null,
  enabled: true,
  ...over,
});

const routes = (over: Record<string, unknown> = {}) => ({
  'GET /api/context': admin,
  'GET /api/admin/identities/i1': identity,
  'GET /api/credentials?as=i1': [credential],
  'GET /api/credentials/usage?as=i1': [
    {
      specId: 's1',
      specName: 'Deploy key',
      specKey: 'deploy-key',
      source: 'apikey',
      current: { id: 'c1', state: 'ACTIVE', sourceSubject: null, expiry: null },
      dependents: [
        {
          id: 'p1',
          kind: 'WORKLOAD',
          application: 'workload: api-main',
          status: 'ACTIVE',
          expiry: null,
          lastReadAt: '2026-11-16T09:30:00Z',
          recentReads: 4,
        },
      ],
    },
  ],
  'GET /api/tokens?as=i1': { tokens: [], maxHours: 48, defaultHours: 24 },
  'GET /api/admin/workloads': [policy(), policy({ id: 'p2', name: 'someone-elses', userId: 'i9' })],
  'GET /api/specs': [spec],
  'GET /api/admin/issuers': [
    {
      id: 'github',
      name: 'GitHub Actions',
      family: 'github',
      baseUrl: null,
      url: 'https://token.actions.githubusercontent.com',
      builtIn: true,
    },
    {
      id: 'gitlab',
      name: 'GitLab CI (gitlab.com)',
      family: 'gitlab',
      baseUrl: null,
      url: 'https://gitlab.com',
      builtIn: true,
    },
  ],
  ...over,
});

function page() {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="identities/:id" element={<IdentityPage />} />
        </Route>
      </Route>
    </Routes>,
    '/admin/identities/i1',
  );
}

afterEach(() => vi.unstubAllGlobals());

describe('an identity', () => {
  it('shows what it is, what needs attention, and its credentials acting as it', async () => {
    mockApi(routes());
    page();
    expect(await screen.findByRole('heading', { name: 'api-deploy' })).toBeInTheDocument();
    expect(screen.getByText('ACTIVE')).toBeInTheDocument();
    expect(screen.getByText(/Nothing can read Deploy key/)).toBeInTheDocument();
    // The Credentials tab is the credentials page, for this identity.
    expect(await screen.findByRole('button', { name: 'Deploy key' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /add credential/i })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Credentials' })).not.toBeInTheDocument();
    // "Used by" is not repeated on an identity: no tab, and no per-credential usage badge (readers are under Access).
    expect(screen.queryByRole('tab', { name: 'Used by' })).not.toBeInTheDocument();
    expect(screen.queryByText(/used by \d+ application/i)).not.toBeInTheDocument();
  });

  it('lists only its own trust policies on the Trust policies tab, with exchange tokens on their own tab', async () => {
    mockApi(routes());
    page();
    await userEvent.click(await screen.findByRole('tab', { name: /trust policies/i }));
    expect(await screen.findByText('api-main')).toBeInTheDocument();
    expect(screen.queryByText('someone-elses')).not.toBeInTheDocument();
    expect(screen.getByText('GitHub Actions')).toBeInTheDocument();
    expect(screen.getByText('No limit')).toBeInTheDocument();
    // No overlap badge when the policy stands alone.
    expect(screen.queryByText('Overlaps')).not.toBeInTheDocument();
    // Exchange tokens are now a separate tab.
    await userEvent.click(await screen.findByRole('tab', { name: /exchange tokens/i }));
    expect(await screen.findByText('No tokens yet.')).toBeInTheDocument();
    expect(screen.queryByText('api-main')).not.toBeInTheDocument();
  });

  it('flags a policy that overlaps another, right in the list', async () => {
    mockApi(
      routes({
        'GET /api/admin/workloads': [
          policy({ overlaps: ['api-canary'] }),
          policy({ id: 'p2', name: 'someone-elses', userId: 'i9' }),
        ],
      }),
    );
    page();
    await userEvent.click(await screen.findByRole('tab', { name: /trust policies/i }));
    expect(await screen.findByText('api-main')).toBeInTheDocument();
    expect(screen.getByText('Overlaps')).toBeInTheDocument();
  });

  it('adds a trust policy for this identity without asking who it acts as', async () => {
    const { calls } = mockApi(
      routes({ 'GET /api/admin/identities': [identity], 'POST /api/admin/workloads': { id: 'p3' } }),
    );
    page();
    await userEvent.click(await screen.findByRole('tab', { name: /trust policies/i }));
    await userEvent.click(await screen.findByRole('button', { name: /add trust policy/i }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).queryByLabelText(/^acts as/i)).not.toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText(/^name/i), 'api-web');
    // The default preset is GitHub Actions: fill the repository, and clear the branch to trust any branch.
    await userEvent.type(within(dialog).getByLabelText(/^repository/i), 'acme/web');
    await userEvent.clear(within(dialog).getByLabelText(/^branch/i));
    await userEvent.click(within(dialog).getByLabelText(/^may read/i));
    await userEvent.click(await screen.findByRole('option', { name: 'Deploy key', hidden: true }));
    await userEvent.type(within(dialog).getByLabelText(/maximum token age/i), '10');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/workloads')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/admin/workloads')?.body).toMatchObject({
      name: 'api-web',
      userId: 'i1',
      specIds: ['s1'],
      issuer: 'https://token.actions.githubusercontent.com',
      claims: { repository: 'acme/web' },
      maxTokenAgeMinutes: 10,
      enabled: true,
    });
    expect(within(dialog).queryByLabelText(/token lifetime/i)).not.toBeInTheDocument();
  });

  it('renames it', async () => {
    const { calls } = mockApi(
      routes({ 'GET /api/admin/identities': [], 'PUT /api/admin/identities/i1': { ...identity, name: 'api-prod' } }),
    );
    page();
    await userEvent.click(await screen.findByRole('button', { name: 'Rename' }));
    const dialog = await screen.findByRole('dialog');
    const name = within(dialog).getByLabelText(/^name/i);
    await userEvent.clear(name);
    await userEvent.type(name, 'api-prod');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Rename' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/admin/identities/i1')).toBe(true));
    expect(calls.find((c) => c.key === 'PUT /api/admin/identities/i1')?.body).toEqual({ name: 'api-prod' });
  });

  it('deactivates it after a confirmation, and says there is no delete', async () => {
    const { calls } = mockApi(
      routes({ 'GET /api/admin/identities': [], 'POST /api/admin/users/i1/status': { id: 'i1' } }),
    );
    page();
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Deactivate' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/refused until you reactivate it/)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Deactivate' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/users/i1/status')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/admin/users/i1/status')?.body).toEqual({ status: 'DEACTIVATED' });
  });

  it('offers to reactivate a deactivated identity', async () => {
    const { calls } = mockApi(
      routes({
        'GET /api/admin/identities/i1': { ...identity, active: false, warnings: [] },
        'POST /api/admin/users/i1/status': { id: 'i1' },
      }),
    );
    page();
    await userEvent.click(await screen.findByRole('button', { name: 'Reactivate' }));
    await waitFor(() =>
      expect(calls.find((c) => c.key === 'POST /api/admin/users/i1/status')?.body).toEqual({ status: 'ACTIVE' }),
    );
    expect(screen.getByText('DEACTIVATED')).toBeInTheDocument();
  });
});
