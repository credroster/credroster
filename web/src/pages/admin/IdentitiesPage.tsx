import { Alert, Anchor, Badge, Button, Table, Text, Tooltip } from '@mantine/core';
import { IconPlus } from '@tabler/icons-react';
import { useState } from 'react';
import { Link } from 'react-router';
import { useIdentities } from '../../api/hooks';
import type { Identity } from '../../api/types';
import { useOrg } from '../../app/OrgContext';
import { FormModal } from '../../components/FormModal';
import { NewIdentityFlow } from '../../components/NewIdentityFlow';
import { PageHeader } from '../../components/PageHeader';
import { QueryState } from '../../components/QueryState';
import { StateBadge } from '../../components/StateBadge';

/** What can authenticate as an identity, in words: "2 trust policies, 1 token". */
export function accessSummary(i: Identity): string {
  const parts = [];
  if (i.trustPolicies > 0) parts.push(`${i.trustPolicies} trust ${i.trustPolicies === 1 ? 'policy' : 'policies'}`);
  if (i.activeTokens > 0) parts.push(`${i.activeTokens} ${i.activeTokens === 1 ? 'token' : 'tokens'}`);
  return parts.length === 0 ? 'none' : parts.join(', ');
}

export function IdentitiesPage() {
  const identities = useIdentities();
  const { link } = useOrg();
  const [creating, setCreating] = useState(false);

  return (
    <>
      <PageHeader
        title="Identities"
        description="A service identity owns credentials. Workloads (CI jobs, pods, agents) and applications act as it to read them, so a person never has to be the owner."
        action={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setCreating(true)}>
            New identity
          </Button>
        }
      />
      <QueryState query={identities}>
        {(rows) =>
          rows.length === 0 ? (
            <Alert color="blue" title="No identities yet">
              Create one to let a workload or an application read credentials without a person behind it.
            </Alert>
          ) : (
            <Table.ScrollContainer minWidth={720}>
              <Table verticalSpacing="sm" highlightOnHover>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Name</Table.Th>
                    <Table.Th>Status</Table.Th>
                    <Table.Th>Holds</Table.Th>
                    <Table.Th>Can authenticate</Table.Th>
                    <Table.Th>Needs attention</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {rows.map((i) => (
                    <Table.Tr key={i.id}>
                      <Table.Td>
                        <Anchor component={Link} to={link(`/admin/identities/${i.id}`, null)} fw={600}>
                          {i.name}
                        </Anchor>
                      </Table.Td>
                      <Table.Td>
                        <StateBadge state={i.active ? 'ACTIVE' : 'DEACTIVATED'} />
                      </Table.Td>
                      <Table.Td>
                        <Text size="sm">
                          {i.credentials} {i.credentials === 1 ? 'credential' : 'credentials'}
                        </Text>
                      </Table.Td>
                      <Table.Td>
                        <Text size="sm" c={i.trustPolicies + i.activeTokens === 0 ? 'dimmed' : undefined}>
                          {accessSummary(i)}
                        </Text>
                      </Table.Td>
                      <Table.Td>
                        {i.warnings.length === 0 ? (
                          <Text size="sm" c="dimmed">
                            nothing
                          </Text>
                        ) : (
                          <Tooltip label={i.warnings.map((w) => w.message).join(' ')} multiline w={320} withArrow>
                            <Badge color="yellow" variant="light">
                              {i.warnings.length} {i.warnings.length === 1 ? 'warning' : 'warnings'}
                            </Badge>
                          </Tooltip>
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
      <FormModal opened={creating} onClose={() => setCreating(false)} title="New identity" size="lg">
        {creating && <NewIdentityFlow onClose={() => setCreating(false)} />}
      </FormModal>
    </>
  );
}
