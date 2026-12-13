import {
  Alert,
  Anchor,
  Badge,
  Button,
  Group,
  Progress,
  Radio,
  Select,
  Stack,
  Table,
  Text,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { IconPlus } from '@tabler/icons-react';
import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useAccessReviews, useReviewPreview, useSources, useSpecs, useStartReview } from '../../api/hooks';
import type { AccessReview, DeadlineAction, ReviewScope, ReviewStatus } from '../../api/types';
import { useOrg } from '../../app/OrgContext';
import { FormError } from '../../components/FormError';
import { FormModal } from '../../components/FormModal';
import { ModalActions } from '../../components/ModalActions';
import { PageHeader } from '../../components/PageHeader';
import { QueryState } from '../../components/QueryState';
import { formatWhen } from '../../lib/format';

const statusColors: Record<ReviewStatus, string> = { OPEN: 'blue', CLOSED: 'green', CANCELLED: 'gray' };

export function ReviewStatusBadge({ status }: { status: ReviewStatus }) {
  return (
    <Badge variant="light" color={statusColors[status]} tt="none">
      {status.toLowerCase()}
    </Badge>
  );
}

export function scopeLabel(review: Pick<AccessReview, 'scope' | 'source'>): string {
  return review.scope === 'ALL' ? 'All credentials' : `${review.source} credentials`;
}

/** Audit and discovery → Access reviews: every review, newest first, and starting a new one. */
export function AccessReviewsPage() {
  const reviews = useAccessReviews();
  const { link } = useOrg();
  const [starting, setStarting] = useState(false);
  return (
    <>
      <PageHeader
        title="Access reviews"
        description="Ask the owners of credentials whether they still need them. Unanswered ones are revoked or flagged at the deadline, and the result is kept as evidence."
        action={
          <Button leftSection={<IconPlus size={16} />} onClick={() => setStarting(true)}>
            Start a review
          </Button>
        }
      />
      <QueryState query={reviews}>
        {(list) =>
          list.length === 0 ? (
            <Text c="dimmed">No reviews yet.</Text>
          ) : (
            <Table.ScrollContainer minWidth={760}>
              <Table verticalSpacing="sm" highlightOnHover>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Review</Table.Th>
                    <Table.Th>Covers</Table.Th>
                    <Table.Th>Deadline</Table.Th>
                    <Table.Th>Answered</Table.Th>
                    <Table.Th>Status</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {list.map((r) => (
                    <Table.Tr key={r.id}>
                      <Table.Td>
                        <Anchor component={Link} to={link(`/admin/access-reviews/${r.id}`, null)} fw={600}>
                          {r.name}
                        </Anchor>
                        <Text size="xs" c="dimmed">
                          started by {r.startedBy}, {formatWhen(r.startedAt)}
                        </Text>
                      </Table.Td>
                      <Table.Td>{scopeLabel(r)}</Table.Td>
                      <Table.Td>
                        {formatWhen(r.deadline)}
                        <Text size="xs" c="dimmed">
                          then {r.deadlineAction === 'REVOKE' ? 'revoke' : 'flag'} the rest
                        </Text>
                      </Table.Td>
                      <Table.Td w={180}>
                        <Text size="xs">
                          {r.answered} of {r.items}
                        </Text>
                        <Progress value={r.items === 0 ? 0 : (100 * r.answered) / r.items} size="sm" />
                      </Table.Td>
                      <Table.Td>
                        <ReviewStatusBadge status={r.status} />
                      </Table.Td>
                    </Table.Tr>
                  ))}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          )
        }
      </QueryState>
      <FormModal opened={starting} onClose={() => setStarting(false)} title="Start an access review" size="lg">
        <StartReviewForm onDone={() => setStarting(false)} />
      </FormModal>
    </>
  );
}

const twoWeeks = () => {
  const d = new Date(Date.now() + 14 * 24 * 60 * 60 * 1000);
  return d.toISOString().slice(0, 10);
};

function StartReviewForm({ onDone }: { onDone: () => void }) {
  const specs = useSpecs();
  const sources = useSources();
  const start = useStartReview();
  const navigate = useNavigate();
  const { link } = useOrg();
  const form = useForm({
    initialValues: {
      name: '',
      scope: 'ALL' as ReviewScope,
      source: null as string | null,
      deadline: twoWeeks(),
      deadlineAction: 'FLAG' as DeadlineAction,
    },
  });
  const { scope, source, deadlineAction } = form.values;
  const preview = useReviewPreview(scope, source, true);
  // The sources that specs use: the ones a review can be about.
  const names = new Map((sources.data ?? []).map((s) => [s.id, s.name]));
  const sourceOptions = [...new Set((specs.data ?? []).map((s) => s.source))]
    .sort()
    .map((id) => ({ value: id, label: names.get(id) ?? id }));

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        start.mutate(
          {
            name: values.name,
            scope: values.scope,
            source: values.scope === 'SOURCE' ? values.source : null,
            // The end of the chosen day, in the admin's time zone.
            deadline: new Date(`${values.deadline}T23:59:00`).toISOString(),
            deadlineAction: values.deadlineAction,
          },
          {
            onSuccess: (result) => {
              notifications.show({ color: 'green', message: `Review “${result.review.name}” started.` });
              onDone();
              navigate(link(`/admin/access-reviews/${result.review.id}`, null));
            },
          },
        ),
      )}
    >
      <Stack>
        <TextInput
          label="Name"
          placeholder="Q4 2026 access review"
          required
          data-autofocus
          {...form.getInputProps('name')}
        />
        <Radio.Group label="Covers" {...form.getInputProps('scope')}>
          <Group mt={6}>
            <Radio value="ALL" label="All credentials" />
            <Radio value="SOURCE" label="One source's credentials" />
          </Group>
        </Radio.Group>
        {scope === 'SOURCE' && (
          <Select
            label="Source"
            data={sourceOptions}
            required
            allowDeselect={false}
            {...form.getInputProps('source')}
          />
        )}
        <TextInput
          type="date"
          label="Deadline"
          description="Owners answer by the end of this day. At least a day and at most 90 days away."
          required
          {...form.getInputProps('deadline')}
        />
        <Radio.Group
          label="At the deadline, credentials nobody answered for are"
          {...form.getInputProps('deadlineAction')}
        >
          <Stack gap={6} mt={6}>
            <Radio
              value="FLAG"
              label="Flagged"
              description="Nothing is revoked. They are listed on the review and marked on the credential for an admin to decide."
            />
            <Radio
              value="REVOKE"
              label="Revoked"
              description="Revoked in Credroster and at the source. Applications reading them stop working."
            />
          </Stack>
        </Radio.Group>
        {preview.data && (
          <Text size="sm">
            This review asks about <strong>{preview.data.credentials}</strong>{' '}
            {preview.data.credentials === 1 ? 'credential' : 'credentials'} held by {preview.data.owners}{' '}
            {preview.data.owners === 1 ? 'owner' : 'owners'}
            {preview.data.identityCredentials > 0
              ? `; ${preview.data.identityCredentials} belong to identities and are answered by admins`
              : ''}
            .
          </Text>
        )}
        {deadlineAction === 'REVOKE' && preview.data && preview.data.credentials > 0 && (
          <Alert color="red" title="Unanswered credentials will be revoked">
            Up to {preview.data.credentials} credentials could be revoked at the deadline, and the applications reading
            them would stop working. Owners are emailed when the review starts and reminded before the deadline.
          </Alert>
        )}
        <FormError error={start.error} />
      </Stack>
      <ModalActions submitLabel="Start review" loading={start.isPending} onCancel={onDone} />
    </form>
  );
}
