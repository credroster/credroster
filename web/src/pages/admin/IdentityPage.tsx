import {
  Alert,
  Badge,
  Button,
  Code,
  CopyButton,
  Group,
  Stack,
  Table,
  Tabs,
  Text,
  TextInput,
  Title,
  Tooltip,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconPlus } from '@tabler/icons-react';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import {
  useDeleteWorkload,
  useIdentity,
  useIssuers,
  useRenameIdentity,
  useSetUserStatus,
  useSpecs,
  useWorkloads,
} from '../../api/hooks';
import type { Identity, TrustPolicy } from '../../api/types';
import { OrgStateContext, useOrg } from '../../app/OrgContext';
import { ConfirmModal } from '../../components/ConfirmModal';
import { FormError } from '../../components/FormError';
import { FormModal } from '../../components/FormModal';
import { ModalActions } from '../../components/ModalActions';
import { QueryState } from '../../components/QueryState';
import { StateBadge } from '../../components/StateBadge';
import { TrustPolicyForm } from '../../components/TrustPolicyForm';
import { FAMILY_LABELS, familyFromIssuer, familyFromPolicy, snippet } from '../../lib/trust';
import { settingsToText } from '../../lib/format';
import { CredentialsPage } from '../CredentialsPage';
import { TokensPage } from '../TokensPage';

/**
 * One identity: what it holds, who and what can authenticate as it, and what depends on it. The tabs reuse the pages for a
 * person's credentials and tokens, acting as the identity.
 */
export function IdentityPage() {
  const { id = '' } = useParams();
  const identity = useIdentity(id);
  const org = useOrg();
  const { link } = org;

  return (
    <QueryState query={identity}>
      {(i) => (
        // Everything inside acts as the identity: the credential and token pages read `as` from here.
        <OrgStateContext.Provider value={{ ...org, as: i.id }}>
          <Stack gap="lg">
            <Header identity={i} />
            {i.warnings.map((w) => (
              <Alert key={`${w.code}-${w.policyId}-${w.specId}`} color="yellow" title="Needs attention">
                {w.message}
              </Alert>
            ))}
            <Tabs defaultValue="credentials" keepMounted={false}>
              <Tabs.List mb="md">
                <Tabs.Tab value="credentials">
                  Credentials{' '}
                  <Badge size="xs" variant="light" ml={4}>
                    {i.credentials}
                  </Badge>
                </Tabs.Tab>
                <Tabs.Tab value="policies">
                  Trust policies{' '}
                  <Badge size="xs" variant="light" ml={4}>
                    {i.trustPolicies}
                  </Badge>
                </Tabs.Tab>
                <Tabs.Tab value="tokens">
                  Exchange tokens{' '}
                  <Badge size="xs" variant="light" ml={4}>
                    {i.activeTokens}
                  </Badge>
                </Tabs.Tab>
              </Tabs.List>
              <Tabs.Panel value="credentials">
                <CredentialsPage embedded />
              </Tabs.Panel>
              <Tabs.Panel value="policies">
                <TrustPolicies identity={i} />
              </Tabs.Panel>
              <Tabs.Panel value="tokens">
                <TokensPage embedded />
              </Tabs.Panel>
            </Tabs>
            <Text size="sm">
              <Link to={link('/admin/identities', null)}>All identities</Link>
            </Text>
          </Stack>
        </OrgStateContext.Provider>
      )}
    </QueryState>
  );
}

function Header({ identity }: { identity: Identity }) {
  const setStatus = useSetUserStatus();
  const [renaming, setRenaming] = useState(false);
  const [confirming, setConfirming] = useState(false);
  return (
    <>
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <div>
          <Group gap="sm">
            <Title order={2}>{identity.name}</Title>
            <StateBadge state={identity.active ? 'ACTIVE' : 'DEACTIVATED'} />
          </Group>
          <Text size="sm" c="dimmed" mt={4}>
            An identity: it owns its credentials, and the trust policies and exchange tokens listed below can act as it.
            It can be deactivated but not deleted, so the audit trail always has it.
          </Text>
        </div>
        <Group gap="xs" wrap="nowrap">
          <Button variant="default" onClick={() => setRenaming(true)}>
            Rename
          </Button>
          {identity.active ? (
            <Button variant="default" color="red" onClick={() => setConfirming(true)}>
              Deactivate
            </Button>
          ) : (
            <Button
              loading={setStatus.isPending}
              onClick={() =>
                setStatus.mutate(
                  { id: identity.id, status: 'ACTIVE' },
                  {
                    onError: (e) =>
                      notifications.show({ color: 'red', title: 'Could not reactivate', message: e.message }),
                  },
                )
              }
            >
              Reactivate
            </Button>
          )}
        </Group>
      </Group>
      <FormModal opened={renaming} onClose={() => setRenaming(false)} title="Rename identity">
        {renaming && <RenameForm identity={identity} onDone={() => setRenaming(false)} />}
      </FormModal>
      <ConfirmModal
        opened={confirming}
        title="Deactivate identity"
        confirmLabel="Deactivate"
        loading={setStatus.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={() =>
          setStatus.mutate(
            { id: identity.id, status: 'DEACTIVATED' },
            {
              onSuccess: () => {
                notifications.show({ color: 'green', message: `${identity.name} deactivated.` });
                setConfirming(false);
              },
            },
          )
        }
      >
        Every read by a workload or an exchange token acting as {identity.name} is refused until you reactivate it. Its
        credentials stay.
      </ConfirmModal>
    </>
  );
}

function RenameForm({ identity, onDone }: { identity: Identity; onDone: () => void }) {
  const rename = useRenameIdentity();
  const form = useForm({ initialValues: { name: identity.name } });
  return (
    <form
      onSubmit={form.onSubmit((values) =>
        rename.mutate(
          { id: identity.id, name: values.name },
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: 'Identity renamed.' });
              onDone();
            },
          },
        ),
      )}
    >
      <Stack>
        <TextInput label="Name" required data-autofocus {...form.getInputProps('name')} />
        <FormError error={rename.error} />
      </Stack>
      <ModalActions submitLabel="Rename" loading={rename.isPending} onCancel={onDone} />
    </form>
  );
}

/** The trust policies that let workloads (CI jobs, pods, agents) read credentials as the identity with their platform token. */
function TrustPolicies({ identity }: { identity: Identity }) {
  const policies = useWorkloads();
  const specs = useSpecs();
  const issuers = useIssuers();
  const remove = useDeleteWorkload();
  const [editing, setEditing] = useState<TrustPolicy | 'new' | null>(null);
  const [deleting, setDeleting] = useState<TrustPolicy | null>(null);
  const [showing, setShowing] = useState<TrustPolicy | null>(null);
  const specName = (specId: string) => specs.data?.find((s) => s.id === specId)?.name ?? specId;
  // The configured issuer's name when the policy's issuer matches one, else a label for the kind of issuer it is.
  const issuerName = (url: string) =>
    issuers.data?.find((i) => i.url === url)?.name ?? FAMILY_LABELS[familyFromIssuer(url)];

  return (
    <Stack>
      <Group justify="space-between" align="flex-start" mb="md">
        <Text size="sm" c="dimmed" maw={640}>
          CI jobs, pods and agents that present their platform&apos;s own token read credentials as {identity.name},
          with no stored secret. The token is checked on every read.
        </Text>
        <Button leftSection={<IconPlus size={16} />} onClick={() => setEditing('new')}>
          Add trust policy
        </Button>
      </Group>
      <QueryState query={policies}>
        {(all) => {
          const rows = all.filter((p) => p.userId === identity.id);
          return rows.length === 0 ? (
            <Text c="dimmed">No trust policies yet.</Text>
          ) : (
            <Table.ScrollContainer minWidth={720}>
              <Table verticalSpacing="sm" highlightOnHover>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Name</Table.Th>
                    <Table.Th>Issuer</Table.Th>
                    <Table.Th>Required claims</Table.Th>
                    <Table.Th>May read</Table.Th>
                    <Table.Th>Max token age</Table.Th>
                    <Table.Th>Status</Table.Th>
                    <Table.Th />
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {rows.map((p) => (
                    <Table.Tr key={p.id}>
                      <Table.Td>
                        <Group gap={6} wrap="nowrap">
                          <Text fw={600}>{p.name}</Text>
                          {p.overlaps && p.overlaps.length > 0 && (
                            <Tooltip
                              multiline
                              maw={280}
                              label={`A token could also match ${p.overlaps.join(', ')} at the same time; such a request gets a 409 unless it passes ?policy=${p.name}.`}
                            >
                              <Badge size="xs" color="yellow" variant="light" style={{ cursor: 'help' }}>
                                Overlaps
                              </Badge>
                            </Tooltip>
                          )}
                        </Group>
                      </Table.Td>
                      <Table.Td>
                        {issuerName(p.issuer)}
                        <Text size="xs" c="dimmed" style={{ wordBreak: 'break-all' }}>
                          {p.issuer}
                        </Text>
                      </Table.Td>
                      <Table.Td>
                        <Text
                          size="sm"
                          style={{ whiteSpace: 'pre-line', fontFamily: 'var(--mantine-font-family-monospace)' }}
                        >
                          {settingsToText(p.claims)}
                        </Text>
                      </Table.Td>
                      <Table.Td>{p.specIds.map(specName).join(', ')}</Table.Td>
                      <Table.Td>{p.maxTokenAgeMinutes ? `${p.maxTokenAgeMinutes} min` : 'No limit'}</Table.Td>
                      <Table.Td>
                        <StateBadge state={p.enabled ? 'ACTIVE' : 'DISABLED'} />
                      </Table.Td>
                      <Table.Td>
                        <Group gap="xs" justify="flex-end" wrap="nowrap">
                          <Button
                            size="compact-sm"
                            variant="light"
                            onClick={() => setShowing(p)}
                            aria-label={`Setup for ${p.name}`}
                          >
                            {['github', 'github-enterprise', 'forgejo', 'gitea'].includes(
                              familyFromPolicy(p.issuer, p.claims),
                            )
                              ? 'Workflow snippet'
                              : 'Setup snippet'}
                          </Button>
                          <Button
                            size="compact-sm"
                            variant="default"
                            onClick={() => setEditing(p)}
                            aria-label={`Edit ${p.name}`}
                          >
                            Edit
                          </Button>
                          <Button
                            size="compact-sm"
                            variant="subtle"
                            color="red"
                            onClick={() => setDeleting(p)}
                            aria-label={`Delete ${p.name}`}
                          >
                            Delete
                          </Button>
                        </Group>
                      </Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          );
        }}
      </QueryState>

      <FormModal
        opened={showing !== null}
        onClose={() => setShowing(null)}
        title={showing ? `Use ${showing.name}` : ''}
        size="lg"
      >
        {showing && <PolicySnippets policy={showing} specs={specs.data ?? []} />}
      </FormModal>

      <FormModal
        opened={editing !== null}
        onClose={() => setEditing(null)}
        title={editing === 'new' ? 'Add a trust policy' : 'Edit trust policy'}
        size="lg"
      >
        {editing && (
          <TrustPolicyForm
            policy={editing === 'new' ? null : editing}
            identityId={identity.id}
            onDone={() => setEditing(null)}
          />
        )}
      </FormModal>
      <ConfirmModal
        opened={deleting !== null}
        title="Delete trust policy"
        confirmLabel="Delete policy"
        loading={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() =>
          deleting &&
          remove.mutate(deleting.id, {
            onSuccess: () => {
              notifications.show({ color: 'green', message: `${deleting.name} deleted.` });
              setDeleting(null);
            },
          })
        }
      >
        Workloads using {deleting?.name} can no longer read credentials.
      </ConfirmModal>
    </Stack>
  );
}

/** The configuration a workload needs to read what a trust policy allows: the same snippet shown when it was created. */
function PolicySnippets({ policy, specs }: { policy: TrustPolicy; specs: { id: string; key: string }[] }) {
  const family = familyFromPolicy(policy.issuer, policy.claims);
  const keys = policy.specIds.map((id) => specs.find((s) => s.id === id)?.key ?? '<spec-key>');
  return (
    <Stack mt="md">
      {keys.map((key) => {
        // The audience is what the workload requests; the credential is still read from Credroster's own address.
        const code = snippet(family, policy.audience, window.location.origin, key);
        return (
          <div key={key}>
            <Group justify="space-between" mb={4}>
              <Text size="sm" fw={600}>
                {code.title} ({key})
              </Text>
              <CopyButton value={code.code}>
                {({ copied, copy }) => (
                  <Button size="compact-sm" variant="default" onClick={copy}>
                    {copied ? 'Copied' : 'Copy'}
                  </Button>
                )}
              </CopyButton>
            </Group>
            <Code block aria-label={`Snippet for ${key}`}>
              {code.code}
            </Code>
          </div>
        );
      })}
    </Stack>
  );
}
