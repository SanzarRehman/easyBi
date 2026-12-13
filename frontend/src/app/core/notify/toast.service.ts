import { Injectable, signal } from '@angular/core';

export type ToastKind = 'info' | 'success' | 'warning' | 'danger';

/** An in-app link shown in a toast (for example "Open dashboard"). */
export interface ToastLink {
  label: string;
  url: string;
  queryParams?: Record<string, string | number>;
}

export interface Toast {
  id: number;
  kind: ToastKind;
  message: string;
  title?: string;
  link?: ToastLink;
}

const DEFAULT_DURATION: Record<ToastKind, number> = {
  info: 4000,
  success: 3500,
  warning: 6000,
  danger: 8000,
};

/** Transient notifications shown by <eb-toast-host>. Identical messages already on screen are not stacked. */
@Injectable({ providedIn: 'root' })
export class ToastService {
  private nextId = 1;
  private readonly timers = new Map<number, ReturnType<typeof setTimeout>>();
  private readonly items = signal<Toast[]>([]);
  readonly toasts = this.items.asReadonly();

  show(kind: ToastKind, message: string, title?: string, durationMs = DEFAULT_DURATION[kind], link?: ToastLink): number {
    const duplicate = this.items().find((t) => t.kind === kind && t.message === message);
    if (duplicate) {
      this.schedule(duplicate.id, durationMs);
      return duplicate.id;
    }
    const toast: Toast = { id: this.nextId++, kind, message, title, ...(link ? { link } : {}) };
    this.items.update((list) => [...list.slice(-4), toast]);
    this.schedule(toast.id, durationMs);
    return toast.id;
  }

  success(message: string, title?: string): number {
    return this.show('success', message, title);
  }

  info(message: string, title?: string): number {
    return this.show('info', message, title);
  }

  warning(message: string, title?: string): number {
    return this.show('warning', message, title);
  }

  error(message: string, title?: string): number {
    return this.show('danger', message, title);
  }

  dismiss(id: number): void {
    clearTimeout(this.timers.get(id));
    this.timers.delete(id);
    this.items.update((list) => list.filter((t) => t.id !== id));
  }

  clear(): void {
    this.timers.forEach((timer) => clearTimeout(timer));
    this.timers.clear();
    this.items.set([]);
  }

  private schedule(id: number, durationMs: number): void {
    clearTimeout(this.timers.get(id));
    if (durationMs > 0) {
      this.timers.set(
        id,
        setTimeout(() => this.dismiss(id), durationMs),
      );
    }
  }
}
