import { createContext, useContext } from 'react';
import type { Context } from '../api/types';

interface OrgState {
  ctx: Context;
  /** The identity an admin is acting as, or the team a member is looking at, or null. */
  as: string | null;
  /**
   * Whether the person may add, rotate and revoke the values shown (false for a team's members, who only read them).
   * Missing means yes.
   */
  canManage?: boolean;
  /**
   * A link to a page, which keeps acting as the same identity unless told otherwise: pass a user id to act as them,
   * or null to stop.
   */
  link: (path: string, as?: string | null) => string;
}

export const OrgStateContext = createContext<OrgState | null>(null);

export function useOrg(): OrgState {
  const state = useContext(OrgStateContext);
  if (!state) throw new Error('useOrg must be used inside an organization page');
  return state;
}
