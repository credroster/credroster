import { Badge, Group, Stack, Text } from '@mantine/core';
import type { ReviewItem, ReviewItemStatus, ReviewSnapshot } from '../api/types';
import { formatWhen } from '../lib/format';

const statusLabels: Record<ReviewItemStatus, string> = {
  PENDING: 'not answered',
  CONFIRMED: 'confirmed',
  REVOKED: 'revoked',
  AUTO_REVOKED: 'revoked at the deadline',
  FLAGGED: 'flagged',
  GONE: 'already gone',
  ERROR: 'could not be revoked',
  CANCELLED: 'cancelled',
};

const statusColors: Record<ReviewItemStatus, string> = {
  PENDING: 'blue',
  CONFIRMED: 'green',
  REVOKED: 'red',
  AUTO_REVOKED: 'red',
  FLAGGED: 'orange',
  GONE: 'gray',
  ERROR: 'red',
  CANCELLED: 'gray',
};

export function ReviewItemStatusBadge({ status }: { status: ReviewItemStatus }) {
  return (
    <Badge variant="light" color={statusColors[status]} tt="none">
      {statusLabels[status]}
    </Badge>
  );
}

/** What the owner was shown about a credential when the review started: what it is, what it may do, who reads it. */
export function SnapshotFacts({ snapshot }: { snapshot: ReviewSnapshot }) {
  return (
    <Stack gap={2}>
      <Text size="sm" c="dimmed">
        {snapshot.source}
        {snapshot.sourceAccount ? ` · account ${snapshot.sourceAccount}` : ''}
        {snapshot.expiry ? ` · expires ${formatWhen(snapshot.expiry)}` : ''}
      </Text>
      <Text size="sm">
        {snapshot.scopes.length > 0 ? `Scopes: ${snapshot.scopes.join(', ')}` : 'No scopes recorded'}
        {snapshot.verification === 'VERIFIED'
          ? ' (checked with the source)'
          : snapshot.verification === 'ATTESTED'
            ? ' (the source cannot report scopes)'
            : ''}
      </Text>
      <Text size="sm">
        {snapshot.readers.length > 0
          ? `Read by ${snapshot.readers.join(', ')}`
          : 'Nothing reads it through an exchange token or a workload.'}
        {snapshot.lastReadAt ? ` · last read ${formatWhen(snapshot.lastReadAt)}` : ''}
      </Text>
    </Stack>
  );
}

/** Who answered and what came of it, for an answered item. */
export function ItemOutcome({ item }: { item: ReviewItem }) {
  if (item.status === 'PENDING' && !item.outcome) {
    return null;
  }
  return (
    <Group gap="xs">
      {item.decidedBy && (
        <Text size="xs" c="dimmed">
          {item.decidedBy}
          {item.decidedForOwner ? ' for the owner' : ''}
          {item.decidedAt ? `, ${formatWhen(item.decidedAt)}` : ''}
        </Text>
      )}
      {item.note && (
        <Text size="xs" c="dimmed" fs="italic">
          “{item.note}”
        </Text>
      )}
      {item.outcome && (
        <Text size="xs" c={item.status === 'ERROR' || item.status === 'PENDING' ? 'red' : 'dimmed'}>
          {outcomeText(item.outcome)}
        </Text>
      )}
    </Group>
  );
}

function outcomeText(outcome: string): string {
  switch (outcome) {
    case 'REVOKED':
      return 'Also revoked at the source.';
    case 'REQUESTED':
      return 'Revocation requested at the source.';
    case 'FAILED':
      return 'Revoking it at the source failed: revoke it there by hand.';
    case 'UNSUPPORTED':
      return 'The source cannot revoke it: revoke it there by hand.';
    default:
      return outcome;
  }
}
