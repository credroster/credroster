import {
  Alert,
  Button,
  Code,
  Group,
  Modal,
  MultiSelect,
  NumberInput,
  Stack,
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
  useChoosableSpecs,
  useCliSessions,
  useCreateToken,
  useRevokeCliSession,
  useRevokeToken,
  useSpecs,
  useTokens,
} from '../api/hooks';
import type { CreatedToken } from '../api/types';
import { useOrg } from '../app/OrgContext';
import { FormError } from '../components/FormError';
import { FormModal } from '../components/FormModal';
import { ModalActions } from '../components/ModalActions';
import { PageHeader } from '../components/PageHeader';
import { QueryState } from '../components/QueryState';
import { SecretValue } from '../components/SecretValue';
import { StateBadge } from '../components/StateBadge';
import { formatWhen } from '../lib/format';

/** The exchange tokens of the person, or of the identity an admin is acting as. {@code embedded} drops the page title. */
export function TokensPage({ embedded = false }: { embedded?: boolean }) {
  const { as } = useOrg();
  const tokens = useTokens(as);
  const revoke = useRevokeToken(as);
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState<CreatedToken | null>(null);

  return (
    <>
      {embedded ? (
        <Group justify="space-between" align="flex-start" mb="md">
          <Text size="sm" c="dimmed">
            An application with a token can read the current value of the credentials you list, until it expires.
          </Text>
          <Button leftSection={<IconPlus size={16} />} onClick={() => setCreating(true)}>
            Create token
          </Button>
        </Group>
      ) : (
        <PageHeader
          title="Exchange tokens"
          description="An application with a token can read the current value of the credentials you list, until it expires."
          action={
            <Button leftSection={<IconPlus size={16} />} onClick={() => setCreating(true)}>
              Create token
            </Button>
          }
        />
      )}

      <QueryState query={tokens}>
        {({ tokens: rows, maxHours, defaultHours }) => (
          <>
            {rows.length === 0 ? (
              <Text c="dimmed">No tokens yet.</Text>
            ) : (
              <Table.ScrollContainer minWidth={640}>
                <Table verticalSpacing="sm" highlightOnHover>
                  <Table.Thead>
                    <Table.Tr>
                      <Table.Th>Application</Table.Th>
                      <Table.Th>Credentials</Table.Th>
                      <Table.Th>Expires</Table.Th>
                      <Table.Th>Last used</Table.Th>
                      <Table.Th>Status</Table.Th>
                      <Table.Th />
                    </Table.Tr>
                  </Table.Thead>
                  <Table.Tbody>
                    {rows.map((token) => (
                      <Table.Tr key={token.id}>
                        <Table.Td>{token.application}</Table.Td>
                        <Table.Td>{token.specs.join(', ')}</Table.Td>
                        <Table.Td>{formatWhen(token.expiry)}</Table.Td>
                        <Table.Td>{formatWhen(token.lastUsedAt)}</Table.Td>
                        <Table.Td>
                          <StateBadge state={token.status} />
                        </Table.Td>
                        <Table.Td ta="right">
                          {token.active && (
                            <Button
                              size="compact-sm"
                              color="red"
                              variant="light"
                              loading={revoke.isPending && revoke.variables === token.id}
                              onClick={() =>
                                revoke.mutate(token.id, {
                                  onSuccess: () => notifications.show({ color: 'green', message: 'Token revoked.' }),
                                  onError: (error) =>
                                    notifications.show({
                                      color: 'red',
                                      title: 'Could not revoke',
                                      message: error.message,
                                    }),
                                })
                              }
                            >
                              Revoke
                            </Button>
                          )}
                        </Table.Td>
                      </Table.Tr>
                    ))}
                  </Table.Tbody>
                </Table>
              </Table.ScrollContainer>
            )}

            <FormModal opened={creating} onClose={() => setCreating(false)} title="Create a token">
              <CreateTokenForm
                maxHours={maxHours}
                defaultHours={defaultHours}
                onCancel={() => setCreating(false)}
                onCreated={(result) => {
                  setCreating(false);
                  setCreated(result);
                }}
              />
            </FormModal>
          </>
        )}
      </QueryState>

      {!embedded && !as && <CliSessionsSection />}

      <Modal opened={created !== null} onClose={() => setCreated(null)} title="Token created" centered size="lg">
        {created && (
          <Stack>
            <Text size="sm">
              Token for <strong>{created.token.application}</strong>, valid until {formatWhen(created.token.expiry)}.
            </Text>
            <SecretValue value={created.value} />
            <Alert color="yellow" title="Copy it now">
              It is not stored and cannot be shown again.
            </Alert>
            <UsageExample specNames={created.token.specs} />
            <Group justify="flex-end">
              <Button onClick={() => setCreated(null)}>Done</Button>
            </Group>
          </Stack>
        )}
      </Modal>
    </>
  );
}

function CreateTokenForm({
  maxHours,
  defaultHours,
  onCancel,
  onCreated,
}: {
  maxHours: number;
  defaultHours: number;
  onCancel: () => void;
  onCreated: (created: CreatedToken) => void;
}) {
  const { as } = useOrg();
  const specs = useChoosableSpecs();
  const create = useCreateToken(as);
  const form = useForm({
    initialValues: { application: '', specIds: [] as string[], hours: Math.min(defaultHours, maxHours) },
  });

  return (
    <QueryState query={specs}>
      {(available) =>
        available.length === 0 ? (
          <Text c="dimmed">No credential specs exist yet.</Text>
        ) : (
          <form onSubmit={form.onSubmit((values) => create.mutate(values, { onSuccess: onCreated }))}>
            <Stack>
              <TextInput
                label="Application"
                placeholder="e.g. ci-pipeline"
                required
                {...form.getInputProps('application')}
              />
              <MultiSelect
                label="Credentials it may read"
                placeholder={form.values.specIds.length === 0 ? 'Choose credentials' : undefined}
                searchable
                clearable
                data={available.map((spec) => ({ value: spec.id, label: spec.name }))}
                nothingFoundMessage="No matching credentials"
                {...form.getInputProps('specIds')}
              />
              <NumberInput
                label="Valid for (hours)"
                description={`At most ${maxHours}.`}
                min={1}
                max={maxHours}
                allowDecimal={false}
                required
                {...form.getInputProps('hours')}
              />
              <FormError error={create.error} />
            </Stack>
            <ModalActions
              submitLabel="Create token"
              loading={create.isPending}
              disabled={form.values.specIds.length === 0}
              onCancel={onCancel}
            />
          </form>
        )
      }
    </QueryState>
  );
}

/** How an application reads the credentials this token covers: one curl per spec, by the spec's key. */
function UsageExample({ specNames }: { specNames: string[] }) {
  const specs = useSpecs();
  const base = `${window.location.origin}/api/v1/credentials`;
  const keys = specNames
    .map((name) => specs.data?.find((spec) => spec.name === name)?.key)
    .filter((key): key is string => Boolean(key));
  const lines = [
    "TOKEN='<the token above>'",
    ...keys.map((key) => `curl -s -H "Authorization: Bearer $TOKEN" ${base}/${key}`),
  ];
  return (
    <Stack gap={4}>
      <Text size="sm">Read a credential from an application:</Text>
      <Code block>{lines.join('\n')}</Code>
      <Text size="xs" c="dimmed">
        The answer is JSON with the current value in <code>value</code>. <code>{base}</code> lists what the token can
        read.
      </Text>
    </Stack>
  );
}

/** The person's own CLI sessions from `credroster login`: when each ends, and ending one early. */
function CliSessionsSection() {
  const sessions = useCliSessions();
  const revoke = useRevokeCliSession();
  return (
    <Stack gap="xs" mt="xl">
      <Title order={3}>CLI sessions</Title>
      <Text size="sm" c="dimmed">
        <code>credroster login</code> signs the CLI in with your browser. A session reads only the credentials you hold,
        and ends on its own.
      </Text>
      <QueryState query={sessions}>
        {({ sessions: rows }) =>
          rows.length === 0 ? (
            <Text c="dimmed">No CLI sessions.</Text>
          ) : (
            <Table.ScrollContainer minWidth={640}>
              <Table verticalSpacing="sm" highlightOnHover>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Client</Table.Th>
                    <Table.Th>Signed in</Table.Th>
                    <Table.Th>Ends</Table.Th>
                    <Table.Th>Last used</Table.Th>
                    <Table.Th>Status</Table.Th>
                    <Table.Th />
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {rows.map((session) => (
                    <Table.Tr key={session.id}>
                      <Table.Td>{session.client}</Table.Td>
                      <Table.Td>{formatWhen(session.createdAt)}</Table.Td>
                      <Table.Td>{formatWhen(session.expiry)}</Table.Td>
                      <Table.Td>{formatWhen(session.lastUsedAt)}</Table.Td>
                      <Table.Td>
                        <StateBadge state={session.status} />
                      </Table.Td>
                      <Table.Td ta="right">
                        {session.active && (
                          <Button
                            size="compact-sm"
                            color="red"
                            variant="light"
                            loading={revoke.isPending && revoke.variables === session.id}
                            onClick={() =>
                              revoke.mutate(session.id, {
                                onSuccess: () => notifications.show({ color: 'green', message: 'Session ended.' }),
                                onError: (error) =>
                                  notifications.show({
                                    color: 'red',
                                    title: 'Could not end it',
                                    message: error.message,
                                  }),
                              })
                            }
                          >
                            End
                          </Button>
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
    </Stack>
  );
}
