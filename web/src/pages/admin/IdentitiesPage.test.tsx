import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, Identity } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { IdentitiesPage, accessSummary } from './IdentitiesPage';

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
const identity = (over: Partial<Identity> = {}): Identity => ({
  id: 'i1',
  name: 'api-deploy',
  active: true,
  createdAt: '2026-11-16T10:00:00Z',
  credentials: 1,
  trustPolicies: 2,
  activeTokens: 1,
  warnings: [],
  ...over,
});

function page() {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="identities" element={<IdentitiesPage />} />
          <Route path="identities/:id" element={<div>the identity page</div>} />
        </Route>
      </Route>
    </Routes>,
    '/admin/identities',
  );
}

afterEach(() => vi.unstubAllGlobals());

describe('identities list', () => {
  it('lists identities with what they hold, how they can be authenticated as, and what needs attention', async () => {
    mockApi({
      'GET /api/context': admin,
      'GET /api/admin/identities': [
        identity(),
        identity({
          id: 'i2',
          name: 'billing',
          active: false,
          credentials: 0,
          trustPolicies: 0,
          activeTokens: 0,
          warnings: [
            {
              code: 'POLICY_IDENTITY_OFF',
              message: 'Trust policy x is enabled, but billing is deactivated.',
              policyId: 'p1',
              specId: null,
            },
          ],
        }),
      ],
    });
    page();
    expect(await screen.findByRole('link', { name: 'api-deploy' })).toBeInTheDocument();
    const rows = screen.getAllByRole('row');
    expect(within(rows[1]!).getByText('1 credential')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('2 trust policies, 1 token')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('nothing')).toBeInTheDocument();
    expect(within(rows[2]!).getByText('DEACTIVATED')).toBeInTheDocument();
    expect(within(rows[2]!).getByText('none')).toBeInTheDocument();
    expect(within(rows[2]!).getByText('1 warning')).toBeInTheDocument();
  });

  it('says so when there are none, and opens the guided flow from the button', async () => {
    mockApi({ 'GET /api/context': admin, 'GET /api/admin/identities': [], 'GET /api/specs': [spec] });
    page();
    expect(await screen.findByText('No identities yet')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /new identity/i }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByLabelText(/^name/i)).toBeInTheDocument();
  });

  it('describes what can authenticate as an identity', () => {
    expect(accessSummary(identity({ trustPolicies: 0, activeTokens: 0 }))).toBe('none');
    expect(accessSummary(identity({ trustPolicies: 1, activeTokens: 0 }))).toBe('1 trust policy');
    expect(accessSummary(identity({ trustPolicies: 0, activeTokens: 3 }))).toBe('3 tokens');
  });
});

describe('the guided flow', () => {
  const open = async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/identities': [],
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
        {
          id: 'buildkite',
          name: 'Buildkite',
          family: 'buildkite',
          baseUrl: null,
          url: 'https://agent.buildkite.com',
          builtIn: true,
        },
        {
          id: 'f1',
          name: 'Self hosted Forgejo',
          family: 'forgejo',
          baseUrl: 'https://forge.example.com',
          url: 'https://forge.example.com/api/actions',
          builtIn: false,
        },
      ],
      'POST /api/admin/identities': identity({
        id: 'new1',
        name: 'api-deploy',
        credentials: 0,
        trustPolicies: 1,
        activeTokens: 0,
        warnings: [
          {
            code: 'POLICY_SPEC_NOT_HELD',
            message:
              'Trust policy api-deploy may read Deploy key, but api-deploy holds no active credential for it, so a workload gets a 404.',
            policyId: 'p1',
            specId: 's1',
          },
        ],
      }),
    });
    page();
    await userEvent.click(await screen.findByRole('button', { name: /new identity/i }));
    return { calls, dialog: await screen.findByRole('dialog') };
  };
  const stepOne = async (dialog: HTMLElement) => {
    await userEvent.type(within(dialog).getByLabelText(/^name/i), 'api-deploy');
    await userEvent.click(within(dialog).getByLabelText(/^may read/i));
    await userEvent.click(await screen.findByRole('option', { name: 'Deploy key', hidden: true }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Next' }));
  };

  it('creates an identity with a GitHub Actions trust in one request and shows the snippet to paste', async () => {
    const { calls, dialog } = await open();
    await stepOne(dialog);
    await userEvent.type(await within(dialog).findByLabelText(/^repository/i), 'acme/api');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create identity' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/identities')).toBe(true));
    const body = calls.find((c) => c.key === 'POST /api/admin/identities')?.body as {
      id: string;
      name: string;
      trust: Record<string, unknown>;
    };
    // The client mints the identity id up front so the audience can embed it.
    expect(body.id).toMatch(/^[0-9a-f-]{36}$/i);
    expect(body).toEqual({
      id: body.id,
      name: 'api-deploy',
      trust: {
        name: 'api-deploy',
        issuer: 'https://token.actions.githubusercontent.com',
        claims: { repository: 'acme/api', ref: 'refs/heads/main' },
        audience: `${window.location.origin}/w/${body.id}`,
        specIds: ['s1'],
        maxTokenAgeMinutes: null,
        enabled: true,
      },
    });
    expect(await within(dialog).findByText('api-deploy created')).toBeInTheDocument();
    // The workload's one call, with the first spec's key filled in.
    const snippet = within(dialog).getByLabelText('Snippet');
    expect(snippet).toHaveTextContent('/api/v1/credentials/deploy-key');
    expect(snippet).toHaveTextContent('Authorization: Bearer');
    // And what is still to do.
    expect(within(dialog).getByText(/holds no active credential for it/)).toBeInTheDocument();
    expect(within(dialog).getByRole('link', { name: 'Open api-deploy' })).toHaveAttribute(
      'href',
      '/admin/identities/new1',
    );
  });

  it('builds the trust against a configured issuer picked by name', async () => {
    const { calls, dialog } = await open();
    await stepOne(dialog);
    await userEvent.click(within(dialog).getByLabelText(/token issuer/i));
    await userEvent.click(await screen.findByRole('option', { name: 'Self hosted Forgejo', hidden: true }));
    await userEvent.type(await within(dialog).findByLabelText(/^repository/i), 'acme/api');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create identity' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/identities')).toBe(true));
    const trust = (
      calls.find((c) => c.key === 'POST /api/admin/identities')!.body as { trust: Record<string, unknown> }
    ).trust;
    // The issuer URL comes from the chosen issuer; its family shapes the claims.
    expect(trust.issuer).toBe('https://forge.example.com/api/actions');
    expect(trust.claims).toEqual({ repository: 'acme/api', ref: 'refs/heads/main' });
  });

  it('builds a Buildkite trust from the organization, pipeline and branch, and shows the pipeline step', async () => {
    const { calls, dialog } = await open();
    await stepOne(dialog);
    await userEvent.click(within(dialog).getByLabelText(/token issuer/i));
    await userEvent.click(await screen.findByRole('option', { name: 'Buildkite', hidden: true }));
    await userEvent.type(await within(dialog).findByLabelText(/^organization/i), 'example-org');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create identity' }));
    expect(await within(dialog).findByText(/Fill in the Buildkite organization and pipeline/)).toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText(/^pipeline/i), 'deploy');
    await userEvent.type(within(dialog).getByLabelText(/^other claims/i), 'step_key=release');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create identity' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/identities')).toBe(true));
    const trust = (
      calls.find((c) => c.key === 'POST /api/admin/identities')!.body as { trust: Record<string, unknown> }
    ).trust;
    expect(trust.issuer).toBe('https://agent.buildkite.com');
    expect(trust.claims).toEqual({
      organization_slug: 'example-org',
      pipeline_slug: 'deploy',
      build_branch: 'main',
      step_key: 'release',
    });
    expect(within(dialog).getByLabelText('Snippet')).toHaveTextContent('buildkite-agent oidc request-token');
  });

  it('refuses to go on with a trust that is not complete, and sends nothing', async () => {
    const { calls, dialog } = await open();
    await stepOne(dialog);
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Create identity' }));
    expect(await within(dialog).findByText(/Fill in the repository, as owner\/name/)).toBeInTheDocument();
    expect(calls.some((c) => c.key === 'POST /api/admin/identities')).toBe(false);
  });

  it('needs a name before the second step, and a spec before a trust is created', async () => {
    const { calls, dialog } = await open();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Next' }));
    expect(await within(dialog).findByText('Give the identity a name.')).toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText(/^name/i), 'api-deploy');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Next' }));
    await userEvent.type(await within(dialog).findByLabelText(/^repository/i), 'acme/api');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create identity' }));
    expect(await within(dialog).findByText(/Choose at least one credential it may read/)).toBeInTheDocument();
    expect(calls.some((c) => c.key === 'POST /api/admin/identities')).toBe(false);
  });

  it('can create the identity alone, with no trust yet', async () => {
    const { calls, dialog } = await open();
    await userEvent.type(within(dialog).getByLabelText(/^name/i), 'api-deploy');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Next' }));
    await userEvent.click(await within(dialog).findByLabelText(/token issuer/i));
    await userEvent.click(await screen.findByRole('option', { name: /nothing yet/i, hidden: true }));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create identity' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/identities')).toBe(true));
    const body = calls.find((c) => c.key === 'POST /api/admin/identities')?.body as { id: string; name: string };
    expect(body.id).toMatch(/^[0-9a-f-]{36}$/i);
    expect(body).toEqual({ id: body.id, name: 'api-deploy' });
  });
});
