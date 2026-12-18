import {
  IconAlertTriangle,
  IconArrowsExchange,
  IconBell,
  IconBuildingSkyscraper,
  IconCertificate,
  IconChecklist,
  IconClockCog,
  IconHistory,
  IconKey,
  IconListDetails,
  IconLock,
  IconPlug,
  IconRobot,
  IconShieldCog,
  IconUserPlus,
  IconUsers,
  IconUsersGroup,
} from '@tabler/icons-react';
import type { ReactNode } from 'react';

/** The public docs. Every page of the app links to its page here (the Help link, top right). */
export const DOCS_URL = 'https://credroster.dev/docs';

export interface NavPage {
  /** The app path, without the `?as=` an identity adds. */
  path: string;
  label: string;
  icon: ReactNode;
  /** The page under {@link DOCS_URL} that explains this page. */
  doc: string;
  /** Match only the exact path (the Credentials page is `/`, which every path starts with). */
  end?: boolean;
  /** Keep the `?as=` of the identity being acted as (the pages a person or an identity both use). */
  keepAs?: boolean;
}

export interface NavSection {
  /** No title for the person's own pages at the top. */
  title?: string;
  admin: boolean;
  pages: NavPage[];
}

const icon = (Icon: typeof IconKey) => <Icon size={18} />;

/**
 * The sidebar, top to bottom. Settings pages sit with the area they configure: the secret store with the secrets,
 * admins and provisioning with the people, audit retention and streams with the audit log.
 */
export const navSections: NavSection[] = [
  {
    admin: false,
    pages: [
      { path: '/', label: 'Credentials', icon: icon(IconKey), doc: 'usage/credentials', end: true, keepAs: true },
      {
        path: '/tokens',
        label: 'Exchange tokens',
        icon: icon(IconArrowsExchange),
        doc: 'usage/exchange-tokens',
        keepAs: true,
      },
      { path: '/teams', label: 'Teams', icon: icon(IconUsersGroup), doc: 'usage/teams' },
    ],
  },
  {
    title: 'Secrets',
    admin: true,
    pages: [
      { path: '/admin/specs', label: 'Specs', icon: icon(IconListDetails), doc: 'admin/specs' },
      { path: '/admin/sources', label: 'Sources', icon: icon(IconPlug), doc: 'admin/sources' },
      {
        path: '/admin/settings/secret-store',
        label: 'Secret store',
        icon: icon(IconLock),
        doc: 'admin/settings/secret-store',
      },
      {
        path: '/admin/settings/tokens',
        label: 'Token settings',
        icon: icon(IconClockCog),
        doc: 'admin/settings/exchange-tokens',
      },
    ],
  },
  {
    title: 'People and workloads',
    admin: true,
    pages: [
      { path: '/admin/users', label: 'Users', icon: icon(IconUsers), doc: 'admin/users' },
      { path: '/admin/settings/admins', label: 'Admins', icon: icon(IconShieldCog), doc: 'admin/settings/admins' },
      {
        path: '/admin/settings/provisioning',
        label: 'Provisioning',
        icon: icon(IconUserPlus),
        doc: 'admin/settings/provisioning',
      },
      { path: '/admin/identities', label: 'Identities', icon: icon(IconRobot), doc: 'admin/identities' },
      {
        path: '/admin/settings/teams',
        label: 'Team rule',
        icon: icon(IconUsersGroup),
        doc: 'admin/settings/teams',
      },
      { path: '/admin/issuers', label: 'Issuers', icon: icon(IconCertificate), doc: 'admin/issuers' },
    ],
  },
  {
    title: 'Audit and discovery',
    admin: true,
    pages: [
      { path: '/admin/audit', label: 'Audit log', icon: icon(IconHistory), doc: 'admin/audit' },
      {
        path: '/admin/access-reviews',
        label: 'Access reviews',
        icon: icon(IconChecklist),
        doc: 'admin/access-reviews',
      },
      { path: '/admin/leaks', label: 'Leaks', icon: icon(IconAlertTriangle), doc: 'admin/leaks' },
      {
        path: '/admin/settings/audit',
        label: 'Retention and streams',
        icon: icon(IconHistory),
        doc: 'admin/settings/audit',
      },
    ],
  },
  {
    title: 'Site settings',
    admin: true,
    pages: [
      {
        path: '/admin/settings/general',
        label: 'General',
        icon: icon(IconBuildingSkyscraper),
        doc: 'admin/settings/general',
      },
      { path: '/admin/settings/api-keys', label: 'API keys', icon: icon(IconKey), doc: 'admin/settings/api-keys' },
      {
        path: '/admin/settings/notifications',
        label: 'Notifications',
        icon: icon(IconBell),
        doc: 'admin/settings/notifications',
      },
    ],
  },
];

/** Pages that are not in the sidebar but still have a docs page. */
const otherPages: { path: string; doc: string }[] = [{ path: '/cli-login', doc: 'cli' }];

/** Whether a sidebar entry is the page at `pathname` (or a page under it, such as one identity under Identities). */
export function isActive(page: { path: string; end?: boolean }, pathname: string): boolean {
  if (page.end) return pathname === page.path;
  return pathname === page.path || pathname.startsWith(`${page.path}/`);
}

/** The docs page for the app page at `pathname`; the docs home when there is no better match. */
export function docUrl(pathname: string): string {
  const pages = [...navSections.flatMap((s) => s.pages), ...otherPages];
  const match = pages.find((p) => isActive(p, pathname));
  return match ? `${DOCS_URL}/${match.doc}` : DOCS_URL;
}
