// Test doubles for the shell specs (imported by specs only).
import { Provider, signal } from '@angular/core';
import { ConversationList } from '@core/ai/conversation-list.service';
import { ConversationSummary, Me, Role } from '@core/api/models';
import { FeedUnread } from '@core/feed/feed-unread.service';
import { hasAnyRole } from '@core/auth/roles';

export type MemoryStorage = Storage & { data: Record<string, string> };

/** In-memory replacement for PERSISTENT_STORAGE. */
export function memoryStorage(initial: Record<string, string> = {}): MemoryStorage {
  const data: Record<string, string> = { ...initial };
  return {
    data,
    get length() {
      return Object.keys(data).length;
    },
    key: (i: number) => Object.keys(data)[i] ?? null,
    getItem: (k: string) => data[k] ?? null,
    setItem: (k: string, v: string) => {
      data[k] = String(v);
    },
    removeItem: (k: string) => {
      delete data[k];
    },
    clear: () => Object.keys(data).forEach((k) => delete data[k]),
  };
}

export type ShellAuth = ReturnType<typeof shellAuth>;

/** AuthService fake whose roles can change during a test. */
export function shellAuth(initialRoles: Role[] = ['VIEWER'], displayName: string | null = 'Ada Lovelace') {
  const roles = signal<readonly Role[]>(initialRoles);
  const user = signal<Me | null>({ id: 1, username: 'ada', displayName, roles: [...initialRoles] });
  return {
    roles,
    user,
    hasAnyRole: (wanted: readonly Role[]) => hasAnyRole(roles(), wanted),
    logout: jasmine.createSpy('logout').and.resolveTo(),
    setRoles(next: Role[]) {
      roles.set(next);
      user.update((u) => (u ? { ...u, roles: next } : u));
    },
  };
}

/** Shell-wide data services (unread feed count, saved conversations) as signal stand-ins, without HTTP. */
export function shellDataFakes(unread = 0, conversations: ConversationSummary[] = []): Provider[] {
  return [
    { provide: FeedUnread, useValue: { count: signal(unread), refresh: () => undefined, set: () => undefined, decrement: () => undefined } },
    {
      provide: ConversationList,
      useValue: { items: signal(conversations), loading: signal(false), failed: signal(false), reload: jasmine.createSpy('reload') },
    },
  ];
}
