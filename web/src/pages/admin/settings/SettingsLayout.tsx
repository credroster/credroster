import { Outlet, useLocation } from 'react-router';
import { isActive, navSections } from '../../../app/navigation';
import { PageHeader } from '../../../components/PageHeader';

/**
 * Frames one settings page. The settings pages are spread over the sidebar's sections (the secret store under Secrets,
 * admins under People and workloads, ...), so the title is the page's own sidebar label.
 */
export function SettingsLayout() {
  const { pathname } = useLocation();
  const page = navSections.flatMap((s) => s.pages).find((p) => isActive(p, pathname));
  return (
    <>
      <PageHeader title={page?.label ?? 'Settings'} />
      <Outlet />
    </>
  );
}
