import {
  ActionIcon,
  Alert,
  Badge,
  Button,
  Checkbox,
  Code,
  Group,
  List,
  Menu,
  Modal,
  Stack,
  Table,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconDotsVertical, IconLogout, IconPlus, IconShield } from '@tabler/icons-react';
import { useState } from 'react';
import {
  useAddPerson,
  useEndSessions,
  useOffboard,
  useOffboardings,
  useSetUserAdmin,
  useSetUserStatus,
  useUserImpact,
  useUsers,
} from '../../api/hooks';
import type { OffboardingReport } from '../../api/types';
import { ConfirmModal } from '../../components/ConfirmModal';
import { Dependents } from '../../components/Dependents';
import type { User } from '../../api/types';
import { FormError } from '../../components/FormError';
import { FormModal } from '../../components/FormModal';
import { ModalActions } from '../../components/ModalActions';
import { PageHeader } from '../../components/PageHeader';
import { QueryState } from '../../components/QueryState';
import { StateBadge } from '../../components/StateBadge';

/** The people in the organization. Service identities are on their own page. */
export function UsersPage() {
  const users = useUsers();
  const [adding, setAdding] = useState(false);

  return (
    <>
      <PageHeader
        title="Users"
        description="The people in the organization. Workloads and applications act as identities, which are on their own page."
        action={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setAdding(true)}>
            Add a person
          </Button>
        }
      />
      <QueryState query={users}>
        {(all) => {
          const rows = all.filter((u) => !u.identity);
          return (
            <Table.ScrollContainer minWidth={720}>
              <Table verticalSpacing="sm" highlightOnHover>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Name</Table.Th>
                    <Table.Th>Email</Table.Th>
                    <Table.Th>Role</Table.Th>
                    <Table.Th>Status</Table.Th>
                    <Table.Th />
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {rows.map((user) => (
                    <UserRow key={user.id} user={user} />
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          );
        }}
      </QueryState>

      <FormModal opened={adding} onClose={() => setAdding(false)} title="Add a person">
        <AddPersonForm onDone={() => setAdding(false)} />
      </FormModal>
    </>
  );
}

function AddPersonForm({ onDone }: { onDone: () => void }) {
  const addPerson = useAddPerson();
  const form = useForm({ initialValues: { email: '', name: '', admin: false } });
  return (
    <form
      onSubmit={form.onSubmit((values) =>
        addPerson.mutate(values, {
          onSuccess: () => {
            notifications.show({ color: 'green', message: 'Person added.' });
            onDone();
          },
        }),
      )}
    >
      <Stack>
        <Text size="sm" c="dimmed">
          They can sign in once you add them. People whose email matches the organization's domain, if one is set, can
          also join on their own.
        </Text>
        <TextInput label="Email" type="email" required data-autofocus {...form.getInputProps('email')} />
        <TextInput label="Name (optional)" {...form.getInputProps('name')} />
        <Checkbox label="Make an admin" {...form.getInputProps('admin', { type: 'checkbox' })} />
        <FormError error={addPerson.error} />
      </Stack>
      <ModalActions submitLabel="Add" loading={addPerson.isPending} onCancel={onDone} />
    </form>
  );
}

function UserRow({ user }: { user: User }) {
  const setStatus = useSetUserStatus();
  const setAdmin = useSetUserAdmin();
  const [showImpact, setShowImpact] = useState(false);
  const [offboarding, setOffboarding] = useState(false);
  const [showReport, setShowReport] = useState(false);
  const [ending, setEnding] = useState(false);
  const endSessions = useEndSessions();
  // People are offboarded: everything revoked, with a report.
  const offboardable = user.active;
  const fail = (title: string) => (error: Error) => notifications.show({ color: 'red', title, message: error.message });

  return (
    <Table.Tr>
      <Table.Td>
        <Text fw={600}>{user.name}</Text>
      </Table.Td>
      <Table.Td>{user.email ?? ''}</Table.Td>
      <Table.Td>{user.admin ? 'admin' : 'member'}</Table.Td>
      <Table.Td>
        <StateBadge state={user.status} />
      </Table.Td>
      <Table.Td>
        <Group gap="xs" justify="flex-end" wrap="nowrap">
          <Button
            size="compact-sm"
            variant="default"
            onClick={() => setShowImpact(true)}
            aria-label={`Impact of ${user.name}`}
          >
            Impact
          </Button>
          <Menu position="bottom-end" withinPortal>
            <Menu.Target>
              <ActionIcon variant="subtle" color="gray" aria-label={`More actions for ${user.name}`}>
                <IconDotsVertical size={18} />
              </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown>
              <Menu.Item
                leftSection={<IconShield size={14} />}
                disabled={user.you && user.admin}
                onClick={() =>
                  setAdmin.mutate({ id: user.id, admin: !user.admin }, { onError: fail('Could not change role') })
                }
              >
                {user.admin ? 'Remove admin' : 'Make admin'}
              </Menu.Item>
              {user.active && !user.you && (
                <Menu.Item leftSection={<IconLogout size={14} />} onClick={() => setEnding(true)}>
                  End sessions
                </Menu.Item>
              )}
            </Menu.Dropdown>
          </Menu>
          {offboardable ? (
            <Button
              size="compact-sm"
              color="red"
              variant="light"
              onClick={() => setOffboarding(true)}
              aria-label={`Offboard ${user.name}`}
            >
              Offboard
            </Button>
          ) : (
            <Button
              size="compact-sm"
              variant="default"
              loading={setStatus.isPending}
              onClick={() =>
                setStatus.mutate(
                  { id: user.id, status: user.active ? 'DEACTIVATED' : 'ACTIVE' },
                  { onError: fail('Could not change status') },
                )
              }
            >
              {user.active ? 'Deactivate' : 'Reactivate'}
            </Button>
          )}
          {!user.active && (
            <Button
              size="compact-sm"
              variant="default"
              onClick={() => setShowReport(true)}
              aria-label={`Offboarding report for ${user.name}`}
            >
              Report
            </Button>
          )}
        </Group>
        <Modal
          opened={showImpact}
          onClose={() => setShowImpact(false)}
          title={`What depends on ${user.name}`}
          size="xl"
          centered
        >
          {showImpact && <ImpactView userId={user.id} />}
        </Modal>
        <Modal
          opened={offboarding}
          onClose={() => setOffboarding(false)}
          title={`Offboard ${user.name}`}
          size="xl"
          centered
        >
          {offboarding && <OffboardFlow userId={user.id} name={user.name} onDone={() => setOffboarding(false)} />}
        </Modal>
        <Modal
          opened={showReport}
          onClose={() => setShowReport(false)}
          title={`Offboarding of ${user.name}`}
          size="xl"
          centered
        >
          {showReport && <ReportHistory userId={user.id} />}
        </Modal>
        <ConfirmModal
          opened={ending}
          title={`End ${user.name}'s sessions?`}
          confirmLabel="End sessions"
          loading={endSessions.isPending}
          onClose={() => setEnding(false)}
          onConfirm={() =>
            endSessions.mutate(user.id, {
              onSuccess: (ended) => {
                setEnding(false);
                notifications.show({
                  color: 'green',
                  message: `Ended ${ended.browserSessions} browser and ${ended.cliSessions} CLI sessions.`,
                });
              },
              onError: fail('Could not end their sessions'),
            })
          }
        >
          They are signed out of the web app and their CLI sessions stop. Nothing else changes: the next time they sign
          in, Credroster reads their groups and teams from the identity provider again. Use this after removing someone
          from a group when the identity provider does not use SCIM.
        </ConfirmModal>
      </Table.Td>
    </Table.Tr>
  );
}

/** Everything that would stop working without this person, credential by credential. */
function ImpactView({ userId }: { userId: string }) {
  const impact = useUserImpact(userId);
  return (
    <QueryState query={impact}>
      {(data) => (
        <Stack>
          <Text size="sm">
            {data.specs.filter((s) => s.current).length} current credentials, {data.applications.length}{' '}
            {data.applications.length === 1 ? 'application' : 'applications'} reading them, {data.activeTokens} active
            exchange {data.activeTokens === 1 ? 'token' : 'tokens'}.
          </Text>
          {data.applications.length > 0 && (
            <Group gap={6}>
              <Text size="sm" fw={600}>
                Would stop working:
              </Text>
              {data.applications.map((app) => (
                <Badge key={app} variant="light" color="red" tt="none">
                  {app}
                </Badge>
              ))}
            </Group>
          )}
          {data.sourceAccounts.length > 0 && (
            <Text size="sm">
              Source accounts:{' '}
              {data.sourceAccounts.map((a) => (
                <Code key={a} mr={4}>
                  {a}
                </Code>
              ))}
            </Text>
          )}
          {data.specs.length === 0 && (
            <Text size="sm" c="dimmed">
              No credentials and no exchange tokens.
            </Text>
          )}
          {data.specs.map((spec) => (
            <div key={spec.specId}>
              <Group gap="xs" mb={4}>
                <Title order={5}>{spec.specName}</Title>
                {spec.current ? (
                  <StateBadge state={spec.current.state} />
                ) : (
                  <Text size="xs" c="dimmed">
                    no current value
                  </Text>
                )}
                {spec.current?.sourceSubject && (
                  <Text size="xs" c="dimmed">
                    account {spec.current.sourceSubject}
                  </Text>
                )}
              </Group>
              <Dependents dependents={spec.dependents} days={data.recentReadDays} />
            </div>
          ))}
        </Stack>
      )}
    </QueryState>
  );
}

/** Preview what offboarding affects, confirm, then show what happened. */
function OffboardFlow({ userId, name, onDone }: { userId: string; name: string; onDone: () => void }) {
  const offboard = useOffboard();
  if (offboard.data) {
    return (
      <Stack>
        <ReportView report={offboard.data.report} />
        <Group justify="flex-end">
          <Button onClick={onDone}>Done</Button>
        </Group>
      </Stack>
    );
  }
  return (
    <Stack>
      <Alert color="red" title="This cannot be undone">
        <List size="sm" spacing={2}>
          <List.Item>{name} can no longer sign in, and their exchange tokens stop working.</List.Item>
          <List.Item>Their exchange tokens are revoked.</List.Item>
          <List.Item>
            Their credentials are revoked in Credroster and, where the source allows it, at the source.
          </List.Item>
          <List.Item>A report lists what happened and which applications need a new owner.</List.Item>
        </List>
      </Alert>
      <ImpactView userId={userId} />
      {offboard.error && (
        <Text c="red" size="sm">
          {offboard.error.message}
        </Text>
      )}
      <Group justify="flex-end">
        <Button variant="default" onClick={onDone} data-autofocus>
          Cancel
        </Button>
        <Button color="red" loading={offboard.isPending} onClick={() => offboard.mutate(userId)}>
          Offboard {name}
        </Button>
      </Group>
    </Stack>
  );
}

/** What one offboarding did, with what is still left to do first. */
function ReportView({ report }: { report: OffboardingReport }) {
  const byHand = report.credentials.filter((c) => c.result !== 'REVOKED' && c.result !== 'REQUESTED');
  const outcome: Record<string, string> = {
    REVOKED: 'revoked at the source',
    REQUESTED: 'revocation requested at the source',
    UNSUPPORTED: 'revoke it at the source yourself',
    FAILED: 'revoking at the source failed: revoke it there yourself',
    ERROR: 'could not be revoked',
  };
  return (
    <Stack>
      <Text size="sm">
        Revoked {report.credentials.length} {report.credentials.length === 1 ? 'credential' : 'credentials'} and{' '}
        {report.tokens.filter((t) => t.revoked).length} exchange{' '}
        {report.tokens.filter((t) => t.revoked).length === 1 ? 'token' : 'tokens'}
        {report.startedByName ? `, by ${report.startedByName}` : ''}.
      </Text>
      {byHand.length > 0 && (
        <Alert color="yellow" title={`Revoke ${byHand.length === 1 ? 'this' : 'these'} at the source`}>
          <List size="sm" spacing={2}>
            {byHand.map((c) => (
              <List.Item key={c.credentialId}>
                {c.specName} ({c.source}
                {c.sourceSubject ? `, account ${c.sourceSubject}` : ''}): {outcome[c.result] ?? c.result}
                {c.note ? ` (${c.note})` : ''}
              </List.Item>
            ))}
          </List>
        </Alert>
      )}
      {report.affected.length > 0 && (
        <Alert color="blue" title="Applications that need a new owner">
          <Text size="sm" mb={4}>
            These read {report.userName}&apos;s credentials and have stopped. Give each spec to an identity (Identities
            → New identity, then add a value on its Credentials tab and an exchange token or trust policy on its
            Exchange tokens or Trust policies tab), or to another person.
          </Text>
          <List size="sm" spacing={2}>
            {report.affected.map((a) => (
              <List.Item key={`${a.application}/${a.specKey}`}>
                <strong>{a.application}</strong> reads <Code>{a.specKey}</Code>
              </List.Item>
            ))}
          </List>
        </Alert>
      )}
      {report.credentials.length > 0 && (
        <Table verticalSpacing={4} aria-label="Credentials revoked">
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Credential</Table.Th>
              <Table.Th>Account</Table.Th>
              <Table.Th>At the source</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {report.credentials.map((c) => (
              <Table.Tr key={c.credentialId}>
                <Table.Td>
                  <Text size="sm">{c.specName}</Text>
                  <Text size="xs" c="dimmed">
                    {c.source}
                  </Text>
                </Table.Td>
                <Table.Td>
                  <Text size="sm">{c.sourceSubject ?? ''}</Text>
                </Table.Td>
                <Table.Td>
                  <Text size="sm">{outcome[c.result] ?? c.result}</Text>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
    </Stack>
  );
}

function ReportHistory({ userId }: { userId: string }) {
  const reports = useOffboardings(userId);
  return (
    <QueryState query={reports}>
      {(rows) =>
        rows.length === 0 ? (
          <Text c="dimmed" size="sm">
            Not offboarded through Credroster: they were only deactivated.
          </Text>
        ) : (
          <Stack>
            {rows.map((r) => (
              <div key={r.id}>
                <Text size="xs" c="dimmed" mb={4}>
                  {new Date(r.startedAt).toLocaleString()}
                </Text>
                <ReportView report={r.report} />
              </div>
            ))}
          </Stack>
        )
      }
    </QueryState>
  );
}
