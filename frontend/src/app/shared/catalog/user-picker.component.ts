import { ChangeDetectionStrategy, Component, computed, inject, input, model, output, signal } from '@angular/core';
import { rxResource, toObservable, toSignal } from '@angular/core/rxjs-interop';
import { UsersApi } from '@core/api/users-api.service';
import { DirectoryUser, UserView } from '@core/api/models';
import { AuthService } from '@core/auth/auth.service';
import { USER_ADMINS } from '@core/auth/roles';
import { ApiError } from '@core/http/api-error';
import { catchError, debounceTime, distinctUntilChanged, map, of, startWith, switchMap } from 'rxjs';

let nextId = 0;

export const DIRECTORY_DEBOUNCE_MS = 250;

/** What a picker knows about the chosen user (the directory has no roles or status). */
export type PickedUser = DirectoryUser & Partial<Pick<UserView, 'enabled' | 'roles'>>;

interface DirectoryState {
  users: DirectoryUser[];
  loading: boolean;
  /** The caller may not use the directory (plain viewers): fall back to typing an id. */
  denied: boolean;
  failed: boolean;
}

/**
 * Chooses a user. Platform admins get the full user list (GET /api/admin/users, with disabled users marked);
 * everyone else searches the people directory (GET /api/users/directory) by name. Only callers the directory
 * refuses (403) type a numeric user id.
 */
@Component({
  selector: 'eb-user-picker',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (canList()) {
      <select class="eb-select" [id]="inputId()" [disabled]="disabled() || users.isLoading()" (change)="onSelect($any($event.target).value)">
        <option value="" [selected]="value() === null">{{ users.isLoading() ? 'Loading users…' : placeholder() }}</option>
        @for (user of options(); track user.id) {
          <option [value]="user.id" [selected]="user.id === value()">
            {{ user.displayName || user.username }} ({{ user.username }}){{ user.enabled ? '' : ' — disabled' }}
          </option>
        }
      </select>
      @if (users.error()) {
        <span class="eb-field__error">Could not load users.</span>
      }
    } @else if (!directory().denied) {
      <label class="eb-visually-hidden" [for]="inputId() + '-search'">Search people by name</label>
      <input
        class="eb-input eb-input--sm"
        type="search"
        autocomplete="off"
        [id]="inputId() + '-search'"
        [disabled]="disabled()"
        placeholder="Search by name…"
        [value]="query()"
        (input)="query.set($any($event.target).value)"
      />
      <select class="eb-select" [id]="inputId()" [disabled]="disabled()" (change)="onSelect($any($event.target).value)" [attr.aria-busy]="directory().loading">
        <option value="" [selected]="value() === null">{{ directory().loading ? 'Searching…' : directoryOptions().length ? placeholder() : 'Nobody matches' }}</option>
        @for (user of directoryOptions(); track user.id) {
          <option [value]="user.id" [selected]="user.id === value()">{{ user.displayName || user.username }} ({{ user.username }})</option>
        }
      </select>
      @if (directory().failed) {
        <span class="eb-field__error">Could not search people.</span>
      }
    } @else {
      <input
        class="eb-input"
        type="number"
        min="1"
        inputmode="numeric"
        [id]="inputId()"
        [disabled]="disabled()"
        [value]="value() ?? ''"
        placeholder="User id"
        (change)="onSelect($any($event.target).value)"
      />
      <span class="eb-field__hint">You cannot search people here; enter the user's id.</span>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--eb-space-1);
      min-width: 0;
    }
  `,
})
export class UserPickerComponent {
  private readonly api = inject(UsersApi);
  private readonly auth = inject(AuthService);
  readonly value = model<number | null>(null);
  readonly placeholder = input('Choose a user…');
  readonly disabled = input(false);
  readonly excludeIds = input<readonly number[]>([]);
  readonly inputId = input(`eb-user-picker-${nextId++}`);
  /** The chosen user's record, when known. */
  readonly picked = output<PickedUser | null>();

  readonly canList = computed(() => this.auth.hasAnyRole(USER_ADMINS));
  protected readonly users = rxResource({
    request: () => this.canList(),
    loader: ({ request }) => (request ? this.api.list() : of([] as UserView[])),
  });
  protected readonly options = computed(() => {
    const exclude = this.excludeIds();
    return (this.users.value() ?? [])
      .filter((u) => !exclude.includes(u.id))
      .sort((a, b) => a.username.localeCompare(b.username));
  });

  protected readonly query = signal('');
  protected readonly directory = toSignal(
    toObservable(computed(() => (this.canList() ? null : this.query().trim()))).pipe(
      debounceTime(DIRECTORY_DEBOUNCE_MS),
      distinctUntilChanged(),
      switchMap((q) => {
        if (q === null) return of<DirectoryState>({ users: [], loading: false, denied: false, failed: false });
        return this.api.directory(q, 20).pipe(
          map((users): DirectoryState => ({ users, loading: false, denied: false, failed: false })),
          catchError((e: unknown) =>
            of<DirectoryState>({ users: [], loading: false, denied: e instanceof ApiError && e.isForbidden, failed: !(e instanceof ApiError && e.isForbidden) }),
          ),
          startWith<DirectoryState>({ users: [], loading: true, denied: false, failed: false }),
        );
      }),
    ),
    { initialValue: { users: [], loading: true, denied: false, failed: false } as DirectoryState },
  );
  /** Search results, keeping the current choice listed while the search changes. */
  private readonly known = signal<DirectoryUser | null>(null);
  protected readonly directoryOptions = computed(() => {
    const exclude = this.excludeIds();
    const list = this.directory().users.filter((u) => !exclude.includes(u.id));
    const chosen = this.known();
    return chosen && chosen.id === this.value() && !list.some((u) => u.id === chosen.id) ? [chosen, ...list] : list;
  });

  onSelect(raw: string): void {
    const id = Number(raw);
    const value = raw !== '' && Number.isInteger(id) && id > 0 ? id : null;
    this.value.set(value);
    const user: PickedUser | null =
      (this.users.value() ?? []).find((u) => u.id === value) ?? this.directoryOptions().find((u) => u.id === value) ?? null;
    this.known.set(user);
    this.picked.emit(user);
  }
}
