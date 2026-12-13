import {
  Alert,
  Badge,
  Button,
  Checkbox,
  Group,
  NumberInput,
  Paper,
  PasswordInput,
  Select,
  Stack,
  Switch,
  Table,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconPlus } from '@tabler/icons-react';
import { useState } from 'react';
import {
  useDeleteNotificationChannel,
  useNotificationChannels,
  useNotificationDeliveries,
  useNotificationEvents,
  useNotificationSettings,
  useSaveNotificationChannel,
  useSaveNotificationSettings,
  useSendTestEmail,
} from '../../../api/hooks';
import type {
  NotificationChannel,
  NotificationDelivery,
  NotificationEventInfo,
  NotificationSettings,
  SmtpSecurity,
} from '../../../api/types';
import { ConfirmModal } from '../../../components/ConfirmModal';
import { FormError } from '../../../components/FormError';
import { FormModal } from '../../../components/FormModal';
import { ModalActions } from '../../../components/ModalActions';
import { QueryState } from '../../../components/QueryState';
import { formatWhen } from '../../../lib/format';
import { Row, SettingsSection } from './sections';

const securityLabels: Record<SmtpSecurity, string> = {
  STARTTLS: 'STARTTLS (usually port 587)',
  TLS: 'TLS from the start (usually port 465)',
  NONE: 'None (unencrypted)',
};

const none = (
  <Text span c="dimmed">
    Not set
  </Text>
);

/** Site settings → Notifications: the email server, the email channels for admins, and recent emails. */
export function NotificationsSettingsPage() {
  const settings = useNotificationSettings();
  const [editing, setEditing] = useState(false);
  return (
    <Stack>
      <QueryState query={settings}>
        {(data) => (
          <>
            <SettingsSection
              title="Email"
              description="The SMTP server Credroster sends notifications through. People are emailed about their own credentials and exchange tokens; admins see organization-wide events as notices in Credroster and in the channels below."
              onEdit={() => setEditing(true)}
            >
              <EmailSummary settings={data} />
            </SettingsSection>
            <FormModal opened={editing} onClose={() => setEditing(false)} title="Email" size="lg">
              <EmailForm settings={data} onDone={() => setEditing(false)} />
            </FormModal>
          </>
        )}
      </QueryState>
      <ChannelsSection emailConfigured={settings.data?.emailConfigured ?? false} />
      <DeliveriesSection />
    </Stack>
  );
}

function EmailSummary({ settings }: { settings: NotificationSettings }) {
  const test = useSendTestEmail();
  return (
    <Stack gap="sm">
      <Table verticalSpacing="xs">
        <Table.Tbody>
          <Row label="SMTP server">{settings.emailConfigured ? `${settings.smtpHost}:${settings.smtpPort}` : none}</Row>
          {settings.emailConfigured && (
            <>
              <Row label="Security">{settings.smtpSecurity ? securityLabels[settings.smtpSecurity] : none}</Row>
              <Row label="Sign in as">
                {settings.smtpUsername ?? 'No authentication'}
                {settings.smtpUsername && !settings.smtpPasswordSet && (
                  <Text span c="dimmed">
                    {' '}
                    (no password)
                  </Text>
                )}
              </Row>
              <Row label="From">
                {settings.fromName ? `${settings.fromName} <${settings.fromAddress}>` : settings.fromAddress}
              </Row>
            </>
          )}
          <Row label="Email people about their own">{settings.ownerEmails ? 'Yes' : 'No'}</Row>
        </Table.Tbody>
      </Table>
      {settings.emailConfigured && settings.ownerEmails && settings.peopleWithoutEmail > 0 && (
        <Text size="sm" c="dimmed">
          {settings.peopleWithoutEmail === 1
            ? '1 active person has no email address in Credroster and is not emailed.'
            : `${settings.peopleWithoutEmail} active people have no email address in Credroster and are not emailed.`}
        </Text>
      )}
      {settings.emailConfigured && (
        <Group>
          <Button
            variant="default"
            size="xs"
            loading={test.isPending}
            onClick={() =>
              test.mutate(null, {
                onSuccess: (result) =>
                  notifications.show({ color: result.ok ? 'green' : 'red', message: result.message }),
                onError: (e) => notifications.show({ color: 'red', message: e.message }),
              })
            }
          >
            Send me a test email
          </Button>
        </Group>
      )}
    </Stack>
  );
}

function EmailForm({ settings, onDone }: { settings: NotificationSettings; onDone: () => void }) {
  const save = useSaveNotificationSettings();
  const form = useForm({
    initialValues: {
      ownerEmails: settings.ownerEmails,
      smtpHost: settings.smtpHost ?? '',
      smtpPort: settings.smtpPort ?? 587,
      smtpSecurity: (settings.smtpSecurity ?? 'STARTTLS') as SmtpSecurity,
      smtpUsername: settings.smtpUsername ?? '',
      smtpPassword: '',
      fromAddress: settings.fromAddress ?? '',
      fromName: settings.fromName ?? '',
    },
  });
  const securityOptions = (Object.keys(securityLabels) as SmtpSecurity[])
    .filter((s) => s !== 'NONE' || settings.unencryptedAllowed)
    .map((s) => ({ value: s, label: securityLabels[s] }));

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        save.mutate(
          {
            ownerEmails: values.ownerEmails,
            smtpHost: values.smtpHost.trim() || null,
            smtpPort: values.smtpHost.trim() ? Number(values.smtpPort) : null,
            smtpSecurity: values.smtpHost.trim() ? values.smtpSecurity : null,
            smtpUsername: values.smtpUsername.trim() || null,
            smtpPassword: values.smtpPassword || null,
            fromAddress: values.fromAddress.trim() || null,
            fromName: values.fromName.trim() || null,
          },
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: 'Email settings saved.' });
              onDone();
            },
          },
        ),
      )}
    >
      <Stack>
        <TextInput
          label="SMTP server"
          description="Leave empty to turn email off. Notices in Credroster work either way."
          placeholder="smtp.example.com"
          data-autofocus
          {...form.getInputProps('smtpHost')}
        />
        <Group grow align="flex-start">
          <NumberInput label="Port" min={1} max={65535} {...form.getInputProps('smtpPort')} />
          <Select
            label="Security"
            data={securityOptions}
            allowDeselect={false}
            {...form.getInputProps('smtpSecurity')}
          />
        </Group>
        <Group grow align="flex-start">
          <TextInput
            label="Username"
            description="Empty if the server needs no sign-in."
            autoComplete="off"
            {...form.getInputProps('smtpUsername')}
          />
          <PasswordInput
            label="Password"
            description={settings.smtpPasswordSet ? 'Leave empty to keep the stored one.' : 'Kept in the secret store.'}
            autoComplete="new-password"
            {...form.getInputProps('smtpPassword')}
          />
        </Group>
        <Group grow align="flex-start">
          <TextInput label="From address" placeholder="credroster@example.com" {...form.getInputProps('fromAddress')} />
          <TextInput label="From name" placeholder="Credroster" {...form.getInputProps('fromName')} />
        </Group>
        <Switch
          label="Email people about their own credentials and exchange tokens"
          description="Expiring, expired, rejected, degraded and revoked credentials; expiring exchange tokens; leaks."
          {...form.getInputProps('ownerEmails', { type: 'checkbox' })}
        />
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
    </form>
  );
}

function ChannelsSection({ emailConfigured }: { emailConfigured: boolean }) {
  const channels = useNotificationChannels();
  const events = useNotificationEvents();
  const remove = useDeleteNotificationChannel();
  const [editing, setEditing] = useState<NotificationChannel | 'new' | null>(null);
  const [deleting, setDeleting] = useState<NotificationChannel | null>(null);

  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label="Email channels">
      <Group justify="space-between" align="flex-start" wrap="nowrap" mb="sm">
        <div>
          <Title order={4}>Email channels</Title>
          <Text size="sm" c="dimmed">
            Addresses that organization-wide notifications are sent to. Use a dedicated mailbox or list (for example
            security-alerts@) rather than a person&apos;s own inbox, where notifications tend to be filtered away.
          </Text>
        </div>
        <Button
          variant="default"
          leftSection={<IconPlus size={16} />}
          style={{ flexShrink: 0 }}
          onClick={() => setEditing('new')}
        >
          Add channel
        </Button>
      </Group>
      {!emailConfigured && (
        <Alert color="yellow" mb="sm">
          Email is not set up, so channels receive nothing yet. Admins still see notices in Credroster.
        </Alert>
      )}
      <QueryState query={channels}>
        {(list) =>
          list.length === 0 ? (
            <Text size="sm" c="dimmed">
              No channels yet. Without one, admins only learn about organization-wide events when they sign in.
            </Text>
          ) : (
            <Table verticalSpacing="xs">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>Name</Table.Th>
                  <Table.Th>Address</Table.Th>
                  <Table.Th>Events</Table.Th>
                  <Table.Th>Last email</Table.Th>
                  <Table.Th />
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {list.map((channel) => (
                  <Table.Tr key={channel.id}>
                    <Table.Td>
                      {channel.name}{' '}
                      {!channel.enabled && (
                        <Badge color="gray" variant="light" tt="none">
                          off
                        </Badge>
                      )}
                    </Table.Td>
                    <Table.Td>{channel.address}</Table.Td>
                    <Table.Td>{channel.events.length}</Table.Td>
                    <Table.Td>
                      {channel.lastError ? (
                        <Text size="sm" c="red">
                          Failed: {channel.lastError}
                        </Text>
                      ) : channel.lastSentAt ? (
                        formatWhen(channel.lastSentAt)
                      ) : (
                        <Text span c="dimmed" size="sm">
                          None yet
                        </Text>
                      )}
                    </Table.Td>
                    <Table.Td align="right">
                      <Group gap="xs" justify="flex-end" wrap="nowrap">
                        <Button size="compact-xs" variant="subtle" onClick={() => setEditing(channel)}>
                          Edit
                        </Button>
                        <Button size="compact-xs" variant="subtle" color="red" onClick={() => setDeleting(channel)}>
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
        title={editing === 'new' || editing === null ? 'Add channel' : `Edit ${editing.name}`}
        size="lg"
      >
        {editing !== null && (
          <QueryState query={events}>
            {(list) => (
              <ChannelForm channel={editing === 'new' ? null : editing} events={list} onDone={() => setEditing(null)} />
            )}
          </QueryState>
        )}
      </FormModal>

      <ConfirmModal
        opened={deleting !== null}
        title={`Delete ${deleting?.name ?? ''}?`}
        confirmLabel="Delete channel"
        loading={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() =>
          deleting &&
          remove.mutate(deleting.id, {
            onSuccess: () => {
              setDeleting(null);
              notifications.show({ color: 'green', message: 'Channel deleted.' });
            },
            onError: (e) => notifications.show({ color: 'red', message: e.message }),
          })
        }
      >
        {deleting?.address} stops receiving notifications.
      </ConfirmModal>
    </Paper>
  );
}

/** A new channel starts with every event chosen. */
function ChannelForm({
  channel,
  events,
  onDone,
}: {
  channel: NotificationChannel | null;
  events: NotificationEventInfo[];
  onDone: () => void;
}) {
  const save = useSaveNotificationChannel();
  const form = useForm({
    initialValues: {
      name: channel?.name ?? '',
      address: channel?.address ?? '',
      events: channel?.events ?? events.map((e) => e.name),
      enabled: channel?.enabled ?? true,
    },
  });

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        save.mutate(
          { id: channel?.id ?? null, body: values },
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: channel ? 'Channel saved.' : 'Channel added.' });
              onDone();
            },
          },
        ),
      )}
    >
      <Stack>
        <TextInput label="Name" placeholder="Security team" required data-autofocus {...form.getInputProps('name')} />
        <TextInput
          label="Address"
          placeholder="security-alerts@example.com"
          description="One address. A list or group address reaches several people."
          required
          {...form.getInputProps('address')}
        />
        <Checkbox.Group label="Events" {...form.getInputProps('events')}>
          <Stack gap={6} mt={6}>
            {events.map((e) => (
              <Checkbox key={e.name} value={e.name} label={e.description} />
            ))}
          </Stack>
        </Checkbox.Group>
        <Switch label="Enabled" {...form.getInputProps('enabled', { type: 'checkbox' })} />
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel={channel ? 'Save' : 'Add channel'} loading={save.isPending} onCancel={onDone} />
    </form>
  );
}

function statusColor(status: NotificationDelivery['status']): string {
  return status === 'SENT' ? 'green' : status === 'FAILED' ? 'red' : 'gray';
}

function DeliveriesSection() {
  const deliveries = useNotificationDeliveries();
  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label="Recent emails">
      <Title order={4}>Recent emails</Title>
      <Text size="sm" c="dimmed" mb="sm">
        The last 50 notification emails, failures first. Kept for 90 days.
      </Text>
      <QueryState query={deliveries}>
        {(list) =>
          list.length === 0 ? (
            <Text size="sm" c="dimmed">
              Nothing sent yet.
            </Text>
          ) : (
            <Table.ScrollContainer minWidth={720}>
              <Table verticalSpacing="xs">
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>When</Table.Th>
                    <Table.Th>To</Table.Th>
                    <Table.Th>Subject</Table.Th>
                    <Table.Th>Status</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {[...list]
                    .sort((a, b) => Number(b.status === 'FAILED') - Number(a.status === 'FAILED'))
                    .map((d) => (
                      <Table.Tr key={d.id}>
                        <Table.Td>{formatWhen(d.sentAt ?? d.createdAt)}</Table.Td>
                        <Table.Td>
                          {d.recipient}
                          {d.channel && (
                            <Text span size="xs" c="dimmed">
                              {' '}
                              ({d.channel})
                            </Text>
                          )}
                        </Table.Td>
                        <Table.Td>{d.subject}</Table.Td>
                        <Table.Td>
                          <Badge color={statusColor(d.status)} variant="light" tt="none">
                            {d.status.toLowerCase()}
                          </Badge>
                          {d.lastError && (
                            <Text size="xs" c="red">
                              {d.lastError}
                            </Text>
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
    </Paper>
  );
}
