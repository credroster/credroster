import { Anchor, Badge, Table, Text } from '@mantine/core';
import { Link } from 'react-router';
import { useTeams } from '../api/hooks';
import { useOrg } from '../app/OrgContext';
import { PageHeader } from '../components/PageHeader';
import { QueryState } from '../components/QueryState';
import { StateBadge } from '../components/StateBadge';
import { formatWhen } from '../lib/format';

/**
 * Teams come from the identity provider: a global admin sets the rule (Site settings → Teams), and a team appears the
 * first time someone signs in with a matching group, or the identity provider sends one over SCIM. Global admins see
 * every team; anyone else sees the teams they are in.
 */
export function TeamsPage() {
  const { ctx, link } = useOrg();
  const teams = useTeams();
  return (
    <>
      <PageHeader title="Teams" />
      <Text size="sm" c="dimmed" mb="md">
        Who is in a team is what your identity provider says: a group in your sign-in, or a SCIM group. A team&apos;s
        members read its shared credentials; its team admins add and rotate them.
        {ctx.admin && (
          <>
            {' '}
            <Anchor component={Link} to={link('/admin/settings/teams', null)}>
              What makes a team
            </Anchor>
          </>
        )}
      </Text>
      <QueryState query={teams}>
        {(rows) =>
          rows.length === 0 ? (
            <Text c="dimmed">
              {ctx.admin ? 'No teams yet.' : 'You are not in any team, as far as your identity provider says.'}
            </Text>
          ) : (
            <Table.ScrollContainer minWidth={640}>
              <Table verticalSpacing="sm">
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Team</Table.Th>
                    <Table.Th>From</Table.Th>
                    <Table.Th>Members seen</Table.Th>
                    <Table.Th>Team admins</Table.Th>
                    <Table.Th>State</Table.Th>
                    <Table.Th>Created</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {rows.map((team) => (
                    <Table.Tr key={team.id}>
                      <Table.Td>
                        <Anchor component={Link} to={link(`/teams/${team.id}`, null)} fw={600}>
                          {team.name}
                        </Anchor>
                        <Text size="xs" c="dimmed">
                          {team.key}
                          {team.teamAdmin && (
                            <Badge size="xs" variant="light" ml={6} tt="none">
                              you are a team admin
                            </Badge>
                          )}
                        </Text>
                      </Table.Td>
                      <Table.Td>
                        <Text size="sm">
                          {team.source === 'SCIM' ? 'SCIM group' : 'sign-in'}
                          {team.scimCandidates.length > 0 && (
                            <Text span size="sm" c="blue">
                              {' '}
                              · SCIM group to confirm
                            </Text>
                          )}
                        </Text>
                        <Text size="xs" c="dimmed">
                          {team.value}
                        </Text>
                      </Table.Td>
                      <Table.Td>{team.seenMembers}</Table.Td>
                      <Table.Td>
                        {team.admins.length === 0 ? (
                          <Text size="sm" c="dimmed">
                            none
                          </Text>
                        ) : (
                          team.admins.map((a) => a.name).join(', ')
                        )}
                      </Table.Td>
                      <Table.Td>
                        <StateBadge state={team.status} />
                      </Table.Td>
                      <Table.Td>{formatWhen(team.createdAt)}</Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          )
        }
      </QueryState>
    </>
  );
}
