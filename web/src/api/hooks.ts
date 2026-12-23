import { keepPreviousData, useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, withAs } from './client';
import type { Api } from './client';
import type {
  AccessReview,
  AccessReviewDetail,
  MyReviewItem,
  ReviewItem,
  ReviewPreview,
  ReviewScope,
  StartReview,
  AdminNotice,
  CliAuthorized,
  CliSessions,
  ApiKey,
  ApiKeyPreset,
  AuditActionInfo,
  AuditFilters,
  AuditPage,
  AuditRetention,
  AuditStream,
  AuditStreamPreset,
  SaveAuditStream,
  CreatedApiKey,
  Context,
  CreatedToken,
  Credential,
  Guide,
  Issuer,
  LeakReport,
  Offboarding,
  Identity,
  NewIdentityTrust,
  TrustPolicy,
  PersonImpact,
  SpecUsage,
  Source,
  SecretStoreTestResult,
  Settings,
  Spec,
  StoreMode,
  Team,
  TeamPerson,
  TeamRule,
  Tokens,
  User,
  NotificationChannel,
  NotificationDelivery,
  NotificationEventInfo,
  NotificationSettings,
  SaveNotificationChannel,
  SaveNotificationSettings,
  TestResult,
} from './types';

export const keys = {
  context: (as: string | null) => ['context', as] as const,
  credentials: (as: string | null) => ['credentials', as] as const,
  specs: () => ['specs'] as const,
  guide: (specId: string) => ['guide', specId] as const,
  tokens: (as: string | null) => ['tokens', as] as const,
  cliSessions: () => ['cli-sessions'] as const,
  sources: () => ['admin', 'sources'] as const,
  issuers: () => ['admin', 'issuers'] as const,
  users: () => ['admin', 'users'] as const,
  identities: () => ['admin', 'identities'] as const,
  settings: () => ['admin', 'settings'] as const,
  audit: () => ['admin', 'audit'] as const,
  notifications: () => ['admin', 'notifications'] as const,
  notices: () => ['admin', 'notices'] as const,
  reviews: () => ['admin', 'access-reviews'] as const,
  myReview: () => ['access-reviews', 'mine'] as const,
  teams: () => ['teams'] as const,
  teamRule: () => ['admin', 'settings', 'teams'] as const,
};

export function useOrgContext(as: string | null) {
  return useQuery({
    queryKey: keys.context(as),
    queryFn: () => api.get<Context>(withAs('/api/context', as)),
    retry: false,
  });
}

/** Polls every two seconds while any credential is still being validated or checked again. */
export function useCredentials(as: string | null) {
  return useQuery({
    queryKey: keys.credentials(as),
    queryFn: () => api.get<Credential[]>(withAs('/api/credentials', as)),
    refetchInterval: (query) => (query.state.data?.some((c) => c.pending || c.checking) ? 2000 : false),
    placeholderData: keepPreviousData,
  });
}

/** Per spec, the applications reading these credentials. Refreshed with the credentials list. */
export function useCredentialUsage(as: string | null, enabled = true) {
  return useQuery({
    queryKey: [...keys.credentials(as), 'usage'],
    queryFn: () => api.get<SpecUsage[]>(withAs('/api/credentials/usage', as)),
    enabled,
  });
}

/** What would stop working without this person. Does nothing until a person is chosen. */
export function useUserImpact(userId: string | null) {
  return useQuery({
    queryKey: [...keys.users(), userId, 'impact'],
    queryFn: () => api.get<PersonImpact>(`/api/admin/users/${userId}/impact`),
    enabled: userId !== null,
  });
}

export function useScim() {
  return useQuery({
    queryKey: [...keys.settings(), 'scim'],
    queryFn: () => api.get<{ configured: boolean; createdAt: string | null; path: string }>('/api/admin/settings/scim'),
  });
}

export function useGenerateScimToken() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => api.post<{ token: string; path: string }>('/api/admin/settings/scim/token'),
    onSuccess: () => client.invalidateQueries({ queryKey: [...keys.settings(), 'scim'] }),
  });
}

export function useRevokeScimToken() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => api.del<void>('/api/admin/settings/scim/token'),
    onSuccess: () => client.invalidateQueries({ queryKey: [...keys.settings(), 'scim'] }),
  });
}

export function useApiKeys() {
  return useQuery({
    queryKey: [...keys.settings(), 'api-keys'],
    queryFn: () => api.get<ApiKey[]>('/api/admin/settings/api-keys'),
  });
}

export function useCreateApiKey() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: { name: string; expiresAt: string; scope: 'admin' | 'audit:read' }) =>
      api.post<CreatedApiKey>('/api/admin/settings/api-keys', body),
    onSuccess: () => client.invalidateQueries({ queryKey: [...keys.settings(), 'api-keys'] }),
  });
}

export function useRevokeApiKey() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.del<void>(`/api/admin/settings/api-keys/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: [...keys.settings(), 'api-keys'] }),
  });
}

/** Looks up a leaked value. A mutation, so the value is sent once and never cached as a query key. */
export function useLeakLookup() {
  return useMutation({ mutationFn: (value: string) => api.post<LeakReport>('/api/admin/leaks', { value }) });
}

export function useWorkloads() {
  return useQuery({ queryKey: ['admin', 'workloads'], queryFn: () => api.get<TrustPolicy[]>('/api/admin/workloads') });
}

export function useSaveWorkload() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, ...input }: Omit<TrustPolicy, 'id'> & { id?: string }) =>
      id
        ? api.put<TrustPolicy>(`/api/admin/workloads/${id}`, input)
        : api.post<TrustPolicy>('/api/admin/workloads', input),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ['admin', 'workloads'] });
      client.invalidateQueries({ queryKey: keys.identities() });
    },
  });
}

export function useDeleteWorkload() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.del<void>(`/api/admin/workloads/${id}`),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: ['admin', 'workloads'] });
      client.invalidateQueries({ queryKey: keys.identities() });
    },
  });
}

export function useOffboard() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (userId: string) => api.post<Offboarding>(`/api/admin/users/${userId}/offboard`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.users() }),
  });
}

/** A person's offboarding reports, newest first. Does nothing until a person is chosen. */
export function useOffboardings(userId: string | null) {
  return useQuery({
    queryKey: [...keys.users(), userId, 'offboardings'],
    queryFn: () => api.get<Offboarding[]>(`/api/admin/offboardings?user=${userId}`),
    enabled: userId !== null,
  });
}

export function useSubmitCredential(as: string | null) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { specId: string; value: string }) =>
      api.post<Credential>('/api/credentials', { ...input, as }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.credentials(as) });
      client.invalidateQueries({ queryKey: keys.identities() });
    },
  });
}

export function useRevealCredential() {
  return useMutation({ mutationFn: (id: string) => api.post<{ value: string }>(`/api/credentials/${id}/reveal`) });
}

export function useRevokeCredential(as: string | null) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<Credential>(`/api/credentials/${id}/revoke`),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.credentials(as) });
      client.invalidateQueries({ queryKey: keys.identities() });
    },
  });
}

/**
 * Checks a credential with its source again now, for example after its scopes were fixed there. The check runs in the
 * background; the list polls until it is done.
 */
export function useRecheckCredential(as: string | null) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<Credential>(`/api/credentials/${id}/recheck`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.credentials(as) }),
  });
}

/** The owner agrees to send a held value to its source's new address; Credroster checks it again. */
export function useConfirmDestination(as: string | null) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<Credential>(`/api/credentials/${id}/confirm-destination`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.credentials(as) }),
  });
}

export function useSpecs() {
  return useQuery({ queryKey: keys.specs(), queryFn: () => api.get<Spec[]>('/api/specs') });
}

/** The specs people can choose for something new: not archived. The full list, for names and history, is useSpecs. */
export function useChoosableSpecs() {
  return useQuery({
    queryKey: keys.specs(),
    queryFn: () => api.get<Spec[]>('/api/specs'),
    select: (all) => all.filter((s) => !s.archivedAt),
  });
}

/** The source's steps for one spec. Does nothing until a spec is chosen. */
export function useGuide(specId: string | null) {
  return useQuery({
    queryKey: keys.guide(specId ?? ''),
    queryFn: () => api.get<Guide>(`/api/specs/${specId}/guide`),
    enabled: specId !== null,
  });
}

export function useTokens(as: string | null) {
  return useQuery({ queryKey: keys.tokens(as), queryFn: () => api.get<Tokens>(withAs('/api/tokens', as)) });
}

export function useCreateToken(as: string | null) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { application: string; specIds: string[]; hours: number }) =>
      api.post<CreatedToken>('/api/tokens', { ...input, as }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.tokens(as) });
      client.invalidateQueries({ queryKey: keys.identities() });
    },
  });
}

export function useRevokeToken(as: string | null) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<void>(`/api/tokens/${id}/revoke`),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.tokens(as) });
      client.invalidateQueries({ queryKey: keys.identities() });
    },
  });
}

/** The signed-in person's own CLI sessions (never an identity's). */
export function useCliSessions() {
  return useQuery({ queryKey: keys.cliSessions(), queryFn: () => api.get<CliSessions>('/api/cli-sessions') });
}

/** Approves a `credroster login`: returns the one-time code that goes back to the CLI. */
export function useAuthorizeCli() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { challenge: string; client: string }) =>
      api.post<CliAuthorized>('/api/cli-sessions/authorize', input),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.cliSessions() }),
  });
}

export function useRevokeCliSession() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<void>(`/api/cli-sessions/${id}/revoke`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.cliSessions() }),
  });
}

// ---- teams ----

/** Every team for a global admin; the person's own teams for anyone else. */
export function useTeams() {
  return useQuery({ queryKey: keys.teams(), queryFn: () => api.get<Team[]>('/api/teams') });
}

export function useTeam(id: string) {
  return useQuery({ queryKey: [...keys.teams(), id], queryFn: () => api.get<Team>(`/api/teams/${id}`) });
}

/** Who Credroster last saw in the team. */
export function useTeamMembers(id: string) {
  return useQuery({
    queryKey: [...keys.teams(), id, 'members'],
    queryFn: () => api.get<TeamPerson[]>(`/api/teams/${id}/members`),
  });
}

function useTeamMutation<I>(send: (api: Api, input: I) => Promise<Team>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: I) => send(api, input),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.teams() });
      client.invalidateQueries({ queryKey: ['context'] });
    },
  });
}

export const useAssignTeamAdmin = () =>
  useTeamMutation((call, input: { teamId: string; userId: string }) =>
    call.post<Team>(`/api/teams/${input.teamId}/admins`, { userId: input.userId }),
  );

export const useRemoveTeamAdmin = () =>
  useTeamMutation((call, input: { teamId: string; userId: string }) =>
    call.post<Team>(`/api/teams/${input.teamId}/admins/${input.userId}/remove`),
  );

export const useRenameTeam = () =>
  useTeamMutation((call, input: { teamId: string; name: string }) =>
    call.post<Team>(`/api/teams/${input.teamId}/name`, { name: input.name }),
  );

export const useSetTeamStatus = () =>
  useTeamMutation((call, input: { teamId: string; status: 'ACTIVE' | 'DEACTIVATED' }) =>
    call.post<Team>(`/api/teams/${input.teamId}/status`, { status: input.status }),
  );

/** A global admin links the team to a SCIM group with its name, or, with null, stops following one. */
export const useFollowScimGroup = () =>
  useTeamMutation((call, input: { teamId: string; groupId: string | null }) =>
    call.post<Team>(`/api/teams/${input.teamId}/scim-group`, { groupId: input.groupId }),
  );

export function useTeamRule() {
  return useQuery({ queryKey: keys.teamRule(), queryFn: () => api.get<TeamRule>('/api/admin/settings/teams') });
}

export function useSaveTeamRule() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (rule: TeamRule) => api.put<TeamRule>('/api/admin/settings/teams', rule),
    onSuccess: (saved) => {
      client.setQueryData(keys.teamRule(), saved);
      client.invalidateQueries({ queryKey: keys.teams() });
      client.invalidateQueries({ queryKey: ['context'] });
    },
  });
}

/** Ends a person's browser and CLI sessions without deactivating them. */
export function useEndSessions() {
  return useMutation({
    mutationFn: (userId: string) =>
      api.post<{ browserSessions: number; cliSessions: number }>(`/api/admin/users/${userId}/end-sessions`),
  });
}

// ---- administration ----

export function useSources() {
  return useQuery({ queryKey: keys.sources(), queryFn: () => api.get<Source[]>('/api/admin/sources') });
}

export function useSaveSource() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { id: string; baseUrl: string; settings: Record<string, string> }) =>
      api.put<Source>(`/api/admin/sources/${encodeURIComponent(input.id)}`, {
        baseUrl: input.baseUrl,
        settings: input.settings,
      }),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.sources() }),
  });
}

export function useIssuers() {
  return useQuery({ queryKey: keys.issuers(), queryFn: () => api.get<Issuer[]>('/api/admin/issuers') });
}

export function useCreateIssuer() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { name: string; family: string; baseUrl: string }) =>
      api.post<Issuer>('/api/admin/issuers', input),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.issuers() }),
  });
}

export function useDeleteIssuer() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.del<void>(`/api/admin/issuers/${encodeURIComponent(id)}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.issuers() }),
  });
}

export function useApiKeyPresets() {
  return useQuery({
    queryKey: ['admin', 'presets'],
    queryFn: () => api.get<ApiKeyPreset[]>('/api/admin/sources/presets'),
    staleTime: Infinity,
  });
}

export function useCreateApiKeySource() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { key: string; name: string; preset: string | null }) =>
      api.post<Source>('/api/admin/sources/apikey', input),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.sources() }),
  });
}

export function useDeleteSource() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.del<void>(`/api/admin/sources/${encodeURIComponent(id)}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.sources() }),
  });
}

export function useCreateSpec() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: {
      name: string;
      key: string;
      source: string;
      description: string;
      instructions: string;
      scopes: string[];
      allowUnverified: boolean;
      revokeReplaced: boolean;
    }) => api.post<Spec>('/api/specs', input),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.specs() }),
  });
}

type SpecInput = {
  name: string;
  description: string;
  instructions: string;
  scopes: string[];
  allowUnverified: boolean;
  revokeReplaced: boolean;
};

export function useUpdateSpec() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, ...input }: SpecInput & { id: string }) => api.put<Spec>(`/api/specs/${id}`, input),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.specs() }),
  });
}

export function useArchiveSpec() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, archive }: { id: string; archive: boolean }) =>
      api.post<Spec>(`/api/specs/${id}/${archive ? 'archive' : 'unarchive'}`, {}),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.specs() }),
  });
}

export function useDeleteSpec() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.del<void>(`/api/specs/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.specs() }),
  });
}

export function useUsers() {
  return useQuery({ queryKey: keys.users(), queryFn: () => api.get<User[]>('/api/admin/users') });
}

function useUserMutation<I>(call: (api: Api, input: I) => Promise<User>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: I) => call(api, input),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.users() });
      client.invalidateQueries({ queryKey: keys.identities() });
    },
  });
}

export const useAddPerson = () =>
  useUserMutation((call, input: { email: string; name: string; admin: boolean }) =>
    call.post<User>('/api/admin/users/person', input),
  );

// ---- identities ----

export function useIdentities() {
  return useQuery({ queryKey: keys.identities(), queryFn: () => api.get<Identity[]>('/api/admin/identities') });
}

/** One identity with what looks wrong about it. Refreshed when its policies, tokens or credentials change. */
export function useIdentity(id: string) {
  return useQuery({
    queryKey: [...keys.identities(), id],
    queryFn: () => api.get<Identity>(`/api/admin/identities/${id}`),
  });
}

/** Creates an identity, and with {@code trust} its first trust policy in the same transaction. */
export function useCreateIdentity() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { id?: string; name: string; trust?: NewIdentityTrust }) =>
      api.post<Identity>('/api/admin/identities', input),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.identities() });
      client.invalidateQueries({ queryKey: keys.users() });
      client.invalidateQueries({ queryKey: ['admin', 'workloads'] });
    },
  });
}

export function useRenameIdentity() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { id: string; name: string }) =>
      api.put<Identity>(`/api/admin/identities/${input.id}`, { name: input.name }),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.identities() });
      client.invalidateQueries({ queryKey: keys.users() });
    },
  });
}

export const useSetUserStatus = () =>
  useUserMutation((call, input: { id: string; status: 'ACTIVE' | 'DEACTIVATED' }) =>
    call.post<User>(`/api/admin/users/${input.id}/status`, { status: input.status }),
  );

export const useSetUserAdmin = () =>
  useUserMutation((call, input: { id: string; admin: boolean }) =>
    call.post<User>(`/api/admin/users/${input.id}/admin`, { admin: input.admin }),
  );

export function useSettings() {
  return useQuery({ queryKey: keys.settings(), queryFn: () => api.get<Settings>('/api/admin/settings') });
}

/** A settings change: the server answers with all settings, which replace the cached ones. */
function useSettingsMutation<I>(send: (api: Api, input: I) => Promise<Settings>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: I) => send(api, input),
    onSuccess: (saved) => {
      client.setQueryData(keys.settings(), saved);
      // The token form reads its limits from here; the navigation shows the name and contact; admins are users.
      client.invalidateQueries({ queryKey: ['tokens'] });
      client.invalidateQueries({ queryKey: ['context'] });
      client.invalidateQueries({ queryKey: keys.users() });
    },
  });
}

function useSaveSettingsSection<I>(path: string) {
  return useSettingsMutation<I>((call, input) => call.put<Settings>(`/api/admin/settings/${path}`, input));
}

export const useSaveProfile = () =>
  useSaveSettingsSection<{ name: string; domain: string; contactName: string; contactEmail: string }>('profile');

export const useSaveAdminGroups = () => useSaveSettingsSection<{ groups: string[] }>('admin-groups');

export const useAddAdmin = () =>
  useSettingsMutation((call, email: string) => call.post<Settings>('/api/admin/settings/admins', { email }));

export const useRemoveAdmin = () =>
  useSettingsMutation((call, id: string) => call.post<Settings>(`/api/admin/settings/admins/${id}/remove`));

export const useSaveSecretStore = () =>
  useSaveSettingsSection<{
    mode: StoreMode;
    settings?: Record<string, string>;
    secrets?: Record<string, string>;
  }>('secret-store');

/** Tests connectivity to the configured secret store; nothing is saved. */
export const useTestSecretStore = () => {
  return useMutation({
    mutationFn: () => api.post<SecretStoreTestResult>('/api/admin/settings/secret-store/test'),
  });
};

export const useSaveTokenSettings = () => useSaveSettingsSection<{ maxHours: number; defaultHours: number }>('tokens');

/** The query string for audit filters. */
function auditQuery(filters: AuditFilters): string {
  const params = new URLSearchParams();
  if (filters.from) params.set('from', filters.from);
  if (filters.to) params.set('to', filters.to);
  filters.actions.forEach((a) => params.append('action', a));
  if (filters.minSeverity) params.set('minSeverity', filters.minSeverity);
  return params.toString();
}

/** The Audit page, newest first, a page at a time ("Load more" fetches the next). */
export function useAudit(filters: AuditFilters) {
  const query = auditQuery(filters);
  return useInfiniteQuery({
    queryKey: [...keys.audit(), query],
    initialPageParam: null as string | null,
    queryFn: ({ pageParam }) =>
      api.get<AuditPage>(
        `/api/admin/audit?limit=100${query ? `&${query}` : ''}${pageParam ? `&cursor=${encodeURIComponent(pageParam)}` : ''}`,
      ),
    getNextPageParam: (last) => last.nextCursor,
  });
}

export function useAuditActions() {
  return useQuery({
    queryKey: [...keys.audit(), 'actions'],
    queryFn: () => api.get<AuditActionInfo[]>('/api/admin/audit/actions'),
    staleTime: Infinity,
  });
}

/** Downloads the entries matching the filters as CSV or JSON lines. */
export function useExportAudit() {
  return useMutation({
    mutationFn: ({ filters, format }: { filters: AuditFilters; format: 'csv' | 'json' }) =>
      api.download(`/api/admin/audit/export?format=${format}&${auditQuery(filters)}`),
  });
}

export function useAuditRetention() {
  return useQuery({
    queryKey: [...keys.audit(), 'retention'],
    queryFn: () => api.get<AuditRetention>('/api/admin/settings/audit'),
  });
}

export function useSaveAuditRetention() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (retentionDays: number | null) =>
      api.put<AuditRetention>('/api/admin/settings/audit', { retentionDays }),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.audit() }),
  });
}

export function useAuditStreams() {
  return useQuery({
    queryKey: [...keys.audit(), 'streams'],
    queryFn: () => api.get<AuditStream[]>('/api/admin/audit-streams'),
  });
}

export function useAuditStreamPresets() {
  return useQuery({
    queryKey: [...keys.audit(), 'stream-presets'],
    queryFn: () => api.get<AuditStreamPreset[]>('/api/admin/audit-streams/presets'),
    staleTime: Infinity,
  });
}

/** Creates a stream, or saves an existing one when an id is given. */
export function useSaveAuditStream() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id: string | null; body: SaveAuditStream }) =>
      id === null
        ? api.post<AuditStream>('/api/admin/audit-streams', body)
        : api.put<AuditStream>(`/api/admin/audit-streams/${id}`, body),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.audit() }),
  });
}

export function useDeleteAuditStream() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.del<void>(`/api/admin/audit-streams/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.audit() }),
  });
}

export function useTestAuditStream() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<TestResult>(`/api/admin/audit-streams/${id}/test`),
    onSettled: () => client.invalidateQueries({ queryKey: keys.audit() }),
  });
}

// ---- notifications (admins) ----

export function useNotificationSettings() {
  return useQuery({
    queryKey: [...keys.notifications(), 'settings'],
    queryFn: () => api.get<NotificationSettings>('/api/admin/settings/notifications'),
  });
}

export function useSaveNotificationSettings() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: SaveNotificationSettings) =>
      api.put<NotificationSettings>('/api/admin/settings/notifications', body),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.notifications() }),
  });
}

export function useSendTestEmail() {
  return useMutation({
    mutationFn: (to: string | null) => api.post<TestResult>('/api/admin/settings/notifications/test', { to }),
  });
}

export function useNotificationEvents() {
  return useQuery({
    queryKey: [...keys.notifications(), 'events'],
    queryFn: () => api.get<NotificationEventInfo[]>('/api/admin/notification-events'),
    staleTime: Infinity,
  });
}

export function useNotificationChannels() {
  return useQuery({
    queryKey: [...keys.notifications(), 'channels'],
    queryFn: () => api.get<NotificationChannel[]>('/api/admin/notification-channels'),
  });
}

/** Creates a channel, or saves an existing one when an id is given. */
export function useSaveNotificationChannel() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id: string | null; body: SaveNotificationChannel }) =>
      id === null
        ? api.post<NotificationChannel>('/api/admin/notification-channels', body)
        : api.put<NotificationChannel>(`/api/admin/notification-channels/${id}`, body),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.notifications() }),
  });
}

export function useDeleteNotificationChannel() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.del<void>(`/api/admin/notification-channels/${id}`),
    onSuccess: () => client.invalidateQueries({ queryKey: keys.notifications() }),
  });
}

export function useNotificationDeliveries() {
  return useQuery({
    queryKey: [...keys.notifications(), 'deliveries'],
    queryFn: () => api.get<NotificationDelivery[]>('/api/admin/notification-deliveries?limit=50'),
  });
}

export function useNotices(enabled: boolean) {
  return useQuery({
    queryKey: keys.notices(),
    queryFn: () => api.get<AdminNotice[]>('/api/admin/notices'),
    enabled,
  });
}

/** Dismisses a notice for every admin; the banner's count comes from the context, so that is refreshed too. */
export function useDismissNotice() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<AdminNotice>(`/api/admin/notices/${id}/dismiss`),
    onSuccess: () => {
      client.invalidateQueries({ queryKey: keys.notices() });
      client.invalidateQueries({ queryKey: ['context'] });
    },
  });
}

// ---- access reviews ----

export function useAccessReviews() {
  return useQuery({ queryKey: keys.reviews(), queryFn: () => api.get<AccessReview[]>('/api/admin/access-reviews') });
}

export function useAccessReview(id: string) {
  return useQuery({
    queryKey: [...keys.reviews(), id],
    queryFn: () => api.get<AccessReviewDetail>(`/api/admin/access-reviews/${id}`),
  });
}

/** How many credentials a review would cover. */
export function useReviewPreview(scope: ReviewScope, source: string | null, enabled: boolean) {
  const query = scope === 'SOURCE' && source ? `scope=SOURCE&source=${encodeURIComponent(source)}` : 'scope=ALL';
  return useQuery({
    queryKey: [...keys.reviews(), 'preview', scope, source],
    queryFn: () => api.get<ReviewPreview>(`/api/admin/access-reviews/preview?${query}`),
    enabled: enabled && (scope === 'ALL' || !!source),
  });
}

function useInvalidateReviews() {
  const client = useQueryClient();
  return () => {
    client.invalidateQueries({ queryKey: keys.reviews() });
    client.invalidateQueries({ queryKey: keys.myReview() });
    client.invalidateQueries({ queryKey: ['credentials'] });
    client.invalidateQueries({ queryKey: keys.notices() });
    client.invalidateQueries({ queryKey: ['context'] });
  };
}

export function useStartReview() {
  const invalidate = useInvalidateReviews();
  return useMutation({
    mutationFn: (body: StartReview) => api.post<AccessReviewDetail>('/api/admin/access-reviews', body),
    onSuccess: invalidate,
  });
}

export function useCloseReview() {
  const invalidate = useInvalidateReviews();
  return useMutation({
    mutationFn: (id: string) => api.post<AccessReviewDetail>(`/api/admin/access-reviews/${id}/close`),
    onSuccess: invalidate,
  });
}

export function useCancelReview() {
  const invalidate = useInvalidateReviews();
  return useMutation({
    mutationFn: (id: string) => api.post<AccessReviewDetail>(`/api/admin/access-reviews/${id}/cancel`),
    onSuccess: invalidate,
  });
}

/** The signed-in person's own items in open reviews. */
export function useMyReviewItems() {
  return useQuery({
    queryKey: keys.myReview(),
    queryFn: () => api.get<MyReviewItem[]>('/api/access-reviews/mine'),
  });
}

export function useDecideReviewItem() {
  const invalidate = useInvalidateReviews();
  return useMutation({
    mutationFn: ({ id, decision, note }: { id: string; decision: 'CONFIRM' | 'REVOKE'; note: string | null }) =>
      api.post<ReviewItem>(`/api/access-reviews/items/${id}/decision`, { decision, note }),
    onSuccess: invalidate,
  });
}
