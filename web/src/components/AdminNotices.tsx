import { Alert, Anchor, Button, Drawer, Group, Paper, Stack, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconBell } from '@tabler/icons-react';
import { useState } from 'react';
import { Link } from 'react-router';
import { useDismissNotice, useNotices } from '../api/hooks';
import { useOrg } from '../app/OrgContext';
import { formatWhen } from '../lib/format';
import { QueryState } from './QueryState';

/**
 * The banner admins see while organization-wide notices are open, and the drawer listing them. Dismissing a notice
 * dismisses it for every admin.
 */
export function AdminNotices() {
  const { ctx, link } = useOrg();
  const [opened, setOpened] = useState(false);
  const notices = useNotices(ctx.admin && (opened || ctx.openNotices > 0));
  const dismiss = useDismissNotice();
  const count = ctx.openNotices;

  if (!ctx.admin || count === 0) {
    return null;
  }
  return (
    <>
      <Alert color="orange" mb="md" icon={<IconBell size={18} />} aria-label="Notices">
        <Group justify="space-between" wrap="nowrap">
          <Text size="sm">{count === 1 ? '1 thing needs' : `${count} things need`} an admin&apos;s attention.</Text>
          <Button
            size="compact-sm"
            variant="light"
            color="orange"
            style={{ flexShrink: 0 }}
            onClick={() => setOpened(true)}
          >
            Show
          </Button>
        </Group>
      </Alert>
      <Drawer opened={opened} onClose={() => setOpened(false)} title="Notices" position="right" size="md">
        <QueryState query={notices}>
          {(list) =>
            list.length === 0 ? (
              <Text size="sm" c="dimmed">
                Nothing needs attention.
              </Text>
            ) : (
              <Stack>
                {list.map((notice) => (
                  <Paper key={notice.id} withBorder p="sm" radius="md">
                    <Text fw={600} size="sm">
                      {notice.title}
                    </Text>
                    <Text size="xs" c="dimmed" mb={6}>
                      {formatWhen(notice.createdAt)}
                    </Text>
                    <Text size="sm" style={{ whiteSpace: 'pre-line' }}>
                      {notice.summary}
                    </Text>
                    <Group justify="space-between" mt="sm">
                      {notice.link ? (
                        <Anchor
                          component={Link}
                          to={link(notice.link, null)}
                          size="sm"
                          onClick={() => setOpened(false)}
                        >
                          Open
                        </Anchor>
                      ) : (
                        <span />
                      )}
                      <Button
                        size="compact-xs"
                        variant="subtle"
                        loading={dismiss.isPending && dismiss.variables === notice.id}
                        onClick={() =>
                          dismiss.mutate(notice.id, {
                            onError: (e) => notifications.show({ color: 'red', message: e.message }),
                          })
                        }
                      >
                        Dismiss
                      </Button>
                    </Group>
                  </Paper>
                ))}
              </Stack>
            )
          }
        </QueryState>
      </Drawer>
    </>
  );
}
