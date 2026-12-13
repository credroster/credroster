import { Select, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useCreateIssuer } from '../api/hooks';
import type { Issuer, IssuerFamily } from '../api/types';
import { FormError } from './FormError';
import { ModalActions } from './ModalActions';

/** The platforms you can configure an issuer for, how each derives its issuer URL, and what to type for it. */
const ISSUER_FAMILIES: {
  value: IssuerFamily;
  label: string;
  urlLabel: string;
  placeholder: string;
  hint: string;
}[] = [
  {
    value: 'gitea',
    label: 'Gitea',
    urlLabel: 'Instance address',
    placeholder: 'https://gitea.example.com',
    hint: 'The issuer is the instance address + /api/actions/oidc.',
  },
  {
    value: 'forgejo',
    label: 'Forgejo',
    urlLabel: 'Instance address',
    placeholder: 'https://codeberg.org',
    hint: 'The issuer is the instance address + /api/actions.',
  },
  {
    value: 'github-enterprise',
    label: 'GitHub Enterprise Server',
    urlLabel: 'Instance address',
    placeholder: 'https://github.example.com',
    hint: 'The issuer is the instance address + /_services/token.',
  },
  {
    value: 'gitlab',
    label: 'GitLab (self-managed)',
    urlLabel: 'Instance address',
    placeholder: 'https://gitlab.example.com',
    hint: 'The issuer is the instance address itself.',
  },
  {
    value: 'kubernetes',
    label: 'Kubernetes cluster',
    urlLabel: 'Cluster issuer URL',
    placeholder: 'https://oidc.example.com',
    hint: "The cluster's service-account issuer: kubectl get --raw /.well-known/openid-configuration shows it.",
  },
  {
    value: 'generic',
    label: 'Another OIDC issuer',
    urlLabel: 'Issuer URL',
    placeholder: 'https://keycloak.example.com/realms/ci',
    hint: "The issuer exactly as it is in the token's iss claim (Keycloak, a cloud workload identity, ...).",
  },
];

/**
 * Add an OIDC issuer to the organization's catalog (People and workloads → Issuers, and inline from the trust forms).
 * Every family needs an instance address or issuer URL; Credroster derives the real issuer URL from it. {@code onDone}
 * receives the created issuer so a caller can select it.
 */
export function AddIssuerForm({ onDone }: { onDone: (created?: Issuer) => void }) {
  const create = useCreateIssuer();
  const form = useForm({ initialValues: { name: '', family: 'gitea' as IssuerFamily, baseUrl: '' } });
  const family = ISSUER_FAMILIES.find((f) => f.value === form.values.family);

  return (
    <form
      onSubmit={form.onSubmit((values) =>
        create.mutate(
          { name: values.name.trim(), family: values.family, baseUrl: values.baseUrl.trim() },
          {
            onSuccess: (created) => {
              notifications.show({ color: 'green', message: `${created.name} added.` });
              onDone(created);
            },
          },
        ),
      )}
    >
      <Stack>
        <TextInput
          label="Name"
          required
          data-autofocus
          placeholder="Self-hosted Gitea"
          {...form.getInputProps('name')}
        />
        <Select
          label="Platform"
          allowDeselect={false}
          data={ISSUER_FAMILIES.map((f) => ({ value: f.value, label: f.label }))}
          {...form.getInputProps('family')}
        />
        <TextInput
          label={family?.urlLabel ?? 'Instance address'}
          description={family?.hint}
          required
          placeholder={family?.placeholder}
          {...form.getInputProps('baseUrl')}
        />
        <FormError error={create.error} />
      </Stack>
      <ModalActions submitLabel="Add issuer" loading={create.isPending} onCancel={() => onDone()} />
    </form>
  );
}
