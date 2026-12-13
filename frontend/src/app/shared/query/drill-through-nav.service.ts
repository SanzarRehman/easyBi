import { Injectable, signal } from '@angular/core';

/** Where a drill-through came from: the page to go back to and what it showed. */
export interface DrillThroughOrigin {
  /** Identifies the source view, e.g. `dashboard:12` or `report:7`. */
  key: string;
  /** The source's app URL (with its own query parameters, such as `?page=`). */
  url: string;
  /** For the "Back to …" button. */
  label: string;
  /** The source's interactive state (filters, selections, drills), restored on the way back. */
  state: unknown;
}

const MAX_DEPTH = 10;

/**
 * The drill-through trail of this tab, in memory: drilling through pushes the source; "Back" pops it and the source
 * takes its state back once (`restore`). A reload forgets the trail (the target then shows no "Back").
 */
@Injectable({ providedIn: 'root' })
export class DrillThroughNavService {
  private readonly stack = signal<DrillThroughOrigin[]>([]);
  private returning: DrillThroughOrigin | null = null;

  /** The source to go back to, if any. */
  readonly origin = () => this.stack().at(-1) ?? null;

  push(origin: DrillThroughOrigin): void {
    this.stack.update((list) => [...list, origin].slice(-MAX_DEPTH));
  }

  /** Takes the last source off the trail, to navigate back to it; its state waits for `restore`. */
  back(): DrillThroughOrigin | null {
    const origin = this.origin();
    if (!origin) return null;
    this.stack.update((list) => list.slice(0, -1));
    this.returning = origin;
    return origin;
  }

  /** The state to restore for this source view, once (null when not coming back to it). */
  restore<T>(key: string): T | null {
    const r = this.returning;
    if (!r || r.key !== key) return null;
    this.returning = null;
    return r.state as T;
  }

  clear(): void {
    this.stack.set([]);
    this.returning = null;
  }
}
