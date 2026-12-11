import { DatasetStatus, MemberRole, Role } from '@core/api/models';
import { CATALOG_READERS, hasAnyRole } from '@core/auth/roles';

/** Workspace ADMIN, or a platform admin (who counts as ADMIN everywhere). */
export function isWorkspaceAdmin(myRole: MemberRole | null | undefined, roles: readonly Role[]): boolean {
  return myRole === 'ADMIN' || hasAnyRole(roles, ['PLATFORM_ADMIN']);
}

/** CONTRIBUTOR or more in the workspace. */
export function isContributor(myRole: MemberRole | null | undefined, roles: readonly Role[]): boolean {
  return myRole === 'CONTRIBUTOR' || isWorkspaceAdmin(myRole, roles);
}

/** Creating or editing datasets also needs catalog access (tables and suggested joins come from the catalog). */
export function canBuildDatasets(myRole: MemberRole | null | undefined, roles: readonly Role[]): boolean {
  return hasAnyRole(roles, CATALOG_READERS) && isContributor(myRole, roles);
}

/** Why the dataset is read-only for this user, or null when they may edit it. */
export function readOnlyReason(myRole: MemberRole | null | undefined, roles: readonly Role[], status: DatasetStatus): string | null {
  if (!isContributor(myRole, roles)) return 'You can view this dataset. Editing needs the Contributor or Admin role in its workspace.';
  if (!hasAnyRole(roles, CATALOG_READERS)) return 'Editing datasets needs access to the data catalog.';
  if (status === 'PUBLISHED' && !isWorkspaceAdmin(myRole, roles)) {
    return 'This dataset is published: only a workspace admin can change it.';
  }
  return null;
}
