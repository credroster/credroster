import { Group, Text, Title } from '@mantine/core';
import type { ReactNode } from 'react';

/** The top of a list page: the title on the left and its main action (usually an Add button) on the right. */
export function PageHeader({
  title,
  description,
  action,
}: {
  title: string;
  description?: string;
  action?: ReactNode;
}) {
  return (
    <Group justify="space-between" align="flex-start" wrap="nowrap" mb="lg">
      <div>
        <Title order={2}>{title}</Title>
        {description && (
          <Text size="sm" c="dimmed" mt={4}>
            {description}
          </Text>
        )}
      </div>
      {/* A long description must not squeeze the action. */}
      {action && <div style={{ flexShrink: 0 }}>{action}</div>}
    </Group>
  );
}
