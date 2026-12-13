import { Alert, MultiSelect, NumberInput, Select, Stack, Switch, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import { useIdentities, useIssuers, useSaveWorkload, useSpecs } from '../api/hooks';
import type { Issuer, TrustPolicy } from '../api/types';
import {
  buildClaims,
  claimsToFields,
  emptyFields,
  familyFromPolicy,
  missingClaims,
  workloadAudience,
  type TrustFields,
} from '../lib/trust';
import { ClaimFields } from './ClaimFields';
import { FormError } from './FormError';
import { IssuerSelect } from './IssuerSelect';
import { ModalActions } from './ModalActions';
import { QueryState } from './QueryState';

/**
 * Adds or edits a trust policy: which workload tokens are accepted, and which credentials of an identity they may read.
 * With {@code identityId} the identity is fixed (the form is on its page); without it the form asks which one. The
 * governing choice is the issuer that mints the token, picked from the configured issuers ({@link IssuerSelect}); its
 * family decides the claim fields ({@link ClaimFields}). An existing policy whose issuer is no longer in the catalog is
 * still editable through a synthetic "current issuer" entry. Waits for the issuer list so the issuer resolves at once.
 */
export function TrustPolicyForm({
  policy,
  identityId,
  onDone,
}: {
  policy: TrustPolicy | null;
  identityId?: string;
  onDone: () => void;
}) {
  const issuers = useIssuers();
  return (
    <QueryState query={issuers}>
      {(data) => <TrustPolicyFormInner policy={policy} identityId={identityId} onDone={onDone} issuers={data} />}
    </QueryState>
  );
}

function TrustPolicyFormInner({
  policy,
  identityId,
  onDone,
  issuers,
}: {
  policy: TrustPolicy | null;
  identityId?: string;
  onDone: () => void;
  issuers: Issuer[];
}) {
  const identities = useIdentities();
  const specs = useSpecs();
  const save = useSaveWorkload();

  // Editing: use the catalog issuer whose URL matches the policy, else a synthetic entry so the policy stays editable.
  const unlisted: Issuer | null =
    policy && !issuers.some((i) => i.url === policy.issuer)
      ? {
          id: '__current__',
          name: 'Current issuer (not in the catalog)',
          family: familyFromPolicy(policy.issuer, policy.claims),
          baseUrl: null,
          url: policy.issuer,
          builtIn: true,
        }
      : null;
  const options = unlisted ? [unlisted, ...issuers] : issuers;
  const initialIssuer = policy
    ? (issuers.find((i) => i.url === policy.issuer) ?? unlisted)
    : issuers.find((i) => i.id === 'github');

  const [issuerId, setIssuerId] = useState<string>(initialIssuer?.id ?? issuers[0]?.id ?? '');
  const [fields, setFields] = useState<TrustFields>(
    policy && initialIssuer ? claimsToFields(initialIssuer.family, policy.claims) : emptyFields,
  );
  const [problem, setProblem] = useState<string | null>(null);
  const set = (key: keyof TrustFields) => (value: string) => setFields((f) => ({ ...f, [key]: value }));
  const selected = options.find((i) => i.id === issuerId);

  const form = useForm({
    initialValues: {
      name: policy?.name ?? '',
      audience:
        policy?.audience ??
        (identityId ? workloadAudience(window.location.origin, identityId) : window.location.origin),
      userId: policy?.userId ?? identityId ?? '',
      specIds: policy?.specIds ?? ([] as string[]),
      maxTokenAgeMinutes: (policy?.maxTokenAgeMinutes ?? '') as number | '',
      enabled: policy?.enabled ?? true,
    },
  });
  const choosable = (identities.data ?? []).filter((i) => i.active);

  return (
    <form
      onSubmit={form.onSubmit((values) => {
        setProblem(null);
        if (!selected) return setProblem('Choose the issuer that mints the workload’s token.');
        const need = missingClaims(selected.family, fields);
        if (need) return setProblem(`Fill in ${need}.`);
        save.mutate(
          {
            id: policy?.id,
            ...values,
            issuer: selected.url,
            claims: buildClaims(selected.family, fields),
            maxTokenAgeMinutes: values.maxTokenAgeMinutes === '' ? null : values.maxTokenAgeMinutes,
          },
          {
            onSuccess: () => {
              notifications.show({ color: 'green', message: 'Trust policy saved.' });
              onDone();
            },
          },
        );
      })}
    >
      <Stack>
        <TextInput label="Name" required data-autofocus placeholder="api-deploy-main" {...form.getInputProps('name')} />
        <IssuerSelect
          issuers={options}
          value={issuerId}
          onChange={(id) => {
            setProblem(null);
            setIssuerId(id);
          }}
          description="Who mints the workload's OIDC token. Credroster verifies the token against this issuer's keys."
        />
        {selected && <ClaimFields family={selected.family} fields={fields} set={set} />}
        <TextInput
          label="Audience"
          description="The token's aud must include this. Workloads ask their issuer for a token with this audience."
          required
          {...form.getInputProps('audience')}
        />
        {!identityId && (
          <Select
            label="Acts as"
            description="An identity. The workload reads its credentials."
            required
            data={choosable.map((i) => ({ value: i.id, label: i.name }))}
            nothingFoundMessage="No identities yet: create one on Identities"
            {...form.getInputProps('userId')}
          />
        )}
        <MultiSelect
          label="May read"
          description="Some or all of the credentials the identity holds. A spec it holds nothing for gets a 404 until a value is added."
          required
          searchable
          // Archived specs cannot be added, but one the policy already lists stays visible.
          data={(specs.data ?? [])
            .filter((s) => !s.archivedAt || form.values.specIds.includes(s.id))
            .map((s) => ({ value: s.id, label: s.archivedAt ? `${s.name} (archived)` : s.name }))}
          {...form.getInputProps('specIds')}
        />
        <NumberInput
          label="Maximum token age (minutes)"
          description="Optional. Refuse tokens the platform issued longer ago than this, so a long-lived token (Keycloak's default is an hour) cannot be used for that long. Empty means no limit: the token's own expiry decides."
          min={1}
          max={1440}
          allowDecimal={false}
          {...form.getInputProps('maxTokenAgeMinutes')}
        />
        <Switch label="Enabled" {...form.getInputProps('enabled', { type: 'checkbox' })} />
        {problem && <Alert color="red">{problem}</Alert>}
        <FormError error={save.error} />
      </Stack>
      <ModalActions submitLabel="Save" loading={save.isPending} onCancel={onDone} />
    </form>
  );
}
