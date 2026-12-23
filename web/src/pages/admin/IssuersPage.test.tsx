import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Context, Issuer } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { IssuersPage } from './IssuersPage';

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
const builtIns: Issuer[] = [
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
];
const selfGitea: Issuer = {
  id: 'i1',
  name: 'Self-hosted Gitea',
  family: 'gitea',
  baseUrl: 'https://gitea.internal',
  url: 'https://gitea.internal/api/actions/oidc',
  builtIn: false,
};

function page() {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="issuers" element={<IssuersPage />} />
        </Route>
      </Route>
    </Routes>,
    '/admin/issuers',
  );
}

afterEach(() => vi.unstubAllGlobals());

describe('issuers page', () => {
  it('lists built-in and custom issuers, with delete only on custom ones', async () => {
    mockApi({ 'GET /api/context': admin, 'GET /api/admin/issuers': [...builtIns, selfGitea] });
    page();
    // "GitHub Actions" is both the built-in's name and its platform label, so it appears more than once.
    expect((await screen.findAllByText('GitHub Actions')).length).toBeGreaterThan(0);
    expect(screen.getByText('Self-hosted Gitea')).toBeInTheDocument();
    expect(screen.getByText('https://gitea.internal/api/actions/oidc')).toBeInTheDocument();
    // Built-ins are read-only; the custom one can be deleted.
    expect(screen.queryByRole('button', { name: 'Delete GitHub Actions' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Delete Self-hosted Gitea' })).toBeInTheDocument();
  });

  it('adds a custom issuer with its platform and address', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/issuers': [...builtIns],
      'POST /api/admin/issuers': selfGitea,
    });
    page();
    await userEvent.click(await screen.findByRole('button', { name: /add issuer/i }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText(/^name/i), 'Self-hosted Gitea');
    await userEvent.type(within(dialog).getByLabelText(/instance address/i), 'https://gitea.internal');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add issuer' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/issuers')).toBe(true));
    expect(calls.find((c) => c.key === 'POST /api/admin/issuers')?.body).toEqual({
      name: 'Self-hosted Gitea',
      family: 'gitea',
      baseUrl: 'https://gitea.internal',
    });
  });
});
