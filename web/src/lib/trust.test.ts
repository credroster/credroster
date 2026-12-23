import { describe, expect, it } from 'vitest';
import type { IssuerFamily } from '../api/types';
import {
  BUILDKITE_ISSUER,
  buildClaims,
  claimsToFields,
  emptyFields,
  familyFromIssuer,
  familyFromPolicy,
  GITHUB_ISSUER,
  GITLAB_ISSUER,
  isForgejoIssuer,
  isGiteaIssuer,
  missingClaims,
  parseClaims,
  snippet,
  type TrustFields,
  workloadAudience,
} from './trust';

const f = (over: Partial<TrustFields>): TrustFields => ({ ...emptyFields, ...over });

describe('buildClaims', () => {
  it('builds GitHub claims from repository, branch and environment', () => {
    expect(buildClaims('github', f({ repository: 'acme/api', branch: 'main' }))).toEqual({
      repository: 'acme/api',
      ref: 'refs/heads/main',
    });
    expect(buildClaims('github', f({ repository: 'acme/api', branch: '*' }))).toEqual({ repository: 'acme/api' });
    expect(buildClaims('github', f({ repository: 'acme/api', branch: '' }))).toEqual({ repository: 'acme/api' });
    expect(buildClaims('github', f({ repository: 'acme/api', branch: 'main', environment: 'production' }))).toEqual({
      repository: 'acme/api',
      environment: 'production',
    });
  });

  it('treats GitHub Enterprise exactly like GitHub', () => {
    expect(buildClaims('github-enterprise', f({ repository: 'acme/api', branch: 'main' }))).toEqual(
      buildClaims('github', f({ repository: 'acme/api', branch: 'main' })),
    );
  });

  it('builds GitLab, Forgejo, Gitea, Kubernetes and generic claims', () => {
    expect(buildClaims('gitlab', f({ projectPath: 'acme/api', branch: 'main' }))).toEqual({
      project_path: 'acme/api',
      ref: 'main',
    });
    expect(buildClaims('forgejo', f({ repository: 'acme/api', branch: '*' }))).toEqual({ repository: 'acme/api' });
    expect(buildClaims('gitea', f({ repository: 'acme/api', branch: 'main' }))).toEqual({
      repository: 'acme/api',
      ref: 'refs/heads/main',
    });
    expect(buildClaims('kubernetes', f({ namespace: 'payments', serviceAccount: 'api' }))).toEqual({
      sub: 'system:serviceaccount:payments:api',
    });
    expect(buildClaims('generic', f({ claims: 'team=payments\nenv=prod' }))).toEqual({ team: 'payments', env: 'prod' });
  });
});

describe('missingClaims', () => {
  it('requires the identifying field for each family', () => {
    expect(missingClaims('github', f({ repository: 'no-slash' }))).toMatch(/owner\/name/);
    expect(missingClaims('github', f({ repository: 'acme/api' }))).toBeNull();
    expect(missingClaims('gitlab', f({ projectPath: '' }))).toMatch(/project path/);
    expect(missingClaims('kubernetes', f({ namespace: 'ns', serviceAccount: '' }))).toMatch(/service account/);
    expect(missingClaims('generic', f({ claims: '*=*' }))).toMatch(/at least one specific claim/);
    expect(missingClaims('generic', f({ claims: 'team=payments' }))).toBeNull();
  });
});

describe('claimsToFields round-trips buildClaims', () => {
  const cases: { family: IssuerFamily; fields: Partial<TrustFields> }[] = [
    { family: 'github', fields: { repository: 'acme/api', branch: 'main' } },
    { family: 'github', fields: { repository: 'acme/api', branch: '' } },
    { family: 'github', fields: { repository: 'acme/api', branch: '', environment: 'production' } },
    { family: 'github-enterprise', fields: { repository: 'acme/api', branch: 'main' } },
    { family: 'gitlab', fields: { projectPath: 'acme/api', branch: 'main' } },
    { family: 'gitlab', fields: { projectPath: 'acme/api', branch: '' } },
    { family: 'forgejo', fields: { repository: 'acme/api', branch: 'main' } },
    { family: 'gitea', fields: { repository: 'acme/api', branch: '' } },
    { family: 'kubernetes', fields: { namespace: 'payments', serviceAccount: 'api' } },
    { family: 'generic', fields: { claims: 'team=payments\nenv=prod' } },
  ];
  it.each(cases)('round-trips a $family policy', ({ family, fields }) => {
    const built = buildClaims(family, f(fields));
    const back = claimsToFields(family, built);
    expect(buildClaims(family, back)).toEqual(built);
  });
});

describe('familyFromIssuer / familyFromPolicy', () => {
  it('reads the family from the issuer URL', () => {
    expect(familyFromIssuer(GITHUB_ISSUER)).toBe('github');
    expect(familyFromIssuer(`${GITHUB_ISSUER}/acme-corp`)).toBe('github'); // enterprise cloud unique issuer
    expect(familyFromIssuer('https://github.example.com/_services/token')).toBe('github-enterprise');
    expect(familyFromIssuer(GITLAB_ISSUER)).toBe('gitlab');
    expect(familyFromIssuer('https://gitea.example.com/api/actions/oidc')).toBe('gitea');
    expect(familyFromIssuer('https://codeberg.org/api/actions')).toBe('forgejo');
    expect(familyFromIssuer('https://keycloak.example.com/realms/ci')).toBe('generic');
  });

  it('spots Kubernetes from a lone service-account subject', () => {
    expect(familyFromPolicy('https://k8s.example.com', { sub: 'system:serviceaccount:payments:api' })).toBe(
      'kubernetes',
    );
    expect(familyFromPolicy('https://k8s.example.com', { sub: 'not-a-sa' })).toBe('generic');
    expect(familyFromPolicy('https://keycloak.example.com', { team: 'x' })).toBe('generic');
    // The issuer URL wins over the claim heuristic.
    expect(familyFromPolicy(GITHUB_ISSUER, { repository: 'acme/api' })).toBe('github');
  });

  it('keeps the issuer-shape helpers', () => {
    expect(isForgejoIssuer('https://codeberg.org/api/actions')).toBe(true);
    expect(isGiteaIssuer('https://gitea.example.com/api/actions/oidc')).toBe(true);
  });
});

describe('Buildkite', () => {
  const org = '0b6f3c2e-8f4d-4b7a-9c1e-2d3f4a5b6c7d';

  it('pins slugs, or the never-reused ids when given UUIDs, plus the branch and any other claims', () => {
    expect(buildClaims('buildkite', f({ organization: 'example-org', pipeline: 'deploy', branch: 'main' }))).toEqual({
      organization_slug: 'example-org',
      pipeline_slug: 'deploy',
      build_branch: 'main',
    });
    expect(
      buildClaims(
        'buildkite',
        f({ organization: org, pipeline: 'deploy', branch: '*', claims: 'step_key=release\norganization_slug=other' }),
      ),
    ).toEqual({ organization_id: org, pipeline_slug: 'deploy', step_key: 'release', organization_slug: 'other' });
    expect(buildClaims('buildkite', f({ organization: 'example-org', pipeline: 'deploy', branch: '' }))).toEqual({
      organization_slug: 'example-org',
      pipeline_slug: 'deploy',
    });
  });

  it('needs the organization and the pipeline', () => {
    expect(missingClaims('buildkite', f({ organization: 'example-org' }))).toBe(
      'the Buildkite organization and pipeline',
    );
    expect(missingClaims('buildkite', f({ organization: 'example-org', pipeline: 'deploy' }))).toBeNull();
  });

  it('keeps every claim of a policy made earlier as a generic issuer when it is edited', () => {
    const policies: Record<string, string>[] = [
      { organization_slug: 'example-org', pipeline_slug: 'deploy' },
      { organization_id: org, pipeline_id: org, build_branch: 'main', build_source: 'webhook' },
      { organization_slug: 'example-org', organization_id: org, pipeline_slug: '*', step_key: 'deploy' },
      { sub: 'organization:example-org:pipeline:deploy:*', build_branch: '*' },
    ];
    for (const claims of policies) {
      expect(buildClaims('buildkite', claimsToFields('buildkite', claims))).toEqual(claims);
      // Saving it again needs nothing new.
      expect(missingClaims('buildkite', claimsToFields('buildkite', claims))).toBeNull();
    }
    // A malformed id is kept as it was, though the form then asks for the organization.
    const odd = { organization_id: 'not-a-uuid', pipeline_slug: 'deploy' };
    expect(buildClaims('buildkite', claimsToFields('buildkite', odd))).toEqual(odd);
  });

  it('is recognised by its issuer URL', () => {
    expect(familyFromIssuer(BUILDKITE_ISSUER)).toBe('buildkite');
    expect(familyFromIssuer(`${BUILDKITE_ISSUER}/`)).toBe('buildkite');
  });

  it('asks the agent for a token with the audience, escaping $ from pipeline upload, and redacts the value', () => {
    const { code } = snippet(
      'buildkite',
      'https://credroster.example.com/w/id1',
      'https://credroster.example.com',
      'k',
    );
    expect(code).toContain('buildkite-agent oidc request-token --audience https://credroster.example.com/w/id1');
    expect(code).toContain('buildkite-agent redactor add');
    // Every shell variable is written $$, so Buildkite leaves it for the shell.
    expect(code.replace(/\$\$/g, '')).not.toMatch(/\$[({a-z]/);
  });
});

describe('snippets', () => {
  it('produces a snippet with the audience and read URL for every family', () => {
    const families: IssuerFamily[] = [
      'github',
      'github-enterprise',
      'gitlab',
      'forgejo',
      'gitea',
      'buildkite',
      'kubernetes',
      'generic',
    ];
    for (const family of families) {
      const { code } = snippet(
        family,
        'https://credroster.example.com/w/id1',
        'https://credroster.example.com/',
        'deploy-key',
      );
      expect(code).toContain('https://credroster.example.com/api/v1/credentials/deploy-key');
      expect(code).not.toContain('//api/v1'); // the trailing slash on origin is trimmed
    }
  });

  it('gives GitHub Enterprise the GitHub Actions workflow', () => {
    expect(snippet('github-enterprise', 'aud', 'https://c.example.com', 'k').title).toBe(
      'In the GitHub Actions workflow',
    );
  });

  it('puts the audience where each platform wants it', () => {
    const aud = 'https://credroster.example.com/w/id1';
    expect(snippet('github', aud, 'https://c.example.com', 'k').code).toContain(`audience=${aud}`);
    expect(snippet('gitlab', aud, 'https://c.example.com', 'k').code).toContain(`aud: ${aud}`);
    expect(snippet('kubernetes', aud, 'https://c.example.com', 'k').code).toContain(`audience "${aud}"`);
    expect(snippet('generic', aud, 'https://c.example.com', 'k').code).toContain(`audience ${aud}`);
  });
});

describe('helpers', () => {
  it('parses claim=value lines, ignoring blanks and lines without a value', () => {
    expect(parseClaims('a=1\n\nb=2\nc=\n=d')).toEqual({ a: '1', b: '2' });
  });

  it('builds the per-identity workload audience', () => {
    expect(workloadAudience('https://credroster.example.com/', 'id1')).toBe('https://credroster.example.com/w/id1');
  });
});
