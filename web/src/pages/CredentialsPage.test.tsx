import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, Credential } from '../api/types';
import { OrgLayout } from '../app/OrgLayout';
import { mockApi, renderApp } from '../test/utils';
import { CredentialsPage } from './CredentialsPage';

const context: Context = {
  orgName: 'Acme Platform',
  orgCode: 'acme',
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

const base: Credential = {
  id: 'c1',
  specId: 's1',
  specName: 'deploy-key',
  source: 'apikey',
  state: 'ACTIVE',
  reason: null,
  verification: 'ATTESTED',
  sourceSubject: null,
  lastValidatedAt: '2026-10-25T23:49:00Z',
  expiry: null,
  pending: false,
  revealable: true,
  revocable: true,
  createdAt: '2026-10-25T23:40:00Z',
  replaced: false,
  sourceRevocation: null,
  flaggedIn: null,
  destinationHeld: false,
  destinationHosts: [],
  checking: false,
  recheckable: false,
};

/** Opens a credential's item so its values show. */
async function open(specName = 'deploy-key') {
  await userEvent.click(await screen.findByRole('button', { name: specName }));
}

function page(route = '/') {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route index element={<CredentialsPage />} />
      </Route>
    </Routes>,
    route,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe('credentials page', () => {
  it('asks the owner to confirm when the source now points somewhere else, and sends nothing until they do', async () => {
    const { calls } = mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [{ ...base, destinationHeld: true, destinationHosts: ['api.example.net'] }],
      'POST /api/credentials/c1/confirm-destination': { ...base },
    });
    page();
    expect(await screen.findByText('address changed')).toBeInTheDocument();
    await open();
    expect(screen.getByText("Its source's address changed")).toBeInTheDocument();
    expect(screen.getByText('api.example.net')).toBeInTheDocument();
    expect(calls.some((c) => c.key === 'POST /api/credentials/c1/confirm-destination')).toBe(false);

    await userEvent.click(await screen.findByRole('button', { name: 'Confirm the new address' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Confirm' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/credentials/c1/confirm-destination')).toBe(true));
  });

  it('shows one item per spec with the current value, and every value inside', async () => {
    mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [
        {
          ...base,
          id: 'c2',
          state: 'REJECTED',
          reason: 'the source rejected the credential',
          revealable: false,
          revocable: false,
          createdAt: '2026-10-26T10:00:00Z',
        },
        base,
        { ...base, id: 'c3', specId: 's2', specName: 'registry', createdAt: '2026-10-20T10:00:00Z' },
      ],
    });
    page();
    const items = await screen.findAllByRole('button', { name: /deploy-key|registry/ });
    expect(items.map((b) => b.getAttribute('aria-label'))).toEqual(['deploy-key', 'registry']);
    // The summary shows the current value (the active one), not the newer rejected one.
    expect(within(items[0]!).getByText('ACTIVE')).toBeInTheDocument();

    await open();
    expect(await screen.findByText('REJECTED')).toBeInTheDocument();
    expect(screen.getByText('the source rejected the credential')).toBeInTheDocument();
    // Closed items keep their content in the page, so both items' current values are found: one each.
    expect(screen.getAllByText('current')).toHaveLength(2);
    // In the open item, only the current value can be revealed; the rejected one has no value left.
    expect(await screen.findAllByRole('button', { name: 'Reveal' })).toHaveLength(1);
  });

  it('shows which applications read a credential', async () => {
    mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [base],
      'GET /api/credentials/usage': [
        {
          specId: 's1',
          specName: 'deploy-key',
          specKey: 'deploy-key',
          source: 'apikey',
          current: { id: 'c1', state: 'ACTIVE', sourceSubject: null, expiry: null },
          dependents: [
            {
              id: 't1',
              kind: 'TOKEN',
              application: 'ci',
              status: 'ACTIVE',
              expiry: '2027-01-01T00:00:00Z',
              lastReadAt: '2026-11-14T10:00:00Z',
              recentReads: 12,
            },
            {
              id: 't2',
              kind: 'TOKEN',
              application: 'old-job',
              status: 'REVOKED',
              expiry: '2026-01-01T00:00:00Z',
              lastReadAt: null,
              recentReads: 0,
            },
            {
              id: 'w1',
              kind: 'WORKLOAD',
              application: 'workload: api-main',
              status: 'ACTIVE',
              expiry: null,
              lastReadAt: '2026-11-15T10:00:00Z',
              recentReads: 7,
            },
            {
              id: 'w2',
              kind: 'WORKLOAD',
              application: 'workload: api-tags',
              status: 'DISABLED',
              expiry: null,
              lastReadAt: null,
              recentReads: 0,
            },
          ],
        },
      ],
    });
    page();
    // Only active tokens and enabled workloads count as "using" it.
    expect(await screen.findByText('used by 2 applications')).toBeInTheDocument();
    await open();
    const table = await screen.findByRole('table', { name: 'Used by' });
    expect(within(table).getByText('ci')).toBeInTheDocument();
    expect(within(table).getByText('12')).toBeInTheDocument();
    expect(within(table).getByText('old-job')).toBeInTheDocument();
    expect(within(table).getAllByText('never')).toHaveLength(2);
    // A workload is shown as such, with what it reads, and a disabled policy is not "using" it.
    expect(within(table).getByText('workload: api-main')).toBeInTheDocument();
    expect(within(table).getByText('7')).toBeInTheDocument();
    expect(within(table).getAllByText('workload identity')).toHaveLength(2);
    expect(within(table).getByText('DISABLED')).toBeInTheDocument();
    expect(within(table).getAllByText('exchange token')).toHaveLength(2);
  });

  it('says what revoking a value did at the source', async () => {
    mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [
        {
          ...base,
          id: 'c1',
          state: 'REVOKED',
          reason: 'revoked in Credroster',
          revealable: false,
          revocable: false,
          sourceRevocation: 'REQUESTED',
        },
        {
          ...base,
          id: 'c0',
          state: 'REVOKED',
          reason: 'revoked in Credroster',
          revealable: false,
          revocable: false,
          sourceRevocation: 'FAILED',
          createdAt: '2026-10-01T00:00:00Z',
        },
      ],
      'GET /api/credentials/usage': [],
    });
    page();
    await open();
    expect(await screen.findByText(/Revocation requested at the source/)).toBeInTheDocument();
    expect(screen.getByText(/Revoking it at the source failed: revoke it there yourself/)).toBeInTheDocument();
  });

  it('says when a new value is being checked, and shows replaced values', async () => {
    mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [
        { ...base, id: 'c2', state: 'PENDING', pending: true, verification: null, createdAt: '2026-10-26T10:00:00Z' },
        base,
        {
          ...base,
          id: 'c0',
          state: 'REVOKED',
          reason: 'replaced by a newer value',
          replaced: true,
          revealable: false,
          revocable: false,
          createdAt: '2026-10-01T10:00:00Z',
        },
      ],
    });
    page();
    expect(await screen.findByText('new value being checked')).toBeInTheDocument();
    await open();
    expect(await screen.findByText('replaced by a newer value')).toBeInTheDocument();
  });

  it('adds a new value for the same spec from inside the item', async () => {
    const { calls } = mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [base],
      'GET /api/specs': [
        {
          id: 's1',
          name: 'deploy-key',
          key: 'deploy-key',
          source: 'apikey',
          description: null,
          instructions: null,
          scopes: [],
          allowUnverified: true,
        },
      ],
      'GET /api/specs/s1/guide': {
        spec: {
          id: 's1',
          name: 'deploy-key',
          key: 'deploy-key',
          source: 'apikey',
          description: null,
          instructions: null,
          scopes: [],
          allowUnverified: true,
        },
        steps: [{ kind: 'text', text: 'Create a key and paste it below.', url: null }],
      },
      'POST /api/credentials': { ...base, id: 'c9', state: 'PENDING', pending: true },
    });
    page();
    await open();
    await userEvent.click(await screen.findByRole('button', { name: 'Add new value' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add a new value' });
    expect(within(dialog).queryByRole('textbox', { name: /^credential$/i })).not.toBeInTheDocument();
    expect(await within(dialog).findByText('Create a key and paste it below.')).toBeInTheDocument();
    expect(within(dialog).getByText(/keeps working until this one passes/)).toBeInTheDocument();

    await userEvent.type(within(dialog).getByLabelText(/credential value/i), 'next-key');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Submit' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/credentials')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/credentials')?.body).toEqual({
      specId: 's1',
      value: 'next-key',
      as: null,
    });
  });

  it('says so when there are none', async () => {
    mockApi({ 'GET /api/context': context, 'GET /api/credentials': [] });
    page();
    expect(await screen.findByText('No credentials yet.')).toBeInTheDocument();
  });

  it('reveals a value on request and can hide it again', async () => {
    const { calls } = mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [base],
      'POST /api/credentials/c1/reveal': { value: 'super-secret-value' },
    });
    page();
    expect(screen.queryByText('super-secret-value')).not.toBeInTheDocument();
    await open();
    await userEvent.click(await screen.findByRole('button', { name: 'Reveal' }));

    expect(await screen.findByText('super-secret-value')).toBeInTheDocument();
    expect(calls.some((c) => c.key === 'POST /api/credentials/c1/reveal')).toBe(true);

    await userEvent.click(screen.getByRole('button', { name: 'Hide' }));
    expect(screen.queryByText('super-secret-value')).not.toBeInTheDocument();
  });

  it('asks before revoking, and does nothing if cancelled', async () => {
    const { calls } = mockApi({ 'GET /api/context': context, 'GET /api/credentials': [base] });
    page();
    await open();
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/deleted from Credroster/)).toBeInTheDocument();

    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(calls.some((c) => c.key.includes('/revoke'))).toBe(false);
  });

  it('revokes once confirmed', async () => {
    let revoked = false;
    const { calls } = mockApi({
      'GET /api/context': context,
      'GET /api/credentials': () =>
        revoked ? [{ ...base, state: 'REVOKED', revealable: false, revocable: false }] : [base],
      'POST /api/credentials/c1/revoke': () => {
        revoked = true;
        return { ...base, state: 'REVOKED' };
      },
    });
    page();
    await open();
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Revoke' }));

    await waitFor(() => expect(screen.getAllByText('REVOKED').length).toBeGreaterThan(0));
    expect(calls.some((c) => c.key === 'POST /api/credentials/c1/revoke')).toBe(true);
  });

  it('checks a degraded value again after its scopes were fixed at the source', async () => {
    let state: 'asked' | 'checking' | 'done' | null = null;
    const degraded: Credential = {
      ...base,
      state: 'DEGRADED',
      reason: 'granted scopes [read] differ from the spec [read, write]',
      recheckable: true,
    };
    const { calls } = mockApi({
      'GET /api/context': context,
      'GET /api/credentials': () => {
        if (state === 'asked') {
          state = 'checking';
          return [{ ...degraded, checking: true }];
        }
        return [state === 'checking' || state === 'done' ? ((state = 'done'), base) : degraded];
      },
      'POST /api/credentials/c1/recheck': () => {
        state = 'asked';
        return { ...degraded, checking: true };
      },
    });
    page();
    await open();
    await userEvent.click(await screen.findByRole('button', { name: 'Check again' }));

    expect(await screen.findByText('checking with the source')).toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByText('ACTIVE').length).toBeGreaterThan(0), { timeout: 4000 });
    expect(screen.queryByText('checking with the source')).not.toBeInTheDocument();
    expect(calls.filter((c) => c.key === 'POST /api/credentials/c1/recheck')).toHaveLength(1);
  });

  it('offers no check for a value that is no longer in Credroster', async () => {
    mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [{ ...base, state: 'REVOKED', revealable: false, revocable: false }],
    });
    page();
    await open();
    expect(await screen.findAllByText('REVOKED')).not.toHaveLength(0);
    expect(screen.queryByRole('button', { name: 'Check again' })).not.toBeInTheDocument();
  });

  it('keeps polling while a credential is pending', async () => {
    let polls = 0;
    mockApi({
      'GET /api/context': context,
      'GET /api/credentials': () => {
        polls += 1;
        return [polls < 2 ? { ...base, state: 'PENDING', pending: true, verification: null } : base];
      },
    });
    page();
    expect(await screen.findByText('PENDING')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByText('ACTIVE')).toBeInTheDocument(), { timeout: 4000 });
    expect(polls).toBeGreaterThanOrEqual(2);
  });

  it('acts as an identity and says so', async () => {
    const { calls } = mockApi({
      'GET /api/context?as=bot1': { ...context, admin: true, acting: { id: 'bot1', name: 'ci-bot' } },
      'GET /api/credentials?as=bot1': [],
    });
    page('/?as=bot1');
    expect(await screen.findByText(/acting as an identity/i)).toBeInTheDocument();
    expect(screen.getByText('ci-bot')).toBeInTheDocument();
    expect(calls.map((c) => c.key)).toContain('GET /api/credentials?as=bot1');
  });
});

describe('organization header', () => {
  it('sends the organization from the URL on every call', async () => {
    const { calls } = mockApi({
      'GET /api/context': context,
      'GET /api/credentials': [],
      'GET /api/credentials/usage': [],
      'GET /api/access-reviews/mine': [],
    });
    page('/');
    await screen.findByText('No credentials yet.');
    await waitFor(() =>
      expect(calls.map((c) => c.key).sort()).toEqual([
        'GET /api/access-reviews/mine',
        'GET /api/context',
        'GET /api/credentials',
        'GET /api/credentials/usage',
      ]),
    );
  });

  it('keeps acting-as when linking inside the organization', async () => {
    mockApi({
      'GET /api/context?as=bot1': { ...context, admin: true, acting: { id: 'bot1', name: 'ci-bot' } },
      'GET /api/credentials?as=bot1': [],
    });
    page('/?as=bot1');
    const tokens = await screen.findByRole('link', { name: 'Exchange tokens' });
    expect(tokens).toHaveAttribute('href', '/tokens?as=bot1');
    expect(screen.getByRole('link', { name: 'Users' })).toHaveAttribute('href', '/admin/users');
    expect(screen.getByRole('link', { name: 'Stop' })).toHaveAttribute('href', '/');
  });
});

describe('access', () => {
  it('refuses non-members with the server message', async () => {
    mockApi({
      'GET /api/context': {
        status: 403,
        body: { message: 'You do not have access to this organization. If you expect to, ask an admin to add you.' },
      },
    });
    page();
    expect(await screen.findByText('No access')).toBeInTheDocument();
    expect(screen.getByText(/ask an admin to add you/i)).toBeInTheDocument();
  });

  it('shows the version, the docs and the source under Log out', async () => {
    mockApi({
      'GET /api/context': { ...context, sourceUrl: 'https://git.example.com/fork' },
      'GET /api/credentials': [],
    });
    page();
    expect(await screen.findByText(/Credroster v0\.1\.0/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Source' })).toHaveAttribute('href', 'https://git.example.com/fork');
    expect(screen.getByRole('link', { name: 'Docs' })).toHaveAttribute('href', 'https://credroster.dev/docs');
  });

  it('does not show admin links to members', async () => {
    mockApi({ 'GET /api/context': context, 'GET /api/credentials': [] });
    page();
    await screen.findByText('No credentials yet.');
    expect(screen.queryByRole('link', { name: 'Users' })).not.toBeInTheDocument();
  });

  it('shows admin links to admins', async () => {
    mockApi({ 'GET /api/context': { ...context, admin: true }, 'GET /api/credentials': [] });
    page();
    expect(await screen.findByRole('link', { name: 'Users' })).toHaveAttribute('href', '/admin/users');
  });
});
