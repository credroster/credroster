import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, Source, SourceScopes } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { normalizeScopes, SpecsPage, suggestKey } from './SpecsPage';

const github: SourceScopes = {
  checked: true,
  groups: [
    { parent: 'repo', scopes: ['repo:status', 'public_repo'] },
    { parent: 'write:packages', scopes: ['read:packages'] },
    { parent: null, scopes: ['gist', 'workflow'] },
  ],
  suggestions: [],
};

describe('normalizeScopes', () => {
  it('drops the narrower scopes when their parent is chosen', () => {
    expect(normalizeScopes(['repo:status', 'gist'], ['repo:status', 'gist', 'repo'], github)).toEqual(['gist', 'repo']);
  });

  it('drops the parent when a narrower scope is chosen', () => {
    expect(normalizeScopes(['repo', 'read:packages'], ['repo', 'read:packages', 'public_repo'], github)).toEqual([
      'read:packages',
      'public_repo',
    ]);
  });

  it('leaves unrelated scopes alone', () => {
    expect(normalizeScopes(['repo'], ['repo', 'read:packages', 'workflow'], github)).toEqual([
      'repo',
      'read:packages',
      'workflow',
    ]);
  });
});

describe('suggestKey', () => {
  it('turns a name into a URL-safe key', () => {
    expect(suggestKey('GitHub packages (read)')).toBe('github-packages-read');
    expect(suggestKey('  CI / deploy  ')).toBe('ci-deploy');
  });
});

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

const sources: Source[] = [
  { id: 'github', name: 'GitHub', kind: 'builtin', baseUrl: null, settings: {}, scopes: github, revokes: true },
  {
    id: 'cloudflare',
    name: 'Cloudflare',
    kind: 'builtin',
    baseUrl: null,
    settings: {},
    scopes: {
      checked: true,
      groups: [],
      suggestions: [
        { label: 'User', scopes: ['API Tokens Read'] },
        { label: 'Zone', scopes: ['DNS Read', 'DNS Write'] },
      ],
    },
    revokes: false,
  },
  {
    id: 'apikey:openai',
    name: 'OpenAI',
    kind: 'apikey',
    baseUrl: null,
    settings: {},
    scopes: { checked: false, groups: [], suggestions: [] },
    revokes: false,
  },
];

function page() {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="specs" element={<SpecsPage />} />
        </Route>
      </Route>
    </Routes>,
    '/admin/specs',
  );
}

async function openForm(sourceName: string) {
  await userEvent.click(await screen.findByRole('button', { name: /add spec/i }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(await within(dialog).findByLabelText(/^name/i), 'Packages');
  await userEvent.click(within(dialog).getByLabelText(/^source/i));
  await userEvent.click(await screen.findByRole('option', { name: sourceName, hidden: true }));
  return dialog;
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('spec form scopes', () => {
  it('offers GitHub scopes in groups and keeps a parent and its narrower scopes apart', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [],
      'GET /api/admin/sources': sources,
      'POST /api/specs': { id: 's1' },
    });
    page();
    const dialog = await openForm('GitHub');
    const scopes = within(dialog).getByLabelText(/^scopes/i);

    await userEvent.click(scopes);
    await userEvent.click(await screen.findByRole('option', { name: 'repo:status', hidden: true }));
    await userEvent.click(await screen.findByRole('option', { name: 'repo', hidden: true }));
    // GitHub can revoke tokens, so the spec decides whether replaced values are revoked there; on by default.
    const revoke = within(dialog).getByRole('switch', { name: /^Revoke replaced values at GitHub/, hidden: true });
    expect(revoke).toBeChecked();
    await userEvent.click(revoke);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add spec' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/specs')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/specs')?.body).toMatchObject({
      source: 'github',
      scopes: ['repo'],
      allowUnverified: false,
      revokeReplaced: false,
    });
  });

  it('suggests Cloudflare permission groups and still takes a name that is not listed', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [],
      'GET /api/admin/sources': sources,
      'POST /api/specs': { id: 's1' },
    });
    page();
    const dialog = await openForm('Cloudflare');
    const scopes = within(dialog).getByLabelText(/^scopes/i);
    expect(within(dialog).getByText(/the dashboard shows Edit where the API says Write/)).toBeInTheDocument();

    await userEvent.click(scopes);
    expect(await screen.findByText('Zone')).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('option', { name: 'DNS Write', hidden: true }));
    await userEvent.click(await screen.findByRole('option', { name: 'API Tokens Read', hidden: true }));
    await userEvent.type(scopes, 'Zone Read{enter}');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add spec' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/specs')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/specs')?.body).toMatchObject({
      source: 'cloudflare',
      scopes: ['DNS Write', 'API Tokens Read', 'Zone Read'],
    });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('hides scopes and the unverified switch for an API key source, and accepts attested credentials', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [],
      'GET /api/admin/sources': sources,
      'POST /api/specs': { id: 's1' },
    });
    page();
    const dialog = await openForm('OpenAI');
    expect(within(dialog).queryByLabelText(/^scopes/i)).not.toBeInTheDocument();
    expect(within(dialog).queryByRole('switch')).not.toBeInTheDocument();
    expect(within(dialog).getByText(/OpenAI cannot say what a credential may do/)).toBeInTheDocument();

    await userEvent.click(within(dialog).getByRole('button', { name: 'Add spec' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/specs')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/specs')?.body).toMatchObject({
      source: 'apikey:openai',
      scopes: [],
      allowUnverified: true,
    });
  });
});

describe('archiving specs', () => {
  const live = {
    id: 's1',
    name: 'Live spec',
    key: 'live',
    source: 'github',
    description: null,
    instructions: null,
    scopes: [],
    allowUnverified: true,
    revokeReplaced: true,
    archivedAt: null,
  };
  const old = { ...live, id: 's2', name: 'Old spec', key: 'old', archivedAt: '2026-11-17T10:00:00Z' };

  it('hides archived specs until asked, and archives one after confirming', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [live, old],
      'GET /api/admin/sources': sources,
      'POST /api/specs/s1/archive': { ...live, archivedAt: '2026-11-17T11:00:00Z' },
    });
    page();
    expect(await screen.findByText('Live spec')).toBeInTheDocument();
    expect(screen.queryByText('Old spec')).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('switch', { name: 'Show archived (1)' }));
    expect(await screen.findByText('Old spec')).toBeInTheDocument();
    expect(screen.getByText('Archived')).toBeInTheDocument();

    // Row actions live in a compact menu; archive the live spec from it.
    await userEvent.click(screen.getByRole('button', { name: 'Actions for Live spec' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Archive' }));
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Archive spec' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/specs/s1/archive')).toBe(true));
  });

  it('unarchives a spec', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [old],
      'GET /api/admin/sources': sources,
      'POST /api/specs/s2/unarchive': { ...old, archivedAt: null },
    });
    page();
    await userEvent.click(await screen.findByRole('switch', { name: 'Show archived (1)' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Actions for Old spec' }));
    // An archived spec's menu offers Unarchive instead of Archive.
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Unarchive' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/specs/s2/unarchive')).toBe(true));
  });
});
