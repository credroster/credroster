import { Badge } from '@mantine/core';

const colors: Record<string, string> = {
  ACTIVE: 'green',
  PENDING: 'blue',
  DEGRADED: 'yellow',
  EXPIRED: 'red',
  REVOKED: 'red',
  REJECTED: 'red',
  DEACTIVATED: 'red',
};

export function StateBadge({ state }: { state: string }) {
  return (
    <Badge variant="light" color={colors[state] ?? 'gray'}>
      {state}
    </Badge>
  );
}
