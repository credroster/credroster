import { Alert, Badge, Button, Group, Stack, Table, Tabs, Text, TextInput, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import {
  useAssignTeamAdmin,
  useFollowScimGroup,
  useRemoveTeamAdmin,
  useRenameTeam,
  useSetTeamStatus,
  useTeam,
  useTeamMembers,
} from '../api/hooks';
import type { ScimCandidate, Team, TeamPerson } from '../api/types';
import { OrgStateContext, useOrg } from '../app/OrgContext';
import { ConfirmModal } from '../components/ConfirmModal';
import { FormError } from '../components/FormError';
import { FormModal } from '../components/FormModal';
import { ModalActions } from '../components/ModalActions';
import { QueryState } from '../components/QueryState';
import { StateBadge } from '../components/StateBadge';
import { formatWhen } from '../lib/format';
import { CredentialsPage } from './CredentialsPage';

/**
 * One team: its shared credentials (members read them; its team admins and global admins change them) and who
 * Credroster last saw in it. Global admins rename and deactivate the team and choose its team admins.
 */
export function TeamPage() {
  const { id = '' } = useParams();
  const team = useTeam(id);
  const org = useOrg();

  return (
    <QueryState query={team}>
      {(t) => (
        // The credentials tab acts as the team: the credentials page reads `as` and `canManage` from here.
        <OrgStateContext.Provider value={{ ...org, as: t.id, canManage: t.teamAdmin || org.ctx.admin }}>
          <Stack gap="lg">
            <Header team={t} />
            {org.ctx.admin && <ScimLink team={t} />}
            {t.admins.length === 0 && (
              <Alert color="yellow" title="No team admin">
                Until a global admin makes one of its members a team admin, only global admins can add or change this
                team&apos;s shared credentials. Members can still read them.
              </Alert>
            )}
            <Tabs defaultValue="credentials" keepMounted={false}>
              <Tabs.List mb="md">
                <Tabs.Tab value="credentials">Shared credentials</Tabs.Tab>
                <Tabs.Tab value="members">
                  Members{' '}
                  <Badge size="xs" variant="light" ml={4}>
                    {t.seenMembers}
                  </Badge>
                </Tabs.Tab>
              </Tabs.List>
              <Tabs.Panel value="credentials">
                <CredentialsPage embedded />
              </Tabs.Panel>
              <Tabs.Panel value="members">
                <Members team={t} />
              </Tabs.Panel>
            </Tabs>
            <Text size="sm">
              <Link to={org.link('/teams', null)}>All teams</Link>
            </Text>
          </Stack>
        </OrgStateContext.Provider>
      )}
    </QueryState>
  );
}

/**
 * For global admins: link the team to a SCIM group with its name, or stop following one. SCIM never links a team by
 * itself, since whoever names a group first (a nested subgroup, a duplicate) would otherwise decide who is in it.
 */
function ScimLink({ team }: { team: Team }) {
  const follow = useFollowScimGroup();
  const [linking, setLinking] = useState<ScimCandidate | null>(null);
  const [unlinking, setUnlinking] = useState(false);
  const failed = (error: Error) =>
    notifications.show({ color: 'red', title: 'Could not change the SCIM group', message: error.message });
  if (team.source === 'SCIM') {
    return (
      <>
        <Group gap="xs">
          <Text size="sm">
            Follows the SCIM group <strong>{team.scimGroup}</strong>.
          </Text>
          <Button size="compact-sm" variant="subtle" onClick={() => setUnlinking(true)}>
            Stop following
          </Button>
        </Group>
        <ConfirmModal
          opened={unlinking}
          title={`Stop following ${team.scimGroup ?? 'the SCIM group'}?`}
          confirmLabel="Stop following"
          loading={follow.isPending}
          onClose={() => setUnlinking(false)}
          onConfirm={() =>
            follow.mutate({ teamId: team.id, groupId: null }, { onSuccess: () => setUnlinking(false), onError: failed })
          }
        >
          Members then come from the sign-in claim value {team.value}, as of each person&apos;s sign-in.
        </ConfirmModal>
      </>
    );
  }
  if (team.scimCandidates.length === 0) {
    return null;
  }
  return (
    <>
      <Alert color="blue" title="SCIM groups with this team's name">
        <Stack gap="xs">
          <Text size="sm">
            Your identity provider sends{' '}
            {team.scimCandidates.length === 1 ? 'a SCIM group' : `${team.scimCandidates.length} SCIM groups`} named{' '}
            {team.value}. Follow the right one and SCIM alone decides who is in the team, at once. Credroster does not
            do this by itself: a nested group or a duplicate can have the same name.
          </Text>
          {team.scimCandidates.map((c) => (
            <Group key={c.id} gap="sm">
              <Text size="sm">
                <strong>{c.name}</strong> · {c.members} {c.members === 1 ? 'member' : 'members'}
                {c.externalId && <> · identity provider id {c.externalId}</>}
              </Text>
              <Button size="compact-sm" variant="light" onClick={() => setLinking(c)}>
                Follow
              </Button>
            </Group>
          ))}
        </Stack>
      </Alert>
      <ConfirmModal
        opened={linking !== null}
        title={`Follow the SCIM group ${linking?.name ?? ''}?`}
        confirmLabel="Follow"
        loading={follow.isPending}
        onClose={() => setLinking(null)}
        onConfirm={() =>
          linking &&
          follow.mutate(
            { teamId: team.id, groupId: linking.id },
            { onSuccess: () => setLinking(null), onError: failed },
          )
        }
      >
        Its {linking?.members ?? 0} members become the team&apos;s members, and the sign-in claims stop counting for
        this team. Team admins who are not in the group lose the role.
      </ConfirmModal>
    </>
  );
}

function Header({ team }: { team: Team }) {
  const { ctx } = useOrg();
  const setStatus = useSetTeamStatus();
  const [renaming, setRenaming] = useState(false);
  const [confirming, setConfirming] = useState(false);
  return (
    <>
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <div>
          <Group gap="sm">
            <Title order={2}>{team.name}</Title>
            <StateBadge state={team.status} />
            {team.teamAdmin && (
              <Badge variant="light" tt="none">
                you are a team admin
              </Badge>
            )}
          </Group>
          <Text size="sm" c="dimmed" mt={4}>
            Key <strong>{team.key}</strong> (use <code>--team {team.key}</code> in the CLI). Members come from{' '}
            {team.source === 'SCIM'
              ? `the SCIM group ${team.scimGroup ?? team.value}, and change as soon as the identity provider changes it.`
              : `the sign-in claim value ${team.value}, as of each person's sign-in.`}
          </Text>
        </div>
        {ctx.admin && (
          <Group gap="xs" wrap="nowrap">
            <Button variant="default" onClick={() => setRenaming(true)}>
              Rename
            </Button>
            {team.active ? (
              <Button color="red" variant="light" onClick={() => setConfirming(true)}>
                Deactivate
              </Button>
            ) : (
              <Button
                variant="default"
                loading={setStatus.isPending}
                onClick={() => setStatus.mutate({ teamId: team.id, status: 'ACTIVE' })}
              >
                Reactivate
              </Button>
            )}
          </Group>
        )}
      </Group>
      <FormModal opened={renaming} onClose={() => setRenaming(false)} title="Rename the team">
        <RenameForm team={team} onDone={() => setRenaming(false)} />
      </FormModal>
      <ConfirmModal
        opened={confirming}
        title={`Deactivate ${team.name}?`}
        confirmLabel="Deactivate"
        loading={setStatus.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={() =>
          setStatus.mutate(
            { teamId: team.id, status: 'DEACTIVATED' },
            {
              onSuccess: () => setConfirming(false),
              onError: (error) =>
                notifications.show({ color: 'red', title: 'Could not deactivate', message: error.message }),
            },
          )
        }
      >
        Its shared credentials stop being served and nobody is in it until it is reactivated. The values are kept.
      </ConfirmModal>
    </>
  );
}

function RenameForm({ team, onDone }: { team: Team; onDone: () => void }) {
  const rename = useRenameTeam();
  const form = useForm({ initialValues: { name: team.name } });
  return (
    <form
      onSubmit={form.onSubmit((values) => rename.mutate({ teamId: team.id, name: values.name }, { onSuccess: onDone }))}
    >
      <Stack>
        <TextInput
          label="Name"
          description="Shown in Credroster. The key and the identity provider's value stay as they are."
          required
          data-autofocus
          {...form.getInputProps('name')}
        />
        <FormError error={rename.error} />
      </Stack>
      <ModalActions submitLabel="Rename" loading={rename.isPending} onCancel={onDone} />
    </form>
  );
}

function Members({ team }: { team: Team }) {
  const { ctx } = useOrg();
  const members = useTeamMembers(team.id);
  const assign = useAssignTeamAdmin();
  const remove = useRemoveTeamAdmin();
  const [removing, setRemoving] = useState<TeamPerson | null>(null);
  const fail = (title: string) => (error: Error) => notifications.show({ color: 'red', title, message: error.message });

  return (
    <>
      <Text size="sm" c="dimmed" mb="sm">
        The people Credroster last saw in this team. Membership is the identity provider&apos;s: change it there.
        {ctx.admin && ' A team admin must be a member, and stops being one when they leave the team.'}
      </Text>
      <QueryState query={members}>
        {(rows) =>
          rows.length === 0 ? (
            <Text c="dimmed">Nobody has been seen in this team yet.</Text>
          ) : (
            <Table.ScrollContainer minWidth={560}>
              <Table verticalSpacing="xs">
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Person</Table.Th>
                    <Table.Th>From</Table.Th>
                    <Table.Th>Last seen</Table.Th>
                    <Table.Th />
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {rows.map((p) => (
                    <Table.Tr key={p.id}>
                      <Table.Td>
                        <Text size="sm" fw={600}>
                          {p.name}
                          {p.teamAdmin && (
                            <Badge size="xs" variant="light" ml={6} tt="none">
                              team admin
                            </Badge>
                          )}
                        </Text>
                        <Text size="xs" c="dimmed">
                          {p.email ?? ''}
                        </Text>
                      </Table.Td>
                      <Table.Td>{p.source === 'SCIM' ? 'SCIM' : 'sign-in'}</Table.Td>
                      <Table.Td>{formatWhen(p.seenAt)}</Table.Td>
                      <Table.Td>
                        {ctx.admin && (
                          <Group justify="flex-end">
                            {p.teamAdmin ? (
                              <Button size="compact-sm" variant="default" onClick={() => setRemoving(p)}>
                                Remove team admin
                              </Button>
                            ) : (
                              <Button
                                size="compact-sm"
                                variant="default"
                                loading={assign.isPending && assign.variables?.userId === p.id}
                                onClick={() =>
                                  assign.mutate(
                                    { teamId: team.id, userId: p.id },
                                    { onError: fail('Could not make them a team admin') },
                                  )
                                }
                              >
                                Make team admin
                              </Button>
                            )}
                          </Group>
                        )}
                      </Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          )
        }
      </QueryState>
      <ConfirmModal
        opened={removing !== null}
        title={`Remove ${removing?.name ?? ''} as team admin?`}
        confirmLabel="Remove"
        loading={remove.isPending}
        onClose={() => setRemoving(null)}
        onConfirm={() =>
          removing &&
          remove.mutate(
            { teamId: team.id, userId: removing.id },
            { onSuccess: () => setRemoving(null), onError: fail('Could not remove them') },
          )
        }
      >
        They stay in the team and keep reading its shared credentials, but can no longer add or change them.
      </ConfirmModal>
    </>
  );
}
