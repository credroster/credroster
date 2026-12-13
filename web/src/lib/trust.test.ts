import { describe, expect, it } from 'vitest';
import type { IssuerFamily } from '../api/types';
import {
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

describe('snippets', () => {
  it('produces a snippet with the audience and read URL for every family', () => {
    const families: IssuerFamily[] = [
      'github',
      'github-enterprise',
      'gitlab',
      'forgejo',
      'gitea',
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
