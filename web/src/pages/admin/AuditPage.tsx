import {
  Badge,
  Button,
  Code,
  Group,
  Menu,
  MultiSelect,
  Popover,
  Select,
  Stack,
  Table,
  Text,
  TextInput,
} from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconDownload } from '@tabler/icons-react';
import { useState } from 'react';
import { useAudit, useAuditActions, useAuditRetention, useExportAudit } from '../../api/hooks';
import type { AuditFilters, AuditRecord, AuditSeverity } from '../../api/types';
import { PageHeader } from '../../components/PageHeader';
import { QueryState } from '../../components/QueryState';
import { formatWhen } from '../../lib/format';

const severityColors: Record<AuditSeverity, string> = { info: 'gray', notice: 'blue', warning: 'orange' };

const actorLabels: Record<string, string> = {
  person: 'person',
  token: 'application',
  workload: 'workload',
  'api-key': 'API key',
  system: 'system',
  credroster: 'Credroster',
  identity: 'identity',
};

/** A date input's value (YYYY-MM-DD), n days before today. */
function daysAgo(n: number): string {
  return new Date(Date.now() - n * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
}

/** Audit and discovery → Audit log: the log, newest first, with filters, and exports of what the filters select. */
export function AuditPage() {
  const [filters, setFilters] = useState<AuditFilters>({ from: null, to: null, actions: [], minSeverity: null });
  const audit = useAudit(filters);
  const actions = useAuditActions();
  const retention = useAuditRetention();
  const exporter = useExportAudit();
  const set = (patch: Partial<AuditFilters>) => setFilters((f) => ({ ...f, ...patch }));

  const runExport = (format: 'csv' | 'json') =>
    exporter.mutate(
      // An export needs a start; without one, the last 400 days (the longest one export covers).
      { filters: { ...filters, from: filters.from ?? daysAgo(399) }, format },
      { onError: (e) => notifications.show({ color: 'red', message: e.message }) },
    );

  const kept = retention.data?.retentionDays
    ? `Entries are kept for ${retention.data.retentionDays} days.`
    : 'Entries are kept until you set a retention.';

  return (
    <>
      <PageHeader
        title="Audit log"
        description={`Every action in this organization, newest first. ${kept}`}
        action={
          <Menu position="bottom-end">
            <Menu.Target>
              <Button variant="default" leftSection={<IconDownload size={16} />} loading={exporter.isPending}>
                Export
              </Button>
            </Menu.Target>
            <Menu.Dropdown>
              <Menu.Label>What the filters select</Menu.Label>
              <Menu.Item onClick={() => runExport('csv')}>CSV (spreadsheets)</Menu.Item>
              <Menu.Item onClick={() => runExport('json')}>JSON lines (SIEMs, jq)</Menu.Item>
            </Menu.Dropdown>
          </Menu>
        }
      />
      <Group align="flex-end" mb="md" gap="sm" wrap="wrap">
        <TextInput
          type="date"
          label="From"
          value={filters.from ?? ''}
          onChange={(e) => set({ from: e.currentTarget.value || null })}
        />
        <TextInput
          type="date"
          label="Until"
          description="Up to, not including"
          value={filters.to ?? ''}
          onChange={(e) => set({ to: e.currentTarget.value || null })}
        />
        <Group gap={4} mb={2}>
          {[1, 7, 30].map((n) => (
            <Button key={n} size="compact-xs" variant="subtle" onClick={() => set({ from: daysAgo(n), to: null })}>
              {n === 1 ? 'Last day' : `Last ${n} days`}
            </Button>
          ))}
        </Group>
        <MultiSelect
          label="Actions"
          placeholder={filters.actions.length ? undefined : 'All'}
          data={(actions.data ?? []).map((a) => ({ value: a.name, label: a.name }))}
          value={filters.actions}
          onChange={(value) => set({ actions: value })}
          searchable
          clearable
          w={300}
        />
        <Select
          label="Severity"
          placeholder="Any"
          data={[
            { value: 'notice', label: 'Notice and above' },
            { value: 'warning', label: 'Warnings only' },
          ]}
          value={filters.minSeverity}
          onChange={(value) => set({ minSeverity: (value as AuditSeverity | null) ?? null })}
          clearable
          w={180}
        />
      </Group>
      <QueryState query={audit}>
        {(data) => {
          const rows = data.pages.flatMap((p) => p.entries);
          return (
            <Stack>
              {rows.length === 0 ? (
                <Text c="dimmed">Nothing matches.</Text>
              ) : (
                <Table.ScrollContainer minWidth={900}>
                  <Table verticalSpacing="xs" highlightOnHover>
                    <Table.Thead>
                      <Table.Tr>
                        <Table.Th>When</Table.Th>
                        <Table.Th>Action</Table.Th>
                        <Table.Th>Actor</Table.Th>
                        <Table.Th>On behalf of</Table.Th>
                        <Table.Th>Target</Table.Th>
                        <Table.Th>Detail</Table.Th>
                      </Table.Tr>
                    </Table.Thead>
                    <Table.Tbody>
                      {rows.map((entry) => (
                        <AuditRow key={entry.id} entry={entry} />
                      ))}
                    </Table.Tbody>
                  </Table>
                </Table.ScrollContainer>
              )}
              {audit.hasNextPage && (
                <Group justify="center">
                  <Button variant="default" onClick={() => audit.fetchNextPage()} loading={audit.isFetchingNextPage}>
                    Load more
                  </Button>
                </Group>
              )}
            </Stack>
          );
        }}
      </QueryState>
    </>
  );
}

function AuditRow({ entry }: { entry: AuditRecord }) {
  return (
    <Table.Tr>
      <Table.Td>
        <Text size="sm" style={{ whiteSpace: 'nowrap' }}>
          {formatWhen(entry.time)}
        </Text>
      </Table.Td>
      <Table.Td>
        <Group gap={6} wrap="nowrap">
          <Badge size="xs" variant="light" color={severityColors[entry.severity]} tt="none">
            {entry.severity}
          </Badge>
          <Code>{entry.action}</Code>
        </Group>
      </Table.Td>
      <Table.Td>
        <Text size="sm">{entry.actor.name ?? ''}</Text>
        {entry.actor.type !== 'person' && entry.actor.type !== 'credroster' && (
          <Text size="xs" c="dimmed">
            {actorLabels[entry.actor.type] ?? entry.actor.type}
          </Text>
        )}
      </Table.Td>
      <Table.Td>
        <Text size="sm">{entry.subject?.name ?? ''}</Text>
      </Table.Td>
      <Table.Td>
        <Text size="xs" c="dimmed">
          {entry.target ? `${entry.target.type ?? ''} ${entry.target.id ?? ''}` : ''}
        </Text>
      </Table.Td>
      <Table.Td>
        <Group gap={6} wrap="nowrap" align="flex-start">
          <Text size="xs" c="dimmed">
            {entry.detail ?? ''}
          </Text>
          {entry.data && (
            <Popover position="left" withArrow shadow="md">
              <Popover.Target>
                <Button size="compact-xs" variant="subtle" aria-label={`Fields of ${entry.action}`}>
                  fields
                </Button>
              </Popover.Target>
              <Popover.Dropdown>
                <Code block>{JSON.stringify(entry.data, null, 2)}</Code>
              </Popover.Dropdown>
            </Popover>
          )}
        </Group>
      </Table.Td>
    </Table.Tr>
  );
}
