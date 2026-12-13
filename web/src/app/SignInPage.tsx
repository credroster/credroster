import { Box, Button, Center, Paper, Stack, Text, ThemeIcon, Title } from '@mantine/core';
import { IconArrowRight, IconShieldLock } from '@tabler/icons-react';
import { goSignIn } from '../lib/session';

/**
 * What someone who is not signed in sees, on any page: the first visit, a private window, or after logging out. It
 * makes no claim about why (they may never have signed in), and sends them to the identity provider, returning them to
 * the page they asked for afterwards (see {@link goSignIn}). A session that ended while in use gets the "session
 * expired" prompt instead (SessionExpiredModal).
 */
export function SignInPage() {
  return (
    <Box
      mih="100vh"
      style={{
        background:
          'radial-gradient(ellipse 80% 60% at 50% 0%, light-dark(var(--mantine-color-teal-0), ' +
          'rgba(20, 184, 166, 0.10)), transparent 70%), ' +
          'light-dark(var(--mantine-color-gray-0), var(--mantine-color-dark-8))',
      }}
    >
      <Center mih="100vh" p="md">
        <Stack w="100%" maw={400} gap="lg">
          <Paper p="xl" radius="md">
            <Stack gap="lg">
              <ThemeIcon size={48} radius="md" variant="light" aria-hidden>
                <IconShieldLock size={28} stroke={1.6} />
              </ThemeIcon>
              <Stack gap={6}>
                <Title order={2}>Credroster</Title>
                <Text c="dimmed">
                  The credentials your applications and workloads use, checked against what they may do and kept in one
                  place.
                </Text>
              </Stack>
              <Button
                component="a"
                // A real link, so it works however it is opened; a click keeps the exact page to return to.
                href="/login/start"
                onClick={(event) => {
                  event.preventDefault();
                  goSignIn();
                }}
                size="md"
                fullWidth
                rightSection={<IconArrowRight size={18} />}
              >
                Sign in
              </Button>
            </Stack>
          </Paper>
          <Text size="xs" c="dimmed" ta="center">
            You sign in with your organization&apos;s identity provider.
          </Text>
        </Stack>
      </Center>
    </Box>
  );
}
