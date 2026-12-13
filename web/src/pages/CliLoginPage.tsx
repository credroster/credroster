import { Alert, Button, Card, Group, Stack, Text, Title } from '@mantine/core';
import { IconTerminal2 } from '@tabler/icons-react';
import { useState } from 'react';
import { useSearchParams } from 'react-router';
import { useAuthorizeCli, useCliSessions } from '../api/hooks';
import { useOrg } from '../app/OrgContext';
import { FormError } from '../components/FormError';
import { SecretValue } from '../components/SecretValue';

/** An S256 PKCE challenge: 43 base64url characters. */
const CHALLENGE = /^[A-Za-z0-9_-]{43}$/;

/** Where the CLI listens for the code: always this machine's loopback address, never a host taken from the link. */
export function loopbackCallback(port: string, answer: Record<string, string>): string | null {
  const n = Number(port);
  if (!/^\d+$/.test(port) || n < 1024 || n > 65535) return null;
  return `http://127.0.0.1:${n}/callback?${new URLSearchParams(answer).toString()}`;
}

/**
 * Where `credroster login` sends the person: approve the CLI, which then gets a session that reads the person's own
 * credentials. With a port the code goes straight back to the CLI on this machine; without one (--no-browser, SSH) it
 * is shown to paste into the terminal.
 */
export function CliLoginPage() {
  const { ctx } = useOrg();
  const [params] = useSearchParams();
  const challenge = params.get('challenge') ?? '';
  const client = (params.get('client') ?? '').slice(0, 100) || 'credroster CLI';
  const port = params.get('port');
  const state = params.get('state') ?? '';
  const sessions = useCliSessions();
  const authorize = useAuthorizeCli();
  const [done, setDone] = useState<'approved' | 'cancelled' | null>(null);
  const [code, setCode] = useState<string | null>(null);

  const valid =
    CHALLENGE.test(challenge) && (port === null || (state !== '' && loopbackCallback(port, { state }) !== null));
  const hours = sessions.data?.hours;

  const approve = () =>
    authorize.mutate(
      { challenge, client },
      {
        onSuccess: ({ code: issued }) => {
          setDone('approved');
          if (port !== null) {
            const target = loopbackCallback(port, { code: issued, state });
            if (target) window.location.assign(target);
          } else {
            setCode(issued);
          }
        },
      },
    );

  const cancel = () => {
    setDone('cancelled');
    if (port !== null) {
      const target = loopbackCallback(port, { error: 'denied', state });
      if (target) window.location.assign(target);
    }
  };

  return (
    <Stack maw={560} mx="auto" mt="xl">
      <Group gap="sm">
        <IconTerminal2 size={28} />
        <Title order={2}>Sign in the credroster CLI</Title>
      </Group>

      {!valid ? (
        <Alert color="red" title="This link is incomplete">
          Run <code>credroster login</code> again and use the link it opens or prints.
        </Alert>
      ) : done === 'cancelled' ? (
        <Alert color="gray" title="Cancelled">
          The CLI was not signed in. You can close this tab.
        </Alert>
      ) : done === 'approved' && code ? (
        <Stack>
          <Text>
            Paste this code into the terminal where you ran <code>credroster login</code>:
          </Text>
          <SecretValue value={code} />
          <Alert color="red" title="Never send this code to anyone">
            Paste it only into your own terminal. Whoever has it can read your credentials. Nobody from IT or security
            will ever ask you for it.
          </Alert>
          <Text size="sm" c="dimmed">
            It works once, within five minutes, and only for the CLI that showed you this link.
          </Text>
        </Stack>
      ) : done === 'approved' ? (
        <Alert color="green" title="Signed in">
          Return to your terminal. You can close this tab.
        </Alert>
      ) : (
        <Card withBorder padding="lg">
          <Stack>
            <Text>
              A command-line client wants to read your credentials in <strong>{ctx.orgName}</strong> as{' '}
              <strong>{ctx.userName}</strong>
              {hours ? `, for ${hours} ${hours === 1 ? 'hour' : 'hours'}` : ''}.
            </Text>
            {/* The name comes from the link, so anyone can choose it: show it as a claim, never as who is asking. */}
            <Text size="sm" c="dimmed">
              It calls itself: {client}
            </Text>
            <Text size="sm" c="dimmed">
              It reads only credentials you hold yourself. You can end it from the Exchange tokens page or with{' '}
              <code>credroster logout</code>.
            </Text>
            <Alert color="yellow">
              Approve only if you just ran <code>credroster login</code> yourself. Anyone holding this session can read
              your credentials until it ends.
            </Alert>
            <FormError error={authorize.error} />
            <Group justify="flex-end">
              <Button variant="default" onClick={cancel} disabled={authorize.isPending}>
                Cancel
              </Button>
              <Button onClick={approve} loading={authorize.isPending}>
                Approve
              </Button>
            </Group>
          </Stack>
        </Card>
      )}
    </Stack>
  );
}
