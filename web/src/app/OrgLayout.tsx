import {
  Alert,
  Anchor,
  AppShell,
  Badge,
  Burger,
  Center,
  Collapse,
  Divider,
  Group,
  Loader,
  NavLink,
  ScrollArea,
  Stack,
  Text,
  Title,
  UnstyledButton,
} from '@mantine/core';
import { useDisclosure, useLocalStorage } from '@mantine/hooks';
import { IconChevronDown, IconChevronRight, IconExternalLink, IconHelp, IconLogout } from '@tabler/icons-react';
import { useState } from 'react';
import { Link, Outlet, useLocation, useSearchParams } from 'react-router';
import { ApiError } from '../api/client';
import { useOrgContext } from '../api/hooks';
import { AdminNotices } from '../components/AdminNotices';
import { SignInPage } from './SignInPage';
import { DOCS_URL, docUrl, isActive, navSections, type NavPage, type NavSection } from './navigation';
import { OrgStateContext, useOrg } from './OrgContext';

/**
 * Every page of the app: loads who is signed in, shows the vertical navigation and the "acting as" banner, and refuses
 * people who are not members.
 */
export function OrgLayout() {
  const [params] = useSearchParams();
  const as = params.get('as');
  const query = useOrgContext(as);

  if (query.isPending) {
    return (
      <Center h="60vh">
        <Loader size="sm" />
      </Center>
    );
  }
  if (query.isError) {
    return <NoAccess error={query.error} />;
  }

  const ctx = query.data;
  const link = (path: string, target: string | null = as) => {
    const base = path || '/';
    return target ? `${base}?as=${encodeURIComponent(target)}` : base;
  };

  return (
    <OrgStateContext.Provider value={{ ctx, as, link, canManage: ctx.acting?.canManage ?? true }}>
      <Shell />
    </OrgStateContext.Provider>
  );
}

function Shell() {
  const { ctx, link } = useOrg();
  const [opened, { toggle, close }] = useDisclosure();

  return (
    <AppShell
      header={{ height: { base: 56, sm: 0 } }}
      navbar={{ width: 260, breakpoint: 'sm', collapsed: { mobile: !opened } }}
      padding="md"
    >
      <AppShell.Header hiddenFrom="sm">
        <Group h="100%" px="md">
          <Burger opened={opened} onClick={toggle} size="sm" aria-label="Toggle navigation" />
          <Text fw={600} truncate>
            {ctx.orgName}
          </Text>
        </Group>
      </AppShell.Header>

      <AppShell.Navbar p="md" component="nav" aria-label="Main">
        <AppShell.Section>
          <Group justify="space-between" wrap="nowrap" mb="md">
            <Text fw={700} size="lg" truncate>
              {ctx.orgName}
            </Text>
            {ctx.admin && (
              <Badge variant="light" size="sm">
                admin
              </Badge>
            )}
          </Group>
        </AppShell.Section>

        <AppShell.Section grow component={ScrollArea}>
          <NavSections admin={ctx.admin} onNavigate={close} />
        </AppShell.Section>

        <AppShell.Section>
          <Divider my="sm" />
          <Text size="sm" fw={500} px="sm" truncate>
            {ctx.userName}
          </Text>
          {(ctx.contactName || ctx.contactEmail) && (
            <Text size="xs" c="dimmed" px="sm" truncate>
              Questions?{' '}
              {ctx.contactEmail ? (
                <Anchor href={`mailto:${ctx.contactEmail}`} size="xs">
                  {ctx.contactName || ctx.contactEmail}
                </Anchor>
              ) : (
                ctx.contactName
              )}
            </Text>
          )}
          <NavLink component="a" href="/oauth/logout" label="Log out" leftSection={<IconLogout size={18} />} />
          <AboutLine version={ctx.version} sourceUrl={ctx.sourceUrl} />
        </AppShell.Section>
      </AppShell.Navbar>

      <AppShell.Main>
        {ctx.acting && (
          <Alert
            color="blue"
            mb="md"
            title={ctx.acting.kind === 'TEAM' ? 'A team’s credentials' : 'Acting as an identity'}
          >
            {ctx.acting.kind === 'TEAM' ? (
              <>
                You are looking at the shared credentials of the team <strong>{ctx.acting.name}</strong>
                {ctx.acting.canManage ? '.' : ': as a member you can read them; its team admins change them.'}{' '}
              </>
            ) : (
              <>
                You are acting as <strong>{ctx.acting.name}</strong>.{' '}
              </>
            )}
            <Anchor component={Link} to={link('', null)}>
              Stop
            </Anchor>
          </Alert>
        )}
        <HelpLink />
        <AdminNotices />
        <Outlet />
      </AppShell.Main>
    </AppShell>
  );
}

/** One quiet line under Log out: the version (the first support question) and where the docs and source are. */
function AboutLine({ version, sourceUrl }: { version: string; sourceUrl: string }) {
  return (
    <Text size="xs" c="dimmed" px="sm" mt={4} title="Credroster, by Sealmason">
      Credroster {/^\d/.test(version) ? `v${version}` : version} ·{' '}
      <Anchor href={DOCS_URL} target="_blank" rel="noreferrer" size="xs" c="dimmed">
        Docs
      </Anchor>{' '}
      ·{' '}
      <Anchor href={sourceUrl} target="_blank" rel="noreferrer" size="xs" c="dimmed">
        Source
      </Anchor>
    </Text>
  );
}

/** Where the sidebar remembers which sections a person collapsed, by title. */
export const COLLAPSED_KEY = 'credroster.nav.collapsed';

/**
 * The sidebar's sections. Each titled section collapses with its heading; the choice is remembered in the browser. The
 * section holding the current page is opened whenever navigation lands in it, so the current page is never hidden by
 * a choice made earlier.
 */
function NavSections({ admin, onNavigate }: { admin: boolean; onNavigate: () => void }) {
  const { pathname } = useLocation();
  const [collapsed, setCollapsed] = useLocalStorage<string[]>({
    key: COLLAPSED_KEY,
    defaultValue: [],
    getInitialValueInEffect: false,
  });
  const sections = navSections.filter((section) => !section.admin || admin);
  const current = sections.find((s) => s.pages.some((p) => isActive(p, pathname)))?.title;
  // Open the current page's section when navigation moves into it (adjusting state during render, not in an effect).
  const [openedFor, setOpenedFor] = useState<string | null>(null);
  if (pathname !== openedFor) {
    setOpenedFor(pathname);
    if (current && collapsed.includes(current)) {
      setCollapsed(collapsed.filter((t) => t !== current));
    }
  }
  const toggle = (title: string) =>
    setCollapsed((was) => (was.includes(title) ? was.filter((t) => t !== title) : [...was, title]));

  return sections.map((section) => (
    <NavSectionBlock
      key={section.title ?? 'mine'}
      section={section}
      opened={!section.title || !collapsed.includes(section.title)}
      onToggle={() => section.title && toggle(section.title)}
      onNavigate={onNavigate}
    />
  ));
}

function NavSectionBlock({
  section,
  opened,
  onToggle,
  onNavigate,
}: {
  section: NavSection;
  opened: boolean;
  onToggle: () => void;
  onNavigate: () => void;
}) {
  const pages = (
    <Stack gap={2}>
      {section.pages.map((page) => (
        <NavItem key={page.path} page={page} onNavigate={onNavigate} />
      ))}
    </Stack>
  );
  if (!section.title) {
    return pages;
  }
  const id = `nav-${section.title.toLowerCase().replace(/[^a-z]+/g, '-')}`;
  const Chevron = opened ? IconChevronDown : IconChevronRight;
  return (
    <div>
      <UnstyledButton
        onClick={onToggle}
        aria-expanded={opened}
        aria-controls={id}
        w="100%"
        mt="lg"
        mb={4}
        px="sm"
        py={2}
      >
        <Group justify="space-between" wrap="nowrap">
          <Text size="xs" fw={600} c="dimmed" tt="uppercase">
            {section.title}
          </Text>
          <Chevron size={14} color="var(--mantine-color-dimmed)" aria-hidden />
        </Group>
      </UnstyledButton>
      <Collapse expanded={opened} id={id}>
        {pages}
      </Collapse>
    </div>
  );
}

function NavItem({ page, onNavigate }: { page: NavPage; onNavigate: () => void }) {
  const { link } = useOrg();
  const { pathname } = useLocation();
  return (
    <NavLink
      component={Link}
      to={link(page.path === '/' ? '' : page.path, page.keepAs ? undefined : null)}
      label={page.label}
      leftSection={page.icon}
      active={isActive(page, pathname)}
      onClick={onNavigate}
    />
  );
}

/** Top right of every page: opens the page's own help on the docs site, in a new tab. */
function HelpLink() {
  const { pathname } = useLocation();
  return (
    <Group justify="flex-end" mb={4}>
      <Anchor
        href={docUrl(pathname)}
        target="_blank"
        rel="noreferrer"
        size="sm"
        c="dimmed"
        aria-label="Help for this page (opens the docs in a new tab)"
      >
        <Group gap={4} wrap="nowrap">
          <IconHelp size={16} />
          Help
          <IconExternalLink size={12} />
        </Group>
      </Anchor>
    </Group>
  );
}

function NoAccess({ error }: { error: Error }) {
  if (error instanceof ApiError && error.status === 401) {
    return <SignInPage />;
  }
  return (
    <Center h="60vh">
      <Stack maw={420} gap="md" align="flex-start">
        <Title order={3}>No access</Title>
        <Text c="dimmed">{error.message}</Text>
        <Anchor href="/oauth/logout">Sign out</Anchor>
      </Stack>
    </Center>
  );
}
