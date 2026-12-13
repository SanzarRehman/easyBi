import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { rxResource, toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { DayOfWeek } from '@core/api/models';
import { SubscriptionFrequency, SubscriptionItemType, SubscriptionRequest, SubscriptionView } from '@core/api/delivery-models';
import { MailApi } from '@core/api/mail-api.service';
import { SubscriptionApi } from '@core/api/subscription-api.service';
import { AuthService } from '@core/auth/auth.service';
import { errorMessage } from '@core/http/api-error';
import { SpinnerComponent } from '@shared/components/states/spinner.component';
import { browserTimeZone, timeZones } from '@features/routines/routine-text';
import { catchError, map, of } from 'rxjs';
import { DAYS, SUBSCRIPTION_FREQUENCIES, describeSubscriptionSchedule } from './delivery-text';
import { RecipientChip, RecipientsFieldComponent, toChip } from './recipients-field.component';

export interface SubscribeDialogData {
  itemType: SubscriptionItemType;
  itemId: number;
  itemName: string;
  /** Edit this subscription instead of creating one. */
  subscription?: SubscriptionView | null;
}

const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

/**
 * Subscribe to a report or dashboard: the subject, how often (hourly, daily, weekly or monthly, at a time in a time
 * zone), who receives it (the caller by default; editors may add other EasyBI users) and whether an Excel file is
 * attached. Each recipient's email holds only what they may see. Closes with the saved subscription.
 */
@Component({
  selector: 'eb-subscribe-dialog',
  imports: [ReactiveFormsModule, SpinnerComponent, RecipientsFieldComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './subscribe-dialog.component.html',
  styleUrl: './subscribe-dialog.component.scss',
})
export class SubscribeDialogComponent {
  protected readonly ref = inject<DialogRef<SubscriptionView>>(DialogRef);
  protected readonly data = inject<SubscribeDialogData>(DIALOG_DATA);
  private readonly api = inject(SubscriptionApi);
  private readonly auth = inject(AuthService);
  private readonly mailApi = inject(MailApi);

  protected readonly frequencies = SUBSCRIPTION_FREQUENCIES;
  protected readonly days = DAYS;
  protected readonly zones = timeZones();
  protected readonly monthDays = Array.from({ length: 31 }, (_, i) => i + 1);
  protected readonly editing = !!this.data.subscription;
  protected readonly saving = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly submitted = signal(false);
  protected readonly mail = rxResource({
    loader: () => this.mailApi.status().pipe(map((s) => s.enabled), catchError(() => of(true))),
  });
  protected readonly mailOff = computed(() => this.mail.value() === false);

  protected readonly recipients = signal<RecipientChip[]>(this.initialRecipients());
  protected readonly form = this.buildForm();
  private readonly value = toSignal(this.form.valueChanges, { initialValue: this.form.getRawValue() });
  protected readonly frequency = computed(() => this.value().frequency ?? 'DAILY');
  protected readonly preview = computed(() => {
    this.value();
    const s = this.toRequest().schedule;
    return describeSubscriptionSchedule(s);
  });

  private initialRecipients(): RecipientChip[] {
    const saved = this.data.subscription?.recipients;
    if (saved?.length) return saved.map(toChip);
    const me = this.auth.user();
    return me ? [{ userId: me.id, label: me.displayName || me.username }] : [];
  }

  private buildForm() {
    const s = this.data.subscription;
    const schedule = s?.schedule;
    const hourly = schedule?.frequency === 'HOURLY';
    return inject(FormBuilder).nonNullable.group({
      name: [s?.name ?? this.data.itemName, [Validators.required, Validators.maxLength(200), Validators.pattern(/\S/)]],
      frequency: [(schedule?.frequency ?? 'DAILY') as SubscriptionFrequency],
      time: [hourly ? '08:00' : (schedule?.time ?? '08:00'), Validators.pattern(TIME)],
      minute: [hourly ? Number((schedule?.time ?? '00:00').slice(-2)) : 0, [Validators.min(0), Validators.max(59)]],
      dayOfWeek: [(schedule?.dayOfWeek ?? 'MONDAY') as DayOfWeek],
      dayOfMonth: [schedule?.dayOfMonth ?? 1],
      timezone: [schedule?.timezone ?? browserTimeZone(), [Validators.required, Validators.pattern(/\S/), Validators.maxLength(64)]],
      attachExcel: [s?.attachExcel ?? false],
      enabled: [s?.enabled ?? true],
    });
  }

  protected invalid(name: string): boolean {
    const control = this.form.get(name);
    return !!control && control.invalid && (control.touched || this.submitted());
  }

  toRequest(): SubscriptionRequest {
    const v = this.form.getRawValue();
    const minute = Math.min(59, Math.max(0, Math.trunc(Number(v.minute) || 0)));
    return {
      name: v.name.trim(),
      itemType: this.data.itemType,
      itemId: this.data.itemId,
      schedule: {
        frequency: v.frequency,
        time: v.frequency === 'HOURLY' ? `00:${String(minute).padStart(2, '0')}` : v.time,
        dayOfWeek: v.frequency === 'WEEKLY' ? v.dayOfWeek : null,
        dayOfMonth: v.frequency === 'MONTHLY' ? Number(v.dayOfMonth) : null,
        timezone: v.timezone.trim(),
      },
      recipientIds: this.recipients().map((r) => r.userId),
      attachExcel: v.attachExcel,
      enabled: v.enabled,
    };
  }

  save(): void {
    this.submitted.set(true);
    if (this.form.invalid || !this.recipients().length) {
      this.form.markAllAsTouched();
      return;
    }
    this.saving.set(true);
    this.error.set(null);
    const request = this.toRequest();
    const id = this.data.subscription?.id;
    const call = id ? this.api.update(id, request, { silent: true }) : this.api.create(request, { silent: true });
    call.subscribe({
      next: (saved) => this.ref.close(saved),
      error: (e: unknown) => {
        this.saving.set(false);
        this.error.set(errorMessage(e));
      },
    });
  }
}
