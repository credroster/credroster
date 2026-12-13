import { Badge, Button, Code, Group, Table, Text } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { IconPlus } from '@tabler/icons-react';
import { useState } from 'react';
import { useDeleteIssuer, useIssuers } from '../../api/hooks';
import type { Issuer } from '../../api/types';
import { AddIssuerForm } from '../../components/AddIssuerForm';
import { ConfirmModal } from '../../components/ConfirmModal';
import { FormModal } from '../../components/FormModal';
import { PageHeader } from '../../components/PageHeader';
import { QueryState } from '../../components/QueryState';
import { FAMILY_LABELS } from '../../lib/trust';

/**
 * People and workloads → Issuers: the OIDC issuers an organization has configured for workload trust. Two are built in
 * (GitHub Actions, GitLab on gitlab.com); the rest are self-hosted instances an admin adds once, so a trust policy
 * picks one by name instead of retyping its address.
 */
export function IssuersPage() {
  const issuers = useIssuers();
  const [adding, setAdding] = useState(false);
  const [deleting, setDeleting] = useState<Issuer | null>(null);
  const remove = useDeleteIssuer();

  return (
    <>
      <PageHeader
        title="Issuers"
        description="The OIDC issuers workloads authenticate with. Add your self-hosted Gitea, Forgejo or GitLab, or any other OIDC issuer, once, then pick it when writing a trust policy."
        action={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setAdding(true)}>
            Add issuer
          </Button>
        }
      />
      <QueryState query={issuers}>
        {(rows) => (
          <Table.ScrollContainer minWidth={640}>
            <Table verticalSpacing="sm" highlightOnHover>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>Name</Table.Th>
                  <Table.Th>Platform</Table.Th>
                  <Table.Th>Issuer URL</Table.Th>
                  <Table.Th />
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {rows.map((issuer) => (
                  <Table.Tr key={issuer.id}>
                    <Table.Td>
                      <Group gap="xs" wrap="nowrap">
                        <Text fw={600}>{issuer.name}</Text>
                        {issuer.builtIn && (
                          <Badge size="sm" variant="light" color="gray" tt="none">
                            built-in
                          </Badge>
                        )}
                      </Group>
                    </Table.Td>
                    <Table.Td>
                      <Text size="sm">{FAMILY_LABELS[issuer.family] ?? issuer.family}</Text>
                    </Table.Td>
                    <Table.Td>
                      <Code style={{ wordBreak: 'break-all' }}>{issuer.url}</Code>
                    </Table.Td>
                    <Table.Td>
                      <Group justify="flex-end">
                        {!issuer.builtIn && (
                          <Button
                            size="compact-sm"
                            variant="subtle"
                            color="red"
                            onClick={() => setDeleting(issuer)}
                            aria-label={`Delete ${issuer.name}`}
                          >
                            Delete
                          </Button>
                        )}
                      </Group>
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Table.ScrollContainer>
        )}
      </QueryState>

      <FormModal opened={adding} onClose={() => setAdding(false)} title="Add an issuer" size="lg">
        <AddIssuerForm onDone={() => setAdding(false)} />
      </FormModal>
      <ConfirmModal
        opened={deleting !== null}
        title="Delete issuer"
        confirmLabel="Delete issuer"
        loading={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() =>
          deleting &&
          remove.mutate(deleting.id, {
            onSuccess: () => {
              notifications.show({ color: 'green', message: `${deleting.name} deleted.` });
              setDeleting(null);
            },
            onError: (error) => {
              notifications.show({ color: 'red', message: error.message });
              setDeleting(null);
            },
          })
        }
      >
        Delete {deleting?.name}? Trust policies already written against it keep working; new ones can no longer pick it
        by name.
      </ConfirmModal>
    </>
  );
}
