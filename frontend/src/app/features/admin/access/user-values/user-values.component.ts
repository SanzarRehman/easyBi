import { ChangeDetectionStrategy, Component, computed, inject, input, numberAttribute, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { AccessApi } from '@core/api/access-api.service';
import { Attribute } from '@core/api/models';
import { ToastService } from '@core/notify/toast.service';
import { UserPickerComponent } from '@shared/catalog/user-picker.component';
import { IconComponent } from '@shared/components/icon/icon.component';
import { EmptyStateComponent } from '@shared/components/states/empty-state.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { SkeletonComponent } from '@shared/components/states/skeleton.component';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { forkJoin, of } from 'rxjs';

/** Splits free text into distinct, trimmed values (one per line or comma-separated). */
export function parseValues(text: string): string[] {
  return [...new Set(text.split(/[\n,]/).map((v) => v.trim()).filter(Boolean))];
}

/**
 * A user's resolved values for every attribute. MANUAL attributes are edited here; CLAIM values are read-only
 * (they come from the user's last sign-in).
 */
@Component({
  selector: 'eb-user-values',
  imports: [UserPickerComponent, IconComponent, EmptyStateComponent, ErrorStateComponent, SkeletonComponent, SpinnerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './user-values.component.html',
  styleUrl: './user-values.component.scss',
})
export class UserValuesComponent {
  private readonly api = inject(AccessApi);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);

  /** Query parameter ?user=<id>. */
  readonly user = input<number | null, unknown>(null, {
    transform: (v: unknown) => (v === undefined || v === null || v === '' ? null : numberAttribute(v, 0) || null),
  });

  protected readonly data = rxResource({
    request: () => this.user(),
    loader: ({ request }) =>
      request === null ? of(null) : forkJoin({ attributes: this.api.attributes(), values: this.api.userValues(request) }),
  });
  protected readonly drafts = signal<Record<number, string>>({});
  protected readonly saving = signal<number | null>(null);
  protected readonly rows = computed(() => {
    const d = this.data.value();
    if (!d) return [];
    return d.attributes.map((a) => ({ attribute: a, values: d.values.valuesByAttribute[String(a.id)] ?? [] }));
  });

  selectUser(id: number | null): void {
    this.drafts.set({});
    void this.router.navigate([], { queryParams: { user: id }, replaceUrl: true });
  }

  draft(attribute: Attribute, current: string[]): string {
    return this.drafts()[attribute.id] ?? current.join('\n');
  }

  setDraft(attribute: Attribute, text: string): void {
    this.drafts.update((d) => ({ ...d, [attribute.id]: text }));
  }

  isDirty(attribute: Attribute, current: string[]): boolean {
    const text = this.drafts()[attribute.id];
    return text !== undefined && parseValues(text).join('\n') !== current.join('\n');
  }

  save(attribute: Attribute): void {
    const userId = this.user();
    const text = this.drafts()[attribute.id];
    if (userId === null || text === undefined) return;
    this.saving.set(attribute.id);
    this.api.setUserValues(userId, attribute.id, parseValues(text)).subscribe({
      next: () => {
        this.saving.set(null);
        this.drafts.update((d) => {
          const next = { ...d };
          delete next[attribute.id];
          return next;
        });
        this.toast.success(`Values of “${attribute.name}” saved.`);
        this.data.reload();
      },
      error: () => this.saving.set(null),
    });
  }
}
