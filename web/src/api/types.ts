// Mirrors the JSON of the browser API (dev.credroster.web.api.ApiDtos). Every field is always present; absent values
// are null. Timestamps are ISO-8601 strings.

export interface UserInfo {
  name: string;
  email: string;
}

export interface Session {
  authenticated: boolean;
  user: UserInfo | null;
  oidcLoginPath: string;
}

export interface ActingAs {
  id: string;
  name: string;
  /** IDENTITY or TEAM. */
  kind: 'IDENTITY' | 'TEAM';
  /** Whether the signed-in person may add, rotate and revoke its values (a team's members only read them). */
  canManage: boolean;
}

/** A team the signed-in person is in, as the identity provider says for this session. */
export interface ContextTeam {
  id: string;
  key: string;
  name: string;
  teamAdmin: boolean;
}

/** What makes a team: a claim (null: the group claims) and a prefix (null: every value). */
export interface TeamRule {
  enabled: boolean;
  claim: string | null;
  prefix: string | null;
}

/** Someone Credroster last saw in a team, or one of its team admins. */
export interface TeamPerson {
  id: string;
  name: string;
  email: string | null;
  /** SIGN_IN or SCIM for members; empty for the team admins list. */
  source: string;
  /** When last seen; for a team admin, when assigned. */
  seenAt: string;
  teamAdmin: boolean;
}

export interface Team {
  id: string;
  key: string;
  name: string;
  /** The identity provider's value the rule matched. */
  value: string;
  status: 'ACTIVE' | 'DEACTIVATED';
  active: boolean;
  /** SCIM when the team follows a SCIM group, otherwise SIGN_IN. */
  source: 'SCIM' | 'SIGN_IN';
  member: boolean;
  teamAdmin: boolean;
  admins: TeamPerson[];
  seenMembers: number;
  createdAt: string;
  /** The name of the SCIM group the team follows, if any. */
  scimGroup: string | null;
  /** For global admins: SCIM groups with the team's name that it could follow (a global admin links one). */
  scimCandidates: ScimCandidate[];
}

/** A SCIM group with a team's name: its identity provider id and member count tell duplicates apart. */
export interface ScimCandidate {
  id: string;
  name: string;
  externalId: string | null;
  members: number;
}

export interface Context {
  orgName: string;
  orgCode: string;
  userName: string;
  admin: boolean;
  acting: ActingAs | null;
  /** Who to ask about Credroster, as set on the Settings page. */
  contactName: string | null;
  contactEmail: string | null;
  /** Admin notices waiting to be looked at (always 0 for people who are not admins). */
  openNotices: number;
  /** This build's version, for the line at the bottom of the navigation. */
  version: string;
  /** Where this build's source is (credroster.source-url). */
  sourceUrl: string;
  /** The teams the person is in, as the identity provider says for this session. */
  teams: ContextTeam[];
}

export type CredentialState = 'PENDING' | 'ACTIVE' | 'DEGRADED' | 'EXPIRED' | 'REVOKED' | 'REJECTED';

export interface Credential {
  id: string;
  specId: string;
  specName: string;
  source: string;
  state: CredentialState;
  reason: string | null;
  verification: 'VERIFIED' | 'ATTESTED' | null;
  sourceSubject: string | null;
  lastValidatedAt: string | null;
  expiry: string | null;
  pending: boolean;
  revealable: boolean;
  revocable: boolean;
  createdAt: string;
  /** Revoked because a newer value for the same spec passed its check. */
  replaced: boolean;
  /** What revoking it at the source did, once it was revoked in Credroster. */
  sourceRevocation: 'REVOKED' | 'REQUESTED' | 'FAILED' | 'UNSUPPORTED' | null;
  /** The access review that flagged this value because nobody answered for it, if any. */
  flaggedIn: string | null;
  /**
   * Its source's address changed since the value was added, so Credroster does not send the value there (no checks, no
   * revocation) until its owner confirms. Applications still read it.
   */
  destinationHeld: boolean;
  /** The hosts the source now sends values to, when held; empty means the source's built-in address. */
  destinationHosts: string[];
  /** A check with the source is running or due within seconds (asked for by hand, or because its spec changed). */
  checking: boolean;
  /** It still holds a value and is not held back, so it can be checked again by hand. */
  recheckable: boolean;
}

export interface Spec {
  id: string;
  name: string;
  /** What applications use: /api/v1/credentials/{key}. Fixed once the spec exists. */
  key: string;
  source: string;
  description: string | null;
  instructions: string | null;
  scopes: string[];
  allowUnverified: boolean;
  /** Whether a value replaced by a newer one is also revoked at the source. */
  revokeReplaced: boolean;
  /** When the spec was archived: hidden from pickers and closed to new credentials, with its history kept. */
  archivedAt: string | null;
}

export interface GuideStep {
  kind: 'text' | 'link';
  text: string;
  url: string | null;
}

export interface Guide {
  spec: Spec;
  steps: GuideStep[];
}

export interface Token {
  id: string;
  application: string;
  specs: string[];
  expiry: string;
  status: 'ACTIVE' | 'EXPIRED' | 'REVOKED';
  lastUsedAt: string | null;
  active: boolean;
}

export interface Tokens {
  tokens: Token[];
  maxHours: number;
  defaultHours: number;
}

export interface CreatedToken {
  token: Token;
  value: string;
}

/** A CLI session from `credroster login` (signing in with the browser). */
export interface CliSession {
  id: string;
  client: string;
  createdAt: string;
  expiry: string;
  lastUsedAt: string | null;
  status: 'ACTIVE' | 'EXPIRED' | 'REVOKED';
  active: boolean;
}

export interface CliSessions {
  sessions: CliSession[];
  /** How long a new session lasts. */
  hours: number;
}

export interface CliAuthorized {
  code: string;
  hours: number;
}

export interface Source {
  /** github, apikey, or apikey:<key> for a named API key source. */
  id: string;
  name: string;
  kind: 'builtin' | 'apikey';
  baseUrl: string | null;
  settings: Record<string, string>;
  scopes: SourceScopes;
  /** Whether Credroster can revoke this source's credentials at the source. */
  revokes: boolean;
}

/**
 * Whether a source's specs have scopes. Not checked: there are none (API keys). Checked with groups: pick from them;
 * a group's parent includes its scopes. Checked without groups: free-form.
 */
export interface SourceScopes {
  checked: boolean;
  groups: { parent: string | null; scopes: string[] }[];
}

export interface ApiKeyPreset {
  id: string;
  name: string;
  settings: Record<string, string>;
  note: string;
}

export interface User {
  id: string;
  name: string;
  email: string | null;
  type: 'PERSON' | 'IDENTITY';
  status: 'ACTIVE' | 'DEACTIVATED';
  active: boolean;
  /** A service identity rather than a person. */
  identity: boolean;
  admin: boolean;
  /** The signed-in admin's own row. */
  you?: boolean;
}

/** MANAGED (Credroster's platform store), MEMORY, or a backend's type such as 'aws' or 'bao'. */
export type StoreMode = string;

/** A setting a secret store backend asks for. */
export interface StoreField {
  name: string;
  label: string;
  required: boolean;
  /** Kept in Credroster's own secret store; only whether it is set is ever returned. */
  secret: boolean;
  description: string | null;
  placeholder: string | null;
  /** Allowed values, for a choice. */
  options: string[];
  defaultValue: string | null;
  /** 'setting=value': the field applies only then. */
  onlyWhen: string | null;
}

export interface StoreBackend {
  type: string;
  name: string;
  fields: StoreField[];
}

export interface SecretStoreSettings {
  mode: StoreMode;
  availableModes: StoreMode[];
  locked: boolean;
  lockedReason: string | null;
  backends: StoreBackend[];
  /** The current backend's saved settings. */
  settings: Record<string, string>;
  /** Which of the current backend's secrets are stored. */
  secretsSet: string[];
}

/** The outcome of a "test connectivity" check against the configured secret store. */
export interface SecretStoreTestResult {
  ok: boolean;
  message: string;
}

export interface TokenSettings {
  maxHours: number;
  defaultHours: number;
}

export interface ProfileSettings {
  name: string;
  domain: string | null;
  contactName: string | null;
  contactEmail: string | null;
}

/** An admin person. Bootstrap admins come from configuration and cannot be removed here; their id is null until they sign in. */
export interface AdminPerson {
  id: string | null;
  name: string;
  email: string;
  bootstrap: boolean;
}

export interface AdminSettings {
  /** Stored and edited on the Settings page. */
  groups: string[];
  /** From configuration: always admins, not editable here. */
  configuredGroups: string[];
  people: AdminPerson[];
}

export interface Settings {
  orgName: string;
  orgCode: string;
  profile: ProfileSettings;
  admins: AdminSettings;
  secretStore: SecretStoreSettings;
  tokens: TokenSettings;
}

export type AuditSeverity = 'info' | 'notice' | 'warning';

/** An audit entry in the shape exports and streams carry (schema 1). */
export interface AuditRecord {
  id: string;
  time: string;
  organization: string;
  action: string;
  severity: AuditSeverity;
  /** type: person, token (an application), workload, api-key, system (SCIM, access reviews), credroster, identity. */
  actor: { type: string; id: string | null; name: string | null };
  subject: { id: string; name: string } | null;
  target: { type: string | null; id: string | null } | null;
  /** The action's structured fields; absent on entries older than them. */
  data: Record<string, unknown> | null;
  detail: string | null;
  schema: number;
}

export interface AuditPage {
  entries: AuditRecord[];
  nextCursor: string | null;
}

export interface AuditActionInfo {
  name: string;
  description: string;
  severity: AuditSeverity;
  /** The severity depends on what happened (a check that degraded a credential is a warning). */
  dependsOnData: boolean;
  fields: string[];
}

export interface AuditFilters {
  from: string | null;
  to: string | null;
  actions: string[];
  minSeverity: AuditSeverity | null;
}

export interface AuditRetention {
  /** Null keeps entries forever. */
  retentionDays: number | null;
  minimumDays: number;
  /** No purge before this, after a change. */
  purgeAfter: string | null;
  /** Entries before this go at the next purge. */
  cutoff: string | null;
  /** The stream whose undelivered entries hold the cutoff back. */
  heldBackBy: string | null;
  toDelete: number;
  oldestEntry: string | null;
}

export interface AuditStream {
  id: string;
  name: string;
  kind: 'HTTP' | 'SYSLOG';
  url: string | null;
  headerName: string | null;
  /** The value itself is never returned. */
  headerValueSet: boolean;
  preset: string | null;
  gzip: boolean;
  host: string | null;
  port: number | null;
  transport: 'TLS' | 'TCP' | 'UDP' | null;
  caPem: string | null;
  actions: string[];
  minSeverity: AuditSeverity | null;
  enabled: boolean;
  cursorAt: string;
  lastSuccessAt: string | null;
  failingSince: string | null;
  lastError: string | null;
  /** Entries waiting to be sent. */
  backlog: number;
  createdAt: string;
}

export interface SaveAuditStream {
  name: string;
  kind: 'HTTP' | 'SYSLOG';
  url: string | null;
  headerName: string | null;
  /** Null keeps the stored value; empty removes it. */
  headerValue: string | null;
  preset: string | null;
  gzip: boolean;
  host: string | null;
  port: number | null;
  transport: string | null;
  caPem: string | null;
  actions: string[];
  minSeverity: string | null;
  enabled: boolean;
  /** Only when created: send entries from then on (up to 400 days back). */
  startFrom: string | null;
}

export interface AuditStreamPreset {
  id: string;
  name: string;
  kind: 'HTTP' | 'SYSLOG';
  url: string | null;
  headerName: string | null;
  headerValuePrefix: string | null;
  hint: string;
}

/**
 * Something reading a spec: an application through one of the owner's exchange tokens (id is the token, it has an expiry),
 * or workloads let in by a trust policy (id is the policy, status ACTIVE or DISABLED, no expiry).
 */
export interface Dependent {
  id: string;
  kind: 'TOKEN' | 'WORKLOAD';
  application: string;
  status: 'ACTIVE' | 'EXPIRED' | 'REVOKED' | 'DISABLED';
  expiry: string | null;
  lastReadAt: string | null;
  /** Reads in the last 30 days. */
  recentReads: number;
}

/** The applications reading one spec's credential. */
export interface SpecUsage {
  specId: string;
  specName: string;
  specKey: string;
  source: string;
  current: { id: string; state: CredentialState; sourceSubject: string | null; expiry: string | null } | null;
  dependents: Dependent[];
}

/** What would stop working without a person. */
export interface PersonImpact {
  userId: string;
  name: string;
  email: string | null;
  specs: SpecUsage[];
  applications: string[];
  sourceAccounts: string[];
  activeTokens: number;
  recentReadDays: number;
}

/** What offboarding someone did. */
export interface OffboardingReport {
  userName: string;
  email: string | null;
  startedByName: string | null;
  credentials: {
    credentialId: string;
    specName: string;
    source: string;
    sourceSubject: string | null;
    /** REVOKED, REQUESTED, UNSUPPORTED, FAILED, or ERROR. */
    result: string;
    note: string | null;
  }[];
  tokens: { tokenId: string; application: string; revoked: boolean }[];
  /** Applications that read the person's credentials and need a new owner for them. */
  affected: { application: string; specName: string; specKey: string }[];
}

export interface Offboarding {
  id: string;
  userId: string;
  startedAt: string;
  report: OffboardingReport;
  /** Credentials someone has to revoke at the source by hand. */
  toRevokeByHand: number;
}

/** What a leaked value is: credentials (in any state) and/or an exchange token. */
export interface LeakReport {
  credentials: {
    credentialId: string;
    state: CredentialState;
    reason: string | null;
    specName: string;
    specKey: string;
    source: string;
    sourceSubject: string | null;
    ownerId: string;
    ownerName: string;
    ownerEmail: string | null;
    ownerIdentity: boolean;
    ownerActive: boolean;
    revocable: boolean;
    dependents: Dependent[];
  }[];
  token: {
    tokenId: string;
    application: string;
    status: 'ACTIVE' | 'EXPIRED' | 'REVOKED';
    ownerId: string;
    ownerName: string;
  } | null;
}

/** A workload identity trust policy: which OIDC tokens are exchanged for what. */
export interface TrustPolicy {
  id: string;
  name: string;
  issuer: string;
  audience: string;
  claims: Record<string, string>;
  /** The identity the workload acts as. */
  userId: string;
  specIds: string[];
  /** Refuse OIDC tokens issued longer ago than this; null for no limit. */
  maxTokenAgeMinutes: number | null;
  enabled: boolean;
  /** Set only in a save response: names of other policies a token could match at the same time as this one. */
  overlaps?: string[];
}

/** A platform family a configured issuer belongs to: it sets the derived issuer URL and the claims that identify a pipeline. */
export type IssuerFamily = 'github' | 'github-enterprise' | 'gitlab' | 'gitea' | 'forgejo' | 'kubernetes' | 'generic';

/** A named OIDC issuer an admin configured once and reuses in trust policies. Built-in ones cannot be edited or removed. */
export interface Issuer {
  id: string;
  name: string;
  family: IssuerFamily;
  /** The instance address a self-hosted issuer was configured with; null for the built-ins and GitHub. */
  baseUrl: string | null;
  /** The real issuer URL a token's `iss` must equal, derived from the family and address. */
  url: string;
  builtIn: boolean;
}

/** Something about an identity an admin should look at. */
export interface IdentityWarning {
  /** POLICY_SPEC_NOT_HELD, CREDENTIAL_UNREAD or POLICY_IDENTITY_OFF. */
  code: string;
  message: string;
  policyId: string | null;
  specId: string | null;
}

/** A service identity: owns credentials; trust policies and exchange tokens act as it. Deactivated, never deleted. */
export interface Identity {
  id: string;
  name: string;
  active: boolean;
  createdAt: string;
  /** How many specs it holds an active credential for. */
  credentials: number;
  trustPolicies: number;
  activeTokens: number;
  warnings: IdentityWarning[];
}

/** An admin API key for automation (Terraform, CI). The value is never returned here, only its status. */
export interface ApiKey {
  id: string;
  name: string;
  /** The admin who created it, if still resolvable. */
  createdBy: string | null;
  createdAt: string;
  expiresAt: string;
  lastUsedAt: string | null;
  status: 'ACTIVE' | 'EXPIRED' | 'REVOKED';
  /** admin, or audit:read (reads the audit log and reports only). */
  scope: 'admin' | 'audit:read';
}

/** A newly created admin API key: the value is shown once and never returned again. */
export interface CreatedApiKey {
  key: ApiKey;
  value: string;
}

/** The first way to authenticate as a new identity, sent with it so both are created or neither. */
export interface NewIdentityTrust {
  name: string;
  issuer: string;
  audience: string;
  claims: Record<string, string>;
  specIds: string[];
  maxTokenAgeMinutes: number | null;
  enabled: boolean;
}

// ---- notifications ----

export type SmtpSecurity = 'STARTTLS' | 'TLS' | 'NONE';

export interface NotificationSettings {
  /** Whether people are emailed about their own credentials and tokens. */
  ownerEmails: boolean;
  /** Whether a server and a from address are set, so email can be sent. */
  emailConfigured: boolean;
  smtpHost: string | null;
  smtpPort: number | null;
  smtpSecurity: SmtpSecurity | null;
  smtpUsername: string | null;
  /** The password itself is never returned. */
  smtpPasswordSet: boolean;
  fromAddress: string | null;
  fromName: string | null;
  /** Active people Credroster has no email address for. */
  peopleWithoutEmail: number;
  /** Whether this server allows unencrypted SMTP (development, or a relay on a private network). */
  unencryptedAllowed: boolean;
}

export interface SaveNotificationSettings {
  ownerEmails: boolean;
  smtpHost: string | null;
  smtpPort: number | null;
  smtpSecurity: SmtpSecurity | null;
  smtpUsername: string | null;
  /** Blank keeps the stored password. */
  smtpPassword: string | null;
  fromAddress: string | null;
  fromName: string | null;
}

export interface NotificationEventInfo {
  name: string;
  description: string;
}

export interface NotificationChannel {
  id: string;
  name: string;
  address: string;
  events: string[];
  enabled: boolean;
  createdAt: string;
  lastSentAt: string | null;
  /** Set when the most recent email to this channel failed. */
  lastError: string | null;
}

export interface SaveNotificationChannel {
  name: string;
  address: string;
  events: string[];
  enabled: boolean;
}

export interface NotificationDelivery {
  id: string;
  recipient: string;
  /** The channel's name, or null for an email to a person about their own credentials. */
  channel: string | null;
  event: string;
  subject: string;
  status: 'PENDING' | 'SENT' | 'FAILED';
  attempts: number;
  lastError: string | null;
  createdAt: string;
  sentAt: string | null;
}

export interface AdminNotice {
  id: string;
  event: string;
  title: string;
  /** The facts, one per line. */
  summary: string;
  /** A path within the organization's pages. */
  link: string | null;
  createdAt: string;
}

export interface TestResult {
  ok: boolean;
  message: string;
}

// ---- access reviews ----

export type ReviewScope = 'ALL' | 'SOURCE';
export type DeadlineAction = 'REVOKE' | 'FLAG';
export type ReviewStatus = 'OPEN' | 'CLOSED' | 'CANCELLED';
export type ReviewItemStatus =
  'PENDING' | 'CONFIRMED' | 'REVOKED' | 'AUTO_REVOKED' | 'FLAGGED' | 'GONE' | 'ERROR' | 'CANCELLED';

export interface AccessReview {
  id: string;
  name: string;
  scope: ReviewScope;
  /** The source a SOURCE review covers. */
  source: string | null;
  deadline: string;
  deadlineAction: DeadlineAction;
  status: ReviewStatus;
  startedBy: string;
  startedAt: string;
  closedBy: string | null;
  closedAt: string | null;
  items: number;
  /** Items someone answered (the owner, or an admin). */
  answered: number;
  counts: Partial<Record<ReviewItemStatus, number>>;
}

/** What the reviewer was shown when the review started. Never changes afterwards. */
export interface ReviewSnapshot {
  ownerName: string;
  ownerIdentity: boolean;
  specName: string;
  specKey: string;
  scopes: string[];
  source: string;
  sourceAccount: string | null;
  state: string;
  stateReason: string | null;
  verification: 'VERIFIED' | 'ATTESTED' | null;
  expiry: string | null;
  valueCreatedAt: string;
  lastReadAt: string | null;
  recentReads: number;
  readers: string[];
}

export interface ReviewItem {
  id: string;
  ownerId: string;
  ownerName: string;
  ownerIdentity: boolean;
  snapshot: ReviewSnapshot;
  status: ReviewItemStatus;
  decidedBy: string | null;
  /** An admin answered for a person. */
  decidedForOwner: boolean;
  decidedAt: string | null;
  note: string | null;
  outcome: string | null;
}

export interface ReviewSummary {
  counts: Partial<Record<ReviewItemStatus, number>>;
  unanswered: string[];
  revokedWhileInUse: { owner: string; spec: string; applications: string[] }[];
}

export interface AccessReviewDetail {
  review: AccessReview;
  summary: ReviewSummary | null;
  items: ReviewItem[];
}

export interface ReviewPreview {
  credentials: number;
  owners: number;
  identityCredentials: number;
}

export interface MyReviewItem {
  reviewId: string;
  reviewName: string;
  deadline: string;
  deadlineAction: DeadlineAction;
  item: ReviewItem;
}

export interface StartReview {
  name: string;
  scope: ReviewScope;
  source: string | null;
  deadline: string;
  deadlineAction: DeadlineAction;
}
