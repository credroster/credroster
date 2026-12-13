import {
  Alert,
  Badge,
  Button,
  Group,
  MultiSelect,
  NumberInput,
  Paper,
  PasswordInput,
  Radio,
  Select,
  Stack,
  Switch,
  Table,
  Text,
  Textarea,
  TextInput,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconPlus } from '@tabler/icons-react';
import { useState } from 'react';
import {
  useAuditActions,
  useAuditRetention,
  useAuditStreamPresets,
  useAuditStreams,
  useDeleteAuditStream,
  useSaveAuditRetention,
  useSaveAuditStream,
  useTestAuditStream,
} from '../../../api/hooks';
import type { AuditRetention, AuditStream, AuditStreamPreset } from '../../../api/types';
import { ConfirmModal } from '../../../components/ConfirmModal';
import { FormError } from '../../../components/FormError';
import { FormModal } from '../../../components/FormModal';
import { ModalActions } from '../../../components/ModalActions';
import { QueryState } from '../../../components/QueryState';
import { formatWhen } from '../../../lib/format';
import { Row, SettingsSection } from './sections';

/** Audit and discovery → Retention and streams: how long the audit log is kept, and the streams that forward it to a SIEM. */
export function AuditSettingsPage() {
  const retention = useAuditRetention();
  const [editing, setEditing] = useState(false);
  return (
    <Stack>
      <QueryState query={retention}>
        {(data) => (
          <>
            <SettingsSection
              title="Retention"
              description="How long Credroster keeps audit entries. Older ones are deleted daily, starting a day after a change, and never before an enabled stream has sent them."
              onEdit={() => setEditing(true)}
            >
              <RetentionSummary retention={data} />
            </SettingsSection>
            <FormModal opened={editing} onClose={() => setEditing(false)} title="Retention">
              <RetentionForm retention={data} onDone={() => setEditing(false)} />
            </FormModal>
          </>
        )}
      </QueryState>
      <StreamsSection />
    </Stack>
  );
}

function RetentionSummary({ retention }: { retention: AuditRetention }) {
  // The time when the summary first rendered: reading the clock during every render is impure.
  const [now] = useState(() => Date.now());
  return (
    <Table verticalSpacing="xs">
      <Table.Tbody>
        <Row label="Keep entries">{retention.retentionDays ? `${retention.retentionDays} days` : 'Forever'}</Row>
        <Row label="Oldest entry">{retention.oldestEntry ? formatWhen(retention.oldestEntry) : 'None yet'}</Row>
        {retention.purgeAfter && new Date(retention.purgeAfter).getTime() > now && (
          <Row label="First deletion">Not before {formatWhen(retention.purgeAfter)}</Row>
        )}
        {retention.cutoff && (
          <Row label="Next deletion">
            {retention.toDelete} {retention.toDelete === 1 ? 'entry' : 'entries'} before {formatWhen(retention.cutoff)}
            {retention.heldBackBy && (
              <Text size="xs" c="orange">
                Held back by the stream {retention.heldBackBy}, which has not sent older entries yet.
              </Text>
            )}
          </Row>
        )}
      </Table.Tbody>
    </Table>
  );
}

function RetentionForm({ retention, onDone }: { retention: AuditRetention; onDone: () => void }) {
  const save = useSaveAuditRetention();
  const [forever, setForever] = useState(retention.retentionDays === null);
  const [days, setDays] = useState<number>(retention.retentionDays ?? 365);
  const [confirming, setConfirming] = useState(false);
  const next = forever ? null : days;
  const lowering = next !== null && (retention.retentionDays === null || next < retention.retentionDays);
  const submit = () =>
    save.mutate(next, {
      onSuccess: () => {
        notifications.show({ color: 'green', message: 'Retention saved.' });
        onDone();
      },
    });

  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        if (lowering) {
          setConfirming(true);
        } else {
          submit();
        }
      }}
    >
      <Stack>
        <Radio.Group value={forever ? 'forever' : 'days'} onChange={(v) => setForever(v === 'forever')}>
          <Stack gap={6}>
            <Radio value="forever" label="Keep entries forever" />
            <Radio value="days" label="Delete entries older than" />
          </Stack>
        </Radio.Group>
        {!forever && (
          <NumberInput
            label="Days"
            description={`At least ${retention.minimumDays}: Credroster reads the last 30 days itself, and auditors usually ask for at least 90.`}
            min={retention.minimumDays}
            max={3650}
            value={days}
            onChange={(v) => setDays(Number(v))}
          />
        )}
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
      <ConfirmModal
        opened={confirming}
        title="Delete older audit entries?"
        confirmLabel="Save retention"
        loading={save.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={submit}
      >
        Entries older than {next} days will be deleted daily from tomorrow, except those a stream has not sent yet.
        Deleted entries cannot be brought back; keep a copy in a SIEM or an export if you need them.
      </ConfirmModal>
    </form>
  );
}

function StreamsSection() {
  const streams = useAuditStreams();
  const presets = useAuditStreamPresets();
  const actions = useAuditActions();
  const remove = useDeleteAuditStream();
  const test = useTestAuditStream();
  const [editing, setEditing] = useState<AuditStream | 'new' | null>(null);
  const [deleting, setDeleting] = useState<AuditStream | null>(null);

  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label="Audit streams">
      <Group justify="space-between" align="flex-start" wrap="nowrap" mb="sm">
        <div>
          <Title order={4}>Streams</Title>
          <Text size="sm" c="dimmed">
            Forward audit entries to a SIEM as they happen: over HTTP as JSON lines (Splunk HEC, Vector, Logstash...) or
            over syslog. Entries are sent about 30 seconds after they are written, at least once each.
          </Text>
        </div>
        <Button
          variant="default"
          leftSection={<IconPlus size={16} />}
          style={{ flexShrink: 0 }}
          onClick={() => setEditing('new')}
        >
          Add stream
        </Button>
      </Group>
      <QueryState query={streams}>
        {(list) =>
          list.length === 0 ? (
            <Text size="sm" c="dimmed">
              No streams.
            </Text>
          ) : (
            <Table verticalSpacing="xs">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>Name</Table.Th>
                  <Table.Th>Sends to</Table.Th>
                  <Table.Th>Health</Table.Th>
                  <Table.Th />
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {list.map((s) => (
                  <Table.Tr key={s.id}>
                    <Table.Td>
                      {s.name}{' '}
                      {!s.enabled && (
                        <Badge color="gray" variant="light" tt="none">
                          off
                        </Badge>
                      )}
                    </Table.Td>
                    <Table.Td>
                      <Text size="sm">{s.kind === 'HTTP' ? s.url : `${s.host}:${s.port} (${s.transport})`}</Text>
                      {(s.actions.length > 0 || s.minSeverity) && (
                        <Text size="xs" c="dimmed">
                          {s.actions.length > 0 ? `${s.actions.length} actions` : ''}
                          {s.actions.length > 0 && s.minSeverity ? ', ' : ''}
                          {s.minSeverity ? `${s.minSeverity} and above` : ''}
                        </Text>
                      )}
                    </Table.Td>
                    <Table.Td>
                      {s.lastError ? (
                        <Text size="sm" c="red">
                          Failing since {s.failingSince ? formatWhen(s.failingSince) : 'recently'}: {s.lastError}
                        </Text>
                      ) : (
                        <Text size="sm">
                          {s.lastSuccessAt ? `Sent ${formatWhen(s.lastSuccessAt)}` : 'Nothing sent yet'}
                        </Text>
                      )}
                      <Text size="xs" c="dimmed">
                        {s.backlog} waiting
                      </Text>
                    </Table.Td>
                    <Table.Td align="right">
                      <Group gap="xs" justify="flex-end" wrap="nowrap">
                        <Button
                          size="compact-xs"
                          variant="subtle"
                          loading={test.isPending && test.variables === s.id}
                          onClick={() =>
                            test.mutate(s.id, {
                              onSuccess: (r) =>
                                notifications.show({ color: r.ok ? 'green' : 'red', message: r.message }),
                              onError: (e) => notifications.show({ color: 'red', message: e.message }),
                            })
                          }
                        >
                          Test
                        </Button>
                        <Button size="compact-xs" variant="subtle" onClick={() => setEditing(s)}>
                          Edit
                        </Button>
                        <Button size="compact-xs" variant="subtle" color="red" onClick={() => setDeleting(s)}>
                          Delete
                        </Button>
                      </Group>
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          )
        }
      </QueryState>
      <FormModal
        opened={editing !== null}
        onClose={() => setEditing(null)}
        title={editing === 'new' || editing === null ? 'Add stream' : `Edit ${editing.name}`}
        size="lg"
      >
        {editing !== null && (
          <StreamForm
            stream={editing === 'new' ? null : editing}
            presets={presets.data ?? []}
            actions={(actions.data ?? []).map((a) => a.name)}
            onDone={() => setEditing(null)}
          />
        )}
      </FormModal>
      <ConfirmModal
        opened={deleting !== null}
        title={`Delete ${deleting?.name ?? ''}?`}
        confirmLabel="Delete stream"
        loading={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() =>
          deleting &&
          remove.mutate(deleting.id, {
            onSuccess: () => {
              setDeleting(null);
              notifications.show({ color: 'green', message: 'Stream deleted.' });
            },
            onError: (e) => notifications.show({ color: 'red', message: e.message }),
          })
        }
      >
        Entries stop being forwarded to it. Entries it had not sent yet stay in Credroster.
      </ConfirmModal>
    </Paper>
  );
}

function StreamForm({
  stream,
  presets,
  actions,
  onDone,
}: {
  stream: AuditStream | null;
  presets: AuditStreamPreset[];
  actions: string[];
  onDone: () => void;
}) {
  const save = useSaveAuditStream();
  const form = useForm({
    initialValues: {
      name: stream?.name ?? '',
      kind: (stream?.kind ?? 'HTTP') as 'HTTP' | 'SYSLOG',
      preset: stream?.preset ?? '',
      url: stream?.url ?? '',
      headerName: stream?.headerName ?? '',
      headerValue: '',
      gzip: stream?.gzip ?? false,
      host: stream?.host ?? '',
      port: stream?.port ?? 6514,
      transport: stream?.transport ?? 'TLS',
      caPem: stream?.caPem ?? '',
      actions: stream?.actions ?? [],
      minSeverity: stream?.minSeverity ?? '',
      enabled: stream?.enabled ?? true,
      startFrom: '',
    },
  });
  const v = form.values;
  const preset = presets.find((p) => p.id === v.preset);

  const choosePreset = (id: string | null) => {
    const p = presets.find((x) => x.id === id);
    form.setFieldValue('preset', id ?? '');
    if (p) {
      form.setFieldValue('kind', p.kind);
      if (p.url && !v.url) form.setFieldValue('url', p.url);
      if (p.headerName) form.setFieldValue('headerName', p.headerName);
      if (p.headerValuePrefix && !v.headerValue) form.setFieldValue('headerValue', p.headerValuePrefix);
    }
  };

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        save.mutate(
          {
            id: stream?.id ?? null,
            body: {
              name: values.name,
              kind: values.kind,
              preset: values.preset || null,
              url: values.kind === 'HTTP' ? values.url || null : null,
              headerName: values.kind === 'HTTP' ? values.headerName || null : null,
              // Blank keeps the stored value when editing.
              headerValue: values.kind === 'HTTP' && values.headerValue ? values.headerValue : null,
              gzip: values.kind === 'HTTP' && values.gzip,
              host: values.kind === 'SYSLOG' ? values.host || null : null,
              port: values.kind === 'SYSLOG' ? Number(values.port) : null,
              transport: values.kind === 'SYSLOG' ? values.transport : null,
              caPem: values.caPem || null,
              actions: values.actions,
              minSeverity: values.minSeverity || null,
              enabled: values.enabled,
              startFrom: !stream && values.startFrom ? new Date(`${values.startFrom}T00:00:00Z`).toISOString() : null,
            },
          },
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: stream ? 'Stream saved.' : 'Stream added.' });
              onDone();
            },
          },
        ),
      )}
    >
      <Stack>
        <TextInput label="Name" placeholder="Splunk" required data-autofocus {...form.getInputProps('name')} />
        {!stream && (
          <Select
            label="Receiver"
            placeholder="Choose a starting point"
            data={presets.map((p) => ({ value: p.id, label: p.name }))}
            value={v.preset || null}
            onChange={choosePreset}
            clearable
          />
        )}
        {preset && (
          <Text size="xs" c="dimmed">
            {preset.hint}
          </Text>
        )}
        <Radio.Group label="Kind" {...form.getInputProps('kind')}>
          <Group mt={6}>
            <Radio value="HTTP" label="HTTP (JSON lines)" disabled={!!stream} />
            <Radio value="SYSLOG" label="Syslog (RFC 5424)" disabled={!!stream} />
          </Group>
        </Radio.Group>
        {v.kind === 'HTTP' ? (
          <>
            <TextInput label="URL" placeholder="https://..." required {...form.getInputProps('url')} />
            <Group grow align="flex-start">
              <TextInput label="Header" placeholder="Authorization" {...form.getInputProps('headerName')} />
              <PasswordInput
                label="Header value"
                description={
                  stream?.headerValueSet ? 'Leave empty to keep the stored one.' : 'Kept in the secret store.'
                }
                autoComplete="off"
                {...form.getInputProps('headerValue')}
              />
            </Group>
            <Switch label="Compress (gzip)" {...form.getInputProps('gzip', { type: 'checkbox' })} />
          </>
        ) : (
          <Group grow align="flex-start">
            <TextInput label="Host" placeholder="siem.example.com" required {...form.getInputProps('host')} />
            <NumberInput label="Port" min={1} max={65535} {...form.getInputProps('port')} />
            <Select
              label="Transport"
              data={[
                { value: 'TLS', label: 'TLS' },
                { value: 'TCP', label: 'TCP (unencrypted)' },
                { value: 'UDP', label: 'UDP (may lose messages)' },
              ]}
              allowDeselect={false}
              {...form.getInputProps('transport')}
            />
          </Group>
        )}
        <Textarea
          label="CA certificate"
          description="Only for a receiver with a private or self-signed certificate (PEM)."
          autosize
          minRows={2}
          maxRows={6}
          {...form.getInputProps('caPem')}
        />
        <MultiSelect
          label="Only these actions"
          placeholder={v.actions.length ? undefined : 'All actions'}
          data={actions}
          searchable
          clearable
          {...form.getInputProps('actions')}
        />
        <Select
          label="Minimum severity"
          placeholder="Any"
          data={[
            { value: 'notice', label: 'Notice and above' },
            { value: 'warning', label: 'Warnings only' },
          ]}
          clearable
          {...form.getInputProps('minSeverity')}
        />
        {!stream && (
          <TextInput
            type="date"
            label="Send entries from"
            description="Leave empty to start now; or pick a date up to 400 days back to send older entries too."
            {...form.getInputProps('startFrom')}
          />
        )}
        <Switch label="Enabled" {...form.getInputProps('enabled', { type: 'checkbox' })} />
        {v.kind === 'SYSLOG' && v.transport === 'UDP' && (
          <Alert color="yellow">
            UDP drops messages without telling anyone. Use TLS where the collector allows it.
          </Alert>
        )}
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel={stream ? 'Save' : 'Add stream'} loading={save.isPending} onCancel={onDone} />
    </form>
  );
}
