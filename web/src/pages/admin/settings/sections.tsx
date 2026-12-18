import {
  Alert,
  Badge,
  Button,
  Code,
  Divider,
  Group,
  Modal,
  NumberInput,
  Paper,
  PasswordInput,
  Select,
  SimpleGrid,
  Stack,
  Table,
  TagsInput,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconPencil, IconPlus } from '@tabler/icons-react';
import { useState, type ReactNode } from 'react';
import {
  useGenerateScimToken,
  useRevokeScimToken,
  useScim,
  useApiKeys,
  useCreateApiKey,
  useRevokeApiKey,
  useAddAdmin,
  useRemoveAdmin,
  useSaveAdminGroups,
  useSaveProfile,
  useSaveSecretStore,
  useSaveTokenSettings,
  useTestSecretStore,
} from '../../../api/hooks';
import type {
  AdminPerson,
  AdminSettings,
  ApiKey,
  ProfileSettings,
  SecretStoreSettings,
  StoreField,
  StoreMode,
  TokenSettings,
} from '../../../api/types';
import { ConfirmModal } from '../../../components/ConfirmModal';
import { SecretValue } from '../../../components/SecretValue';
import { FormError } from '../../../components/FormError';
import { FormModal } from '../../../components/FormModal';
import { ModalActions } from '../../../components/ModalActions';
import { QueryState } from '../../../components/QueryState';

const modeLabels: Record<string, string> = {
  MANAGED: "Credroster's platform store",
  MEMORY: 'In memory (development only)',
};

// The Settings area's sections and forms. The page shell (collapsible menu + routed pages) lives in ./settings/.

// ---- general ----

export function ProfileSummary({ profile }: { profile: ProfileSettings }) {
  return (
    <Table verticalSpacing="xs">
      <Table.Tbody>
        <Row label="Name">{profile.name}</Row>
        <Row label="Who may sign in">
          {profile.domain ? (
            <>
              Emails on <Code>{profile.domain}</Code>
            </>
          ) : (
            'Anyone the identity provider lets in'
          )}
        </Row>
        <Row label="Contact">
          {profile.contactName || profile.contactEmail ? (
            <>
              {profile.contactName}
              {profile.contactName && profile.contactEmail ? ' ' : ''}
              {profile.contactEmail && (
                <Text span c="dimmed">
                  &lt;{profile.contactEmail}&gt;
                </Text>
              )}
            </>
          ) : (
            none
          )}
        </Row>
      </Table.Tbody>
    </Table>
  );
}

export function ProfileForm({ profile, onDone }: { profile: ProfileSettings; onDone: () => void }) {
  const save = useSaveProfile();
  const form = useForm({
    initialValues: {
      name: profile.name,
      domain: profile.domain ?? '',
      contactName: profile.contactName ?? '',
      contactEmail: profile.contactEmail ?? '',
    },
  });

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        save.mutate(values, {
          onSuccess: () => {
            notifications.show({ color: 'green', message: 'Settings saved.' });
            onDone();
          },
        }),
      )}
    >
      <Stack>
        <TextInput label="Name" required data-autofocus {...form.getInputProps('name')} />
        <TextInput
          label="Email domain"
          description="Only people with an email on this domain may sign in. Leave empty to let in anyone the identity provider lets in."
          placeholder="example.com"
          {...form.getInputProps('domain')}
        />
        <SimpleGrid cols={{ base: 1, sm: 2 }}>
          <TextInput
            label="Contact name"
            description="Who people should ask about Credroster."
            {...form.getInputProps('contactName')}
          />
          <TextInput label="Contact email" type="email" {...form.getInputProps('contactEmail')} />
        </SimpleGrid>
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
    </form>
  );
}

// ---- admins ----

export function AdminsSection({
  admins,
  onEditGroups,
  onAdd,
}: {
  admins: AdminSettings;
  onEditGroups: () => void;
  onAdd: () => void;
}) {
  const remove = useRemoveAdmin();
  const [removing, setRemoving] = useState<AdminPerson | null>(null);

  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label="Admins">
      <Group justify="space-between" align="flex-start" wrap="nowrap" mb="sm">
        <div>
          <Title order={4}>Admins</Title>
          <Text size="sm" c="dimmed">
            Who can open these settings and define credential specs.
          </Text>
        </div>
        <Button variant="default" leftSection={<IconPlus size={16} />} onClick={onAdd}>
          Add admin
        </Button>
      </Group>

      <Group justify="space-between" align="flex-start" wrap="nowrap" mt="md">
        <div>
          <Text fw={500} size="sm">
            Admin groups
          </Text>
          <Text size="xs" c="dimmed" mb={6}>
            Anyone in one of these identity provider groups or roles is an admin.
          </Text>
          {admins.groups.length + admins.configuredGroups.length > 0 ? (
            <Group gap={6}>
              {admins.configuredGroups.map((g) => (
                <Badge key={`config-${g}`} variant="outline" color="gray" tt="none" title="From configuration">
                  {g} · from configuration
                </Badge>
              ))}
              {admins.groups.map((g) => (
                <Badge key={g} variant="light" tt="none">
                  {g}
                </Badge>
              ))}
            </Group>
          ) : (
            none
          )}
        </div>
        <Button
          variant="subtle"
          size="xs"
          leftSection={<IconPencil size={14} />}
          onClick={onEditGroups}
          aria-label="Edit admin groups"
        >
          Edit
        </Button>
      </Group>

      <Divider my="md" />
      <Text fw={500} size="sm" mb={6}>
        Admin people
      </Text>
      {admins.people.length === 0 ? (
        <Text size="sm" c="dimmed">
          Nobody is an admin by name. Members of the admin groups still are.
        </Text>
      ) : (
        <Table verticalSpacing="xs">
          <Table.Tbody>
            {admins.people.map((p) => (
              <Table.Tr key={p.email}>
                <Table.Td>
                  <Text size="sm">{p.name}</Text>
                  {p.name !== p.email && (
                    <Text size="xs" c="dimmed">
                      {p.email}
                    </Text>
                  )}
                </Table.Td>
                <Table.Td ta="right">
                  {p.bootstrap ? (
                    <Badge variant="outline" color="gray" tt="none">
                      from configuration
                    </Badge>
                  ) : p.id ? (
                    <Button variant="subtle" color="red" size="xs" onClick={() => setRemoving(p)}>
                      Remove
                    </Button>
                  ) : null}
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}

      <ConfirmModal
        opened={removing !== null}
        title="Remove admin"
        confirmLabel="Remove admin"
        loading={remove.isPending}
        onClose={() => setRemoving(null)}
        onConfirm={() =>
          removing?.id &&
          remove.mutate(removing.id, {
            onSuccess: () => {
              notifications.show({ color: 'green', message: `${removing.name} is no longer an admin.` });
              setRemoving(null);
            },
            onError: (e) => notifications.show({ color: 'red', message: e.message }),
          })
        }
      >
        {removing?.name} stays a member but can no longer change settings or specs, unless they are in an admin group.
      </ConfirmModal>
    </Paper>
  );
}

export function AdminGroupsForm({ groups, onDone }: { groups: string[]; onDone: () => void }) {
  const save = useSaveAdminGroups();
  const form = useForm({ initialValues: { groups } });

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        save.mutate(values, {
          onSuccess: () => {
            notifications.show({ color: 'green', message: 'Admin groups saved.' });
            onDone();
          },
        }),
      )}
    >
      <Stack>
        <TagsInput
          label="Admin groups"
          description="Identity provider groups or roles, as they appear in the sign-in token, in addition to the ones set in configuration. Press Enter after each."
          placeholder="credroster-admins"
          data-autofocus
          {...form.getInputProps('groups')}
        />
        <Text size="xs" c="dimmed">
          Read from the token&apos;s groups, roles and realm_access.roles claims. A group path such as
          /credroster-admins also matches credroster-admins.
        </Text>
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
    </form>
  );
}

export function AddAdminForm({ onDone }: { onDone: () => void }) {
  const add = useAddAdmin();
  const form = useForm({ initialValues: { email: '' } });

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        add.mutate(values.email, {
          onSuccess: () => {
            notifications.show({ color: 'green', message: `${values.email} is now an admin.` });
            onDone();
          },
        }),
      )}
    >
      <Stack>
        <TextInput
          label="Email"
          description="They become an admin now, or when they first sign in."
          type="email"
          required
          data-autofocus
          {...form.getInputProps('email')}
        />
        <FormError error={add.error} />
      </Stack>
      <ModalActions submitLabel="Add admin" loading={add.isPending} onCancel={onDone} />
    </form>
  );
}

export function SettingsSection({
  title,
  description,
  onEdit,
  children,
}: {
  title: string;
  description: string;
  onEdit: () => void;
  children: ReactNode;
}) {
  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label={title}>
      <SectionHeader title={title} description={description} onEdit={onEdit} />
      {children}
    </Paper>
  );
}

function SectionHeader({ title, description, onEdit }: { title: string; description: string; onEdit: () => void }) {
  return (
    <Group justify="space-between" align="flex-start" wrap="nowrap" mb="sm">
      <div>
        <Title order={4}>{title}</Title>
        <Text size="sm" c="dimmed">
          {description}
        </Text>
      </div>
      <Button
        variant="default"
        leftSection={<IconPencil size={16} />}
        onClick={onEdit}
        aria-label={`Edit ${title}`}
        style={{ flexShrink: 0 }}
      >
        Edit
      </Button>
    </Group>
  );
}

export function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <Table.Tr>
      <Table.Th w={220} fw={500}>
        {label}
      </Table.Th>
      <Table.Td>{children}</Table.Td>
    </Table.Tr>
  );
}

const none = (
  <Text span c="dimmed">
    Not set
  </Text>
);

// ---- secret store ----

/** A store mode in words: one of the built-in ones, or a backend's name. */
function modeLabel(store: SecretStoreSettings, mode: StoreMode): string {
  return modeLabels[mode] ?? store.backends.find((b) => b.type === mode)?.name ?? mode;
}

/** Whether a backend field applies with these settings ('auth=client-secret' style conditions). */
function applies(field: StoreField, settings: Record<string, string>): boolean {
  if (!field.onlyWhen) return true;
  const [key, value] = field.onlyWhen.split('=');
  return (settings[key!] ?? '') === value;
}

export function SecretStoreSummary({ store }: { store: SecretStoreSettings }) {
  const backend = store.backends.find((b) => b.type === store.mode);
  return (
    <>
      <Table verticalSpacing="xs">
        <Table.Tbody>
          <Row label="Kept in">{modeLabel(store, store.mode)}</Row>
          {backend &&
            backend.fields
              .filter((f) => applies(f, store.settings))
              .map((f) => (
                <Row key={f.name} label={f.label}>
                  {f.secret ? (store.secretsSet.includes(f.name) ? 'Stored' : none) : (store.settings[f.name] ?? none)}
                </Row>
              ))}
        </Table.Tbody>
      </Table>
      {store.locked && (
        <Text size="xs" c="dimmed" mt="sm">
          Locked: {store.lockedReason}
        </Text>
      )}
      <SecretStoreTest />
    </>
  );
}

/** Tests the configured store by writing, reading back and deleting a probe value, and shows the result. */
function SecretStoreTest() {
  const test = useTestSecretStore();
  const result = test.data;
  return (
    <Stack gap="xs" mt="md">
      <Group>
        <Button
          variant="default"
          size="xs"
          loading={test.isPending}
          onClick={() =>
            test.mutate(undefined, {
              onError: () => notifications.show({ color: 'red', message: 'The connectivity test could not be run.' }),
            })
          }
        >
          Test connectivity
        </Button>
      </Group>
      {result && (
        <Alert color={result.ok ? 'green' : 'red'} title={result.ok ? 'Reachable' : 'Not reachable'}>
          {result.message}
        </Alert>
      )}
    </Stack>
  );
}

export function SecretStoreForm({ store, onDone }: { store: SecretStoreSettings; onDone: () => void }) {
  const save = useSaveSecretStore();
  const form = useForm({
    initialValues: {
      mode: store.mode,
      settings: { ...store.settings } as Record<string, string>,
      secrets: {} as Record<string, string>,
    },
  });
  const backend = store.backends.find((b) => b.type === form.values.mode);
  const sameBackend = backend !== undefined && backend.type === store.mode;
  const locked = store.locked;
  const settingOf = (f: StoreField) => form.values.settings[f.name] ?? f.defaultValue ?? '';

  return (
    <form
      onSubmit={form.onSubmit(({ settings, secrets, ...values }) =>
        save.mutate(
          // Backend settings are sent only for a backend.
          backend
            ? {
                ...values,
                settings: {
                  ...Object.fromEntries(backend.fields.filter((f) => !f.secret).map((f) => [f.name, settingOf(f)])),
                  ...settings,
                },
                secrets,
              }
            : values,
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: 'Secret store saved.' });
              onDone();
            },
          },
        ),
      )}
    >
      <Stack>
        {locked && (
          <Alert color="yellow" title="Locked">
            {store.lockedReason}
          </Alert>
        )}
        <Select
          label="Keep credential values in"
          allowDeselect={false}
          disabled={locked}
          data={store.availableModes.map((mode) => ({ value: mode, label: modeLabel(store, mode) }))}
          value={form.values.mode}
          onChange={(value) => {
            if (!value) return;
            form.setFieldValue('mode', value);
            // Settings belong to one backend; start from the saved ones only when coming back to it.
            form.setFieldValue('settings', value === store.mode ? { ...store.settings } : {});
            form.setFieldValue('secrets', {});
          }}
        />
        {backend &&
          backend.fields
            .filter((f) => applies(f, { ...Object.fromEntries(backend.fields.map((x) => [x.name, settingOf(x)])) }))
            .map((f) => {
              if (f.secret) {
                const stored = sameBackend && store.secretsSet.includes(f.name);
                return (
                  <PasswordInput
                    key={f.name}
                    label={f.label}
                    description={f.description ?? undefined}
                    autoComplete="off"
                    placeholder={stored ? 'Leave blank to keep the stored value' : undefined}
                    required={f.required && !stored}
                    disabled={locked}
                    value={form.values.secrets[f.name] ?? ''}
                    onChange={(e) => form.setFieldValue(`secrets.${f.name}`, e.currentTarget.value)}
                  />
                );
              }
              if (f.options.length > 0) {
                return (
                  <Select
                    key={f.name}
                    label={f.label}
                    description={f.description ?? undefined}
                    allowDeselect={false}
                    disabled={locked}
                    data={f.options}
                    value={settingOf(f)}
                    onChange={(value) => value && form.setFieldValue(`settings.${f.name}`, value)}
                  />
                );
              }
              return (
                <TextInput
                  key={f.name}
                  label={f.label}
                  description={f.description ?? undefined}
                  placeholder={f.placeholder ?? undefined}
                  required={f.required}
                  disabled={locked}
                  value={form.values.settings[f.name] ?? ''}
                  onChange={(e) => form.setFieldValue(`settings.${f.name}`, e.currentTarget.value)}
                />
              );
            })}
        {form.values.mode === 'MANAGED' && (
          <Text size="sm" c="dimmed">
            Values are kept in Credroster's own platform store (whichever backend the operator configured), separated
            per organization.
          </Text>
        )}
        {!locked && (
          <Text size="xs" c="dimmed">
            Saving checks the secret store by writing, reading and deleting a test value.
          </Text>
        )}
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} disabled={locked} onCancel={onDone} />
    </form>
  );
}

// ---- exchange tokens ----

export function TokensSummary({ tokens }: { tokens: TokenSettings }) {
  return (
    <Table verticalSpacing="xs">
      <Table.Tbody>
        <Row label="Maximum lifetime">{tokens.maxHours} hours</Row>
        <Row label="Default lifetime">{tokens.defaultHours} hours</Row>
      </Table.Tbody>
    </Table>
  );
}

export function TokensForm({ tokens, onDone }: { tokens: TokenSettings; onDone: () => void }) {
  const save = useSaveTokenSettings();
  const form = useForm({ initialValues: { maxHours: tokens.maxHours, defaultHours: tokens.defaultHours } });

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        save.mutate(values, {
          onSuccess: () => {
            notifications.show({ color: 'green', message: 'Token settings saved.' });
            onDone();
          },
        }),
      )}
    >
      <Stack>
        <NumberInput
          label="Maximum lifetime (hours)"
          description="No token can be created for longer. Lowering this affects new tokens only; existing tokens keep their expiry."
          min={1}
          allowDecimal={false}
          required
          {...form.getInputProps('maxHours')}
        />
        <NumberInput
          label="Default lifetime (hours)"
          description="What the create token form starts with. At most the maximum."
          min={1}
          allowDecimal={false}
          required
          {...form.getInputProps('defaultHours')}
        />
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
    </form>
  );
}

/**
 * SCIM provisioning: the address and token to give the identity provider. Deactivating someone there offboards them
 * here.
 */
export function ScimSection() {
  const scim = useScim();
  const generate = useGenerateScimToken();
  const revoke = useRevokeScimToken();
  const [confirm, setConfirm] = useState<'replace' | 'revoke' | null>(null);
  const [token, setToken] = useState<string | null>(null);
  const endpoint = `${window.location.origin}${scim.data?.path ?? '/scim/v2'}`;
  const create = () =>
    generate.mutate(undefined, {
      onSuccess: (result) => {
        setConfirm(null);
        setToken(result.token);
      },
      onError: (e) => notifications.show({ color: 'red', message: e.message }),
    });

  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label="Provisioning (SCIM)">
      <Group justify="space-between" align="flex-start" wrap="nowrap" mb="sm">
        <div>
          <Title order={4}>Provisioning (SCIM)</Title>
          <Text size="sm" c="dimmed">
            Let your identity provider add people and offboard them: deactivating someone there revokes everything they
            hold here.
          </Text>
        </div>
        <Button
          variant="default"
          onClick={() => (scim.data?.configured ? setConfirm('replace') : create())}
          loading={generate.isPending && confirm === null}
        >
          {scim.data?.configured ? 'Replace token' : 'Generate token'}
        </Button>
      </Group>
      <QueryState query={scim}>
        {(data) => (
          <Table verticalSpacing="xs">
            <Table.Tbody>
              <Row label="SCIM base URL">
                <Code>{endpoint}</Code>
              </Row>
              <Row label="Token">
                {data.configured ? (
                  <Group gap="xs">
                    <Text size="sm">Set {data.createdAt ? `on ${new Date(data.createdAt).toLocaleString()}` : ''}</Text>
                    <Button size="compact-xs" variant="subtle" color="red" onClick={() => setConfirm('revoke')}>
                      Revoke
                    </Button>
                  </Group>
                ) : (
                  none
                )}
              </Row>
            </Table.Tbody>
          </Table>
        )}
      </QueryState>

      <ConfirmModal
        opened={confirm === 'replace'}
        title="Replace the SCIM token?"
        confirmLabel="Replace token"
        loading={generate.isPending}
        onClose={() => setConfirm(null)}
        onConfirm={create}
      >
        The identity provider stops being able to provision until you give it the new token.
      </ConfirmModal>
      <ConfirmModal
        opened={confirm === 'revoke'}
        title="Revoke the SCIM token?"
        confirmLabel="Revoke token"
        loading={revoke.isPending}
        onClose={() => setConfirm(null)}
        onConfirm={() =>
          revoke.mutate(undefined, {
            onSuccess: () => {
              setConfirm(null);
              notifications.show({ color: 'green', message: 'SCIM token revoked.' });
            },
          })
        }
      >
        The identity provider can no longer add or offboard people until a new token is generated.
      </ConfirmModal>
      <Modal opened={token !== null} onClose={() => setToken(null)} title="SCIM token" centered size="lg">
        {token && (
          <Stack>
            <Text size="sm">
              In your identity provider, set the SCIM base URL to <Code>{endpoint}</Code> and authenticate with this
              bearer token.
            </Text>
            <SecretValue value={token} />
            <Alert color="yellow" title="Copy it now">
              It is not stored and cannot be shown again.
            </Alert>
            <Group justify="flex-end">
              <Button onClick={() => setToken(null)}>Done</Button>
            </Group>
          </Stack>
        )}
      </Modal>
    </Paper>
  );
}

const expiryOptions = [
  { value: '30', label: '30 days' },
  { value: '90', label: '90 days' },
  { value: '180', label: '180 days' },
  { value: '365', label: '1 year' },
];

function apiKeyStatusColor(status: ApiKey['status']): string {
  if (status === 'ACTIVE') return 'green';
  if (status === 'EXPIRED') return 'gray';
  return 'red';
}

export function ApiKeysSection() {
  const list = useApiKeys();
  const revoke = useRevokeApiKey();
  const [createOpen, setCreateOpen] = useState(false);
  const [revoking, setRevoking] = useState<ApiKey | null>(null);
  const [created, setCreated] = useState<string | null>(null);

  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label="API keys">
      <Group justify="space-between" align="flex-start" wrap="nowrap" mb="sm">
        <div>
          <Title order={4}>API keys</Title>
          <Text size="sm" c="dimmed">
            Bearer keys for automation (Terraform, CI) to call the admin API. The value is shown once; only its hash is
            stored. Each key acts under its own name in the audit log, so you can rotate one without downtime.
          </Text>
        </div>
        <Button variant="default" leftSection={<IconPlus size={16} />} onClick={() => setCreateOpen(true)}>
          Create key
        </Button>
      </Group>
      <QueryState query={list}>
        {(keys) =>
          keys.length === 0 ? (
            <Text size="sm" c="dimmed">
              No API keys yet.
            </Text>
          ) : (
            <Table verticalSpacing="xs">
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>Name</Table.Th>
                  <Table.Th>Status</Table.Th>
                  <Table.Th>Expires</Table.Th>
                  <Table.Th>Last used</Table.Th>
                  <Table.Th />
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {keys.map((key) => (
                  <Table.Tr key={key.id}>
                    <Table.Td>
                      {key.name}{' '}
                      {key.scope === 'audit:read' && (
                        <Badge size="xs" variant="light" color="gray" tt="none">
                          audit read-only
                        </Badge>
                      )}
                    </Table.Td>
                    <Table.Td>
                      <Badge color={apiKeyStatusColor(key.status)} variant="light" tt="none">
                        {key.status.toLowerCase()}
                      </Badge>
                    </Table.Td>
                    <Table.Td>{new Date(key.expiresAt).toLocaleDateString()}</Table.Td>
                    <Table.Td>{key.lastUsedAt ? new Date(key.lastUsedAt).toLocaleString() : 'Never'}</Table.Td>
                    <Table.Td align="right">
                      {key.status !== 'REVOKED' && (
                        <Button size="compact-xs" variant="subtle" color="red" onClick={() => setRevoking(key)}>
                          Revoke
                        </Button>
                      )}
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          )
        }
      </QueryState>

      <FormModal opened={createOpen} onClose={() => setCreateOpen(false)} title="Create API key">
        <CreateApiKeyForm
          onDone={() => setCreateOpen(false)}
          onCreated={(value) => {
            setCreateOpen(false);
            setCreated(value);
          }}
        />
      </FormModal>

      <ConfirmModal
        opened={revoking !== null}
        title={`Revoke ${revoking?.name ?? ''}?`}
        confirmLabel="Revoke key"
        loading={revoke.isPending}
        onClose={() => setRevoking(null)}
        onConfirm={() =>
          revoking &&
          revoke.mutate(revoking.id, {
            onSuccess: () => {
              setRevoking(null);
              notifications.show({ color: 'green', message: 'API key revoked.' });
            },
            onError: (e) => notifications.show({ color: 'red', message: e.message }),
          })
        }
      >
        Any automation using this key stops working at once. This cannot be undone.
      </ConfirmModal>

      <Modal opened={created !== null} onClose={() => setCreated(null)} title="API key" centered size="lg">
        {created && (
          <Stack>
            <Text size="sm">
              Give this to your automation as a bearer token (<Code>Authorization: Bearer …</Code>) against{' '}
              <Code>/api/v1/admin</Code>.
            </Text>
            <SecretValue value={created} />
            <Alert color="yellow" title="Copy it now">
              It is not stored and cannot be shown again.
            </Alert>
            <Group justify="flex-end">
              <Button onClick={() => setCreated(null)}>Done</Button>
            </Group>
          </Stack>
        )}
      </Modal>
    </Paper>
  );
}

function CreateApiKeyForm({ onDone, onCreated }: { onDone: () => void; onCreated: (value: string) => void }) {
  const create = useCreateApiKey();
  const form = useForm({ initialValues: { name: '', days: '90', scope: 'admin' as 'admin' | 'audit:read' } });

  return (
    <form
      onSubmit={form.onSubmit((values) => {
        // oxlint-disable-next-line react/purity -- runs on submit, not during render
        const expiresAt = new Date(Date.now() + Number(values.days) * 24 * 60 * 60 * 1000).toISOString();
        create.mutate(
          { name: values.name, expiresAt, scope: values.scope },
          {
            onSuccess: (result) => {
              notifications.show({ color: 'green', message: `API key “${result.key.name}” created.` });
              onCreated(result.value);
            },
          },
        );
      })}
    >
      <Stack>
        <TextInput
          label="Name"
          description="Shown in the key list and the audit log."
          required
          data-autofocus
          {...form.getInputProps('name')}
        />
        <Select
          label="Can"
          description="A read-only key suits a SIEM or compliance tool that pulls the audit log."
          data={[
            { value: 'admin', label: 'Manage this organization (Terraform, CI)' },
            { value: 'audit:read', label: 'Read the audit log only' },
          ]}
          allowDeselect={false}
          {...form.getInputProps('scope')}
        />
        <Select
          label="Expires in"
          description="Keys must expire. Create a new one to rotate before it does."
          data={expiryOptions}
          allowDeselect={false}
          {...form.getInputProps('days')}
        />
        <FormError error={create.error} />
      </Stack>
      <ModalActions submitLabel="Create key" loading={create.isPending} onCancel={onDone} />
    </form>
  );
}
