import { createContext, useContext } from 'react';
import type { Context } from '../api/types';

interface OrgState {
  ctx: Context;
  /** The identity an admin is acting as, or null. */
  as: string | null;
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
