import { Select } from '@mantine/core';
import { useState } from 'react';
import type { Issuer } from '../api/types';
import { AddIssuerForm } from './AddIssuerForm';
import { FormModal } from './FormModal';

const ADD = '__add__';

/**
 * Picks the OIDC issuer that mints a workload's token — the governing choice of a trust policy, since the issuer is the
 * root of trust and its family decides which claims to ask for. Lists the organization's configured issuers (built-in
 * and self-hosted) and, as a pinned entry, a way to add one inline. {@code noneLabel}, when given, adds a "nothing yet"
 * entry so an identity can be created with no trust.
 */
export function IssuerSelect({
  issuers,
  value,
  onChange,
  noneLabel,
  label = 'Token issuer',
  description,
}: {
  issuers: Issuer[];
  value: string;
  onChange: (issuerId: string) => void;
  noneLabel?: string;
  label?: string;
  description?: string;
}) {
  const [adding, setAdding] = useState(false);
  const builtIn = issuers.filter((i) => i.builtIn);
  const configured = issuers.filter((i) => !i.builtIn);
  const data = [
    ...(noneLabel ? [{ value: 'none', label: noneLabel }] : []),
    ...(builtIn.length ? [{ group: 'Built-in', items: builtIn.map((i) => ({ value: i.id, label: i.name })) }] : []),
    ...(configured.length
      ? [{ group: 'Your issuers', items: configured.map((i) => ({ value: i.id, label: i.name })) }]
      : []),
    { value: ADD, label: '+ Add a new issuer…' },
  ];
  return (
    <>
      <Select
        label={label}
        description={description}
        allowDeselect={false}
        data={data}
        value={value}
        onChange={(v) => {
          if (v === ADD) setAdding(true);
          else if (v !== null) onChange(String(v));
        }}
      />
      <FormModal opened={adding} onClose={() => setAdding(false)} title="Add an issuer" size="lg">
        <AddIssuerForm
          onDone={(created) => {
            setAdding(false);
            if (created) onChange(created.id);
          }}
        />
      </FormModal>
    </>
  );
}
