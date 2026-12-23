import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { AccessReviewDetail, Context, Credential, MyReviewItem, ReviewItem } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { CredentialsPage } from '../CredentialsPage';
import { AccessReviewPage } from './AccessReviewPage';
import { AccessReviewsPage } from './AccessReviewsPage';

const person: Context = {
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
const admin: Context = { ...person, userName: 'Root', admin: true };

const credential: Credential = {
  id: 'c1',
  specId: 's1',
  specName: 'Deploy key',
  source: 'apikey',
  state: 'ACTIVE',
  reason: null,
  verification: 'ATTESTED',
  sourceSubject: null,
  lastValidatedAt: null,
  expiry: null,
  pending: false,
  revealable: true,
  revocable: true,
  createdAt: '2026-11-01T00:00:00Z',
  replaced: false,
  sourceRevocation: null,
  flaggedIn: null,
  destinationHeld: false,
  destinationHosts: [],
  checking: false,
  recheckable: false,
};

const item: ReviewItem = {
  id: 'i1',
  ownerId: 'u1',
  ownerName: 'Alice',
  ownerIdentity: false,
  status: 'PENDING',
  decidedBy: null,
  decidedForOwner: false,
  decidedAt: null,
  note: null,
  outcome: null,
  snapshot: {
    ownerName: 'Alice',
    ownerIdentity: false,
    specName: 'Deploy key',
    specKey: 'deploy-key',
    scopes: [],
    source: 'apikey',
    sourceAccount: null,
    state: 'ACTIVE',
    stateReason: null,
    verification: 'ATTESTED',
    expiry: null,
    valueCreatedAt: '2026-11-01T00:00:00Z',
    lastReadAt: null,
    recentReads: 3,
    readers: ['ci-pipeline'],
  },
};

const mine: MyReviewItem[] = [
  { reviewId: 'r1', reviewName: 'Q4', deadline: '2026-12-09T23:59:00Z', deadlineAction: 'REVOKE', item },
];

const detail: AccessReviewDetail = {
  review: {
    id: 'r1',
    name: 'Q4',
    scope: 'ALL',
    source: null,
    deadline: '2026-12-09T23:59:00Z',
    deadlineAction: 'FLAG',
    status: 'OPEN',
    startedBy: 'Root',
    startedAt: '2026-11-25T00:00:00Z',
    closedBy: null,
    closedAt: null,
    items: 1,
    answered: 0,
    counts: { PENDING: 1 },
  },
  summary: null,
  items: [item],
};

function credentialsPage() {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route index element={<CredentialsPage />} />
      </Route>
    </Routes>,
    '/',
  );
}

function adminPage(route: string) {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="access-reviews" element={<AccessReviewsPage />} />
          <Route path="access-reviews/:id" element={<AccessReviewPage />} />
        </Route>
      </Route>
    </Routes>,
    route,
  );
}

afterEach(() => vi.unstubAllGlobals());

describe('owner answering a review', () => {
  it('shows a banner and confirms a credential is still needed', async () => {
    const { calls } = mockApi({
      'GET /api/context': person,
      'GET /api/credentials': [credential],
      'GET /api/credentials/usage': [],
      'GET /api/access-reviews/mine': mine,
      'POST /api/access-reviews/items/i1/decision': { ...item, status: 'CONFIRMED' },
    });
    credentialsPage();
    const banner = await screen.findByRole('alert', { name: 'Access review' });
    expect(within(banner).getByText(/1 credential to review/)).toBeInTheDocument();
    expect(within(banner).getByText(/Anything not answered by then is revoked/)).toBeInTheDocument();

    await userEvent.click(within(banner).getByRole('button', { name: 'Review' }));
    const entry = await screen.findByRole('region', { name: 'Review Deploy key' });
    expect(within(entry).getByText(/Read by ci-pipeline/)).toBeInTheDocument();
    await userEvent.click(within(entry).getByRole('button', { name: 'Still needed' }));
    await waitFor(() =>
      expect(calls.find((c) => c.key === 'POST /api/access-reviews/items/i1/decision')?.body).toEqual({
        decision: 'CONFIRM',
        note: null,
      }),
    );
  });

  it('warns which applications stop before revoking', async () => {
    mockApi({
      'GET /api/context': person,
      'GET /api/credentials': [credential],
      'GET /api/credentials/usage': [],
      'GET /api/access-reviews/mine': mine,
    });
    credentialsPage();
    await userEvent.click(
      within(await screen.findByRole('alert', { name: 'Access review' })).getByRole('button', {
        name: 'Review',
      }),
    );
    const entry = await screen.findByRole('region', { name: 'Review Deploy key' });
    await userEvent.click(within(entry).getByRole('button', { name: 'Revoke' }));
    expect(await screen.findByText(/ci-pipeline stops working/)).toBeInTheDocument();
  });

  it('marks a flagged credential', async () => {
    mockApi({
      'GET /api/context': person,
      'GET /api/credentials': [{ ...credential, flaggedIn: 'Q3' }],
      'GET /api/credentials/usage': [],
      'GET /api/access-reviews/mine': [],
    });
    credentialsPage();
    expect(await screen.findByText('flagged in Q3')).toBeInTheDocument();
    expect(screen.queryByRole('alert', { name: 'Access review' })).not.toBeInTheDocument();
  });
});

describe('admin reviews', () => {
  it('starts a review, previewing what it covers and warning before revoking', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/access-reviews': [],
      'GET /api/specs': [],
      'GET /api/admin/sources': [],
      'GET /api/admin/access-reviews/preview?scope=ALL': { credentials: 4, owners: 3, identityCredentials: 1 },
      'POST /api/admin/access-reviews': detail,
      'GET /api/admin/access-reviews/r1': detail,
    });
    adminPage('/admin/access-reviews');
    await userEvent.click(await screen.findByRole('button', { name: 'Start a review' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText(/^name/i), 'Q4');
    expect(await within(dialog).findByText(/held by 3 owners/)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByLabelText('Revoked'));
    expect(within(dialog).getByText(/Up to 4 credentials could be revoked/)).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Start review' }));

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/access-reviews')).toBe(true));
    const body = calls.find((c) => c.key === 'POST /api/admin/access-reviews')!.body as Record<string, unknown>;
    expect(body).toMatchObject({ name: 'Q4', scope: 'ALL', source: null, deadlineAction: 'REVOKE' });
    expect(await screen.findByRole('heading', { name: 'Q4' })).toBeInTheDocument();
  });

  it('answers for a person with a note', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/access-reviews/r1': detail,
      'POST /api/access-reviews/items/i1/decision': { ...item, status: 'CONFIRMED' },
    });
    adminPage('/admin/access-reviews/r1');
    await userEvent.click(await screen.findByRole('button', { name: 'Answer' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText(/^note/i), 'On leave');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Still needed' }));
    await waitFor(() =>
      expect(calls.find((c) => c.key === 'POST /api/access-reviews/items/i1/decision')?.body).toEqual({
        decision: 'CONFIRM',
        note: 'On leave',
      }),
    );
  });
});
