import { Alert, Button, Group, Modal, Paper, Stack, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconChecklist } from '@tabler/icons-react';
import { useState } from 'react';
import { useDecideReviewItem, useMyReviewItems } from '../api/hooks';
import type { MyReviewItem } from '../api/types';
import { formatWhen } from '../lib/format';
import { ConfirmModal } from './ConfirmModal';
import { ReviewItemStatusBadge, SnapshotFacts } from './ReviewItemView';

/**
 * Shown on a person's credentials page while an access review asks them about some of their credentials: a banner, and
 * a modal where they confirm or revoke each.
 */
export function MyAccessReview() {
  const mine = useMyReviewItems();
  const [opened, setOpened] = useState(false);
  const items = mine.data ?? [];
  const unanswered = items.filter((i) => i.item.status === 'PENDING');
  if (items.length === 0) {
    return null;
  }
  const first = unanswered[0] ?? items[0]!;
  return (
    <>
      {unanswered.length > 0 && (
        <Alert color="blue" mb="md" icon={<IconChecklist size={18} />} aria-label="Access review">
          <Group justify="space-between" wrap="nowrap">
            <Text size="sm">
              {unanswered.length === 1 ? '1 credential' : `${unanswered.length} credentials`} to review by{' '}
              {formatWhen(first.deadline)} ({first.reviewName}).{' '}
              {first.deadlineAction === 'REVOKE'
                ? 'Anything not answered by then is revoked.'
                : 'Anything not answered by then is flagged for the admins.'}
            </Text>
            <Button size="compact-sm" variant="light" style={{ flexShrink: 0 }} onClick={() => setOpened(true)}>
              Review
            </Button>
          </Group>
        </Alert>
      )}
      <Modal opened={opened} onClose={() => setOpened(false)} title="Access review" size="lg" centered>
        <Text size="sm" c="dimmed" mb="md">
          For each credential, confirm you still need it, or revoke it. Revoking stops every application that reads it.
        </Text>
        <Stack>
          {items.map((entry) => (
            <ReviewEntry key={entry.item.id} entry={entry} />
          ))}
        </Stack>
      </Modal>
    </>
  );
}

function ReviewEntry({ entry }: { entry: MyReviewItem }) {
  const decide = useDecideReviewItem();
  const [revoking, setRevoking] = useState(false);
  const { item } = entry;
  const answer = (decision: 'CONFIRM' | 'REVOKE') =>
    decide.mutate(
      { id: item.id, decision, note: null },
      {
        onSuccess: (result) => {
          setRevoking(false);
          notifications.show({
            color: 'green',
            message:
              result.status === 'GONE'
                ? `${item.snapshot.specName} is already gone.`
                : decision === 'CONFIRM'
                  ? `${item.snapshot.specName} confirmed.`
                  : `${item.snapshot.specName} revoked.`,
          });
        },
        onError: (e) => notifications.show({ color: 'red', message: e.message }),
      },
    );

  return (
    <Paper withBorder p="sm" radius="md" aria-label={`Review ${item.snapshot.specName}`} component="section">
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <div>
          <Text fw={600}>{item.snapshot.specName}</Text>
          <SnapshotFacts snapshot={item.snapshot} />
        </div>
        <ReviewItemStatusBadge status={item.status} />
      </Group>
      <Group justify="flex-end" mt="sm" gap="xs">
        {item.status === 'PENDING' && (
          <Button size="xs" variant="default" loading={decide.isPending} onClick={() => answer('CONFIRM')}>
            Still needed
          </Button>
        )}
        <Button size="xs" variant="light" color="red" onClick={() => setRevoking(true)}>
          Revoke
        </Button>
      </Group>
      <ConfirmModal
        opened={revoking}
        title={`Revoke ${item.snapshot.specName}?`}
        confirmLabel="Revoke"
        loading={decide.isPending}
        onClose={() => setRevoking(false)}
        onConfirm={() => answer('REVOKE')}
      >
        {item.snapshot.readers.length > 0
          ? `${item.snapshot.readers.join(', ')} stop${item.snapshot.readers.length === 1 ? 's' : ''} working. `
          : ''}
        It is revoked in Credroster and, where the source allows it, at the source too. This cannot be undone.
      </ConfirmModal>
    </Paper>
  );
}
