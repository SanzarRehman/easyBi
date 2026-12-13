import { DashboardRunRequest, DayOfWeek, DeliveryRecipient, ReportRunRequest } from './models';

// ---- Excel export (/api/reports/{id}/export.xlsx, /api/dashboards/{id}/export.xlsx) ------------------------------

/** A dashboard export: the run request (filters, selections, drills) and optionally one tile. */
export interface DashboardExportRequest extends DashboardRunRequest {
  tileId?: string | null;
}

export type ReportExportRequest = ReportRunRequest;

/** A downloaded file: its name (from Content-Disposition) and bytes. */
export interface DownloadedFile {
  fileName: string;
  blob: Blob;
}

// ---- Email settings (/api/admin/mail/settings, PLATFORM_ADMIN) ---------------------------------------------------

export type MailTls = 'NONE' | 'STARTTLS' | 'SSL';
export type MailFieldName = 'host' | 'port' | 'username' | 'from' | 'tls';
export type MailSource = 'UI' | 'ENVIRONMENT' | 'DEFAULT' | string;

/** One setting: saved in the app (null: none), the environment's value, and which applies. */
export interface MailField {
  value: string | number | null;
  environment: string | number | null;
  source: MailSource;
}

export interface MailPasswordView {
  passwordSet: boolean;
  /** UI, ENVIRONMENT, or NONE (cleared in the app). */
  source: 'UI' | 'ENVIRONMENT' | 'NONE' | string;
  environmentPasswordSet: boolean;
}

export interface MailEffective {
  enabled: boolean;
  host: string | null;
  port: number;
  username: string | null;
  from: string;
  tls: MailTls;
}

export interface MailSettingsView {
  fields: Partial<Record<MailFieldName, MailField>>;
  password: MailPasswordView;
  effective: MailEffective;
  savedInUi: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
  tlsModes: MailTls[];
  secretKeyConfigured: boolean;
}

/** Blank or null fields use the environment; a blank password keeps the saved one. */
export interface MailSettingsUpdate {
  host?: string | null;
  port?: number | null;
  username?: string | null;
  password?: string | null;
  passwordAction?: 'CLEAR' | 'ENVIRONMENT' | null;
  from?: string | null;
  tls?: MailTls | null;
}

export interface MailTestResult {
  ok: boolean;
  to: string;
  millis: number;
  message: string;
}

export interface MailStatus {
  enabled: boolean;
}

// ---- Subscriptions (/api/subscriptions) --------------------------------------------------------------------------

export type SubscriptionItemType = 'REPORT' | 'DASHBOARD';
export type SubscriptionFrequency = 'HOURLY' | 'DAILY' | 'WEEKLY' | 'MONTHLY';
export type SubscriptionRunStatus = 'SUCCESS' | 'PARTIAL' | 'FAILED';

export interface SubscriptionSchedule {
  frequency: SubscriptionFrequency;
  /** HH:mm; HOURLY uses the minutes only. */
  time: string;
  dayOfWeek?: DayOfWeek | null;
  /** MONTHLY: 1–31 (the last day in shorter months). */
  dayOfMonth?: number | null;
  timezone?: string | null;
}

export interface SubscriptionRequest {
  name?: string | null;
  itemType: SubscriptionItemType;
  itemId: number;
  schedule: SubscriptionSchedule;
  /** Default: the caller only. Others need edit rights on the item's workspace. */
  recipientIds?: number[] | null;
  attachExcel?: boolean;
  enabled?: boolean;
}

export interface SubscriptionView {
  id: number;
  name: string;
  itemType: SubscriptionItemType;
  itemId: number;
  itemName: string;
  workspaceId: number;
  schedule: SubscriptionSchedule;
  recipients: DeliveryRecipient[];
  attachExcel: boolean;
  enabled: boolean;
  /** The caller manages it; otherwise the caller only receives it. */
  owned: boolean;
  ownerName: string;
  nextRunAt: string | null;
  lastRunAt: string | null;
  lastStatus: SubscriptionRunStatus | null;
  consecutiveFailures: number;
  createdAt: string;
  updatedAt: string;
}

export interface SubscriptionDelivery {
  userId: number;
  username: string;
  status: 'SENT' | 'SKIPPED' | 'FAILED';
  reason: string | null;
}

export interface SubscriptionRun {
  id: number;
  subscriptionId: number;
  trigger: 'SCHEDULED' | 'MANUAL';
  startedAt: string;
  status: SubscriptionRunStatus;
  recipients: number;
  sent: number;
  millis: number | null;
  error: string | null;
  deliveries: SubscriptionDelivery[];
}
