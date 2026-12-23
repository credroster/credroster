import {
  Accordion,
  Alert,
  Anchor,
  Badge,
  Button,
  Group,
  List,
  PasswordInput,
  Select,
  Stack,
  Table,
  Text,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconPlus } from '@tabler/icons-react';
import { useEffect, useState } from 'react';
import {
  useConfirmDestination,
  useCredentialUsage,
  useCredentials,
  useGuide,
  useRecheckCredential,
  useRevealCredential,
  useRevokeCredential,
  useChoosableSpecs,
  useSubmitCredential,
} from '../api/hooks';
import type { Credential, Dependent } from '../api/types';
import { activeApplications, Dependents } from '../components/Dependents';
import { useOrg } from '../app/OrgContext';
import { ConfirmModal } from '../components/ConfirmModal';
import { FormError } from '../components/FormError';
import { FormModal } from '../components/FormModal';
import { ModalActions } from '../components/ModalActions';
import { MyAccessReview } from '../components/MyAccessReview';
import { PageHeader } from '../components/PageHeader';
import { QueryState } from '../components/QueryState';
import { SecretValue } from '../components/SecretValue';
import { StateBadge } from '../components/StateBadge';
import { formatWhen } from '../lib/format';

/** What revoking a value at the source did, in words. */
const PROVIDER_REVOCATION: Record<NonNullable<Credential['sourceRevocation']>, string> = {
  REVOKED: 'Also revoked at the source.',
  REQUESTED: 'Revocation requested at the source; the next check confirms it.',
  FAILED: 'Revoking it at the source failed: revoke it there yourself.',
  UNSUPPORTED: 'The source cannot be asked to revoke it: revoke it there yourself.',
};

/** How long a revealed value stays on screen. */
const REVEAL_SECONDS = 30;

/** One credential: a person's values for one spec, newest first. */
interface CredentialGroup {
  specId: string;
  specName: string;
  source: string;
  values: Credential[];
  /** The value applications get: the newest one that passed. Null when none has passed (yet). */
  current: Credential | null;
}

function groupBySpec(rows: Credential[]): CredentialGroup[] {
  const bySpec = new Map<string, Credential[]>();
  for (const row of rows) {
    bySpec.set(row.specId, [...(bySpec.get(row.specId) ?? []), row]);
  }
  return [...bySpec.entries()]
    .map(([specId, values]) => {
      const sorted = [...values].sort((a, b) => b.createdAt.localeCompare(a.createdAt));
      const first = sorted[0]!;
      return {
        specId,
        specName: first.specName,
        source: first.source,
        values: sorted,
        current: sorted.find((v) => v.state === 'ACTIVE' || v.state === 'DEGRADED') ?? null,
      };
    })
    .sort((a, b) => a.specName.localeCompare(b.specName));
}

/**
 * The credentials of the person, of the identity an admin is acting as, or of a team. {@code embedded} drops the page
 * title. A team's members see its values read-only: only its team admins (and admins) add, rotate and revoke them.
 */
export function CredentialsPage({ embedded = false }: { embedded?: boolean }) {
  const { as, canManage = true } = useOrg();
  const query = useCredentials(as);
  // The identity page (embedded) hides per-credential usage, so there is no need to fetch it there.
  const usage = useCredentialUsage(as, !embedded);
  const dependentsOf = (specId: string) => usage.data?.find((u) => u.specId === specId)?.dependents ?? [];
  // Which spec the add form is for: '' for the top-right button (choose a spec), a spec id for "Add new value".
  const [adding, setAdding] = useState<string | null>(null);

  return (
    <>
      {embedded ? (
        canManage && (
          <Group justify="flex-end" mb="md">
            <Button leftSection={<IconPlus size={16} />} onClick={() => setAdding('')}>
              Add credential
            </Button>
          </Group>
        )
      ) : (
        <PageHeader
          title="Credentials"
          action={
            canManage && (
              <Button leftSection={<IconPlus size={16} />} onClick={() => setAdding('')}>
                Add credential
              </Button>
            )
          }
        />
      )}
      {!embedded && !as && <MyAccessReview />}
      <QueryState query={query}>
        {(rows) =>
          rows.length === 0 ? (
            <Text c="dimmed">No credentials yet.</Text>
          ) : (
            <Accordion multiple variant="separated" chevronPosition="left">
              {groupBySpec(rows).map((group) => (
                <CredentialItem
                  key={group.specId}
                  group={group}
                  dependents={dependentsOf(group.specId)}
                  // On an identity's page the readers all act as the identity and are listed under Access, so the
                  // per-credential "Used by" would only repeat that; show it on the person's own credentials page.
                  showUsage={!embedded}
                  canManage={canManage}
                  onAddValue={() => setAdding(group.specId)}
                />
              ))}
            </Accordion>
          )
        }
      </QueryState>

      <FormModal
        opened={adding !== null}
        onClose={() => setAdding(null)}
        title={adding ? 'Add a new value' : 'Add a credential'}
        size="lg"
      >
        <AddCredentialForm presetSpecId={adding || null} onDone={() => setAdding(null)} />
      </FormModal>
    </>
  );
}

/** The summary row shows the current value; opening it lists every value and offers a new one. */
function CredentialItem({
  group,
  dependents,
  showUsage,
  canManage,
  onAddValue,
}: {
  group: CredentialGroup;
  dependents: Dependent[];
  showUsage: boolean;
  canManage: boolean;
  onAddValue: () => void;
}) {
  const shown = group.current ?? group.values[0]!;
  const usedBy = activeApplications(dependents);
  const checking = group.values.some((v) => v.pending && (!group.current || v.createdAt > group.current.createdAt));

  return (
    <Accordion.Item value={group.specId}>
      <Accordion.Control aria-label={group.specName}>
        <Group justify="space-between" wrap="nowrap" pr="sm">
          <div>
            <Text fw={600}>{group.specName}</Text>
            <Text size="xs" c="dimmed">
              {group.source}
              {shown.sourceSubject ? ` · account ${shown.sourceSubject}` : ''}
              {shown.expiry ? ` · expires ${formatWhen(shown.expiry)}` : ''}
            </Text>
          </div>
          <Stack gap={2} align="flex-end">
            <Group gap="xs" wrap="nowrap">
              {showUsage && usedBy.length > 0 && (
                <Badge variant="light" color="gray" tt="none" title={usedBy.join(', ')}>
                  used by {usedBy.length} {usedBy.length === 1 ? 'application' : 'applications'}
                </Badge>
              )}
              {shown.destinationHeld && (
                <Badge variant="light" color="yellow" tt="none" title="Its source's address changed">
                  address changed
                </Badge>
              )}
              {group.current?.flaggedIn && (
                <Badge variant="light" color="orange" tt="none" title="Nobody answered for it in this access review">
                  flagged in {group.current.flaggedIn}
                </Badge>
              )}
              {checking && group.current && (
                <Badge variant="light" color="blue" tt="none">
                  new value being checked
                </Badge>
              )}
              {shown.checking && !shown.pending && (
                <Badge variant="light" color="blue" tt="none">
                  checking with the source
                </Badge>
              )}
              <StateBadge state={shown.state} />
            </Group>
            {shown.lastValidatedAt && (
              <Text size="xs" c="dimmed">
                checked {formatWhen(shown.lastValidatedAt)}
              </Text>
            )}
          </Stack>
        </Group>
      </Accordion.Control>
      <Accordion.Panel>
        {shown.destinationHeld && <HeldAddress credential={shown} />}
        <Group justify="space-between" mb="xs">
          <Text size="sm" c="dimmed">
            {group.current
              ? 'Applications get the current value. A new value replaces it once it passes its check.'
              : 'No value has passed its check yet.'}
          </Text>
          {canManage && (
            <Button size="compact-sm" variant="default" leftSection={<IconPlus size={14} />} onClick={onAddValue}>
              Add new value
            </Button>
          )}
        </Group>
        {showUsage && (
          <>
            <Text size="sm" fw={600} mt="md" mb={4}>
              Used by
            </Text>
            <Dependents dependents={dependents} />
          </>
        )}
        <Text size="sm" fw={600} mt="md" mb={4}>
          Values
        </Text>
        <Table.ScrollContainer minWidth={640}>
          <Table verticalSpacing="xs">
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Value</Table.Th>
                <Table.Th>State</Table.Th>
                <Table.Th>Verification</Table.Th>
                <Table.Th>Last validated</Table.Th>
                <Table.Th>Expires</Table.Th>
                <Table.Th />
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {group.values.map((value) => (
                <ValueRow key={value.id} value={value} current={value.id === group.current?.id} canManage={canManage} />
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      </Accordion.Panel>
    </Accordion.Item>
  );
}

function ValueRow({
  value: credential,
  current,
  canManage,
}: {
  value: Credential;
  current: boolean;
  canManage: boolean;
}) {
  const { as } = useOrg();
  const reveal = useRevealCredential();
  const revoke = useRevokeCredential(as);
  const recheck = useRecheckCredential(as);
  const [value, setValue] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);

  // A revealed secret hides itself.
  useEffect(() => {
    if (value === null) return;
    const timer = window.setTimeout(() => setValue(null), REVEAL_SECONDS * 1000);
    return () => window.clearTimeout(timer);
  }, [value]);

  return (
    <Table.Tr>
      <Table.Td>
        <Group gap="xs" wrap="nowrap">
          <Text size="sm">Added {formatWhen(credential.createdAt)}</Text>
          {current && (
            <Badge size="sm" variant="light" tt="none">
              current
            </Badge>
          )}
        </Group>
        {credential.sourceSubject && (
          <Text size="xs" c="dimmed">
            account {credential.sourceSubject}
          </Text>
        )}
        {value !== null && (
          <div style={{ marginTop: 8, maxWidth: 360 }}>
            <SecretValue value={value} />
            <Anchor component="button" type="button" size="xs" onClick={() => setValue(null)}>
              Hide
            </Anchor>
          </div>
        )}
      </Table.Td>
      <Table.Td>
        <StateBadge state={credential.state} />
        {credential.reason && (
          <Text size="xs" c="dimmed" mt={4}>
            {credential.reason}
          </Text>
        )}
        {credential.state === 'REVOKED' && credential.sourceRevocation && (
          <Text size="xs" c={credential.sourceRevocation === 'FAILED' ? 'red' : 'dimmed'} mt={2}>
            {PROVIDER_REVOCATION[credential.sourceRevocation]}
          </Text>
        )}
      </Table.Td>
      <Table.Td>
        <Text size="sm">{credential.verification ?? ''}</Text>
      </Table.Td>
      <Table.Td>
        <Text size="sm">{formatWhen(credential.lastValidatedAt)}</Text>
      </Table.Td>
      <Table.Td>
        <Text size="sm">{formatWhen(credential.expiry)}</Text>
      </Table.Td>
      <Table.Td>
        <Group gap="xs" justify="flex-end" wrap="nowrap">
          {credential.recheckable && canManage && !credential.pending && (
            <Button
              size="compact-sm"
              variant="default"
              title="Ask the source again now, for example after fixing its scopes there"
              loading={recheck.isPending || credential.checking}
              onClick={() =>
                recheck.mutate(credential.id, {
                  onSuccess: () =>
                    notifications.show({ message: 'Checking it with the source. This takes a few seconds.' }),
                  onError: (error) =>
                    notifications.show({ color: 'red', title: 'Could not check it', message: error.message }),
                })
              }
            >
              Check again
            </Button>
          )}
          {credential.revealable && (
            <Button
              size="compact-sm"
              variant="default"
              loading={reveal.isPending}
              onClick={() =>
                reveal.mutate(credential.id, {
                  onSuccess: (result) => setValue(result.value),
                  onError: (error) =>
                    notifications.show({ color: 'red', title: 'Could not reveal', message: error.message }),
                })
              }
            >
              Reveal
            </Button>
          )}
          {credential.revocable && canManage && (
            <Button size="compact-sm" color="red" variant="light" onClick={() => setConfirming(true)}>
              Revoke
            </Button>
          )}
        </Group>
        <ConfirmModal
          opened={confirming}
          title="Revoke this value?"
          confirmLabel="Revoke"
          loading={revoke.isPending}
          onClose={() => setConfirming(false)}
          onConfirm={() =>
            revoke.mutate(credential.id, {
              onSuccess: () => {
                setConfirming(false);
                setValue(null);
                notifications.show({ color: 'green', message: 'Value revoked.' });
              },
              onError: (error) =>
                notifications.show({ color: 'red', title: 'Could not revoke', message: error.message }),
            })
          }
        >
          {current
            ? 'It will be deleted from Credroster and applications will stop receiving it. Where the source allows it, it is revoked there too.'
            : 'It will be deleted from Credroster.'}
        </ConfirmModal>
      </Table.Td>
    </Table.Tr>
  );
}

/**
 * Choose a spec, follow the source's guide, then paste the value. With a preset spec (Add new value), the spec is
 * fixed and its guide is shown straight away.
 */
function AddCredentialForm({ presetSpecId, onDone }: { presetSpecId: string | null; onDone: () => void }) {
  const { as } = useOrg();
  const specs = useChoosableSpecs();
  const [specId, setSpecId] = useState<string | null>(presetSpecId);
  const guide = useGuide(specId);
  const submit = useSubmitCredential(as);
  const form = useForm({ initialValues: { value: '' } });

  return (
    <QueryState query={specs}>
      {(rows) =>
        rows.length === 0 ? (
          <Text c="dimmed">No credential specs exist yet. An admin has to define one first.</Text>
        ) : (
          <form
            onSubmit={form.onSubmit((values) => {
              if (!specId) return;
              submit.mutate(
                { specId, value: values.value },
                {
                  onSuccess: () => {
                    notifications.show({
                      color: 'blue',
                      message: presetSpecId
                        ? 'Submitted. It replaces the current value once it passes its check.'
                        : 'Submitted. Credroster is validating it.',
                    });
                    onDone();
                  },
                },
              );
            })}
          >
            <Stack>
              {presetSpecId ? (
                <Text fw={600}>{rows.find((spec) => spec.id === presetSpecId)?.name ?? ''}</Text>
              ) : (
                <Select
                  label="Credential"
                  placeholder="Choose what to add"
                  data={rows.map((spec) => ({ value: spec.id, label: spec.name }))}
                  value={specId}
                  onChange={setSpecId}
                  allowDeselect={false}
                  required
                />
              )}
              {specId && guide.isPending && <Text c="dimmed">Loading…</Text>}
              {specId && guide.isError && <FormError error={guide.error} />}
              {specId && guide.data && (
                <>
                  {guide.data.spec.description && <Text c="dimmed">{guide.data.spec.description}</Text>}
                  {guide.data.spec.scopes.length > 0 && (
                    <Text size="sm">
                      Required scopes: <code>{guide.data.spec.scopes.join(', ')}</code>
                    </Text>
                  )}
                  {guide.data.spec.allowUnverified && (
                    <Text size="sm" c="dimmed">
                      This source cannot confirm what the credential can do, so it will be recorded as attested by you.
                    </Text>
                  )}
                  <List type="ordered" spacing="xs">
                    {guide.data.steps.map((step, index) => (
                      <List.Item key={index}>
                        {step.kind === 'link' && step.url ? (
                          <Anchor href={step.url} target="_blank" rel="noopener noreferrer">
                            {step.text}
                          </Anchor>
                        ) : (
                          step.text
                        )}
                      </List.Item>
                    ))}
                  </List>
                  <PasswordInput
                    label="Credential value"
                    autoComplete="off"
                    description={
                      presetSpecId
                        ? 'It is checked with the source first. The current value keeps working until this one passes.'
                        : "It is checked with the source in the background and stored in your organization's secret store."
                    }
                    required
                    {...form.getInputProps('value')}
                  />
                </>
              )}
              <FormError error={submit.error} />
            </Stack>
            <ModalActions
              submitLabel="Submit"
              loading={submit.isPending}
              disabled={!specId || !guide.data}
              onCancel={onDone}
            />
          </form>
        )
      }
    </QueryState>
  );
}

/**
 * The source this credential belongs to now points somewhere else, so Credroster holds its value back. Only the owner (or
 * an admin, for an identity) can agree to send it there: an admin who changed the address cannot.
 */
function HeldAddress({ credential }: { credential: Credential }) {
  const { as, canManage = true } = useOrg();
  const confirm = useConfirmDestination(as);
  const [asking, setAsking] = useState(false);
  const where = credential.destinationHosts.length
    ? credential.destinationHosts.join(', ')
    : "the source's built-in address";
  return (
    <Alert color="yellow" title="Its source's address changed" mb="md">
      <Text size="sm">
        An admin changed where Credroster checks this credential: it now goes to <strong>{where}</strong>. Credroster
        does not send your value there until you confirm. Applications still read it in the meantime.
      </Text>
      <Text size="sm" mt={4}>
        Confirm only if you expected this change. If you did not, ask your admins first: whoever controls that address
        receives the value.
      </Text>
      {canManage ? (
        <Button size="compact-sm" mt="sm" onClick={() => setAsking(true)}>
          Confirm the new address
        </Button>
      ) : (
        <Text size="sm" mt={4} c="dimmed">
          One of the team&apos;s admins confirms it.
        </Text>
      )}
      <ConfirmModal
        opened={asking}
        title={`Send it to ${where}?`}
        confirmLabel="Confirm"
        loading={confirm.isPending}
        onClose={() => setAsking(false)}
        onConfirm={() =>
          confirm.mutate(credential.id, {
            onSuccess: () => {
              setAsking(false);
              notifications.show({
                color: 'green',
                message: 'Confirmed. Credroster checks it at the new address now.',
              });
            },
            onError: (error) =>
              notifications.show({ color: 'red', title: 'Could not confirm', message: error.message }),
          })
        }
      >
        Credroster will check this credential at {where} from now on, and revoke it there when it is replaced or
        revoked.
      </ConfirmModal>
    </Alert>
  );
}
