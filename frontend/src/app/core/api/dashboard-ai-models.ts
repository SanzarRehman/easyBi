// Dashboards built by AI from one request (/api/ai/dashboards). Mirrors com.easybi.ai.dashboard.DashboardAiApi.
import { VisualType } from './models';

/** How much room a chart gets: SMALL (a KPI or half a row), MEDIUM (half a row) or LARGE (a full row). */
export type ChartSize = 'SMALL' | 'MEDIUM' | 'LARGE';
export const CHART_SIZES: readonly ChartSize[] = ['SMALL', 'MEDIUM', 'LARGE'];

export interface DashboardPlanRequest {
  workspaceId: number;
  request: string;
}

/** One chart of a plan: a question for Ask, the suggested visual and its size. */
export interface PlannedChart {
  question: string;
  visual: VisualType;
  size: ChartSize;
}

/** The plan for the user to review: nothing is built yet. */
export interface DashboardPlan {
  title: string;
  description: string | null;
  charts: PlannedChart[];
  warnings: string[];
  repairRounds: number;
}

export interface DashboardBuildRequest {
  workspaceId: number;
  name: string;
  description: string | null;
  request: string | null;
  charts: PlannedChart[];
}

export type BuildChartStatus = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED' | 'SKIPPED' | 'CANCELLED';
export type DashboardBuildStatus = 'RUNNING' | 'SUCCEEDED' | 'PARTIAL' | 'FAILED' | 'CANCELLED';
export type BuildStopReason = 'TOKEN_BUDGET' | 'TIME_LIMIT' | 'PROVIDER_ERROR' | 'CANCELLED';

export interface BuildChart {
  ordinal: number;
  question: string;
  visual: VisualType;
  size: ChartSize;
  status: BuildChartStatus;
  reason: string | null;
  title: string | null;
  reportId: number | null;
  reportName: string | null;
  datasetId: number | null;
  datasetName: string | null;
  datasetOutcome: 'EXISTING' | 'CREATED' | 'REUSED' | 'EXTENDED' | null;
  tileVisual: VisualType | null;
  tokens: number | null;
  millis: number | null;
}

export interface DashboardBuild {
  id: number;
  workspaceId: number;
  status: DashboardBuildStatus;
  name: string;
  description: string | null;
  dashboardId: number | null;
  total: number;
  processed: number;
  tokensUsed: number;
  tokenBudget: number;
  maxSeconds: number;
  stopReason: BuildStopReason | null;
  triggeredBy: string;
  startedAt: string;
  finishedAt: string | null;
  lastError: string | null;
  charts: BuildChart[];
}
