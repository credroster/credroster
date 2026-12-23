import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Navigate, Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, Settings, Spec, User } from '../api/types';
import { AdminOnly } from '../app/AdminOnly';
import { COLLAPSED_KEY } from '../app/OrgLayout';
import { docUrl } from '../app/navigation';
import { OrgLayout } from '../app/OrgLayout';
import { mockApi, renderApp } from '../test/utils';
import { SourcesPage } from './admin/SourcesPage';
import { SettingsLayout } from './admin/settings/SettingsLayout';
import {
  AdminsSettingsPage,
  ApiKeysSettingsPage,
  GeneralSettingsPage,
  ProvisioningSettingsPage,
  SecretStoreSettingsPage,
  TokensSettingsPage,
} from './admin/settings/pages';
import { SpecsPage } from './admin/SpecsPage';
import { UsersPage } from './admin/UsersPage';
import { CredentialsPage } from './CredentialsPage';
import { TokensPage } from './TokensPage';

const member: Context = {
  orgName: 'Acme',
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
const admin: Context = { ...member, admin: true };

const spec: Spec = {
  id: 's1',
  name: 'deploy-key',
  key: 'deploy-key',
  source: 'apikey',
  description: 'Key used by the deploy pipeline',
  instructions: 'Ask the platform team for a key.',
  scopes: [],
  allowUnverified: true,
  revokeReplaced: true,
  archivedAt: null,
};

const settingsRoutes = (
  <Route path="settings" element={<SettingsLayout />}>
    <Route index element={<Navigate to="general" replace />} />
    <Route path="general" element={<GeneralSettingsPage />} />
    <Route path="admins" element={<AdminsSettingsPage />} />
    <Route path="secret-store" element={<SecretStoreSettingsPage />} />
    <Route path="tokens" element={<TokensSettingsPage />} />
    <Route path="provisioning" element={<ProvisioningSettingsPage />} />
    <Route path="api-keys" element={<ApiKeysSettingsPage />} />
  </Route>
);

function app(route: string) {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route index element={<CredentialsPage />} />
        <Route path="tokens" element={<TokensPage />} />
        <Route path="admin" element={<AdminOnly />}>
          <Route path="specs" element={<SpecsPage />} />
          <Route path="sources" element={<SourcesPage />} />
          <Route path="users" element={<UsersPage />} />
          {settingsRoutes}
        </Route>
      </Route>
    </Routes>,
    route,
  );
}

const settings: Settings = {
  orgName: 'Acme',
  orgCode: 'acme',
  profile: { name: 'Acme', domain: null, contactName: null, contactEmail: null },
  admins: { groups: [], configuredGroups: ['credroster-admins'], people: [] },
  secretStore: {
    mode: 'MANAGED',
    availableModes: ['MANAGED', 'aws'],
    backends: [
      {
        type: 'aws',
        name: 'AWS Secrets Manager',
        fields: [
          {
            name: 'region',
            label: 'Region',
            required: true,
            secret: false,
            description: null,
            placeholder: 'eu-west-1',
            options: [],
            defaultValue: null,
            onlyWhen: null,
          },
          {
            name: 'auth',
            label: 'Authentication',
            required: true,
            secret: false,
            description: null,
            placeholder: null,
            options: ['default', 'access-key'],
            defaultValue: 'default',
            onlyWhen: null,
          },
          {
            name: 'secretAccessKey',
            label: 'Secret access key',
            required: true,
            secret: true,
            description: null,
            placeholder: null,
            options: [],
            defaultValue: null,
            onlyWhen: 'auth=access-key',
          },
        ],
      },
    ],
    settings: {},
    secretsSet: [],
    locked: false,
    lockedReason: null,
  },
  tokens: { maxHours: 720, defaultHours: 24 },
};

afterEach(() => vi.unstubAllGlobals());

describe('navigation', () => {
  it('is a vertical list of links in sections, with the current page marked', async () => {
    mockApi({ 'GET /api/context': admin, 'GET /api/credentials': [] });
    app('/');
    const nav = await screen.findByRole('navigation', { name: 'Main' });
    const links = within(nav)
      .getAllByRole('link')
      .map((l) => l.textContent);
    expect(links).toEqual([
      'Credentials',
      'Exchange tokens',
      'Teams',
      'Specs',
      'Sources',
      'Secret store',
      'Token settings',
      'Users',
      'Admins',
      'Provisioning',
      'Identities',
      'Team rule',
      'Issuers',
      'Audit log',
      'Access reviews',
      'Leaks',
      'Retention and streams',
      'General',
      'API keys',
      'Notifications',
      'Log out',
      'Docs',
      'Source',
    ]);
    for (const section of ['Secrets', 'People and workloads', 'Audit and discovery', 'Site settings']) {
      expect(within(nav).getByText(section)).toBeInTheDocument();
    }
    expect(within(nav).getByRole('link', { name: 'Credentials' })).toHaveAttribute('data-active', 'true');
    expect(within(nav).getByRole('link', { name: 'Users' })).not.toHaveAttribute('data-active');
  });

  it('serves the pages at the root, with links that stay there', async () => {
    mockApi({ 'GET /api/context': admin, 'GET /api/credentials': [] });
    app('/');
    const nav = await screen.findByRole('navigation', { name: 'Main' });
    expect(within(nav).getByRole('link', { name: 'Credentials' })).toHaveAttribute('href', '/');
    expect(within(nav).getByRole('link', { name: 'Specs' })).toHaveAttribute('href', '/admin/specs');
    expect(within(nav).getByRole('link', { name: 'Secret store' })).toHaveAttribute(
      'href',
      '/admin/settings/secret-store',
    );
  });

  it('has no admin sections for members', async () => {
    mockApi({ 'GET /api/context': member, 'GET /api/credentials': [] });
    app('/');
    const nav = await screen.findByRole('navigation', { name: 'Main' });
    expect(within(nav).queryByRole('link', { name: 'Specs' })).not.toBeInTheDocument();
    expect(within(nav).queryByText('Secrets')).not.toBeInTheDocument();
  });

  it('collapses a section, remembers it, and opens it again when navigation lands there', async () => {
    localStorage.removeItem(COLLAPSED_KEY);
    mockApi({ 'GET /api/context': admin, 'GET /api/credentials': [] });
    app('/');
    const nav = await screen.findByRole('navigation', { name: 'Main' });
    const heading = within(nav).getByRole('button', { name: 'Site settings' });
    expect(heading).toHaveAttribute('aria-expanded', 'true');

    await userEvent.click(heading);
    expect(heading).toHaveAttribute('aria-expanded', 'false');
    expect(JSON.parse(localStorage.getItem(COLLAPSED_KEY) ?? '[]')).toEqual(['Site settings']);
    // The other sections stay open.
    expect(within(nav).getByRole('button', { name: 'Secrets' })).toHaveAttribute('aria-expanded', 'true');

    await userEvent.click(heading);
    expect(heading).toHaveAttribute('aria-expanded', 'true');
    expect(JSON.parse(localStorage.getItem(COLLAPSED_KEY) ?? '[]')).toEqual([]);
  });

  it("opens the current page's section even if it was collapsed", async () => {
    localStorage.setItem(COLLAPSED_KEY, JSON.stringify(['Secrets', 'Site settings']));
    mockApi({ 'GET /api/context': admin, 'GET /api/specs': [] });
    app('/admin/specs');
    const nav = await screen.findByRole('navigation', { name: 'Main' });
    expect(within(nav).getByRole('button', { name: 'Secrets' })).toHaveAttribute('aria-expanded', 'true');
    expect(within(nav).getByRole('button', { name: 'Site settings' })).toHaveAttribute('aria-expanded', 'false');
    localStorage.removeItem(COLLAPSED_KEY);
  });

  it('links each page to its own help on the docs site', async () => {
    mockApi({ 'GET /api/context': admin, 'GET /api/credentials': [] });
    app('/');
    const help = await screen.findByRole('link', { name: /Help for this page/ });
    expect(help).toHaveAttribute('href', 'https://credroster.dev/docs/usage/credentials');
    expect(help).toHaveAttribute('target', '_blank');
  });
});

describe('help links', () => {
  it.each([
    ['/', 'usage/credentials'],
    ['/tokens', 'usage/exchange-tokens'],
    ['/cli-login', 'cli'],
    ['/admin/specs', 'admin/specs'],
    ['/admin/identities/8e5325c3-60f5-4560-a258-deb8ad81f71b', 'admin/identities'],
    ['/admin/access-reviews/r1', 'admin/access-reviews'],
    ['/admin/settings/tokens', 'admin/settings/exchange-tokens'],
    ['/admin/settings/audit', 'admin/settings/audit'],
    ['/admin/audit', 'admin/audit'],
  ])('%s opens docs/%s', (path, doc) => {
    expect(docUrl(path)).toBe(`https://credroster.dev/docs/${doc}`);
  });

  it('falls back to the docs home', () => {
    expect(docUrl('/somewhere/else')).toBe('https://credroster.dev/docs');
  });
});

describe('add credential modal', () => {
  it('chooses a spec, shows its guide, and submits the value', async () => {
    const { calls } = mockApi({
      'GET /api/context': member,
      'GET /api/credentials': [],
      'GET /api/specs': [spec],
      'GET /api/specs/s1/guide': {
        spec,
        steps: [{ kind: 'text', text: 'Ask the platform team for a key.', url: null }],
      },
      'POST /api/credentials': { id: 'c1' },
    });
    app('/');
    await userEvent.click(await screen.findByRole('button', { name: /add credential/i }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).queryByLabelText(/credential value/i)).not.toBeInTheDocument();

    await userEvent.click(await within(dialog).findByLabelText(/^credential/i));
    await userEvent.click(await screen.findByRole('option', { name: 'deploy-key', hidden: true }));
    expect(await within(dialog).findByText('Ask the platform team for a key.')).toBeInTheDocument();

    await userEvent.type(within(dialog).getByLabelText(/credential value/i), 'good-key');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Submit' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/credentials')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/credentials')?.body).toEqual({
      specId: 's1',
      value: 'good-key',
      as: null,
    });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  });

  it('says so when no specs exist', async () => {
    mockApi({ 'GET /api/context': member, 'GET /api/credentials': [], 'GET /api/specs': [] });
    app('/');
    await userEvent.click(await screen.findByRole('button', { name: /add credential/i }));
    expect(await screen.findByText(/an admin has to define one first/i)).toBeInTheDocument();
  });

  it('cannot be submitted before a spec is chosen', async () => {
    mockApi({ 'GET /api/context': member, 'GET /api/credentials': [], 'GET /api/specs': [spec] });
    app('/');
    await userEvent.click(await screen.findByRole('button', { name: /add credential/i }));
    const dialog = await screen.findByRole('dialog');
    await within(dialog).findByLabelText(/^credential/i);
    expect(within(dialog).getByRole('button', { name: 'Submit' })).toBeDisabled();
  });
});

describe('token modals', () => {
  it('creates a token in a modal, then shows its value once in another', async () => {
    const created = {
      token: {
        id: 't1',
        application: 'ci',
        specs: ['deploy-key'],
        expiry: '2026-10-26T00:00:00Z',
        status: 'ACTIVE',
        lastUsedAt: null,
        active: true,
      },
      value: 'cst_secret_value',
    };
    const { calls } = mockApi({
      'GET /api/context': member,
      'GET /api/tokens': { tokens: [], maxHours: 48, defaultHours: 24 },
      'GET /api/specs': [spec],
      'POST /api/tokens': created,
    });
    app('/tokens');
    await userEvent.click(await screen.findByRole('button', { name: /create token/i }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(await within(dialog).findByLabelText(/application/i), 'ci');
    expect(within(dialog).getByRole('button', { name: 'Create token' })).toBeDisabled();
    await userEvent.click(within(dialog).getByLabelText(/credentials it may read/i));
    await userEvent.click(await screen.findByRole('option', { name: 'deploy-key', hidden: true }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create token' }));

    expect(await screen.findByText('cst_secret_value')).toBeInTheDocument();
    expect(screen.getByText(/cannot be shown again/i)).toBeInTheDocument();
    // How to use it: a curl per spec, addressed by the spec's key.
    expect(
      screen.getByText(/curl -s -H "Authorization: Bearer \$TOKEN" .*\/api\/v1\/credentials\/deploy-key/),
    ).toBeInTheDocument();
    expect(calls.find((c) => c.key === 'POST /api/tokens')?.body).toMatchObject({
      application: 'ci',
      specIds: ['s1'],
      hours: 24,
    });
  });
});

describe('spec keys', () => {
  const sources = [
    {
      id: 'apikey',
      name: 'Generic API key',
      kind: 'builtin',
      baseUrl: null,
      settings: {},
      scopes: { checked: false, groups: [], suggestions: [] },
      revokes: false,
    },
  ];

  it('suggests a key from the name until one is typed, and sends it', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [],
      'GET /api/admin/sources': sources,
      'POST /api/specs': spec,
    });
    app('/admin/specs');
    await userEvent.click(await screen.findByRole('button', { name: /add spec/i }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(await within(dialog).findByLabelText(/^name/i), 'GitHub packages (read)');
    expect(within(dialog).getByLabelText(/^key/i)).toHaveValue('github-packages-read');

    const key = within(dialog).getByLabelText(/^key/i);
    await userEvent.clear(key);
    await userEvent.type(key, 'gh-packages');
    await userEvent.type(within(dialog).getByLabelText(/^name/i), ' v2');
    expect(key).toHaveValue('gh-packages');

    await userEvent.click(within(dialog).getByLabelText(/^source/i));
    await userEvent.click(await screen.findByRole('option', { name: 'Generic API key', hidden: true }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add spec' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/specs')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/specs')?.body).toMatchObject({
      name: 'GitHub packages (read) v2',
      key: 'gh-packages',
    });
  });

  it('shows the key in the list and keeps it fixed when editing', async () => {
    mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [spec],
      'GET /api/admin/sources': sources,
    });
    app('/admin/specs');
    expect(await screen.findByText('deploy-key', { selector: 'code' })).toBeInTheDocument();
    expect(screen.getByText('Generic API key')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Actions for deploy-key' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Edit' }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByLabelText(/^key/i)).toBeDisabled();
  });
});

describe('api key sources', () => {
  const builtins = [
    {
      id: 'apikey',
      name: 'Generic API key',
      kind: 'builtin',
      baseUrl: null,
      settings: {},
      scopes: { checked: false, groups: [], suggestions: [] },
      revokes: false,
    },
    {
      id: 'github',
      name: 'GitHub',
      kind: 'builtin',
      baseUrl: null,
      settings: {},
      scopes: { checked: false, groups: [], suggestions: [] },
      revokes: false,
    },
  ];
  const openai = {
    id: 'apikey:openai',
    name: 'OpenAI',
    kind: 'apikey',
    baseUrl: null,
    settings: { name: 'OpenAI', probeUrl: 'https://api.openai.com/v1/models' },
    scopes: { checked: false, groups: [], suggestions: [] },
    revokes: false,
  };

  it('adds a source from a preset, then opens its settings', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/sources': builtins,
      'GET /api/admin/sources/presets': [
        {
          id: 'openai',
          name: 'OpenAI',
          settings: { probeUrl: 'https://api.openai.com/v1/models' },
          note: 'An API key from platform.openai.com.',
        },
      ],
      'POST /api/admin/sources/apikey': openai,
    });
    app('/admin/sources');
    await userEvent.click(await screen.findByRole('button', { name: /add api key source/i }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(await within(dialog).findByLabelText(/start from/i));
    await userEvent.click(await screen.findByRole('option', { name: 'OpenAI', hidden: true }));
    expect(within(dialog).getByText('An API key from platform.openai.com.')).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/^key/i)).toHaveValue('openai');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add source' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/sources/apikey')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/admin/sources/apikey')?.body).toEqual({
      key: 'openai',
      name: 'OpenAI',
      preset: 'openai',
    });
    expect(await screen.findByRole('dialog', { name: 'Configure OpenAI' })).toBeInTheDocument();
  });

  it('lists named sources with their probe and deletes one after confirming', async () => {
    let deleted = false;
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/sources': () => (deleted ? builtins : [...builtins, openai]),
      'DELETE /api/admin/sources/apikey%3Aopenai': () => {
        deleted = true;
        return { status: 204 };
      },
    });
    app('/admin/sources');
    expect(await screen.findByText('https://api.openai.com/v1/models')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Delete GitHub' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Delete OpenAI' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Delete source' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'DELETE /api/admin/sources/apikey%3Aopenai')).toBe(true));
    await waitFor(() => expect(screen.queryByText('https://api.openai.com/v1/models')).not.toBeInTheDocument());
  });
});

describe('person impact', () => {
  it('shows what would stop working without a person', async () => {
    const people: User[] = [
      {
        id: 'u1',
        name: 'Alice',
        email: 'alice@acme.test',
        type: 'PERSON',
        status: 'ACTIVE',
        active: true,
        identity: false,
        admin: false,
      },
    ];
    mockApi({
      'GET /api/context': admin,
      'GET /api/admin/users': people,
      'GET /api/admin/users/u1/impact': {
        userId: 'u1',
        name: 'Alice',
        email: 'alice@acme.test',
        applications: ['ci', 'deploy'],
        sourceAccounts: ['github:alice-gh'],
        activeTokens: 2,
        recentReadDays: 30,
        specs: [
          {
            specId: 's1',
            specName: 'GitHub packages',
            specKey: 'github-packages',
            source: 'github',
            current: { id: 'c1', state: 'ACTIVE', sourceSubject: 'alice-gh', expiry: null },
            dependents: [
              {
                id: 't1',
                kind: 'TOKEN',
                application: 'ci',
                status: 'ACTIVE',
                expiry: '2027-01-01T00:00:00Z',
                lastReadAt: null,
                recentReads: 3,
              },
            ],
          },
        ],
      },
    });
    app('/admin/users');
    await userEvent.click(await screen.findByRole('button', { name: 'Impact of Alice' }));
    const dialog = await screen.findByRole('dialog', { name: 'What depends on Alice' });
    expect(await within(dialog).findByText(/2 applications reading them/)).toBeInTheDocument();
    expect(within(dialog).getByText('deploy')).toBeInTheDocument();
    expect(within(dialog).getByText('github:alice-gh')).toBeInTheDocument();
    expect(within(dialog).getByText('GitHub packages')).toBeInTheDocument();
  });
});

describe('scim provisioning', () => {
  it('generates a token shown once, and asks before replacing it', async () => {
    let configured = false;
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/settings': settings,
      'GET /api/admin/settings/scim': () => ({
        configured,
        createdAt: configured ? '2026-11-15T10:00:00Z' : null,
        path: '/scim/v2',
      }),
      'POST /api/admin/settings/scim/token': () => {
        configured = true;
        return { token: 'scim_secret_value', path: '/scim/v2' };
      },
    });
    app('/admin/settings/provisioning');
    const section = await screen.findByRole('region', { name: 'Provisioning (SCIM)' });
    expect(await within(section).findByText(`${window.location.origin}/scim/v2`)).toBeInTheDocument();
    await userEvent.click(await within(section).findByRole('button', { name: 'Generate token' }));
    const shown = await screen.findByRole('dialog', { name: 'SCIM token' });
    expect(within(shown).getByText('scim_secret_value')).toBeInTheDocument();
    expect(within(shown).getByText(/cannot be shown again/)).toBeInTheDocument();
    await userEvent.click(within(shown).getByRole('button', { name: 'Done' }));

    await userEvent.click(await within(section).findByRole('button', { name: 'Replace token' }));
    const confirm = await screen.findByRole('dialog', { name: 'Replace the SCIM token?' });
    expect(within(confirm).getByText(/stops being able to provision/)).toBeInTheDocument();
    await userEvent.click(within(confirm).getByRole('button', { name: 'Cancel' }));
    expect(calls.filter((c) => c.key === 'POST /api/admin/settings/scim/token')).toHaveLength(1);
  });
});

describe('offboarding', () => {
  it('previews the impact, offboards after confirming, and reports what is left to do', async () => {
    const people: User[] = [
      {
        id: 'u1',
        name: 'Alice',
        email: 'alice@acme.test',
        type: 'PERSON',
        status: 'ACTIVE',
        active: true,
        identity: false,
        admin: false,
      },
    ];
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/users': people,
      'GET /api/admin/users/u1/impact': {
        userId: 'u1',
        name: 'Alice',
        email: 'alice@acme.test',
        applications: ['ci'],
        sourceAccounts: [],
        activeTokens: 1,
        recentReadDays: 30,
        specs: [],
      },
      'POST /api/admin/users/u1/offboard': {
        id: 'o1',
        userId: 'u1',
        startedAt: '2026-11-15T10:00:00Z',
        toRevokeByHand: 1,
        report: {
          userName: 'Alice',
          email: 'alice@acme.test',
          startedByName: 'Root',
          credentials: [
            {
              credentialId: 'c1',
              specName: 'GitHub packages',
              source: 'github',
              sourceSubject: 'alice-gh',
              result: 'REQUESTED',
              note: null,
            },
            {
              credentialId: 'c2',
              specName: 'Deploy key',
              source: 'apikey',
              sourceSubject: null,
              result: 'UNSUPPORTED',
              note: null,
            },
          ],
          tokens: [{ tokenId: 't1', application: 'ci', revoked: true }],
          affected: [{ application: 'ci', specName: 'Deploy key', specKey: 'deploy-key' }],
        },
      },
    });
    app('/admin/users');
    await userEvent.click(await screen.findByRole('button', { name: 'Offboard Alice' }));
    const dialog = await screen.findByRole('dialog', { name: 'Offboard Alice' });
    expect(await within(dialog).findByText(/cannot be undone/i)).toBeInTheDocument();
    expect(await within(dialog).findByText(/1 application reading them/)).toBeInTheDocument();
    expect(calls.some((c) => c.key === 'POST /api/admin/users/u1/offboard')).toBe(false);

    await userEvent.click(within(dialog).getByRole('button', { name: 'Offboard Alice' }));
    expect(await within(dialog).findByText('Revoke this at the source')).toBeInTheDocument();
    expect(within(dialog).getByText(/Deploy key \(apikey\): revoke it at the source yourself/)).toBeInTheDocument();
    expect(within(dialog).getByText('Applications that need a new owner')).toBeInTheDocument();
    expect(within(dialog).getByText('deploy-key')).toBeInTheDocument();
    expect(within(dialog).getByText(/Revoked 2 credentials and 1 exchange token, by Root/)).toBeInTheDocument();
  });
});

describe('admin modals', () => {
  it('adds a spec from the top-right button', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [],
      'GET /api/admin/sources': [
        {
          id: 'apikey',
          name: 'Generic API key',
          kind: 'builtin',
          baseUrl: null,
          settings: {},
          scopes: { checked: false, groups: [], suggestions: [] },
          revokes: false,
        },
      ],
      'POST /api/specs': spec,
    });
    app('/admin/specs');
    expect(await screen.findByText('No specs yet.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /add spec/i }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByRole('button', { name: 'Add spec' })).toBeDisabled();

    await userEvent.type(await within(dialog).findByLabelText(/^name/i), 'deploy-key');
    await userEvent.click(within(dialog).getByLabelText(/^source/i));
    await userEvent.click(await screen.findByRole('option', { name: 'Generic API key', hidden: true }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add spec' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/specs')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/specs')?.body).toMatchObject({
      name: 'deploy-key',
      source: 'apikey',
      allowUnverified: true, // API keys can only be attested, so choosing one turns this on
    });
  });

  it('edits a spec without changing its source', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [spec],
      'GET /api/admin/sources': [
        {
          id: 'apikey',
          name: 'Generic API key',
          kind: 'builtin',
          baseUrl: null,
          settings: {},
          scopes: { checked: false, groups: [], suggestions: [] },
          revokes: false,
        },
      ],
      'PUT /api/specs/s1': { ...spec, description: 'Deploy pipeline key' },
    });
    app('/admin/specs');
    await userEvent.click(await screen.findByRole('button', { name: 'Actions for deploy-key' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Edit' }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByLabelText(/^source/i)).toBeDisabled();
    const description = within(dialog).getByLabelText(/^description/i);
    await userEvent.clear(description);
    await userEvent.type(description, 'Deploy pipeline key');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/specs/s1')).toBe(true));
    const body = calls.find((c) => c.key === 'PUT /api/specs/s1')?.body as Record<string, unknown>;
    expect(body).toMatchObject({ name: 'deploy-key', description: 'Deploy pipeline key', allowUnverified: true });
    expect(body).not.toHaveProperty('source');
  });

  it('deletes a spec after confirming, and shows why when it is in use', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/specs': [spec],
      'GET /api/admin/sources': [],
      'DELETE /api/specs/s1': {
        status: 409,
        body: { message: 'This spec is in use (1 credential, 0 exchange tokens).' },
      },
    });
    app('/admin/specs');
    await userEvent.click(await screen.findByRole('button', { name: 'Actions for deploy-key' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Delete spec' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'DELETE /api/specs/s1')).toBe(true));
    expect(await screen.findByText(/This spec is in use/)).toBeInTheDocument();
  });

  it('adds a person from the Add menu', async () => {
    const users: User[] = [];
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/users': users,
      'POST /api/admin/users/person': { id: 'u1' },
    });
    app('/admin/users');
    await userEvent.click(await screen.findByRole('button', { name: 'Add a person' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText(/^email/i), 'sam@example.com');
    await userEvent.click(within(dialog).getByRole('checkbox', { name: 'Make an admin' }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/users/person')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/admin/users/person')?.body).toEqual({
      email: 'sam@example.com',
      name: '',
      admin: true,
    });
  });

  it("ends a person's sessions from the row menu, but not your own", async () => {
    const person = (id: string, name: string, you = false): User => ({
      id,
      name,
      email: `${id}@example.com`,
      type: 'PERSON',
      status: 'ACTIVE',
      active: true,
      identity: false,
      admin: you,
      you,
    });
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/users': [person('me', 'Rhea', true), person('u1', 'Sam')],
      'POST /api/admin/users/u1/end-sessions': { browserSessions: 1, cliSessions: 2 },
    });
    app('/admin/users');
    await userEvent.click(await screen.findByRole('button', { name: 'More actions for Rhea' }));
    expect(await screen.findByRole('menuitem', { name: 'Remove admin' })).toBeDisabled();
    expect(screen.queryByRole('menuitem', { name: 'End sessions' })).not.toBeInTheDocument();
    await userEvent.keyboard('{Escape}');

    await userEvent.click(screen.getByRole('button', { name: 'More actions for Sam' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'End sessions' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'End sessions' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/users/u1/end-sessions')).toBe(true));
    expect(await screen.findByText('Ended 1 browser and 2 CLI sessions.')).toBeInTheDocument();
  });

  it('lists only people on the Users page: identities have their own page', async () => {
    mockApi({
      'GET /api/context': admin,
      'GET /api/admin/users': [
        {
          id: 'u1',
          name: 'Alice',
          email: 'alice@acme.test',
          type: 'PERSON',
          status: 'ACTIVE',
          active: true,
          identity: false,
          admin: false,
        },
        {
          id: 'i1',
          name: 'ci-bot',
          email: null,
          type: 'IDENTITY',
          status: 'ACTIVE',
          active: true,
          identity: true,
          admin: false,
        },
      ],
    });
    app('/admin/users');
    expect(await screen.findByText('Alice')).toBeInTheDocument();
    expect(screen.queryByText('ci-bot')).not.toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: /synthetic|identity/i })).not.toBeInTheDocument();
  });

  it('refuses members on admin pages', async () => {
    mockApi({ 'GET /api/context': member });
    app('/admin/users');
    expect(await screen.findByText('Admins only')).toBeInTheDocument();
  });

  it('lists the settings pages in their sidebar sections', async () => {
    mockApi({ 'GET /api/context': admin, 'GET /api/admin/settings': settings });
    app('/admin/settings/general');
    const nav = await screen.findByRole('navigation', { name: 'Main' });
    for (const name of ['General', 'Admins', 'Secret store', 'API keys', 'Provisioning']) {
      expect(await within(nav).findByRole('link', { name })).toBeInTheDocument();
    }
    // The index of /settings redirects to General, which is shown.
    expect(await screen.findByRole('region', { name: 'General' })).toBeInTheDocument();
  });

  it('saves the name, domain and contact', async () => {
    const saved: Settings = {
      ...settings,
      orgName: 'Acme Platform',
      profile: {
        name: 'Acme Platform',
        domain: 'acme.test',
        contactName: 'Platform team',
        contactEmail: 'platform@acme.test',
      },
    };
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/settings': settings,
      'PUT /api/admin/settings/profile': saved,
    });
    app('/admin/settings/general');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit General' }));
    const dialog = await screen.findByRole('dialog');
    const name = within(dialog).getByLabelText(/^name/i);
    await userEvent.clear(name);
    await userEvent.type(name, 'Acme Platform');
    await userEvent.type(within(dialog).getByLabelText(/email domain/i), 'acme.test');
    await userEvent.type(within(dialog).getByLabelText(/contact name/i), 'Platform team');
    await userEvent.type(within(dialog).getByLabelText(/contact email/i), 'platform@acme.test');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/admin/settings/profile')).toBe(true));
    expect(calls.find((c) => c.key === 'PUT /api/admin/settings/profile')?.body).toEqual({
      name: 'Acme Platform',
      domain: 'acme.test',
      contactName: 'Platform team',
      contactEmail: 'platform@acme.test',
    });
    const section = await screen.findByRole('region', { name: 'General' });
    expect(within(section).getByText('acme.test')).toBeInTheDocument();
  });

  it('lists admin groups and people, adds an admin by email and removes one', async () => {
    const withPeople: Settings = {
      ...settings,
      admins: {
        groups: ['platform'],
        configuredGroups: ['credroster-admins'],
        people: [
          { id: 'u1', name: 'Alice', email: 'alice@acme.test', bootstrap: false },
          { id: null, name: 'root@acme.test', email: 'root@acme.test', bootstrap: true },
        ],
      },
    };
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/settings': withPeople,
      'POST /api/admin/settings/admins': withPeople,
      'POST /api/admin/settings/admins/u1/remove': {
        ...withPeople,
        admins: { ...withPeople.admins, people: [withPeople.admins.people[1]!] },
      },
    });
    app('/admin/settings/admins');
    const section = await screen.findByRole('region', { name: 'Admins' });
    expect(within(section).getByText('credroster-admins · from configuration')).toBeInTheDocument();
    expect(within(section).getByText('platform')).toBeInTheDocument();
    expect(within(section).getByText('from configuration')).toBeInTheDocument();
    expect(within(section).getAllByRole('button', { name: 'Remove' })).toHaveLength(1);

    await userEvent.click(within(section).getByRole('button', { name: 'Add admin' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText(/email/i), 'bob@acme.test');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add admin' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/settings/admins')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/admin/settings/admins')?.body).toEqual({ email: 'bob@acme.test' });
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());

    await userEvent.click(within(section).getByRole('button', { name: 'Remove' }));
    const confirm = await screen.findByRole('dialog');
    await userEvent.click(within(confirm).getByRole('button', { name: 'Remove admin' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/settings/admins/u1/remove')).toBe(true));
    await waitFor(() => expect(within(section).queryByText('Alice')).not.toBeInTheDocument());
  });

  it('saves admin groups', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/settings': settings,
      'PUT /api/admin/settings/admin-groups': {
        ...settings,
        admins: { groups: ['platform'], configuredGroups: ['credroster-admins'], people: [] },
      },
    });
    app('/admin/settings/admins');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit admin groups' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText(/admin groups/i), 'platform{enter}');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/admin/settings/admin-groups')).toBe(true));
    expect(calls.find((c) => c.key === 'PUT /api/admin/settings/admin-groups')?.body).toEqual({ groups: ['platform'] });
  });
});

describe('settings sections', () => {
  const settingsMocks = () => ({
    'GET /api/context': admin,
    'GET /api/admin/settings': settings,
  });

  it("sends only the mode for Credroster's platform store", async () => {
    const { calls } = mockApi({ ...settingsMocks(), 'PUT /api/admin/settings/secret-store': settings });
    app('/admin/settings/secret-store');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit Secret store' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/separated per organization/i)).toBeInTheDocument();
    expect(within(dialog).queryByLabelText(/address/i)).not.toBeInTheDocument();

    await userEvent.click(within(dialog).getByLabelText(/keep credential values in/i));
    expect(await screen.findByRole('option', { name: 'AWS Secrets Manager', hidden: true })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: /my own openbao/i, hidden: true })).not.toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/admin/settings/secret-store')).toBe(true));
    expect(calls.find((c) => c.key === 'PUT /api/admin/settings/secret-store')?.body).toEqual({ mode: 'MANAGED' });
  });

  it('asks for the settings of a backend, showing conditional ones only when they apply', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/settings': settings,
      'PUT /api/admin/settings/secret-store': settings,
    });
    app('/admin/settings/secret-store');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit Secret store' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByLabelText(/keep credential values in/i));
    await userEvent.click(await screen.findByRole('option', { name: 'AWS Secrets Manager', hidden: true }));
    await userEvent.type(await within(dialog).findByLabelText(/^region/i), 'eu-west-1');
    expect(within(dialog).queryByLabelText(/secret access key/i)).not.toBeInTheDocument();

    await userEvent.click(within(dialog).getByLabelText(/^authentication/i));
    await userEvent.click(await screen.findByRole('option', { name: 'access-key', hidden: true }));
    await userEvent.type(await within(dialog).findByLabelText(/secret access key/i), 'shh');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/admin/settings/secret-store')).toBe(true));
    expect(calls.find((c) => c.key === 'PUT /api/admin/settings/secret-store')?.body).toMatchObject({
      mode: 'aws',
      settings: { region: 'eu-west-1', auth: 'access-key' },
      secrets: { secretAccessKey: 'shh' },
    });
  });

  it('cannot change a locked secret store and says why', async () => {
    const locked: Settings = {
      ...settings,
      secretStore: {
        ...settings.secretStore,
        locked: true,
        lockedReason: '2 credentials hold their values in the current secret store.',
      },
    };
    mockApi({ 'GET /api/context': admin, 'GET /api/admin/settings': locked });
    app('/admin/settings/secret-store');
    expect(await screen.findByText(/Locked: 2 credentials hold their values/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Edit Secret store' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/2 credentials hold their values/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(within(dialog).getByLabelText(/keep credential values in/i)).toBeDisabled();
  });

  it('saves token lifetimes', async () => {
    const { calls } = mockApi({
      ...settingsMocks(),
      'PUT /api/admin/settings/tokens': { ...settings, tokens: { maxHours: 48, defaultHours: 12 } },
    });
    app('/admin/settings/tokens');
    await userEvent.click(await screen.findByRole('button', { name: 'Edit Exchange tokens' }));
    const dialog = await screen.findByRole('dialog');
    const max = within(dialog).getByLabelText(/maximum lifetime/i);
    await userEvent.clear(max);
    await userEvent.type(max, '48');
    const def = within(dialog).getByLabelText(/default lifetime/i);
    await userEvent.clear(def);
    await userEvent.type(def, '12');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/admin/settings/tokens')).toBe(true));
    expect(calls.find((c) => c.key === 'PUT /api/admin/settings/tokens')?.body).toEqual({
      maxHours: 48,
      defaultHours: 12,
    });
    expect(await screen.findByText('48 hours')).toBeInTheDocument();
  });

  it('starts the create token form at the organization default lifetime', async () => {
    mockApi({
      'GET /api/context': member,
      'GET /api/tokens': { tokens: [], maxHours: 48, defaultHours: 12 },
      'GET /api/specs': [spec],
    });
    app('/tokens');
    await userEvent.click(await screen.findByRole('button', { name: /create token/i }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByLabelText(/valid for/i)).toHaveValue('12');
  });
});
