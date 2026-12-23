import { Badge, Button, Code, Group, Select, Stack, Table, Text, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconPlus } from '@tabler/icons-react';
import { useState } from 'react';
import { useApiKeyPresets, useCreateApiKeySource, useDeleteSource, useSources, useSaveSource } from '../../api/hooks';
import type { Source } from '../../api/types';
import { ConfirmModal } from '../../components/ConfirmModal';
import { FormError } from '../../components/FormError';
import { FormModal } from '../../components/FormModal';
import { ModalActions } from '../../components/ModalActions';
import { PageHeader } from '../../components/PageHeader';
import { QueryState } from '../../components/QueryState';
import { parseSettings, settingsToText } from '../../lib/format';

/** What the base URL means for each source. */
const BASE_URL_HELP: Record<string, string> = {
  github: 'For GitHub Enterprise, for example https://ghe.example.com/api/v3.',
  gitlab: 'For self-managed GitLab, for example https://gitlab.example.com/api/v4.',
  gitea: 'Your Gitea address, for example https://gitea.example.com. Empty means gitea.com.',
  forgejo: 'Your Forgejo address, for example https://forgejo.example.com. Empty means codeberg.org.',
  cloudflare: 'Leave empty: Cloudflare’s API is https://api.cloudflare.com/client/v4.',
  buildkite: 'Leave empty: Buildkite’s API is https://api.buildkite.com.',
  openbao: 'The OpenBao address, for example https://bao.example.com.',
  vault: 'The Vault address, for example https://vault.example.com.',
  'pocket-id': 'Your Pocket ID address, for example https://id.example.com.',
  atlassian: 'Your Atlassian site, for example https://example.atlassian.net.',
};

/** Sources that have no public default, so specs need a base URL. */
const BASE_URL_REQUIRED = new Set(['openbao', 'vault', 'pocket-id', 'atlassian']);

/** Sources with no address or settings: their row has no Configure button. */
const NOTHING_TO_CONFIGURE = new Set(['static']);

/** The settings each source reads, beyond the base URL. */
const SETTINGS_HELP: Record<string, string> = {
  cloudflare: 'For account-owned tokens: accountId=<32-character account id>.',
  openbao: 'For a namespace: namespace=<path>.',
  vault: 'For a namespace: namespace=<path>.',
  atlassian: 'product=jira (the default) or product=confluence.',
};

/** What the settings of an API key source mean, shown in its configure form. */
const API_KEY_SETTINGS_HELP =
  'probeUrl (required): GET with the key, 2xx means it works. authHeader (default Authorization). authScheme ' +
  '(default Bearer; empty or none sends the key on its own; Basic for user:secret). header.<Name>=value adds a ' +
  'fixed header. deadStatuses (default 401,403): answers that mean the key is refused.';

export function SourcesPage() {
  const sources = useSources();
  const [editing, setEditing] = useState<Source | null>(null);
  const [adding, setAdding] = useState(false);
  const [deleting, setDeleting] = useState<Source | null>(null);
  const remove = useDeleteSource();

  return (
    <>
      <PageHeader
        title="Sources"
        description="Where credentials come from. Add an API key source for each service your specs use, from a preset or your own settings."
        action={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setAdding(true)}>
            Add API key source
          </Button>
        }
      />
      <QueryState query={sources}>
        {(rows) => (
          <Table.ScrollContainer minWidth={560}>
            <Table verticalSpacing="sm" highlightOnHover>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>Source</Table.Th>
                  <Table.Th>Probe or base URL</Table.Th>
                  <Table.Th>Settings</Table.Th>
                  <Table.Th />
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {rows.map((source) => (
                  <Table.Tr key={source.id}>
                    <Table.Td>
                      <Group gap="xs" wrap="nowrap">
                        <Text fw={600}>{source.name}</Text>
                        {source.kind === 'apikey' && (
                          <Badge size="sm" variant="light" tt="none">
                            API key
                          </Badge>
                        )}
                      </Group>
                      <Text size="xs" c="dimmed">
                        {source.id}
                      </Text>
                    </Table.Td>
                    <Table.Td>
                      <Text size="sm" style={{ wordBreak: 'break-all' }}>
                        {source.settings.probeUrl ?? source.baseUrl ?? ''}
                      </Text>
                    </Table.Td>
                    <Table.Td>
                      {NOTHING_TO_CONFIGURE.has(source.id) ? (
                        <Text size="sm" c="dimmed">
                          Nothing to configure
                        </Text>
                      ) : Object.keys(source.settings).filter((k) => k !== 'name').length === 0 ? (
                        <Text size="sm" c="dimmed">
                          Not configured
                        </Text>
                      ) : (
                        Object.keys(source.settings)
                          .filter((k) => k !== 'name')
                          .map((key) => (
                            <Code key={key} mr={4}>
                              {key}
                            </Code>
                          ))
                      )}
                    </Table.Td>
                    <Table.Td>
                      <Group gap={4} justify="flex-end" wrap="nowrap">
                        {!NOTHING_TO_CONFIGURE.has(source.id) && (
                          <Button size="compact-sm" variant="default" onClick={() => setEditing(source)}>
                            Configure
                          </Button>
                        )}
                        {source.kind === 'apikey' && (
                          <Button
                            size="compact-sm"
                            variant="subtle"
                            color="red"
                            onClick={() => setDeleting(source)}
                            aria-label={`Delete ${source.name}`}
                          >
                            Delete
                          </Button>
                        )}
                      </Group>
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        )}
      </QueryState>

      <FormModal opened={adding} onClose={() => setAdding(false)} title="Add an API key source" size="lg">
        <AddApiKeyProviderForm
          onDone={(created) => {
            setAdding(false);
            if (created) setEditing(created);
          }}
        />
      </FormModal>
      <FormModal
        opened={editing !== null}
        onClose={() => setEditing(null)}
        title={`Configure ${editing?.name ?? ''}`}
        size="lg"
      >
        {editing && <ProviderForm source={editing} onDone={() => setEditing(null)} />}
      </FormModal>
      <ConfirmModal
        opened={deleting !== null}
        title="Delete source"
        confirmLabel="Delete source"
        loading={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() =>
          deleting &&
          remove.mutate(deleting.id, {
            onSuccess: () => {
              notifications.show({ color: 'green', message: `${deleting.name} deleted.` });
              setDeleting(null);
            },
            onError: (error) => {
              notifications.show({ color: 'red', message: error.message });
              setDeleting(null);
            },
          })
        }
      >
        Delete {deleting?.name}? Only a source that no spec uses can be deleted.
      </ConfirmModal>
    </>
  );
}

/** Pick a preset (or start blank), give the source a key and a name. Its settings open right after. */
function AddApiKeyProviderForm({ onDone }: { onDone: (created: Source | null) => void }) {
  const presets = useApiKeyPresets();
  const create = useCreateApiKeySource();
  const form = useForm({ initialValues: { preset: '', key: '', name: '' } });

  return (
    <QueryState query={presets}>
      {(available) => {
        const preset = available.find((p) => p.id === form.values.preset);
        return (
          <form
            onSubmit={form.onSubmit((values) =>
              create.mutate(
                { key: values.key, name: values.name, preset: values.preset || null },
                {
                  onSuccess: (created) => {
                    notifications.show({ color: 'green', message: `${created.name} added. Check its settings.` });
                    onDone(created);
                  },
                },
              ),
            )}
          >
            <Stack>
              <Select
                label="Start from"
                placeholder="Blank: set it up yourself"
                searchable
                clearable
                data={available.map((p) => ({ value: p.id, label: p.name }))}
                value={form.values.preset || null}
                onChange={(value) => {
                  const chosen = available.find((p) => p.id === value);
                  form.setValues({ preset: value ?? '', key: chosen?.id ?? '', name: chosen?.name ?? '' });
                }}
                data-autofocus
              />
              {preset && (
                <Stack gap={4}>
                  <Text size="sm">{preset.note}</Text>
                  <Code block>{settingsToText(preset.settings)}</Code>
                </Stack>
              )}
              <TextInput
                label="Key"
                description="Lowercase letters, digits and dashes. Specs refer to the source as apikey:<key>."
                required
                {...form.getInputProps('key')}
              />
              <TextInput label="Name" required={!preset} placeholder={preset?.name} {...form.getInputProps('name')} />
              <FormError error={create.error} />
            </Stack>
            <ModalActions submitLabel="Add source" loading={create.isPending} onCancel={() => onDone(null)} />
          </form>
        );
      }}
    </QueryState>
  );
}

function ProviderForm({ source, onDone }: { source: Source; onDone: () => void }) {
  const save = useSaveSource();
  const apiKey = source.kind === 'apikey' || source.id === 'apikey';
  const form = useForm({
    initialValues: { baseUrl: source.baseUrl ?? '', settings: settingsToText(source.settings) },
  });

  return (
    <form
      onSubmit={form.onSubmit((values) => {
        let settings: Record<string, string>;
        try {
          settings = parseSettings(values.settings);
        } catch (error) {
          form.setFieldError('settings', (error as Error).message);
          return;
        }
        save.mutate(
          { id: source.id, baseUrl: values.baseUrl, settings },
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: `${source.name} saved.` });
              onDone();
            },
          },
        );
      })}
    >
      <Stack>
        {!apiKey && (
          <TextInput
            label={BASE_URL_REQUIRED.has(source.id) ? 'Base URL' : 'Base URL (optional)'}
            description={BASE_URL_HELP[source.id]}
            {...form.getInputProps('baseUrl')}
          />
        )}
        <Textarea
          label="Settings"
          description={
            apiKey
              ? `One key=value per line. ${API_KEY_SETTINGS_HELP}`
              : `One key=value per line.${SETTINGS_HELP[source.id] ? ` ${SETTINGS_HELP[source.id]}` : ''}`
          }
          autosize
          minRows={4}
          styles={{ input: { fontFamily: 'var(--mantine-font-family-monospace)' } }}
          {...form.getInputProps('settings')}
        />
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
    </form>
  );
}
