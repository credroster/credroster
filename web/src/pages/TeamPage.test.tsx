import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, Credential, Team, TeamPerson } from '../api/types';
import { OrgLayout } from '../app/OrgLayout';
import { mockApi, renderApp } from '../test/utils';
import { TeamPage } from './TeamPage';

const member: Context = {
  orgName: 'Example',
  orgCode: 'example',
  userName: 'Carol',
  admin: false,
  acting: null,
  contactName: null,
  contactEmail: null,
  openNotices: 0,
  version: '0.1.0',
  sourceUrl: 'https://github.com/credroster/credroster',
  teams: [{ id: 't1', key: 'payments', name: 'team-payments', teamAdmin: false }],
};
const globalAdmin: Context = { ...member, userName: 'Root', admin: true, teams: [] };

const bob: TeamPerson = {
  id: 'u1',
  name: 'Bob',
  email: 'bob@example.com',
  source: 'SIGN_IN',
  seenAt: '2026-12-16T10:00:00Z',
  teamAdmin: true,
};
const carol: TeamPerson = { ...bob, id: 'u2', name: 'Carol', email: 'carol@example.com', teamAdmin: false };

const team = (over: Partial<Team> = {}): Team => ({
  id: 't1',
  key: 'payments',
  name: 'team-payments',
  value: 'team-payments',
  status: 'ACTIVE',
  active: true,
  source: 'SIGN_IN',
  member: true,
  teamAdmin: false,
  admins: [bob],
  seenMembers: 2,
  createdAt: '2026-12-16T09:00:00Z',
  scimGroup: null,
  scimCandidates: [],
  ...over,
});

const credential: Credential = {
  id: 'c1',
  specId: 's1',
  specName: 'Deploy key',
  source: 'apikey',
  state: 'ACTIVE',
  reason: null,
  verification: 'ATTESTED',
  sourceSubject: null,
  lastValidatedAt: '2026-12-16T10:00:00Z',
  expiry: null,
  pending: false,
  revealable: true,
  revocable: true,
  createdAt: '2026-12-16T09:00:00Z',
  replaced: false,
  sourceRevocation: null,
  flaggedIn: null,
  destinationHeld: false,
  destinationHosts: [],
  checking: false,
  recheckable: true,
};

function page(ctx: Context, t: Team) {
  // A team has a `status` field, which mockApi would take for an HTTP status: wrap it as a full reply.
  const api = mockApi({
    'GET /api/context': ctx,
    'GET /api/teams/t1': { status: 200, body: t },
    'GET /api/credentials?as=t1': [credential],
    'GET /api/teams/t1/members': [bob, carol],
    'POST /api/teams/t1/admins': { status: 200, body: { ...t, admins: [bob, { ...carol, teamAdmin: true }] } },
    'POST /api/teams/t1/scim-group': {
      status: 200,
      body: { ...t, source: 'SCIM', scimGroup: 'team-payments', scimCandidates: [] },
    },
  });
  renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="teams/:id" element={<TeamPage />} />
      </Route>
    </Routes>,
    '/teams/t1',
  );
  return api;
}

afterEach(() => vi.unstubAllGlobals());

describe('a team', () => {
  it('shows a member its shared credentials to read, without adding, rotating, revoking or checking', async () => {
    page(member, team());
    expect(await screen.findByRole('heading', { name: 'team-payments' })).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Deploy key' }));
    // The panel renders after the accordion opens.
    expect(await screen.findByRole('button', { name: 'Reveal' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /add credential/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /add new value/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Revoke' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Check again' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Rename' })).not.toBeInTheDocument();
  });

  it('lets its team admin add and rotate values', async () => {
    page(member, team({ teamAdmin: true }));
    expect(await screen.findByRole('button', { name: /add credential/i })).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Deploy key' }));
    expect(await screen.findByRole('button', { name: /add new value/i })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Revoke' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Check again' })).toBeInTheDocument();
  });

  it('warns when it has no team admin', async () => {
    page(member, team({ admins: [] }));
    expect(await screen.findByText('No team admin')).toBeInTheDocument();
  });

  it('lets a global admin make a member a team admin', async () => {
    const api = page(globalAdmin, team({ member: false }));
    await userEvent.click(await screen.findByRole('tab', { name: /members/i }));
    const row = (await screen.findByText('Carol')).closest('tr')!;
    await userEvent.click(within(row).getByRole('button', { name: 'Make team admin' }));
    expect(
      api.calls.some((c) => c.key === 'POST /api/teams/t1/admins' && (c.body as { userId: string }).userId === 'u2'),
    ).toBe(true);
    expect(
      within((await screen.findByText('Bob')).closest('tr')!).getByRole('button', { name: 'Remove team admin' }),
    ).toBeInTheDocument();
  });

  it('lets a global admin choose which SCIM group with its name it follows', async () => {
    const candidates = [
      { id: 'g1', name: 'team-payments', externalId: 'ext-real', members: 4 },
      { id: 'g2', name: 'team-payments', externalId: 'ext-nested', members: 1 },
    ];
    const api = page(globalAdmin, team({ member: false, scimCandidates: candidates }));
    expect(await screen.findByText("SCIM groups with this team's name")).toBeInTheDocument();
    const follow = screen.getAllByRole('button', { name: 'Follow' });
    expect(follow).toHaveLength(2);
    await userEvent.click(follow[0]!);
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Follow' }));
    expect(
      api.calls.some(
        (c) => c.key === 'POST /api/teams/t1/scim-group' && (c.body as { groupId: string }).groupId === 'g1',
      ),
    ).toBe(true);
  });

  it('lets a global admin stop following its SCIM group', async () => {
    const api = page(globalAdmin, team({ member: false, source: 'SCIM', scimGroup: 'team-payments' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Stop following' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Stop following' }));
    expect(
      api.calls.some(
        (c) => c.key === 'POST /api/teams/t1/scim-group' && (c.body as { groupId: null }).groupId === null,
      ),
    ).toBe(true);
  });

  it('does not offer members the SCIM groups', async () => {
    page(member, team({ scimCandidates: [{ id: 'g1', name: 'team-payments', externalId: null, members: 4 }] }));
    expect(await screen.findByRole('heading', { name: 'team-payments' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Follow' })).not.toBeInTheDocument();
  });
});
