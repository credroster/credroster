import { Alert, Anchor, Badge, Button, Code, Group, Paper, PasswordInput, Stack, Text, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Link } from 'react-router';
import { useLeakLookup, useRevokeCredential, useRevokeToken } from '../../api/hooks';
import type { LeakReport } from '../../api/types';
import { useOrg } from '../../app/OrgContext';
import { ConfirmModal } from '../../components/ConfirmModal';
import { Dependents } from '../../components/Dependents';
import { FormError } from '../../components/FormError';
import { PageHeader } from '../../components/PageHeader';
import { StateBadge } from '../../components/StateBadge';

/**
 * "This value leaked": paste it, see which credential or exchange token it is, whose, what reads it, and revoke it.
 * The value is sent once for the lookup and not kept, in the browser or on the server.
 */
export function LeaksPage() {
  const lookup = useLeakLookup();
  const [checked, setChecked] = useState<LeakReport | null>(null);
  const form = useForm({ initialValues: { value: '' } });

  return (
    <>
      <PageHeader
        title="Report a leak"
        description="Found a token or key where it should not be? Paste it to see whose it is, what it can do and what uses it, then revoke and replace it."
      />
      <form
        onSubmit={form.onSubmit((values) =>
          lookup.mutate(values.value, {
            onSuccess: (report) => {
              setChecked(report);
              form.reset();
            },
          }),
        )}
      >
        <Group align="flex-end" maw={640}>
          <PasswordInput
            label="Leaked value"
            description="Compared by its fingerprint; it is not stored."
            autoComplete="off"
            required
            style={{ flex: 1 }}
            {...form.getInputProps('value')}
          />
          <Button type="submit" loading={lookup.isPending}>
            Look up
          </Button>
        </Group>
        <FormError error={lookup.error} />
      </form>
      {checked && <Results report={checked} />}
    </>
  );
}

function Results({ report }: { report: LeakReport }) {
  if (report.credentials.length === 0 && !report.token) {
    return (
      <Alert mt="lg" color="gray" title="Not a value Credroster knows">
        It is not a credential stored in Credroster (now or before) nor an exchange token. Revoke it at the service it
        belongs to.
      </Alert>
    );
  }
  return (
    <Stack mt="lg">
      {report.token && <TokenMatch token={report.token} />}
      {report.credentials.map((c) => (
        <CredentialMatch key={c.credentialId} match={c} />
      ))}
    </Stack>
  );
}

type Match = LeakReport['credentials'][number];

function CredentialMatch({ match }: { match: Match }) {
  const { link } = useOrg();
  const revoke = useRevokeCredential(null);
  const [confirming, setConfirming] = useState(false);
  const [revoked, setRevoked] = useState(false);
  const live = match.revocable && !revoked;

  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label={`Credential ${match.specName}`}>
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <div>
          <Group gap="xs">
            <Title order={4}>{match.specName}</Title>
            <StateBadge state={revoked ? 'REVOKED' : match.state} />
          </Group>
          <Text size="sm">
            Belongs to <strong>{match.ownerName}</strong>
            {match.ownerEmail ? ` (${match.ownerEmail})` : ''}
            {match.ownerIdentity ? ', an identity' : ''}
            {match.ownerActive ? '' : ', deactivated'}.
          </Text>
          <Text size="xs" c="dimmed">
            {match.source}
            {match.sourceSubject ? ` · account ${match.sourceSubject}` : ''} · key <Code>{match.specKey}</Code>
          </Text>
        </div>
        {live && (
          <Button color="red" onClick={() => setConfirming(true)}>
            Revoke
          </Button>
        )}
      </Group>

      {!match.revocable && !revoked && (
        <Alert mt="md" color="gray">
          Already {match.state.toLowerCase()} in Credroster
          {match.reason ? ` (${match.reason})` : ''}. If it still works at the source, revoke it there.
        </Alert>
      )}
      {(live || revoked) && (
        <>
          <Text size="sm" fw={600} mt="md" mb={4}>
            Used by
          </Text>
          <Dependents dependents={match.dependents} />
        </>
      )}
      {revoked && (
        <Alert mt="md" color="blue" title="Next: a replacement">
          {match.ownerIdentity ? (
            <>
              <Anchor component={Link} to={link('', match.ownerId)}>
                Act as {match.ownerName}
              </Anchor>{' '}
              and add a new value for {match.specName}. The applications above pick it up once it passes its check.
            </>
          ) : (
            <>
              Ask {match.ownerName} to add a new value for {match.specName} on their Credentials page. The applications
              above pick it up once it passes its check.
            </>
          )}
        </Alert>
      )}

      <ConfirmModal
        opened={confirming}
        title="Revoke this credential?"
        confirmLabel="Revoke"
        loading={revoke.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={() =>
          revoke.mutate(match.credentialId, {
            onSuccess: () => {
              setConfirming(false);
              setRevoked(true);
              notifications.show({ color: 'green', message: 'Credential revoked.' });
            },
            onError: (e) => notifications.show({ color: 'red', title: 'Could not revoke', message: e.message }),
          })
        }
      >
        It is deleted from Credroster and, where the source allows it, revoked there. The applications reading it stop
        getting a value until a new one is added.
      </ConfirmModal>
    </Paper>
  );
}

function TokenMatch({ token }: { token: NonNullable<LeakReport['token']> }) {
  const revoke = useRevokeToken(null);
  const [confirming, setConfirming] = useState(false);
  const [revoked, setRevoked] = useState(false);
  const live = token.status === 'ACTIVE' && !revoked;
  return (
    <Paper withBorder p="lg" radius="md" component="section" aria-label="Exchange token">
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <div>
          <Group gap="xs">
            <Title order={4}>Exchange token for {token.application}</Title>
            <Badge variant="light" color={live ? 'red' : 'gray'} tt="none">
              {revoked ? 'revoked' : token.status.toLowerCase()}
            </Badge>
          </Group>
          <Text size="sm">
            Created by <strong>{token.ownerName}</strong>. Anyone holding it can read the credentials it covers.
          </Text>
        </div>
        {live && (
          <Button color="red" onClick={() => setConfirming(true)}>
            Revoke token
          </Button>
        )}
      </Group>
      {revoked && (
        <Alert mt="md" color="blue" title="Next: a new token">
          {token.ownerName} creates a new exchange token for {token.application} on their Exchange tokens page.
        </Alert>
      )}
      <ConfirmModal
        opened={confirming}
        title="Revoke this exchange token?"
        confirmLabel="Revoke token"
        loading={revoke.isPending}
        onClose={() => setConfirming(false)}
        onConfirm={() =>
          revoke.mutate(token.tokenId, {
            onSuccess: () => {
              setConfirming(false);
              setRevoked(true);
              notifications.show({ color: 'green', message: 'Exchange token revoked.' });
            },
            onError: (e) => notifications.show({ color: 'red', title: 'Could not revoke', message: e.message }),
          })
        }
      >
        {token.application} stops being able to read credentials with it.
      </ConfirmModal>
    </Paper>
  );
}
