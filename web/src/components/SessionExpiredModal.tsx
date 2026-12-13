import { Button, Modal, Stack, Text } from '@mantine/core';
import { useSyncExternalStore } from 'react';
import { goSignIn, isSessionExpired, subscribeSessionExpiry } from '../lib/session';

/**
 * Shown the moment the session ends: it explains what happened instead of the page silently vanishing, and sends the
 * person back to sign in, returning them to the exact page they were on. It cannot be dismissed, because nothing else
 * on the page will work until they sign in again.
 */
export function SessionExpiredModal() {
  const expired = useSyncExternalStore(subscribeSessionExpiry, isSessionExpired, () => false);
  return (
    <Modal
      opened={expired}
      onClose={() => {}}
      withCloseButton={false}
      closeOnEscape={false}
      closeOnClickOutside={false}
      title="Your session has expired"
      centered
    >
      <Stack>
        <Text c="dimmed">
          For your security you have been signed out. Sign in again to continue — you will return to this page.
        </Text>
        <Button onClick={goSignIn}>Sign in</Button>
      </Stack>
    </Modal>
  );
}
