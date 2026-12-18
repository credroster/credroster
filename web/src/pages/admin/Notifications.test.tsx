import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { AdminNotice, Context, NotificationEventInfo, NotificationSettings } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { NotificationsSettingsPage } from './settings/notifications';

const admin: Context = {
  orgName: 'Acme',
  orgCode: 'acme',
  userName: 'Root',
  admin: true,
  acting: null,
  contactName: null,
  contactEmail: null,
  openNotices: 1,
  version: '0.1.0',
  sourceUrl: 'https://github.com/credroster/credroster',
  teams: [],
};

const notice: AdminNotice = {
  id: 'n1',
  event: 'OFFBOARDING_FINISHED',
  title: 'Alice was offboarded',
  summary: 'Person: Alice\nRevoke these at the source by hand:',
  link: '/admin/users',
  createdAt: '2026-11-25T10:00:00Z',
};

const unset: NotificationSettings = {
  ownerEmails: true,
  emailConfigured: false,
  smtpHost: null,
  smtpPort: null,
  smtpSecurity: null,
  smtpUsername: null,
  smtpPasswordSet: false,
  fromAddress: null,
  fromName: null,
  peopleWithoutEmail: 0,
  unencryptedAllowed: false,
};

const events: NotificationEventInfo[] = [
  { name: 'LEAK_REPORTED', description: 'A value reported as leaked matched a credential or a token' },
  { name: 'OFFBOARDING_FINISHED', description: 'Someone was offboarded, by an admin or by the identity provider' },
];

function settingsPage() {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="settings/notifications" element={<NotificationsSettingsPage />} />
        </Route>
      </Route>
    </Routes>,
    '/admin/settings/notifications',
  );
}

const settingsRoutes = {
  'GET /api/admin/settings/notifications': unset,
  'GET /api/admin/notification-channels': [],
  'GET /api/admin/notification-deliveries?limit=50': [],
  'GET /api/admin/notification-events': events,
};

afterEach(() => vi.unstubAllGlobals());

describe('admin notices', () => {
  it('shows a banner to admins with open notices, lists them, and dismisses one', async () => {
    let open = [notice];
    const { calls } = mockApi({
      'GET /api/context': () => ({ ...admin, openNotices: open.length }),
      'GET /api/admin/notices': () => open,
      'POST /api/admin/notices/n1/dismiss': () => {
        open = [];
        return notice;
      },
      ...settingsRoutes,
    });
    settingsPage();

    const banner = await screen.findByRole('alert', { name: 'Notices' });
    expect(within(banner).getByText(/1 thing needs an admin/)).toBeInTheDocument();
    await userEvent.click(within(banner).getByRole('button', { name: 'Show' }));
    expect(await screen.findByText('Alice was offboarded')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open' })).toHaveAttribute('href', '/admin/users');

    await userEvent.click(screen.getByRole('button', { name: 'Dismiss' }));
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/admin/notices/n1/dismiss')).toBe(true));
    await waitFor(() => expect(screen.queryByRole('alert', { name: 'Notices' })).not.toBeInTheDocument());
  });

  it('shows no banner when nothing is open', async () => {
    mockApi({ 'GET /api/context': { ...admin, openNotices: 0 }, ...settingsRoutes });
    settingsPage();
    expect(await screen.findByRole('heading', { name: 'Email channels' })).toBeInTheDocument();
    expect(screen.queryByRole('alert', { name: 'Notices' })).not.toBeInTheDocument();
  });
});

describe('notification settings', () => {
  it('warns that channels get nothing until email is set up', async () => {
    mockApi({ 'GET /api/context': { ...admin, openNotices: 0 }, ...settingsRoutes });
    settingsPage();
    expect(await screen.findByText(/Email is not set up, so channels receive nothing yet/)).toBeInTheDocument();
    expect(await screen.findByText(/No channels yet/)).toBeInTheDocument();
  });

  it('adds a channel with every event chosen by default', async () => {
    const { calls } = mockApi({
      'GET /api/context': { ...admin, openNotices: 0 },
      ...settingsRoutes,
      'POST /api/admin/notification-channels': (body: unknown) => ({
        id: 'c1',
        createdAt: '2026-11-25T10:00:00Z',
        lastSentAt: null,
        lastError: null,
        ...(body as object),
      }),
    });
    settingsPage();
    await userEvent.click(await screen.findByRole('button', { name: 'Add channel' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(await within(dialog).findByLabelText(/^name/i), 'Security');
    await userEvent.type(within(dialog).getByLabelText(/^address/i), 'security@acme.test');
    // Leave out one event.
    await userEvent.click(within(dialog).getByLabelText(events[0]!.description));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add channel' }));

    await waitFor(() =>
      expect(calls.find((c) => c.key === 'POST /api/admin/notification-channels')?.body).toEqual({
        name: 'Security',
        address: 'security@acme.test',
        events: ['OFFBOARDING_FINISHED'],
        enabled: true,
      }),
    );
  });

  it('offers unencrypted SMTP only where the server allows it', async () => {
    mockApi({ 'GET /api/context': { ...admin, openNotices: 0 }, ...settingsRoutes });
    settingsPage();
    await userEvent.click(await screen.findByRole('button', { name: 'Edit Email' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByLabelText(/^security/i));
    expect(await screen.findByRole('option', { name: /STARTTLS/, hidden: true })).toBeInTheDocument();
    expect(screen.queryByRole('option', { name: /unencrypted/, hidden: true })).not.toBeInTheDocument();
  });
});
