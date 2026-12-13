import { useState } from 'react';
import { useSettings } from '../../../api/hooks';
import { FormModal } from '../../../components/FormModal';
import { QueryState } from '../../../components/QueryState';
import {
  AddAdminForm,
  AdminGroupsForm,
  AdminsSection,
  ApiKeysSection,
  ProfileForm,
  ProfileSummary,
  ScimSection,
  SecretStoreForm,
  SecretStoreSummary,
  SettingsSection,
  TokensForm,
  TokensSummary,
} from './sections';

export function GeneralSettingsPage() {
  const settings = useSettings();
  const [editing, setEditing] = useState(false);
  return (
    <QueryState query={settings}>
      {(data) => (
        <>
          <SettingsSection
            title="General"
            description="The organization's name, who may sign in, and who people should contact."
            onEdit={() => setEditing(true)}
          >
            <ProfileSummary profile={data.profile} />
          </SettingsSection>
          <FormModal opened={editing} onClose={() => setEditing(false)} title="General" size="lg">
            <ProfileForm profile={data.profile} onDone={() => setEditing(false)} />
          </FormModal>
        </>
      )}
    </QueryState>
  );
}

export function AdminsSettingsPage() {
  const settings = useSettings();
  const [editing, setEditing] = useState<'groups' | 'add' | null>(null);
  const close = () => setEditing(null);
  return (
    <QueryState query={settings}>
      {(data) => (
        <>
          <AdminsSection
            admins={data.admins}
            onEditGroups={() => setEditing('groups')}
            onAdd={() => setEditing('add')}
          />
          <FormModal opened={editing === 'groups'} onClose={close} title="Admin groups">
            <AdminGroupsForm groups={data.admins.groups} onDone={close} />
          </FormModal>
          <FormModal opened={editing === 'add'} onClose={close} title="Add an admin">
            <AddAdminForm onDone={close} />
          </FormModal>
        </>
      )}
    </QueryState>
  );
}

export function SecretStoreSettingsPage() {
  const settings = useSettings();
  const [editing, setEditing] = useState(false);
  return (
    <QueryState query={settings}>
      {(data) => (
        <>
          <SettingsSection
            title="Secret store"
            description="Where credential values are kept."
            onEdit={() => setEditing(true)}
          >
            <SecretStoreSummary store={data.secretStore} />
          </SettingsSection>
          <FormModal opened={editing} onClose={() => setEditing(false)} title="Secret store" size="lg">
            <SecretStoreForm store={data.secretStore} onDone={() => setEditing(false)} />
          </FormModal>
        </>
      )}
    </QueryState>
  );
}

export function TokensSettingsPage() {
  const settings = useSettings();
  const [editing, setEditing] = useState(false);
  return (
    <QueryState query={settings}>
      {(data) => (
        <>
          <SettingsSection
            title="Exchange tokens"
            description="How long the tokens that applications use may live."
            onEdit={() => setEditing(true)}
          >
            <TokensSummary tokens={data.tokens} />
          </SettingsSection>
          <FormModal opened={editing} onClose={() => setEditing(false)} title="Exchange tokens">
            <TokensForm tokens={data.tokens} onDone={() => setEditing(false)} />
          </FormModal>
        </>
      )}
    </QueryState>
  );
}

export function ProvisioningSettingsPage() {
  return <ScimSection />;
}

export function ApiKeysSettingsPage() {
  return <ApiKeysSection />;
}
