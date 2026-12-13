import { Stack, Textarea, TextInput } from '@mantine/core';
import type { IssuerFamily } from '../api/types';
import type { TrustFields } from '../lib/trust';

/**
 * The claim fields an issuer family needs to narrow a trust policy to one workload — a GitHub repository and branch, a
 * GitLab project, a Kubernetes namespace and service account, or free-form claims for any other issuer. The issuer URL
 * itself comes from the chosen issuer, not from here; {@link buildClaims} turns these into the required claims.
 */
export function ClaimFields({
  family,
  fields,
  set,
}: {
  family: IssuerFamily;
  fields: TrustFields;
  set: (k: keyof TrustFields) => (v: string) => void;
}) {
  const text = (
    key: keyof TrustFields,
    label: string,
    props: { placeholder?: string; description?: string; required?: boolean } = {},
  ) => (
    <TextInput
      key={key}
      label={label}
      value={fields[key]}
      onChange={(e) => set(key)(e.currentTarget.value)}
      {...props}
    />
  );
  switch (family) {
    case 'github':
    case 'github-enterprise':
      return (
        <Stack gap="xs">
          {text('repository', 'Repository', {
            placeholder: 'example-org/api',
            description: 'owner/name',
            required: true,
          })}
          {text('branch', 'Branch', {
            description: 'A branch name, `*` or empty for any branch. Ignored when an environment is given.',
          })}
          {text('environment', 'Environment (optional)', { description: 'Only jobs that run in this environment.' })}
        </Stack>
      );
    case 'gitlab':
      return (
        <Stack gap="xs">
          {text('projectPath', 'Project path', {
            placeholder: 'example-org/api',
            description: 'group/project',
            required: true,
          })}
          {text('branch', 'Branch', { description: 'A branch name, `*` or empty for any branch.' })}
        </Stack>
      );
    case 'forgejo':
    case 'gitea':
      return (
        <Stack gap="xs">
          {text('repository', 'Repository', {
            placeholder: 'example-org/api',
            description: 'owner/name',
            required: true,
          })}
          {text('branch', 'Branch', { description: 'A branch name, `*` or empty for any branch.' })}
        </Stack>
      );
    case 'kubernetes':
      return (
        <Stack gap="xs">
          {text('namespace', 'Namespace', { required: true })}
          {text('serviceAccount', 'Service account', { required: true })}
        </Stack>
      );
    case 'generic':
      return (
        <Stack gap="xs">
          <Textarea
            label="Required claims"
            description="One claim=value per line; * matches anything. Name at least one claim that identifies the workload."
            autosize
            minRows={2}
            styles={{ input: { fontFamily: 'var(--mantine-font-family-monospace)' } }}
            value={fields.claims}
            onChange={(e) => set('claims')(e.currentTarget.value)}
          />
        </Stack>
      );
  }
}
