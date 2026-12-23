/**
 * How a workload proves who it is, as a form a person can fill in. The governing choice is the **issuer** — who mints
 * and signs the workload's OIDC token — which the person picks from the configured issuers (People and workloads → Identities →
 * Issuers). The issuer's `family` decides which claim fields to show; those become the required claims, and together
 * with the issuer's URL and an audience they are a trust policy. Pure functions, so claims and snippets are tested
 * without a browser.
 */

import type { IssuerFamily } from '../api/types';

export const GITHUB_ISSUER = 'https://token.actions.githubusercontent.com';
export const GITLAB_ISSUER = 'https://gitlab.com';
export const BUILDKITE_ISSUER = 'https://agent.buildkite.com';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Whether an issuer looks like a Forgejo instance's: its address followed by /api/actions. */
export function isForgejoIssuer(issuer: string): boolean {
  return /^https?:\/\/.+\/api\/actions$/.test(issuer);
}

/** Whether an issuer looks like a Gitea instance's: its address followed by /api/actions/oidc. */
export function isGiteaIssuer(issuer: string): boolean {
  return /^https?:\/\/.+\/api\/actions\/oidc$/.test(issuer);
}

/**
 * The default audience for a trust policy: Credroster's address plus the identity (`/w/<id>`). Keeping Credroster's origin
 * means the aud still identifies Credroster (so a token can't be replayed elsewhere), while the id lets a request be
 * matched against just that identity's policies.
 */
export function workloadAudience(origin: string, identityId: string): string {
  return `${origin.replace(/\/+$/, '')}/w/${identityId}`;
}

/** A short label for an issuer family, for tables and snippet titles. */
export const FAMILY_LABELS: Record<IssuerFamily, string> = {
  github: 'GitHub Actions',
  'github-enterprise': 'GitHub Enterprise',
  gitlab: 'GitLab CI',
  gitea: 'Gitea Actions',
  forgejo: 'Forgejo Actions',
  buildkite: 'Buildkite',
  kubernetes: 'Kubernetes',
  generic: 'OIDC issuer',
};

/** What a person fills in. Only the fields of the chosen issuer's family matter; the issuer URL comes from the issuer. */
export interface TrustFields {
  /** GitHub(+Enterprise), Forgejo or Gitea: owner/name. */
  repository: string;
  /** A branch name, `*` for any, or empty for any branch. */
  branch: string;
  /** GitHub(+Enterprise): an environment name (instead of a branch). */
  environment: string;
  /** GitLab: group/project. */
  projectPath: string;
  /** Buildkite: the organization's and pipeline's slug or UUID. */
  organization: string;
  pipeline: string;
  /** Kubernetes. */
  namespace: string;
  serviceAccount: string;
  /** Generic: `claim=value` lines. Buildkite: any claims beyond the organization, pipeline and branch. */
  claims: string;
}

export const emptyFields: TrustFields = {
  repository: '',
  branch: 'main',
  environment: '',
  projectPath: '',
  organization: '',
  pipeline: '',
  namespace: '',
  serviceAccount: '',
  claims: '',
};

/** The family that mints a token for this issuer URL (claims aside), for labelling and snippets. */
export function familyFromIssuer(issuer: string): IssuerFamily {
  if (issuer === GITHUB_ISSUER || issuer.startsWith(`${GITHUB_ISSUER}/`)) return 'github';
  if (/^https?:\/\/.+\/_services\/token$/.test(issuer)) return 'github-enterprise';
  if (issuer === GITLAB_ISSUER) return 'gitlab';
  if (issuer.replace(/\/+$/, '') === BUILDKITE_ISSUER) return 'buildkite';
  if (isGiteaIssuer(issuer)) return 'gitea';
  if (isForgejoIssuer(issuer)) return 'forgejo';
  return 'generic';
}

/**
 * The family of an existing policy, from its issuer and claims. The issuer URL settles the git platforms; a lone
 * `sub=system:serviceaccount:...` claim marks Kubernetes; anything else is generic.
 */
export function familyFromPolicy(issuer: string, claims: Record<string, string>): IssuerFamily {
  const byUrl = familyFromIssuer(issuer);
  if (byUrl !== 'generic') return byUrl;
  const keys = Object.keys(claims);
  if (keys.length === 1 && claims.sub && /^system:serviceaccount:[^:]+:[^:]+$/.test(claims.sub)) return 'kubernetes';
  return 'generic';
}

/** The required claims for an issuer family. The issuer URL is the chosen issuer's, not built here. */
export function buildClaims(family: IssuerFamily, f: TrustFields): Record<string, string> {
  switch (family) {
    case 'github':
    case 'github-enterprise': {
      const claims: Record<string, string> = { repository: f.repository.trim() };
      if (f.environment.trim()) claims.environment = f.environment.trim();
      else if (f.branch.trim() && f.branch.trim() !== '*') claims.ref = `refs/heads/${f.branch.trim()}`;
      return claims;
    }
    case 'gitlab': {
      const claims: Record<string, string> = { project_path: f.projectPath.trim() };
      if (f.branch.trim() && f.branch.trim() !== '*') claims.ref = f.branch.trim();
      return claims;
    }
    case 'forgejo':
    case 'gitea': {
      const claims: Record<string, string> = { repository: f.repository.trim() };
      if (f.branch.trim() && f.branch.trim() !== '*') claims.ref = `refs/heads/${f.branch.trim()}`;
      return claims;
    }
    case 'buildkite': {
      // A UUID pins the *_id claim, which Buildkite never reuses; anything else is a slug.
      const organization = f.organization.trim();
      const pipeline = f.pipeline.trim();
      const claims: Record<string, string> = {};
      if (organization) claims[UUID.test(organization) ? 'organization_id' : 'organization_slug'] = organization;
      if (pipeline) claims[UUID.test(pipeline) ? 'pipeline_id' : 'pipeline_slug'] = pipeline;
      if (f.branch.trim() && f.branch.trim() !== '*') claims.build_branch = f.branch.trim();
      for (const [k, v] of Object.entries(parseClaims(f.claims))) if (!(k in claims)) claims[k] = v;
      return claims;
    }
    case 'kubernetes':
      return { sub: `system:serviceaccount:${f.namespace.trim()}:${f.serviceAccount.trim()}` };
    case 'generic':
      return parseClaims(f.claims);
  }
}

/** What is missing before claims can be built for this family, or null when complete. */
export function missingClaims(family: IssuerFamily, f: TrustFields): string | null {
  switch (family) {
    case 'github':
    case 'github-enterprise':
    case 'forgejo':
    case 'gitea':
      return f.repository.trim().includes('/') ? null : 'the repository, as owner/name';
    case 'gitlab':
      return f.projectPath.trim() ? null : 'the project path, as group/project';
    case 'buildkite':
      // A policy pinned by its subject alone (made before Buildkite was built in) stays valid as it is.
      return (f.organization.trim() && f.pipeline.trim()) || 'sub' in parseClaims(f.claims)
        ? null
        : 'the Buildkite organization and pipeline';
    case 'kubernetes':
      return f.namespace.trim() && f.serviceAccount.trim() ? null : 'the namespace and service account';
    case 'generic':
      return Object.values(parseClaims(f.claims)).some((v) => v.replace(/\*/g, '').trim())
        ? null
        : 'at least one specific claim';
  }
}

/** The fields that reproduce an existing policy's claims, for editing it (the inverse of {@link buildClaims}). */
export function claimsToFields(family: IssuerFamily, claims: Record<string, string>): TrustFields {
  const branchOf = (ref: string | undefined): string =>
    ref === undefined ? '' : ref.startsWith('refs/heads/') ? ref.slice('refs/heads/'.length) : ref;
  const f: TrustFields = { ...emptyFields, branch: '' };
  switch (family) {
    case 'github':
    case 'github-enterprise':
      f.repository = claims.repository ?? '';
      if (claims.environment) f.environment = claims.environment;
      else f.branch = branchOf(claims.ref);
      return f;
    case 'forgejo':
    case 'gitea':
      f.repository = claims.repository ?? '';
      f.branch = branchOf(claims.ref);
      return f;
    case 'gitlab':
      f.projectPath = claims.project_path ?? '';
      f.branch = claims.ref ?? '';
      return f;
    case 'buildkite': {
      // Keep every claim: the ones the fields cannot show go in the other claims, so saving changes nothing.
      const rest = new Map(Object.entries(claims));
      const take = (key: string, uuid: boolean): string | null => {
        const value = rest.get(key);
        if (value === undefined || UUID.test(value) !== uuid) return null;
        rest.delete(key);
        return value;
      };
      f.organization = take('organization_id', true) ?? take('organization_slug', false) ?? '';
      f.pipeline = take('pipeline_id', true) ?? take('pipeline_slug', false) ?? '';
      const branch = rest.get('build_branch');
      if (branch !== undefined && branch !== '*') {
        f.branch = branch;
        rest.delete('build_branch');
      }
      f.claims = [...rest].map(([k, v]) => `${k}=${v}`).join('\n');
      return f;
    }
    case 'kubernetes': {
      const m = /^system:serviceaccount:([^:]+):([^:]+)$/.exec(claims.sub ?? '');
      if (m) {
        f.namespace = m[1]!;
        f.serviceAccount = m[2]!;
      }
      return f;
    }
    case 'generic':
      f.claims = Object.entries(claims)
        .map(([k, v]) => `${k}=${v}`)
        .join('\n');
      return f;
  }
}

/** `claim=value` lines to a map; blank lines and lines without `=` are ignored. */
export function parseClaims(text: string): Record<string, string> {
  const out: Record<string, string> = {};
  for (const line of text.split('\n')) {
    const i = line.indexOf('=');
    if (i > 0 && line.slice(i + 1).trim()) out[line.slice(0, i).trim()] = line.slice(i + 1).trim();
  }
  return out;
}

/**
 * What the workload runs to read a credential: one call, its platform's token as the bearer. {@code audience} is the
 * value the workload asks its platform to put in the token's aud (the policy's audience, per-identity); {@code origin}
 * is Credroster's address, where the credential is read; {@code specKey} the credential to read. GitHub Enterprise uses
 * the same workflow as GitHub; a generic issuer gets a neutral example.
 */
export function snippet(
  family: IssuerFamily,
  audience: string,
  origin: string,
  specKey: string,
): { title: string; code: string } {
  const url = `${origin.replace(/\/+$/, '')}/api/v1/credentials/${specKey}`;
  switch (family) {
    case 'github':
    case 'github-enterprise':
      return {
        title: 'In the GitHub Actions workflow',
        code: `permissions:
  id-token: write   # lets the job ask GitHub for an OIDC token
  contents: read

steps:
  - name: Read ${specKey} from Credroster
    run: |
      oidc=$(curl -sf -H "Authorization: bearer $ACTIONS_ID_TOKEN_REQUEST_TOKEN" \\
        "$ACTIONS_ID_TOKEN_REQUEST_URL&audience=${audience}" | jq -r .value)
      value=$(curl -sf -H "Authorization: Bearer $oidc" ${url} | jq -r .value)
      echo "::add-mask::$value"`,
      };
    case 'gitlab':
      return {
        title: 'In .gitlab-ci.yml',
        code: `deploy:
  id_tokens:
    CREDROSTER_ID_TOKEN:
      aud: ${audience}
  script:
    - value=$(curl -sf -H "Authorization: Bearer $CREDROSTER_ID_TOKEN" ${url} | jq -r .value)`,
      };
    case 'forgejo':
      return {
        title: 'In the Forgejo Actions workflow',
        code: `enable-openid-connect: true   # lets the jobs ask Forgejo for an OIDC token

jobs:
  read:
    runs-on: docker
    steps:
      - name: Read ${specKey} from Credroster
        run: |
          oidc=$(curl -sf -H "Authorization: bearer $ACTIONS_ID_TOKEN_REQUEST_TOKEN" \\
            "$ACTIONS_ID_TOKEN_REQUEST_URL&audience=${audience}" | jq -r .value)
          value=$(curl -sf -H "Authorization: Bearer $oidc" ${url} | jq -r .value)
          echo "::add-mask::$value"`,
      };
    case 'gitea':
      return {
        title: 'In the Gitea Actions workflow',
        code: `permissions:
  id-token: write   # lets the job ask Gitea for an OIDC token
  contents: read

steps:
  - name: Read ${specKey} from Credroster
    run: |
      oidc=$(curl -sf -H "Authorization: bearer $ACTIONS_ID_TOKEN_REQUEST_TOKEN" \\
        "$ACTIONS_ID_TOKEN_REQUEST_URL&audience=${audience}" | jq -r .value)
      value=$(curl -sf -H "Authorization: Bearer $oidc" ${url} | jq -r .value)
      echo "::add-mask::$value"`,
      };
    case 'buildkite':
      return {
        title: 'In pipeline.yml (or use the Credroster Buildkite plugin)',
        code: `# $$ stops Buildkite filling in the variables when the pipeline is uploaded.
steps:
  - label: Read ${specKey} from Credroster
    command: |
      oidc="$$(buildkite-agent oidc request-token --audience ${audience})"
      value="$$(curl -sf -H "Authorization: Bearer $$oidc" ${url} | jq -r .value)"
      printf '%s' "$$value" | buildkite-agent redactor add`,
      };
    case 'kubernetes':
      return {
        title: 'In the pod (mount a projected service account token with this audience)',
        code: `# volume: a serviceAccountToken projection with audience "${audience}" at /var/run/secrets/credroster/token
value=$(curl -sf -H "Authorization: Bearer $(cat /var/run/secrets/credroster/token)" ${url} | jq -r .value)`,
      };
    case 'generic':
      return {
        title: 'Wherever the workload runs',
        code: `# $OIDC_TOKEN is the token your issuer gives the workload, for audience ${audience}
value=$(curl -sf -H "Authorization: Bearer $OIDC_TOKEN" ${url} | jq -r .value)`,
      };
  }
}
