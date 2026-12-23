import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { AuditPage as AuditPageData, AuditRecord, AuditRetention, Context } from '../../api/types';
import { AdminOnly } from '../../app/AdminOnly';
import { OrgLayout } from '../../app/OrgLayout';
import { mockApi, renderApp } from '../../test/utils';
import { AuditPage } from './AuditPage';
import { AuditSettingsPage } from './settings/audit';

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

const record = (id: string, action: string, extra: Partial<AuditRecord> = {}): AuditRecord => ({
  id,
  time: '2026-11-25T10:00:00Z',
  organization: 'acme',
  action,
  severity: 'notice',
  actor: { type: 'person', id: 'u1', name: 'Root' },
  subject: null,
  target: { type: 'spec', id: 's1' },
  data: null,
  detail: 'Deploy key',
  schema: 1,
  ...extra,
});

const retention: AuditRetention = {
  retentionDays: null,
  minimumDays: 90,
  purgeAfter: null,
  cutoff: null,
  heldBackBy: null,
  toDelete: 0,
  oldestEntry: '2026-01-01T00:00:00Z',
};

function page(route: string) {
  return renderApp(
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        <Route path="admin" element={<AdminOnly />}>
          <Route path="audit" element={<AuditPage />} />
          <Route path="settings/audit" element={<AuditSettingsPage />} />
        </Route>
      </Route>
    </Routes>,
    route,
  );
}

afterEach(() => vi.unstubAllGlobals());

describe('audit log', () => {
  it('shows entries with severity and actor, and loads more with the cursor', async () => {
    const first: AuditPageData = {
      entries: [
        record('e1', 'CREDENTIAL_REVOKED', { severity: 'warning', data: { sourceRevocation: 'REVOKED' } }),
        record('e2', 'CREDENTIAL_READ', { severity: 'info', actor: { type: 'token', id: 't1', name: 'ci' } }),
      ],
      nextCursor: 'c1',
    };
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/audit?limit=100': first,
      'GET /api/admin/audit?limit=100&cursor=c1': { entries: [record('e3', 'SPEC_CREATED')], nextCursor: null },
      'GET /api/admin/audit/actions': [],
      'GET /api/admin/settings/audit': { ...retention, retentionDays: 365 },
    });
    page('/admin/audit');
    expect(await screen.findByText('CREDENTIAL_REVOKED')).toBeInTheDocument();
    expect(screen.getByText('warning')).toBeInTheDocument();
    expect(screen.getByText('application')).toBeInTheDocument();
    expect(await screen.findByText(/kept for 365 days/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Fields of CREDENTIAL_REVOKED' }));
    expect(await screen.findByText(/"sourceRevocation": "REVOKED"/)).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Load more' }));
    expect(await screen.findByText('SPEC_CREATED')).toBeInTheDocument();
    expect(calls.some((c) => c.key === 'GET /api/admin/audit?limit=100&cursor=c1')).toBe(true);
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
  });

  it('filters by severity', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/audit?limit=100': { entries: [], nextCursor: null },
      'GET /api/admin/audit?limit=100&minSeverity=warning': {
        entries: [record('w', 'CREDENTIAL_REVOKED')],
        nextCursor: null,
      },
      'GET /api/admin/audit/actions': [],
      'GET /api/admin/settings/audit': retention,
    });
    page('/admin/audit');
    expect(await screen.findByText('Nothing matches.')).toBeInTheDocument();
    await userEvent.click(screen.getAllByLabelText('Severity')[0]!);
    await userEvent.click(await screen.findByRole('option', { name: 'Warnings only', hidden: true }));
    expect(await screen.findByText('CREDENTIAL_REVOKED')).toBeInTheDocument();
    expect(calls.some((c) => c.key.endsWith('minSeverity=warning'))).toBe(true);
  });
});

describe('audit settings', () => {
  it('asks before deleting older entries', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/settings/audit': retention,
      'GET /api/admin/audit-streams': [],
      'GET /api/admin/audit-streams/presets': [],
      'GET /api/admin/audit/actions': [],
      'PUT /api/admin/settings/audit': { ...retention, retentionDays: 365 },
    });
    page('/admin/settings/audit');
    expect(await screen.findByText('Forever')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Edit Retention' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByLabelText('Delete entries older than'));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText(/Entries older than 365 days will be deleted/)).toBeInTheDocument();
    expect(calls.some((c) => c.key === 'PUT /api/admin/settings/audit')).toBe(false);
    await userEvent.click(screen.getByRole('button', { name: 'Save retention' }));
    await waitFor(() =>
      expect(calls.find((c) => c.key === 'PUT /api/admin/settings/audit')?.body).toEqual({ retentionDays: 365 }),
    );
  });

  it('adds an HTTP stream from a preset', async () => {
    const { calls } = mockApi({
      'GET /api/context': admin,
      'GET /api/admin/settings/audit': retention,
      'GET /api/admin/audit-streams': [],
      'GET /api/admin/audit-streams/presets': [
        {
          id: 'splunk-hec',
          name: 'Splunk HTTP Event Collector',
          kind: 'HTTP',
          url: 'https://splunk.example.com:8088/services/collector/raw',
          headerName: 'Authorization',
          headerValuePrefix: 'Splunk ',
          hint: 'Use an HEC token.',
        },
      ],
      'GET /api/admin/audit/actions': [],
      'POST /api/admin/audit-streams': (body: unknown) => ({ id: 's1', ...(body as object) }),
    });
    page('/admin/settings/audit');
    await userEvent.click(await screen.findByRole('button', { name: 'Add stream' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText(/^name/i), 'Splunk');
    await userEvent.click(within(dialog).getByLabelText('Receiver'));
    await userEvent.click(await screen.findByRole('option', { name: 'Splunk HTTP Event Collector', hidden: true }));
    expect(await within(dialog).findByText('Use an HEC token.')).toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText(/^header value/i), 'hec-token');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add stream' }));
    await waitFor(() =>
      expect(calls.find((c) => c.key === 'POST /api/admin/audit-streams')?.body).toMatchObject({
        name: 'Splunk',
        kind: 'HTTP',
        preset: 'splunk-hec',
        url: 'https://splunk.example.com:8088/services/collector/raw',
        headerName: 'Authorization',
        headerValue: 'Splunk hec-token',
        enabled: true,
      }),
    );
  });
});
