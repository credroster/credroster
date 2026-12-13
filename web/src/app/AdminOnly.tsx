import { Alert } from '@mantine/core';
import { Outlet } from 'react-router';
import { useOrg } from './OrgContext';

/** Admin pages show a plain refusal to everyone else; the server enforces this independently. */
export function AdminOnly() {
  const { ctx } = useOrg();
  if (!ctx.admin) {
    return (
      <Alert color="red" title="Admins only">
        Only organization admins can open this page.
      </Alert>
    );
  }
  return <Outlet />;
}
