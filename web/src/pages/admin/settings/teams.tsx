import { Checkbox, Stack, Table, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { useSaveTeamRule, useTeamRule } from '../../../api/hooks';
import type { TeamRule } from '../../../api/types';
import { FormError } from '../../../components/FormError';
import { FormModal } from '../../../components/FormModal';
import { ModalActions } from '../../../components/ModalActions';
import { QueryState } from '../../../components/QueryState';
import { Row, SettingsSection } from './sections';

/** What makes a team: which claim to read and which of its values count. */
export function TeamsSettingsPage() {
  const rule = useTeamRule();
  const [editing, setEditing] = useState(false);
  return (
    <QueryState query={rule}>
      {(data) => (
        <>
          <SettingsSection
            title="Teams"
            description="Which values from your identity provider make teams. A team is created the first time a matching value appears, at sign-in or in a SCIM group."
            onEdit={() => setEditing(true)}
          >
            <Table>
              <Table.Tbody>
                <Row label="Teams">{data.enabled ? 'On' : 'Off'}</Row>
                <Row label="Read from">
                  {data.claim ? `the ${data.claim} claim` : 'the group claims (groups, roles, realm_access.roles)'}
                </Row>
                <Row label="Values that make teams">{data.prefix ? `starting with ${data.prefix}` : 'every value'}</Row>
              </Table.Tbody>
            </Table>
          </SettingsSection>
          <FormModal opened={editing} onClose={() => setEditing(false)} title="Teams" size="lg">
            <TeamRuleForm rule={data} onDone={() => setEditing(false)} />
          </FormModal>
        </>
      )}
    </QueryState>
  );
}

function TeamRuleForm({ rule, onDone }: { rule: TeamRule; onDone: () => void }) {
  const save = useSaveTeamRule();
  const form = useForm({
    initialValues: { enabled: rule.enabled, claim: rule.claim ?? '', prefix: rule.prefix ?? '' },
  });
  return (
    <form
      onSubmit={form.onSubmit((values) =>
        save.mutate(
          { enabled: values.enabled, claim: values.claim || null, prefix: values.prefix || null },
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: 'Team rule saved.' });
              onDone();
            },
          },
        ),
      )}
    >
      <Stack>
        <Checkbox label="Teams are on" {...form.getInputProps('enabled', { type: 'checkbox' })} />
        <TextInput
          label="Claim"
          description="Leave empty to read the group claims (groups, roles and realm_access.roles), as admin groups are. Or name one claim of your own, holding a string or a list of strings."
          placeholder="teams"
          {...form.getInputProps('claim')}
        />
        <TextInput
          label="Prefix"
          description="Only values starting with this make teams. Leave empty for every value, which also turns roles such as offline_access into teams."
          placeholder="team-"
          {...form.getInputProps('prefix')}
        />
        <Text size="xs" c="dimmed">
          A group path such as /team-payments counts as team-payments. A nested path such as /eng/team-payments keeps
          its full path, so it does not match the prefix team-. Changing the rule removes no team.
        </Text>
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
    </form>
  );
}
