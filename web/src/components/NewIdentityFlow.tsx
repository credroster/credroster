import {
  Alert,
  Anchor,
  Button,
  Code,
  CopyButton,
  Group,
  MultiSelect,
  NumberInput,
  Stack,
  Stepper,
  Text,
  TextInput,
} from '@mantine/core';
import { useState } from 'react';
import { Link } from 'react-router';
import { useCreateIdentity, useChoosableSpecs, useIssuers } from '../api/hooks';
import type { Identity, IssuerFamily } from '../api/types';
import { useOrg } from '../app/OrgContext';
import { buildClaims, emptyFields, missingClaims, snippet, workloadAudience, type TrustFields } from '../lib/trust';
import { uuidv4 } from '../lib/uuid';
import { ClaimFields } from './ClaimFields';
import { FormError } from './FormError';
import { IssuerSelect } from './IssuerSelect';

/**
 * The guided way to set up a workload: name an identity, say what it may read, pick the issuer that mints its token and
 * the claims that identify it, and get the snippet to paste. It creates the identity and its first trust policy together
 * (both or neither); more ways to authenticate are added from the identity's Trust policies and Exchange tokens tabs, and its credential values from
 * its Credentials tab.
 */
export function NewIdentityFlow({ onClose }: { onClose: () => void }) {
  const { link } = useOrg();
  const specs = useChoosableSpecs();
  const create = useCreateIdentity();
  const issuers = useIssuers();
  const [step, setStep] = useState(0);
  const [name, setName] = useState('');
  const [specIds, setSpecIds] = useState<string[]>([]);
  const [issuerId, setIssuerId] = useState('github');
  const [fields, setFields] = useState<TrustFields>(emptyFields);
  // The id is minted here so the audience can embed it before the identity exists; the server creates it with this id.
  const [identityId] = useState(() => uuidv4());
  const [audience, setAudience] = useState(() => workloadAudience(window.location.origin, identityId));
  const [maxAge, setMaxAge] = useState<number | ''>('');
  const [problem, setProblem] = useState<string | null>(null);
  const [created, setCreated] = useState<{
    identity: Identity;
    family: IssuerFamily | null;
    specKey: string | null;
    audience: string;
  } | null>(null);
  const set = (key: keyof TrustFields) => (value: string) => setFields((f) => ({ ...f, [key]: value }));

  const none = issuerId === 'none';
  const selected = issuers.data?.find((i) => i.id === issuerId);

  const next = () => {
    setProblem(null);
    if (!name.trim()) return setProblem('Give the identity a name.');
    setStep(1);
  };

  const submit = () => {
    setProblem(null);
    if (!none) {
      if (!selected) return setProblem('Choose the issuer that mints the workload’s token.');
      if (specIds.length === 0) return setProblem('Choose at least one credential it may read (go back a step).');
      const need = missingClaims(selected.family, fields);
      if (need) return setProblem(`Fill in ${need}.`);
      if (!audience.trim()) return setProblem('Fill in the audience.');
    }
    const trust =
      none || !selected
        ? undefined
        : {
            name: name.trim(),
            issuer: selected.url,
            claims: buildClaims(selected.family, fields),
            audience: audience.trim(),
            specIds,
            maxTokenAgeMinutes: maxAge === '' ? null : maxAge,
            enabled: true,
          };
    create.mutate(
      { name: name.trim(), id: identityId, trust },
      {
        onSuccess: (identity) => {
          setCreated({
            identity,
            family: none || !selected ? null : selected.family,
            specKey: specs.data?.find((s) => s.id === specIds[0])?.key ?? null,
            audience: audience.trim(),
          });
          setStep(2);
        },
      },
    );
  };

  return (
    <Stack>
      <Stepper active={step} size="sm" allowNextStepsSelect={false}>
        <Stepper.Step label="Identity" description="Name and credentials">
          <Stack mt="md">
            <Text size="sm" c="dimmed">
              An identity owns credentials. Workloads and applications act as it to read them, and it is never a person.
            </Text>
            <TextInput
              label="Name"
              required
              data-autofocus
              placeholder="e.g. api-deploy"
              value={name}
              onChange={(e) => setName(e.currentTarget.value)}
            />
            <MultiSelect
              label="May read"
              description="The credentials a workload acting as this identity can read. Add their values on the identity's page afterwards."
              searchable
              data={(specs.data ?? []).map((s) => ({ value: s.id, label: s.name }))}
              value={specIds}
              onChange={setSpecIds}
              nothingFoundMessage="No specs yet: define one on Specs"
            />
            {problem && <Alert color="red">{problem}</Alert>}
            <Group justify="flex-end">
              <Button variant="default" onClick={onClose}>
                Cancel
              </Button>
              <Button onClick={next}>Next</Button>
            </Group>
          </Stack>
        </Stepper.Step>

        <Stepper.Step label="Who may act as it" description="Trust">
          <Stack mt="md">
            <IssuerSelect
              issuers={issuers.data ?? []}
              value={issuerId}
              onChange={setIssuerId}
              noneLabel="Nothing yet — create the identity only"
              description="Who mints the workload's OIDC token. Credroster verifies the token against this issuer's keys."
            />
            {none ? (
              <Text size="sm" c="dimmed">
                The identity is created with no way to authenticate yet. Applications can use exchange tokens, or you
                can add a trust policy later on its Trust policies tab.
              </Text>
            ) : (
              <>
                {selected && <ClaimFields family={selected.family} fields={fields} set={set} />}
                <TextInput
                  label="Audience"
                  description="The token's aud must include this. Workloads ask their platform for a token with this audience. Credroster's own address is the default."
                  required
                  value={audience}
                  onChange={(e) => setAudience(e.currentTarget.value)}
                />
                <NumberInput
                  label="Maximum token age (minutes)"
                  description="Optional. Refuse tokens issued longer ago than this. Empty means no limit."
                  min={1}
                  max={1440}
                  allowDecimal={false}
                  value={maxAge}
                  onChange={(v) => setMaxAge(v === '' ? '' : Number(v))}
                />
              </>
            )}
            {problem && <Alert color="red">{problem}</Alert>}
            <FormError error={create.error} />
            <Group justify="space-between">
              <Button variant="default" onClick={() => setStep(0)}>
                Back
              </Button>
              <Button loading={create.isPending} onClick={submit}>
                Create identity
              </Button>
            </Group>
          </Stack>
        </Stepper.Step>

        <Stepper.Step label="Done" description="Next steps">
          {created && <Created created={created} onClose={onClose} link={link} />}
        </Stepper.Step>
      </Stepper>
    </Stack>
  );
}

function Created({
  created,
  onClose,
  link,
}: {
  created: { identity: Identity; family: IssuerFamily | null; specKey: string | null; audience: string };
  onClose: () => void;
  link: (path: string, as?: string | null) => string;
}) {
  const { identity, family, specKey, audience } = created;
  const origin = window.location.origin;
  const code = family ? snippet(family, audience, origin, specKey ?? '<spec-key>') : null;
  return (
    <Stack mt="md">
      <Alert color="green" title={`${identity.name} created`}>
        {family === null
          ? 'It has no way to authenticate yet. Add a trust policy or an exchange token on its page.'
          : 'The first trust policy is in place.'}
      </Alert>
      {identity.warnings.length > 0 && (
        <Alert color="yellow" title="Next: add the values it will read">
          <Stack gap={4}>
            {identity.warnings.map((w) => (
              <Text key={`${w.code}-${w.specId}`} size="sm">
                {w.message}
              </Text>
            ))}
            <Text size="sm">Open the identity and add them on its Credentials tab.</Text>
          </Stack>
        </Alert>
      )}
      {code && (
        <div>
          <Group justify="space-between" mb={4}>
            <Text size="sm" fw={600}>
              {code.title}
            </Text>
            <CopyButton value={code.code}>
              {({ copied, copy }) => (
                <Button size="compact-sm" variant="default" onClick={copy}>
                  {copied ? 'Copied' : 'Copy'}
                </Button>
              )}
            </CopyButton>
          </Group>
          <Code block aria-label="Snippet">
            {code.code}
          </Code>
        </div>
      )}
      <Group justify="space-between">
        <Anchor component={Link} to={link(`/admin/identities/${identity.id}`, null)} onClick={onClose}>
          Open {identity.name}
        </Anchor>
        <Button onClick={onClose}>Done</Button>
      </Group>
    </Stack>
  );
}
