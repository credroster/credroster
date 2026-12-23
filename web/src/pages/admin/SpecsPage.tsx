import {
  ActionIcon,
  Badge,
  Button,
  Code,
  Group,
  Menu,
  MultiSelect,
  Select,
  Stack,
  Switch,
  Table,
  TagsInput,
  Text,
  Textarea,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconArchive, IconArchiveOff, IconDotsVertical, IconPencil, IconPlus, IconTrash } from '@tabler/icons-react';
import { useState } from 'react';
import { useArchiveSpec, useCreateSpec, useDeleteSpec, useSources, useSpecs, useUpdateSpec } from '../../api/hooks';
import type { Source, SourceScopes, Spec } from '../../api/types';
import { ConfirmModal } from '../../components/ConfirmModal';
import { FormError } from '../../components/FormError';
import { FormModal } from '../../components/FormModal';
import { ModalActions } from '../../components/ModalActions';
import { PageHeader } from '../../components/PageHeader';
import { QueryState } from '../../components/QueryState';

/** The key suggested for a name, the same way the server does: "GitHub packages (read)" -> "github-packages-read". */
export function suggestKey(name: string): string {
  const key = name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 64)
    .replace(/-+$/, '');
  return key;
}

/**
 * Keeps a scope selection matchable: a parent scope already includes its children, and the source reports only the
 * parent, so choosing one drops the other.
 */
export function normalizeScopes(previous: string[], next: string[], scopes: SourceScopes): string[] {
  const added = next.filter((s) => !previous.includes(s));
  let result = [...next];
  for (const scope of added) {
    for (const group of scopes.groups) {
      if (!group.parent) continue;
      if (scope === group.parent) {
        result = result.filter((s) => !group.scopes.includes(s));
      } else if (group.scopes.includes(scope)) {
        result = result.filter((s) => s !== group.parent);
      }
    }
  }
  return result;
}

export function SpecsPage() {
  const specs = useSpecs();
  const sources = useSources();
  const sourceName = (id: string) => sources.data?.find((p) => p.id === id)?.name ?? id;
  const [adding, setAdding] = useState(false);
  const [editing, setEditing] = useState<Spec | null>(null);
  const [deleting, setDeleting] = useState<Spec | null>(null);
  const [archiving, setArchiving] = useState<Spec | null>(null);
  const [showArchived, setShowArchived] = useState(false);
  const remove = useDeleteSpec();
  const archive = useArchiveSpec();

  return (
    <>
      <PageHeader
        title="Credential specs"
        description="What a credential is for: which source, which scopes, and how people should create it."
        action={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setAdding(true)}>
            Add spec
          </Button>
        }
      />
      <QueryState query={specs}>
        {(all) => {
          const rows = showArchived ? all : all.filter((s) => !s.archivedAt);
          const archivedCount = all.length - all.filter((s) => !s.archivedAt).length;
          return (
            <>
              {archivedCount > 0 && (
                <Switch
                  mb="sm"
                  label={`Show archived (${archivedCount})`}
                  checked={showArchived}
                  onChange={(event) => setShowArchived(event.currentTarget.checked)}
                />
              )}
              {rows.length === 0 ? (
                <Text c="dimmed">No specs yet.</Text>
              ) : (
                <Table.ScrollContainer minWidth={560}>
                  <Table verticalSpacing="sm" highlightOnHover>
                    <Table.Thead>
                      <Table.Tr>
                        <Table.Th>Name</Table.Th>
                        <Table.Th>Key</Table.Th>
                        <Table.Th>Source</Table.Th>
                        <Table.Th>Scopes</Table.Th>
                        <Table.Th>Unverified allowed</Table.Th>
                        <Table.Th />
                      </Table.Tr>
                    </Table.Thead>
                    <Table.Tbody>
                      {rows.map((spec) => (
                        <Table.Tr key={spec.id}>
                          <Table.Td>
                            <Group gap="xs">
                              <Text fw={600} c={spec.archivedAt ? 'dimmed' : undefined}>
                                {spec.name}
                              </Text>
                              {spec.archivedAt && (
                                <Badge variant="light" color="gray">
                                  Archived
                                </Badge>
                              )}
                            </Group>
                            {spec.description && (
                              <Text size="xs" c="dimmed">
                                {spec.description}
                              </Text>
                            )}
                          </Table.Td>
                          <Table.Td>
                            <Code>{spec.key}</Code>
                          </Table.Td>
                          <Table.Td>{sourceName(spec.source)}</Table.Td>
                          <Table.Td>{spec.scopes.length > 0 ? <Code>{spec.scopes.join(' ')}</Code> : ''}</Table.Td>
                          <Table.Td>{spec.allowUnverified ? 'yes' : 'no'}</Table.Td>
                          <Table.Td>
                            <Group justify="flex-end" wrap="nowrap">
                              <Menu position="bottom-end" withinPortal>
                                <Menu.Target>
                                  <ActionIcon variant="subtle" color="gray" aria-label={`Actions for ${spec.name}`}>
                                    <IconDotsVertical size={18} />
                                  </ActionIcon>
                                </Menu.Target>
                                <Menu.Dropdown>
                                  <Menu.Item leftSection={<IconPencil size={14} />} onClick={() => setEditing(spec)}>
                                    Edit
                                  </Menu.Item>
                                  {spec.archivedAt ? (
                                    <Menu.Item
                                      leftSection={<IconArchiveOff size={14} />}
                                      onClick={() =>
                                        archive.mutate(
                                          { id: spec.id, archive: false },
                                          {
                                            onSuccess: () =>
                                              notifications.show({
                                                color: 'green',
                                                message: `Spec ${spec.name} unarchived.`,
                                              }),
                                            onError: (e) => notifications.show({ color: 'red', message: e.message }),
                                          },
                                        )
                                      }
                                    >
                                      Unarchive
                                    </Menu.Item>
                                  ) : (
                                    <Menu.Item
                                      leftSection={<IconArchive size={14} />}
                                      onClick={() => setArchiving(spec)}
                                    >
                                      Archive
                                    </Menu.Item>
                                  )}
                                  <Menu.Item
                                    color="red"
                                    leftSection={<IconTrash size={14} />}
                                    onClick={() => setDeleting(spec)}
                                  >
                                    Delete
                                  </Menu.Item>
                                </Menu.Dropdown>
                              </Menu>
                            </Group>
                          </Table.Td>
                        </Table.Tr>
                      ))}
                    </Table.Tbody>
                  </Table>
                </Table.ScrollContainer>
              )}
            </>
          );
        }}
      </QueryState>

      <FormModal opened={adding} onClose={() => setAdding(false)} title="Add a spec" size="lg">
        <SpecForm onDone={() => setAdding(false)} />
      </FormModal>
      <FormModal opened={editing !== null} onClose={() => setEditing(null)} title="Edit spec" size="lg">
        {editing && <SpecForm spec={editing} onDone={() => setEditing(null)} />}
      </FormModal>
      <ConfirmModal
        opened={archiving !== null}
        title="Archive spec"
        confirmLabel="Archive spec"
        loading={archive.isPending}
        onClose={() => setArchiving(null)}
        onConfirm={() =>
          archiving &&
          archive.mutate(
            { id: archiving.id, archive: true },
            {
              onSuccess: () => {
                notifications.show({ color: 'green', message: `Spec ${archiving.name} archived.` });
                setArchiving(null);
              },
              onError: (e) => {
                notifications.show({ color: 'red', message: e.message });
                setArchiving(null);
              },
            },
          )
        }
      >
        Archive {archiving?.name}? It disappears from the lists people choose from and takes no new credentials, tokens
        or trust policies. Its history and key stay, and you can unarchive it. It can only be archived once all its
        credentials are revoked, rejected or expired.
      </ConfirmModal>
      <ConfirmModal
        opened={deleting !== null}
        title="Delete spec"
        confirmLabel="Delete spec"
        loading={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() =>
          deleting &&
          remove.mutate(deleting.id, {
            onSuccess: () => {
              notifications.show({ color: 'green', message: `Spec ${deleting.name} deleted.` });
              setDeleting(null);
            },
            onError: (e) => {
              notifications.show({ color: 'red', message: e.message });
              setDeleting(null);
            },
          })
        }
      >
        Delete {deleting?.name}? Only a spec that no credential or exchange token uses can be deleted; archive the
        others.
      </ConfirmModal>
    </>
  );
}

/** Adds a spec, or edits one when given. The source cannot change once a spec exists. */
function SpecForm({ spec, onDone }: { spec?: Spec; onDone: () => void }) {
  const sources = useSources();
  const create = useCreateSpec();
  const update = useUpdateSpec();
  const save = spec ? update : create;
  // The key follows the name until someone types a key of their own.
  const [keyEdited, setKeyEdited] = useState(false);
  const form = useForm({
    initialValues: {
      name: spec?.name ?? '',
      key: spec?.key ?? '',
      source: spec?.source ?? '',
      description: spec?.description ?? '',
      instructions: spec?.instructions ?? '',
      scopes: spec?.scopes ?? ([] as string[]),
      allowUnverified: spec?.allowUnverified ?? false,
      revokeReplaced: spec?.revokeReplaced ?? true,
    },
  });
  const done = (message: string) => () => {
    notifications.show({ color: 'green', message });
    onDone();
  };

  return (
    <QueryState query={sources}>
      {(available) => (
        <form
          onSubmit={form.onSubmit((values) => {
            if (spec) {
              const { source: _provider, key: _key, ...changes } = values;
              update.mutate({ id: spec.id, ...changes }, { onSuccess: done('Spec saved.') });
            } else {
              create.mutate(values, { onSuccess: done('Spec created.') });
            }
          })}
        >
          <Stack>
            <TextInput
              label="Name"
              required
              data-autofocus
              {...form.getInputProps('name')}
              onChange={(event) => {
                const name = event.currentTarget.value;
                form.setFieldValue('name', name);
                if (!spec && !keyEdited) form.setFieldValue('key', suggestKey(name));
              }}
            />
            <TextInput
              label="Key"
              description={
                spec
                  ? 'Applications use it in /api/v1/credentials/' + spec.key + '. It cannot change.'
                  : 'What applications use: /api/v1/credentials/<key>. Lowercase letters, digits, dashes and underscores. It cannot change later.'
              }
              required={!spec}
              disabled={spec !== undefined}
              styles={{ input: { fontFamily: 'var(--mantine-font-family-monospace)' } }}
              {...form.getInputProps('key')}
              onChange={(event) => {
                setKeyEdited(true);
                form.setFieldValue('key', event.currentTarget.value);
              }}
            />
            <Select
              label="Source"
              required
              allowDeselect={false}
              disabled={spec !== undefined}
              description={spec ? 'The source cannot change: existing credentials were checked by it.' : undefined}
              data={available.map((p) => ({ value: p.id, label: p.name }))}
              {...form.getInputProps('source')}
              onChange={(id) => {
                // Scopes belong to a source; and a source that cannot check scopes only has attested credentials.
                const chosen = available.find((p) => p.id === id);
                form.setValues({
                  source: id ?? '',
                  scopes: [],
                  allowUnverified: chosen ? !chosen.scopes.checked : false,
                });
              }}
            />
            <ScopeField
              source={available.find((p) => p.id === form.values.source)}
              editing={spec !== undefined}
              value={form.values.scopes}
              onChange={(scopes) => form.setFieldValue('scopes', scopes)}
            />
            <TextInput label="Description" {...form.getInputProps('description')} />
            <Textarea label="Instructions for engineers" autosize minRows={3} {...form.getInputProps('instructions')} />
            {available.find((p) => p.id === form.values.source)?.scopes.checked !== false && (
              <Switch
                label="Accept credentials the source cannot verify (recorded as attested)"
                description={
                  form.values.source === 'github'
                    ? 'Fine-grained GitHub tokens cannot be verified; classic tokens can.'
                    : form.values.source === 'forgejo'
                      ? 'Older Forgejo instances cannot report a token’s scopes; then the credential is attested.'
                      : form.values.source === 'cloudflare'
                        ? 'A Cloudflare token reports its permissions only with API Tokens Read (Account API Tokens Read for account-owned tokens). Without that scope in the spec, turn this on.'
                        : form.values.source === 'pocket-id'
                          ? 'A Pocket ID key reports its permissions only with account:api-keys, and only while it is its account’s only key. Without that scope in the spec, turn this on.'
                          : undefined
                }
                {...form.getInputProps('allowUnverified', { type: 'checkbox' })}
              />
            )}
            {available.find((p) => p.id === form.values.source)?.revokes && (
              <Switch
                label={`Revoke replaced values at ${available.find((p) => p.id === form.values.source)?.name ?? 'the source'}`}
                description="When a new value passes its check, the old one is revoked at the source too, not only deleted from Credroster."
                {...form.getInputProps('revokeReplaced', { type: 'checkbox' })}
              />
            )}
            <FormError error={save.error} />
          </Stack>
          <ModalActions
            submitLabel={spec ? 'Save' : 'Add spec'}
            loading={save.isPending}
            disabled={!form.values.source}
            onCancel={onDone}
          />
        </form>
      )}
    </QueryState>
  );
}

/** The scope picker, shaped by what the source can check. */
/** What a free-form scope is for a source, said before how to enter one. */
const FREE_FORM_SCOPE_HELP: Record<string, string> = {
  cloudflare:
    'Permission group names as Cloudflare’s API reports them: the dashboard shows Edit where the API says Write ' +
    '(DNS Edit is DNS Write). The credential must have exactly these. Include API Tokens Read (Account API Tokens ' +
    'Read for account-owned tokens) so the token can be verified. ',
};

function ScopeField({
  source,
  editing,
  value,
  onChange,
}: {
  source: Source | undefined;
  editing: boolean;
  value: string[];
  onChange: (scopes: string[]) => void;
}) {
  if (!source) return null;
  const later = editing ? ' Existing credentials are checked against new scopes on their next validation.' : '';
  if (!source.scopes.checked) {
    return (
      <Text size="sm" c="dimmed">
        {source.name} cannot say what a credential may do, so this spec has no scopes and credentials are recorded as
        attested by the person adding them.
      </Text>
    );
  }
  if (source.scopes.groups.length === 0) {
    const suggested = source.scopes.suggestions.length > 0;
    return (
      <TagsInput
        label="Scopes"
        description={`${FREE_FORM_SCOPE_HELP[source.id] ?? ''}${
          suggested ? 'Pick from the list or type a name, and press Enter after each.' : 'Press Enter after each scope.'
        }${later}`}
        placeholder={suggested && value.length === 0 ? 'Search scopes' : undefined}
        data={source.scopes.suggestions.map((group) => ({ group: group.label, items: group.scopes }))}
        maxDropdownHeight={280}
        value={value}
        onChange={onChange}
      />
    );
  }
  const data = source.scopes.groups.map((group) =>
    group.parent
      ? { group: group.parent, items: [group.parent, ...group.scopes] }
      : { group: 'Other', items: group.scopes },
  );
  return (
    <MultiSelect
      label="Scopes"
      description={`The credential must have exactly these. A broader scope includes the ones listed under it, so pick one or the other.${later}`}
      placeholder={value.length === 0 ? 'Search scopes' : undefined}
      searchable
      clearable
      data={data}
      value={value}
      onChange={(next) => onChange(normalizeScopes(value, next, source.scopes))}
    />
  );
}
