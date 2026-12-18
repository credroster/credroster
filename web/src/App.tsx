import { useEffect } from 'react';
import { Navigate, Route, Routes, useNavigate } from 'react-router';
import { consumeReturnTo } from './lib/session';
import { AdminOnly } from './app/AdminOnly';
import { OrgLayout } from './app/OrgLayout';
import { AuditPage } from './pages/admin/AuditPage';
import { AccessReviewPage } from './pages/admin/AccessReviewPage';
import { AccessReviewsPage } from './pages/admin/AccessReviewsPage';
import { LeaksPage } from './pages/admin/LeaksPage';
import { IdentitiesPage } from './pages/admin/IdentitiesPage';
import { IdentityPage } from './pages/admin/IdentityPage';
import { IssuersPage } from './pages/admin/IssuersPage';
import { SourcesPage } from './pages/admin/SourcesPage';
import { SettingsLayout } from './pages/admin/settings/SettingsLayout';
import { NotificationsSettingsPage } from './pages/admin/settings/notifications';
import { AuditSettingsPage } from './pages/admin/settings/audit';
import { TeamsSettingsPage } from './pages/admin/settings/teams';
import {
  AdminsSettingsPage,
  ApiKeysSettingsPage,
  GeneralSettingsPage,
  ProvisioningSettingsPage,
  SecretStoreSettingsPage,
  TokensSettingsPage,
} from './pages/admin/settings/pages';
import { SpecsPage } from './pages/admin/SpecsPage';
import { UsersPage } from './pages/admin/UsersPage';
import { CliLoginPage } from './pages/CliLoginPage';
import { CredentialsPage } from './pages/CredentialsPage';
import { TeamPage } from './pages/TeamPage';
import { TeamsPage } from './pages/TeamsPage';
import { TokensPage } from './pages/TokensPage';

/** The pages inside an organization. */
const organizationPages = (
  <>
    <Route index element={<CredentialsPage />} />
    <Route path="tokens" element={<TokensPage />} />
    <Route path="cli-login" element={<CliLoginPage />} />
    <Route path="teams" element={<TeamsPage />} />
    <Route path="teams/:id" element={<TeamPage />} />
    <Route path="admin" element={<AdminOnly />}>
      <Route path="specs" element={<SpecsPage />} />
      <Route path="sources" element={<SourcesPage />} />
      <Route path="users" element={<UsersPage />} />
      <Route path="settings" element={<SettingsLayout />}>
        <Route index element={<Navigate to="general" replace />} />
        <Route path="general" element={<GeneralSettingsPage />} />
        <Route path="admins" element={<AdminsSettingsPage />} />
        <Route path="secret-store" element={<SecretStoreSettingsPage />} />
        <Route path="tokens" element={<TokensSettingsPage />} />
        <Route path="provisioning" element={<ProvisioningSettingsPage />} />
        <Route path="api-keys" element={<ApiKeysSettingsPage />} />
        <Route path="notifications" element={<NotificationsSettingsPage />} />
        <Route path="audit" element={<AuditSettingsPage />} />
        <Route path="teams" element={<TeamsSettingsPage />} />
      </Route>
      <Route path="audit" element={<AuditPage />} />
      <Route path="access-reviews" element={<AccessReviewsPage />} />
      <Route path="access-reviews/:id" element={<AccessReviewPage />} />
      <Route path="leaks" element={<LeaksPage />} />
      <Route path="identities" element={<IdentitiesPage />} />
      <Route path="identities/:id" element={<IdentityPage />} />
      <Route path="issuers" element={<IssuersPage />} />
      {/* The old Workloads page: trust policies are now on each identity. */}
      <Route path="workloads" element={<Navigate to="../identities" replace />} />
    </Route>
  </>
);

/** Every page is at the root ("/", "/tokens", "/admin/...") and belongs to the default organization. */
export function App() {
  useReturnToSavedPage();
  return (
    <Routes>
      <Route path="/" element={<OrgLayout />}>
        {organizationPages}
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

/**
 * After signing back in, the identity provider returns the person to the app's entry page. If they had saved a page
 * before signing in (see {@link goSignIn}), send them on to it, so an expired session returns them exactly where they
 * were rather than to the landing page.
 */
function useReturnToSavedPage() {
  const navigate = useNavigate();
  useEffect(() => {
    const target = consumeReturnTo();
    if (target && target !== window.location.pathname + window.location.search) {
      navigate(target, { replace: true });
    }
  }, [navigate]);
}
