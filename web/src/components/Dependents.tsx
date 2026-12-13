import { Table, Text } from '@mantine/core';
import type { Dependent } from '../api/types';
import { formatWhen } from '../lib/format';
import { StateBadge } from './StateBadge';

/** What reads a credential, through exchange tokens or as workloads: who stops working if it goes. */
export function Dependents({ dependents, days = 30 }: { dependents: Dependent[]; days?: number }) {
  if (dependents.length === 0) {
    return (
      <Text size="sm" c="dimmed">
        Nothing reads it through an exchange token or a workload.
      </Text>
    );
  }
  return (
    <Table verticalSpacing={4} aria-label="Used by">
      <Table.Thead>
        <Table.Tr>
          <Table.Th>Application</Table.Th>
          <Table.Th>Through</Table.Th>
          <Table.Th>Status</Table.Th>
          <Table.Th>Last read</Table.Th>
          <Table.Th>Reads, last {days} days</Table.Th>
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {dependents.map((d) => (
          <Table.Tr key={`${d.kind}-${d.id}`}>
            <Table.Td>
              <Text size="sm" fw={d.status === 'ACTIVE' ? 600 : 400} c={d.status === 'ACTIVE' ? undefined : 'dimmed'}>
                {d.application}
              </Text>
            </Table.Td>
            <Table.Td>
              <Text size="sm" c="dimmed">
                {d.kind === 'WORKLOAD' ? 'workload identity' : 'exchange token'}
              </Text>
            </Table.Td>
            <Table.Td>
              <StateBadge state={d.status} />
            </Table.Td>
            <Table.Td>
              <Text size="sm">{d.lastReadAt ? formatWhen(d.lastReadAt) : 'never'}</Text>
            </Table.Td>
            <Table.Td>
              <Text size="sm">{d.recentReads}</Text>
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}

/** The applications that would stop: active tokens only. */
export function activeApplications(dependents: Dependent[]): string[] {
  return [...new Set(dependents.filter((d) => d.status === 'ACTIVE').map((d) => d.application))];
}
