import { Role } from '../api/models';

/** Approve, reject, edit, create and delete relationships; rebuild the graph. The backend enforces the same. */
export const RELATIONSHIP_REVIEWERS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD'];

/**
 * Column profiles see every row (row policies do not apply), so only these roles run or read them; for everyone
 * else the Profile tab does not exist.
 */
export const PROFILERS: readonly Role[] = ['PLATFORM_ADMIN', 'DATA_ADMIN', 'DATA_STEWARD'];
