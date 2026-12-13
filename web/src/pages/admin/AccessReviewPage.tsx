import {
  Alert,
  Anchor,
  Badge,
  Button,
  Group,
  List,
  Paper,
  SegmentedControl,
  Stack,
  Table,
  Text,
  Textarea,
  Title,
} from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useAccessReview, useCancelReview, useCloseReview, useDecideReviewItem } from '../../api/hooks';
import type { AccessReviewDetail, ReviewItem } from '../../api/types';
import { useOrg } from '../../app/OrgContext';
import { ConfirmModal } from '../../components/ConfirmModal';
import { FormError } from '../../components/FormError';
import { FormModal } from '../../components/FormModal';
import { ModalActions } from '../../components/ModalActions';
import { QueryState } from '../../components/QueryState';
import { ItemOutcome, ReviewItemStatusBadge, SnapshotFacts } from '../../components/ReviewItemView';
import { formatWhen } from '../../lib/format';
import { ReviewStatusBadge, scopeLabel } from './AccessReviewsPage';

type Filter = 'all' | 'open' | 'revoked' | 'flagged' | 'confirmed';

const filters: { value: Filter; label: string; matches: (i: ReviewItem) => boolean }[] = [
  { value: 'all', label: 'All', matches: () => true },
  { value: 'open', label: 'Not answered', matches: (i) => i.status === 'PENDING' },
  { value: 'confirmed', label: 'Confirmed', matches: (i) => i.status === 'CONFIRMED' },
  { value: 'revoked', label: 'Revoked', matches: (i) => ['REVOKED', 'AUTO_REVOKED', 'ERROR'].includes(i.status) },
  { value: 'flagged', label: 'Flagged', matches: (i) => i.status === 'FLAGGED' },
];

/** One review: progress, the outcome once closed, and every item with what was answered. */
export function AccessReviewPage() {
  const { id = '' } = useParams();
  const review = useAccessReview(id);
  const { link } = useOrg();
  return (
    <>
      <Anchor component={Link} to={link('/admin/access-reviews', null)} size="sm">
        ← Access reviews
      </Anchor>
      <QueryState query={review}>{(detail) => <ReviewDetail detail={detail} />}</QueryState>
    </>
  );
}

function ReviewDetail({ detail }: { detail: AccessReviewDetail }) {
  const { review, summary, items } = detail;
  const close = useCloseReview();
  const cancel = useCancelReview();
  const [confirming, setConfirming] = useState<'close' | 'cancel' | null>(null);
  const [filter, setFilter] = useState<Filter>('all');
  const [answering, setAnswering] = useState<ReviewItem | null>(null);
  const open = review.status === 'OPEN';
  const shown = items.filter(filters.find((f) => f.value === filter)!.matches);

  return (
    <Stack mt="sm">
      <Group justify="space-between" align="flex-start" wrap="nowrap">
        <div>
          <Group gap="sm">
            <Title order={2}>{review.name}</Title>
            <ReviewStatusBadge status={review.status} />
          </Group>
          <Text size="sm" c="dimmed" mt={4}>
            {scopeLabel(review)} · deadline {formatWhen(review.deadline)}, then{' '}
            {review.deadlineAction === 'REVOKE' ? 'revoke' : 'flag'} what nobody answered for · started by{' '}
            {review.startedBy}, {formatWhen(review.startedAt)}
            {review.closedAt &&
              ` · ${review.status === 'CANCELLED' ? 'cancelled' : 'closed'} ${formatWhen(review.closedAt)}${
                review.closedBy ? ` by ${review.closedBy}` : ' at the deadline'
              }`}
          </Text>
        </div>
        {open && (
          <Group gap="xs" wrap="nowrap" style={{ flexShrink: 0 }}>
            <Button variant="default" onClick={() => setConfirming('cancel')}>
              Cancel review
            </Button>
            <Button onClick={() => setConfirming('close')}>Close now</Button>
          </Group>
        )}
      </Group>

      <Text size="sm">
        {review.answered} of {review.items} answered.
      </Text>

      {summary && (
        <Paper withBorder p="md" radius="md" aria-label="Outcome">
          <Title order={4} mb="xs">
            Outcome
          </Title>
          <Group gap="xs" mb="xs">
            {Object.entries(summary.counts).map(([status, count]) => (
              <Badge key={status} variant="light" color="gray" tt="none">
                {status.toLowerCase().replace('_', ' ')}: {count}
              </Badge>
            ))}
          </Group>
          {summary.revokedWhileInUse.length > 0 && (
            <Alert color="red" title="Revoked while applications were still reading them" mb="xs">
              <List size="sm">
                {summary.revokedWhileInUse.map((r) => (
                  <List.Item key={`${r.owner}-${r.spec}`}>
                    {r.spec} of {r.owner}, read by {r.applications.join(', ')}
                  </List.Item>
                ))}
              </List>
            </Alert>
          )}
          {summary.unanswered.length > 0 && <Text size="sm">Did not answer: {summary.unanswered.join(', ')}</Text>}
        </Paper>
      )}

      <SegmentedControl
        value={filter}
        onChange={(v) => setFilter(v as Filter)}
        data={filters.map((f) => ({ value: f.value, label: f.label }))}
        style={{ alignSelf: 'flex-start' }}
      />

      <Table.ScrollContainer minWidth={820}>
        <Table verticalSpacing="sm">
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Owner</Table.Th>
              <Table.Th>Credential</Table.Th>
              <Table.Th>Answer</Table.Th>
              <Table.Th />
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {shown.map((item) => (
              <Table.Tr key={item.id}>
                <Table.Td>
                  {item.ownerName}{' '}
                  {item.ownerIdentity && (
                    <Badge size="xs" variant="light" color="gray" tt="none">
                      identity
                    </Badge>
                  )}
                </Table.Td>
                <Table.Td>
                  <Text fw={600} size="sm">
                    {item.snapshot.specName}
                  </Text>
                  <SnapshotFacts snapshot={item.snapshot} />
                </Table.Td>
                <Table.Td>
                  <ReviewItemStatusBadge status={item.status} />
                  <ItemOutcome item={item} />
                </Table.Td>
                <Table.Td align="right">
                  {open && (item.status === 'PENDING' || item.status === 'CONFIRMED') && (
                    <Button size="compact-xs" variant="subtle" onClick={() => setAnswering(item)}>
                      Answer
                    </Button>
                  )}
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
      {shown.length === 0 && (
        <Text size="sm" c="dimmed">
          Nothing here.
        </Text>
      )}

      <FormModal
        opened={answering !== null}
        onClose={() => setAnswering(null)}
        title={answering ? `${answering.snapshot.specName} of ${answering.ownerName}` : ''}
      >
        {answering && <AnswerForm item={answering} onDone={() => setAnswering(null)} />}
      </FormModal>

      <ConfirmModal
        opened={confirming === 'close'}
        title={`Close ${review.name} now?`}
        confirmLabel="Close review"
        loading={close.isPending}
        onClose={() => setConfirming(null)}
        onConfirm={() =>
          close.mutate(review.id, {
            onSuccess: () => {
              setConfirming(null);
              notifications.show({ color: 'green', message: 'Review closed.' });
            },
            onError: (e) => notifications.show({ color: 'red', message: e.message }),
          })
        }
      >
        {review.deadlineAction === 'REVOKE'
          ? 'Credentials nobody answered for are revoked now, as they would be at the deadline.'
          : 'Credentials nobody answered for are flagged now, as they would be at the deadline.'}
      </ConfirmModal>

      <ConfirmModal
        opened={confirming === 'cancel'}
        title={`Cancel ${review.name}?`}
        confirmLabel="Cancel review"
        loading={cancel.isPending}
        onClose={() => setConfirming(null)}
        onConfirm={() =>
          cancel.mutate(review.id, {
            onSuccess: () => {
              setConfirming(null);
              notifications.show({ color: 'green', message: 'Review cancelled.' });
            },
            onError: (e) => notifications.show({ color: 'red', message: e.message }),
          })
        }
      >
        Unanswered credentials are left as they are. Answers already given stand. The review is kept, as cancelled.
      </ConfirmModal>
    </Stack>
  );
}

/** An admin answers for an identity, or for a person (then a note says why). */
function AnswerForm({ item, onDone }: { item: ReviewItem; onDone: () => void }) {
  const decide = useDecideReviewItem();
  const [note, setNote] = useState('');
  // The server knows whether this admin is the owner; for anyone else's credential it requires a note.
  const forPerson = !item.ownerIdentity;
  const submit = (decision: 'CONFIRM' | 'REVOKE') =>
    decide.mutate(
      { id: item.id, decision, note: note.trim() || null },
      {
        onSuccess: () => {
          notifications.show({ color: 'green', message: decision === 'CONFIRM' ? 'Confirmed.' : 'Revoked.' });
          onDone();
        },
      },
    );
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        submit('CONFIRM');
      }}
    >
      <Stack>
        <SnapshotFacts snapshot={item.snapshot} />
        {forPerson && (
          <Text size="sm">
            If you are not {item.ownerName}, you are answering for them: the review records that, and the note says why.
          </Text>
        )}
        <Textarea
          label="Note"
          description={forPerson ? 'Required when you answer for someone else.' : 'Optional.'}
          value={note}
          onChange={(e) => setNote(e.currentTarget.value)}
          data-autofocus
        />
        <FormError error={decide.error} />
      </Stack>
      <Group justify="space-between" mt="md">
        <Button color="red" variant="light" loading={decide.isPending} onClick={() => submit('REVOKE')}>
          Revoke
        </Button>
        {item.status === 'PENDING' ? (
          <ModalActions submitLabel="Still needed" loading={decide.isPending} onCancel={onDone} />
        ) : (
          <Button variant="default" onClick={onDone}>
            Cancel
          </Button>
        )}
      </Group>
    </form>
  );
}
