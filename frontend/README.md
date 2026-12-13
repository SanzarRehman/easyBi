# EasyBI frontend

Angular 19 single-page app for EasyBI: a chat-first Home and Ask (saved conversations), Library,
Spaces, Feed, Routines, datasets, reports, dashboards, data catalog, metadata scans and
administration (users, governed data access). Standalone components, signals,
`rxResource`, new control flow, strict TypeScript, SCSS on design tokens, Angular CDK.
No Angular Material theme and no SSR.

## Run it

Requirements: Node 20+ (tested on 24), the EasyBi API on `http://localhost:8090`
(`--spring.profiles.active=dev`) and Keycloak for OIDC sign-in.

```bash
npm install
npm start            # ng serve on http://localhost:4200 with the proxy below
npm run build        # production build into dist/frontend
```

### Dev proxy (`proxy.conf.json`)

`/api`, `/oauth2`, `/login/oauth2` and `/actuator` go to `http://localhost:8090` with
`changeOrigin: false`, so the browser only ever sees `localhost:4200`. Session cookie,
`XSRF-TOKEN` cookie and the OIDC redirect URI (`{baseUrl}/login/oauth2/code/keycloak`)
all stay on the app origin. In production serve the built files and the API from the
same origin (reverse proxy) for the same reason.

## Auth, CSRF and errors

- **Bootstrap** (`core/auth/auth.service.ts`, run by `provideAppInitializer`):
  `GET /api/auth/csrf`, then `GET /api/auth/config` and `GET /api/auth/me` in parallel.
  A 401 from `/me` means "signed out", not an error.
- **Sign-in**: OIDC mode does a full-page redirect to `config.loginUrl`
  (`/oauth2/authorization/keycloak`). The page asked for is kept in `sessionStorage`
  (`easybi.returnUrl`) and restored by `authGuard` after the callback lands on `/`.
  LOCAL mode posts the login form and refreshes the CSRF token.
- **Guards** (`core/auth/guards.ts`): `authGuard` (shell), `guestGuard` (login),
  `roleGuard(roles)` sends users without the role to `/denied`. Role groups live in
  `core/auth/roles.ts` (`CATALOG_READERS`, `SCAN_OPERATORS`, `ACCESS_ADMINS`, ...).
- **CSRF**: `withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' })`.
  Spring answers a CSRF failure with an empty 403, so `apiErrorInterceptor` fetches a
  fresh token and retries a write once when it gets a 403 without a ProblemDetail body.
- **401** on any call (except ones marked `ALLOW_ANONYMOUS`) ends the session and sends the
  user to `/login?returnUrl=...&reason=expired`.
- **Errors** become `ApiError` (status, ProblemDetail `title`/`detail`). Convention:
  reads use `readContext()` (silent; the screen shows an inline error state), writes use
  `writeContext()` (toast with `detail` unless `{ silent: true }`, e.g. when a dialog shows
  the message itself).

## Structure

```
src/app/
  core/        api services + models, auth, http interceptor, layout/breadcrumbs,
               nav items, toasts, theme
  layout/      shell, rail, section panel, mobile tab bar + More sheet, topbar,
               global search, user menu, Create menu, help (What's new, shortcuts)
  shared/      components (eb-*), catalog pickers, pipes, chart theme, query builder and
               modifiers, formula editor and dialog (shared/formula), SQL editor (shared/sql)
  features/    auth, home, library, workspaces (Spaces), feed, routines, datasets,
               reports, dashboards, catalog, virtual-tables (custom SQL), scans, glossary,
               metadata-io, data-sources, graph, admin/users, admin/access, system,
               ai (ask + conversations, explain, descriptions, admin: embeddings and accuracy)
src/styles/    _tokens.scss, _base.scss, _components.scss (global eb-* classes)
e2e/           Playwright specs
```

Adding a screen: create a lazy route in `app.routes.ts` (with `data.breadcrumb` and a
`roleGuard` if needed), add a rail item or a section destination to `RAIL_ITEMS` in
`core/nav/nav-items.ts` (a screen that is not ready yet gets a `feature` flag in
`core/features.ts`: `'soon'` shows it greyed with a "coming soon" page, `'off'` hides it), use
`eb-page-header` plus the `.eb-page` layout class. Dynamic crumbs:
`BreadcrumbService.set([...])`. A named `panel` outlet in the shell is reserved for
side panels.

## Analytics: datasets, reports, dashboards

Nav section "Analytics" (everyone; actions are gated by workspace role, see below).

| Route | Screen |
|---|---|
| `/datasets` | Datasets of the chosen workspace, status, search |
| `/datasets/new?workspaceId=` · `/datasets/:id` | Builder: base table, joins tree (suggested FK joins or "Join by hand"), fields (include, label, role, aggregation, format), live validation, save, publish/unpublish, delete |
| `/reports` | Reports, status (draft / published / unpublished changes); "New report" picks a dataset |
| `/reports/new?datasetId=` · `/reports/:id/edit` | Report designer (below) |
| `/reports/:id` | Report viewer: run with extra filters, latest/published toggle for contributors, CSV export, versions, duplicate, publish/unpublish, delete |
| `/dashboards` | Dashboards, "New dashboard" |
| `/dashboards/:id/edit[?page=]` | Dashboard editor: 12-column grid, report and text tiles, drag/resize (mouse or keyboard), dashboard filters, save versions, publish; page tabs (add, rename, move, duplicate, delete; "Move to page" on a tile) |
| `/dashboards/:id[?page=]` | Dashboard viewer: filters, refresh, tile full screen, versions; one column on narrow screens; page tabs when there are several pages (`eb-page-tabs`: arrow keys, Home, End; the URL keeps `?page=`; only the page shown runs) |

Roles: workspace CONTRIBUTOR or ADMIN (or platform admin) edits; publish, unpublish and
delete need workspace ADMIN. VIEWERs see published versions only and never see edit
controls. Editors that hold unsaved changes ask before leaving (route guard and
`beforeunload`).

**Report designer** (`features/reports/report-designer.component.*`): fields panel
(grouped by table, searchable, masked fields marked, hidden fields left out) → wells
(`eb-well`, CDK drag-drop between wells, plus keyboard: "+" / "Add to…" menu, up/down,
remove, aggregation and time-grain selects) → visual picker (12 types) → filters
(`eb-filter-editor`), sort, row limit → Format tab (`eb-format-panel`). The query is
built from the wells (`shared/query/query-builder.ts`) and run 350 ms after the last
change; `eb-result-notes` shows row filters, masked fields, warnings, truncation and the
generated SQL. Save writes a new version (optional note), "Save and publish" publishes it.

**Formulas, "Show value as", totals and top N** (the wave-7 query features; contract in `backend/README.md`):

- *Calculated fields in the dataset builder*: the "Calculated fields" card lists each formula with its kind (row or
  aggregate), type, role, aggregation, format and the error the server stored. Add / Edit open `eb-formula-dialog`;
  the list is saved with the dataset PUT (`calculatedFields` is always sent in full). Only users who can edit the
  dataset see the buttons. Live validation errors whose path is `calculatedFields[i]…` show under that formula.
- *Formula editor* (`shared/formula/`): `eb-formula-editor` is a monospace textarea (no editor library) with field
  autocomplete after `[`, function autocomplete with signature and short help while typing a word, Ctrl/Cmd + Space
  for all functions, signature help inside a call, and the server's error span underlined (a backdrop renders the
  same text with a `<mark>` at `position`/`length`; messages list below with the character or line and column).
  `formula-language.ts` has the function catalogue and the pure completion and span logic. `eb-formula-dialog`
  (label, name derived from the label, formula, preview of the inferred type and kind; dataset mode adds
  description, role, aggregation; both have format) checks 400 ms after the last change through a
  `FormulaChecker` (`formula-checks.ts`): `/api/datasets/validate` for dataset formulas, `/api/query/validate`
  for report formulas (probed as a dimension first; `AGGREGATE_AS_DIMENSION` means an aggregate, then probed as
  a value).
- *Report formulas*: formulas show first in the field list (fx; "report" for the report's own). "New formula"
  adds one to `query.calculatedFields`; the report's own can be edited or removed (removal also drops its uses).
  Aggregate formulas only go to value wells. Their type and kind are probed on load; they are not offered as
  filters.
- *Show value as*: the sliders button on a measure chip opens a menu (no calculation, percent of total, running
  total, rank, dense rank, moving average, previous period / last year value, difference, % change); options the
  query cannot do are disabled with the reason. "More options…" or the badge on the chip open
  `eb-modifier-dialog` (within, along — automatic by default, rank direction, moving-average periods). The
  modifier is stored on the well item and becomes `measures[i].modifier`; result columns are
  `<measure>__<type>`. Labels, legend and tooltips use the result column's label and format (percent as %);
  tooltips format each series by its own column.
- *Totals and Top N* (`eb-totals-panel`, Build tab under the filters): Totals add HAVING conditions (a value of the
  visual, an operator, one or two numbers); Top N picks top / bottom, N, the value to rank by, an optional "for
  each" dimension and "Group the rest as Others" (disabled with the reason unless there is exactly one dimension and
  no "for each"). Row count is always `field: null` + COUNT. Incomplete settings stay in the draft but are left
  out of the query (`completeHaving`, `activeTopN` in `report-analytics.ts`).
- *Errors in place*: query errors with a `path` (`measures[0].modifier`, `having[0]`, `topN…`,
  `calculatedFields[i].expression`, filters, sort) show under the chip, condition, top N or formula they are about
  (`placeErrors`); the canvas then only lists them. Errors without a place show as before.
- *View SQL* (PLATFORM_ADMIN, DATA_ADMIN, BI_DEVELOPER; `QUERY_EXPLAINERS` in `core/auth/roles.ts`; hidden for
  everyone else): `/api/query/explain` for the current query in a read-only panel with the dialect, the parameters
  and Copy (SQL plus the parameters as comments).
- Saved reports keep `calculatedFields`, `having`, `topN` and the modifiers when they load and save again; reports
  without them produce exactly the query they did before (no new keys).

**`visual.options` v1** (`shared/charts/visual-options.ts`; the backend stores it as is
and only checks `visual.type`):

```ts
{
  v: 1,
  wells: { category: WellItem[], series: WellItem[], values: WellItem[], lineValues: WellItem[] },
  title: { show: boolean, text: string | null },            // null = report name
  legend: { show: boolean, position: 'top' | 'bottom' | 'right' },
  dataLabels: boolean,
  numberFormat: { style: 'auto' | 'number' | 'compact' | 'percent' | 'currency', decimals: number | null, currency: string },
  seriesColors: { [seriesName: string]: number },           // categorical palette index 0–7, follows the theme
  axis: { xTitle: string | null, yTitle: string | null, gridLines: boolean },
  smooth: boolean,
}
WellItem = { field: string | null, aggregation?: QueryAggregation | null, timeGrain?: TimeGrain | null, modifier?: MeasureModifier }
// field null + COUNT = "Row count"; modifier ("Show value as") only on value wells, only when set
```

Wells per type are in `WELL_SPECS` (e.g. COMBO: Axis, Column values, Line values on the
right axis; SCATTER: Details, Legend, X and Y; HEATMAP: X axis, Y axis, Colour). The newer visuals reuse the same four
well ids with their own labels (see "More visuals" below). Readers go through `normalizeOptions()`,
which fills defaults and is where migrations go when the version is bumped. When saved
options do not match the result (older reports), `resolveWells()` falls back to the
result's column roles.

**Dashboard layout**: `layout.tiles[]` with `{ id, type: 'REPORT' | 'TEXT', reportId, x, y,
w, h, titleOverride, markdown }` in 12 columns × 48 px rows (`--eb-space-12`); pure grid maths (clamp, collide, compact, move, resize,
first free slot) in `features/dashboards/grid-layout.ts`. Text tiles render a safe
markdown subset (`shared/text/markdown.ts`: escapes first, headings, lists, bold,
italic, code, links limited to http(s), mailto and relative URLs).

**Interactions: cross-filtering, drill and details** (Power BI style; nothing is saved; API in `backend/README.md`,
"Drill, row details and cross-filters"):

- *Data points*: `eb-chart` with `interactive` turns marks into points (`shared/charts/chart-points.ts`: bar or column
  = category + legend value, pie or donut slice, line or area point, stacked segment, scatter point = detail +
  legend, funnel stage, treemap box, waterfall step, heat map cell, map country or bubble; in a TABLE each dimension
  cell is a button; KPI cards and gauges have none; folded "Other" series or slices are not points). A click emits `pointClick` (Ctrl/Cmd = additive); a right-click opens a small point menu (`menuFor`, Esc or
  a click elsewhere closes it, arrow keys move through it). Points outside `selected` fade (per-item opacity 0.25;
  table rows dim).
- *Cross-filtering on dashboards* (`features/dashboards/cross-filter.ts`): a click selects the point on its tile and
  every other tile is filtered by its dimension values through the run request's `crossFilters`; the backend
  applies each filter only to tiles whose dataset has a field of that name (the same rule as dashboard filters) and
  never to the source tile, which highlights the selection instead. One selection per tile: a plain click replaces
  it (clicking the only selected point again clears it), Ctrl/Cmd-click adds or removes a point (IN); selections of
  different tiles and the saved dashboard filters are AND-ed. Each selection is a chip in the filter bar ("State: TX
  ×"); Esc clears them all. A time-grained date becomes a range: `GTE` the period's first day, `LT` the first day after
  (not BETWEEN, which would drop the last day's times on timestamps); several periods filter from the first to the
  last ("Mar 2026 – May 2026"). Report-only formulas and the top N "Others" row are left out of the filters. A tile
  whose dataset lacks (or hides) a selected field says "Not filtered by State: TX" under its title.
- *Drill* (`shared/query/drill.ts`): a visual whose query groups a date by a time grain (not KPI or scatter) gets a
  toolbar: drill up, drill mode (a click drills into the point instead of selecting it), go to the next level
  (YEAR → QUARTER → MONTH → DAY; WEEK → DAY, since weeks do not nest in months). Drilling into a point limits the
  next level to its period; "next level" keeps the current period. Drill up goes back one level, never above the
  report's own grain. The trail ("2026 › Q2 2026 › by month") shows under the title. State is per tile on dashboards
  (sent as `drills`; drilling drops that tile's own selection) and per page in the report viewer (`drill` on the run).
- *Show details*: from the point menu, `eb-details-dialog` lists the rows behind the point through
  `POST /api/reports/{id}/details` (every field the user may see, masked values stay masked, at most 500 distinct
  rows) with the point's values plus the filters that shape the visual (dashboard filters for that tile, other
  tiles' selections, the drilled period; in the report viewer the filters added there).
- *Keyboard*: canvas points cannot take focus, so the tile menu ("Data points…") and the report viewer ("Data
  points") open `eb-points-dialog`: the visual's result as a table whose rows open the same point menu.
  The URL does not keep selections or drill levels yet.
- *Dashboard pages* (`features/dashboards/dashboard-pages.ts`, `page-tabs.component.ts`): layouts are read as
  `pages` (an old `{tiles}` layout is one page "Page 1"); tile ids stay unique across pages. Dashboard filters
  apply to every page; cross-filters and drills belong to the page shown and start empty on another page.
- *Hierarchy drill* (`shared/query/hierarchy-drill.ts`, dispatched by `drill.ts`): a dataset's hierarchies are
  edited in the dataset builder's "Hierarchies" card (`features/datasets/hierarchy-editor.component.ts`,
  `hierarchy-draft.ts`: name, 2 to 6 dimension levels, add, reorder, remove). A visual grouped (without a grain) by a
  level that is not the last drills like a date: drill mode or the point menu goes to the next level filtered to the
  clicked value (EQ), "next level" expands without a value, drill up goes back. The trail reads "All › Furniture ›
  Chairs" (layers icon). The run sends `drill: {field, hierarchy, level}` and the values as filters. Hierarchies are
  cut before a level hidden from the user (`datasetHierarchies`); empty and masked values cannot be drilled into.
- *Drill-through* (`shared/query/drill-through.ts`, `drill-through-nav.service.ts`,
  `drill-through-targets.service.ts`): the report designer's Data tab has a "Drill-through" section
  (`designer/drill-through-panel.component.ts`, saved as `visual.options.drillThrough`: fields and "Keep all
  filters"). The point menu of other reports and dashboard tiles then offers "Drill through → <report>" for the
  targets `GET /api/reports/{id}/drillthrough-targets` lists whose fields the point carries. It opens
  `/reports/<target>?filters=<JSON>&from=drillthrough` with the clicked values (plus the source's filters, drill and
  other tiles' selections when the target keeps them). The report viewer keeps only well-formed filters on fields of
  its dataset (a note says how many did not apply), and "Back to <source>" returns to the source URL, which takes its
  filters, selections and drills back. Embeds never offer drill-through.

**Matrix and conditional formatting** (`shared/charts/matrix/`, `shared/charts/conditional-format.ts`):

- *Matrix* (`eb-matrix`): wells Rows (a hierarchy of up to 5 fields), Columns (up to 3, pivoted, optional) and
  Values (1 to 10 measures). Rows expand and collapse per node, with "Expand all" / "Collapse all"; headers and
  the first column stick while scrolling; a header button sorts by the row header (A to Z, Z to A, off) or by
  a value's row total (high to low, low to high, off). Numbers use the field's format. At most 60 column values and 20,000 cells are drawn,
  with a note when cut. Clicking a row header, a cell or a total cross-filters like a chart point (row path, plus
  the column path for a cell); right-click opens the same point menu ("Show details").
- *Totals come from the server*, never summed in the browser: `totalsRequest(type, options)`
  (`matrix/matrix-totals.ts`) puts `totals.groupings` in the query (`draftQuery`, dashboards and the viewer run the
  saved query), and the server answers each level through the secured query path (see "Totals and subtotals" in
  `backend/README.md`). A total the server did not return is shown blank. The same mechanism gives a TABLE its
  total row (sticky at the bottom).
- *Options* (optional groups of `VisualOptionsV1`, kept by `normalizeOptions` only when present, no version bump):
  `matrix: {rowSubtotals, columnTotals, grandTotal}` (all on by default), `table: {totals}` (off by default) and
  `conditionalFormatting`:

  ```ts
  conditionalFormatting: {
    v: 1,
    items: [                       // TABLE and MATRIX, at most 30; per property the first item that sets it wins
      { measure: 'amount__sum', kind: 'scale', min: {type: 'auto'|'number', value}, mid: Bound | null,
        max: Bound, colors: ['#rrggbb', '#rrggbb'] /* or three with a mid */ },
      { measure, kind: 'rules',     // at most 10 rules, first match wins, `between` inclusive
        rules: [{op: 'gt'|'gte'|'lt'|'lte'|'eq'|'between'|'blank', value, value2, background, font}] },
      { measure, kind: 'bars', positive, negative, showValue },
      { measure, kind: 'icons', set: 'arrows'|'dots', lower, upper, reverse } ],
    kpi: { target, above, below } | null   // KPI: value >= target uses `above`
  }
  ```

  `measure` is a result column name (a plain measure also matches by its field). Formatting applies to TABLE cells
  and MATRIX value cells, not to totals; automatic bounds and icon thresholds come from the visible rows. The full
  shape is documented at the top of `conditional-format.ts`. A coloured background gets white or near-black
  text, whichever contrasts more (WCAG ratio). The KPI rule colours a KPI's value by its target.
- *Editor*: the Format tab's "Conditional formatting" panel (`eb-cf-panel`, with `eb-cf-color` swatches from the
  theme or a custom colour) adds, edits and removes items for TABLE, MATRIX and KPI; the preview updates live.
  The "Totals" fieldset switches row subtotals, column totals and the grand total (matrix) or the total row (table).

**More visuals: gauge, funnel, treemap, waterfall, heat map, map** (one option builder per type in
`shared/charts/types/`, each with its points for cross-filtering and "Show details"; the designer picks them like
the others, with icons in `visual-icons.ts`; settings in the Format tab, `eb-visual-type-settings`):

| Type | Wells (`WELL_SPECS`) | Drawing | Points |
| --- | --- | --- | --- |
| GAUGE | Value, target, maximum (1–3 measures) | dial from min to max, target marker, colour bands | none (no dimension) |
| FUNNEL | Stage (1), Value (1) | stages largest first (or the query's order), label "Stage (20%)" = share of the previous stage | the stage |
| TREEMAP | Groups (1–2, the second nests), Size (1) | boxes, largest first; zero or negative values left out with a note; a click cross-filters (no zoom) | the group, or group + subgroup |
| WATERFALL | Steps (1), Change (1) | each step floats from the running total; increase, decrease and total colours; optional total bar; dates in date order | the step (not the total) |
| HEATMAP | X axis (1), Y axis (1), Colour (1) | grid coloured on the theme's sequential scale (`visualMap`) | the cell (x and y) |
| MAP | Location (1–3), Size or colour (1) | filled countries by value, or bubbles by latitude / longitude | the country (every spelling that matched it) or the point |

- *Settings* (optional groups of `VisualOptionsV1`, no version bump; `shared/charts/visual-settings.ts`):

  ```ts
  gauge:     { min: number | null, max: number | null, target: number | null,   // null = 0 / from a measure / none
               secondMeasure: 'target' | 'max',            // the second value of the well; the third is the other
               bands: [{ to: number, color: '#rrggbb' }] }  // at most 6, ascending; the rest of the dial stays grey
  funnel:    { sort: 'descending' | 'none' }
  waterfall: { total: boolean, increase: '#rrggbb' | null, decrease: '#rrggbb' | null, totalColor: '#rrggbb' | null }
  map:       { kind: 'auto' | 'filled' | 'points' }        // auto: points when two number fields look like lat / lon
  ```

- *Map* (`types/map.ts`, `types/world-map.ts`): country outlines from **Natural Earth** (public domain; 1:110m plus
  the small states missing at that scale from 1:50m, simplified to `name`, `iso2`, `iso3`, `alt` and rounded
  coordinates, 220 kB, 69 kB gzipped) in `public/assets/geo/world-countries.json` (source and licence beside it). The
  file is fetched only when a map first renders (`WorldMapService`, once per app) and registered with
  `echarts.registerMap('eb-world')`; no tile servers or keys. A location matches an English name, an alternative
  name, ISO-2 or ISO-3, ignoring case, accents and punctuation, plus everyday aliases (UK, England, Holland, Czech
  Republic, Ivory Coast …). Point maps take the number fields named like `lat` / `lon` / `lng` (else the first two)
  and a label from the remaining field; bubbles are sized by area. Locations that cannot be placed and rows without
  valid coordinates are counted in a note under the chart (`chart-notes.ts`), which also says "Loading the map…".
- *Clicks on nested marks*: tree nodes and map regions carry `pointIndex` (their index in the point list), because
  ECharts numbers them its own way; `markIndex()` in `chart-points.ts` reads it, and `highlightOption()` fades
  children too. Series without points (forecast, trend lines) are never faded.
- The AI dashboard planner may suggest these types (`backend/README.md`); Ask's answers use them only when the query
  fits the wells, else a table (`shared/ai/ask-draft.ts`).

**Reference lines, trend line and forecast** (`shared/charts/analytics-options.ts`, `reference-lines.ts`,
`chart-analytics.ts`, `forecast.ts`; editor: the Format tab's `eb-analytics-panel`). Optional groups, absent = off:

```ts
referenceLines: {                 // BAR, COLUMN, LINE, AREA, STACKED_BAR, COMBO, SCATTER; at most 10
  v: 1,
  lines: [{ kind: 'constant' | 'average' | 'median' | 'min' | 'max' | 'percentile' | 'band',
            value, percentile /* 1–99 */, from, to /* band */,
            measure: string | null,   // result column for dynamic lines; null = the first measure (SCATTER: Y)
            axis: 'value' | 'x',      // SCATTER: constant lines and bands against X
            label: string | null,     // null = "Average: 1,234", "P90: …", the value, or "from – to"
            color: '#rrggbb' | null, style: 'solid' | 'dashed' | 'dotted' }] }
trendLine: { show: boolean }      // LINE, AREA, COLUMN: one dotted least-squares line per series
forecast:  { v: 1, show: boolean, horizon: 1–60, confidence: 80 | 95,
             seasonality: 'auto' | 'none' | 'period', period: number | null, series: string | null }  // LINE, AREA
```

- Dynamic lines are computed from the rows shown (the visible result; masked measures are skipped). Lines are
  ECharts `markLine`s and bands `markArea`s on the series of their measure (its axis on a dual-axis COMBO); on BAR
  and STACKED_BAR they are vertical. The value axis is stretched only when a line lies outside the data.
- *Forecast*: needs a date grouped by a time grain on the axis (else a note says so). The series (the chosen one,
  else the first) is laid on every period from the first to the last date, gaps filled by straight lines, then
  forecast with **Holt-Winters additive** (level, trend, season; smoothing parameters fitted by a grid search on the
  one-step errors). It falls back to Holt's linear trend with fewer than two seasons (or no seasonality), and to a
  flat line at the average with a note below 4 points. Seasonality "auto" checks the calendar's own cycle (7 days,
  52 weeks, 12 months, 4 quarters) by the autocorrelation of the detrended series (at least 0.3). Prediction
  intervals use the ETS variance formulas, so they widen with the horizon. Drawn as a dashed line from the last
  actual point with a shaded band (two stacked series with `stackStrategy: 'all'`); all three are named "Forecast"
  (one legend entry); the tooltip marks the forecast and its range.

**Shared pieces**: `eb-chart` (`shared/charts/chart.component.ts`, the one renderer for
all 18 types: ECharts for charts, HTML for KPI, table and matrix, loading/empty/no-rows states,
masked badge; option builders in `chart-options.ts`, number/date formatting in
`value-format.ts`), `eb-filter-editor` (operators per data type, value lookup from the
dataset values endpoint), `eb-workspace-switcher` + `WorkspaceContext` (remembered
workspace, localStorage `easybi.workspace`), `eb-ai-slot`.

No new dependencies: CDK drag-drop drives the grid and the wells; markdown is the small
safe subset above; ECharts stays in a lazy chunk.

## AI assistant

No model is ever called from the browser: the backend (`/api/ai`) talks to the provider.
AI is off unless the backend is configured (`EASYBI_AI_ENABLED`, `EASYBI_AI_PROVIDER`,
`EASYBI_AI_MODEL`, `EASYBI_AI_API_KEY`, `EASYBI_AI_BASE_URL`; see `backend/README.md`).

**Status** (`core/ai/ai-status.service.ts`): `GET /api/ai/status` is loaded once per
signed-in user; any error (404, 503, network) counts as disabled. Signals `enabled`,
`canAsk`, `canExplain`, `canDescribe` (per feature: `ASK`, `EXPLAIN`,
`TABLE_DESCRIPTIONS`). When AI is off, every AI control is hidden; the only trace is
the admin hint with the env vars on `/admin/ai-descriptions`. `/ask` uses
`aiFeatureGuard('ASK')`, which sends users back to `/` when Ask is off.

| Route / place | What |
|---|---|
| `/ask` (topbar "Ask", Home card) | Choose a workspace, ask; chat-like history (`AskSession`, in memory until the page is reloaded or "Clear") |
| `eb-ai-slot` in the report designer, report viewer, dashboard viewer and editor | "Ask AI" (scoped to the page's dataset or workspace) and "Explain" (designer: current query; viewer: the report) |
| Dashboard tile menu | "Explain with AI" for report tiles (the saved report, without dashboard filters; the panel says so) |
| `/admin/ai-descriptions` (PLATFORM_ADMIN, DATA_ADMIN) | Start a job (whole catalog or one schema, only tables without a comment), live progress by polling (2 s), cancel, history, review queue of SUGGESTED tables |
| Catalog table detail (admins) | "Generate description" / "Review AI description" with the same inline review |

**Panel** (`layout/ai-panel-host.component.ts`, state in `core/ai/ai-panel.service.ts`):
one side panel in the shell, `<aside role="complementary">` labelled by its heading,
focus moves in on open and back to the opener on close (Escape or the close button),
live regions announce loading and answers. Its content (`features/ai/*`) is in a lazy
`@defer` chunk, the admin screen is a lazy route: the initial bundle only holds the
frame and the status service. Below 900 px it overlays the page.

**Ask answers** (`features/ai/ask/`): title, explanation, `eb-chart` preview of the
returned result, assumptions, warnings, an "AI-generated draft" badge. Nothing is saved
automatically; actions are explicit:
- *Open in designer*: the answer becomes an unsaved designer draft
  (`shared/ai/ask-draft.ts` maps query + visual to wells via `normalizeOptions()`;
  visuals whose fields don't fit fall back to a table). The draft is handed over
  in memory (`AiDraftHandoff`, one-time token in `?aiDraft=`), never via the URL.
- *Save report…*: one dialog (`save-answer-dialog.component.ts`) with the report name (default: the answer's
  title) and, when the answer has `proposedDataset`, the dataset name and the workspace (those where the user is
  a contributor). One call, `POST /api/ai/ask/save`, saves the proposed dataset (as a draft) and the report
  together, or neither; a dataset already saved from the same conversation with the same tables and fields is
  reused. The answer's query is then run on the saved dataset with `POST /api/query` (no second AI call) for
  the preview. Users without dataset-building rights see why they cannot save a proposal.
- *Add to dashboard* (dashboard editor only): saves the report first when needed (proposals too, in the same
  one-step call), then adds a tile; the dashboard itself stays unsaved.

**Clarification** (wave 7): when an answer carries `clarification` (`{question, options}`), the answer shows
the question with one button per option instead of a chart; a click asks again with the option appended
(`clarifiedQuestion()`: "question (option)"), in the same conversation and scope. Rerun is skipped for such
answers.

**Dashboards from one request** (`features/dashboards/ai/`, route `/dashboards/ai`, `aiFeatureGuard('ASK')`;
API `DashboardAiApi` in `core/api/dashboard-ai-api.service.ts`, types in `dashboard-ai-models.ts`). Entry
points: "Create with AI" on the Dashboards page (contributors, when Ask is on) and "Build a dashboard" in the
Home composer, which passes the typed text and the composer's space (`?workspaceId=&request=`). Three steps:
1. *Describe*: a workspace where the user may edit dashboards, and the request → `POST /api/ai/dashboards/plan`.
2. *Review the plan*: name, description, warnings from the server, then the charts: edit the question, change
   the visual or the size (Small, Half row, Full row), move up or down, remove, "Add a chart" (up to 8, or the
   planned count when the server allows more) → `POST /api/ai/dashboards/builds`.
3. *Build*: the URL gets `?build=<id>` (a reload follows the same build), polled every 2 s with `pollJob`. A
   progress bar, tokens used of the budget, and every chart with its status (Queued, Running, Done, Failed,
   Skipped, Cancelled), the reason when it did not work, and the saved report ("new dataset" or "reused
   dataset"). "Cancel build" while it runs; "Retry" on a failed, skipped or cancelled chart once it has stopped;
   "Open dashboard" as soon as the dashboard exists; "Build another" starts over. The end is announced with a
   toast (not when a finished build is opened from its link).

**Explain** (`features/ai/explain/`): summary, highlights, caveats, a follow-up question,
and what was sent to the provider (`rowsSent` of `rowCount`, or nothing when `dataSent`
is false).

**AI errors** (`core/ai/ai-errors.ts`): 503 (not configured / busy), 429, 502, 504, 422
and others map to plain messages, with "Try again" only where it can help.

**Descriptions** (`features/ai/descriptions/`): `review-state.ts` builds the review
requests (one column: `status: null` + that column; the table: `columns: []`;
"Approve all" / "Reject all": every SUGGESTED item). Edited text is sent as
`description`. Catalog lists, search hits and table detail show AI text through
`eb-description` with "AI suggestion" (unreviewed) or "AI · reviewed" (approved) badges;
rejected AI text is never shown.

**AI administration** (`features/ai/admin/`, `PLATFORM_ADMIN` and `DATA_ADMIN`: `AI_ADMINS`; Admin rail, next
to AI descriptions). APIs `EmbeddingApi` and `EvalApi` in `core/api/ai-admin-api.service.ts`, types in
`ai-admin-models.ts`, texts and formats in `ai-admin-meta.ts`.

| Screen | Route | Notes |
|---|---|---|
| Search & embeddings | `/admin/ai-search` | Retrieval mode (Hybrid, or Keywords only with the reason in plain words: AI off, no embedding model, provider without embeddings, no pgvector, nothing embedded yet), provider, model, dimensions, pgvector and index, schemas, embedded / total per object type, the retrieval weights. Rebuild changes or (after a confirm) everything, live progress by polling (2 s), cancel; job history. A 503 explains that a provider must be configured; a blocking reason disables Rebuild |
| Accuracy | `/admin/ai-accuracy` | Gold sets (questions by difficulty and category); start a run (gold set, space, question limit, k, run the queries, strict schemas); a 503 shows "Configure an AI provider first", a 409 that a run is going. Runs with model, prompt version, retrieval mode and headline scores, followed every 3 s while one runs; tick two to compare |
| Eval run | `/admin/ai-accuracy/runs/:id` | Setup, metric tiles (table recall@k, tables in the answer, definition score, exact match, execution success, result match), scores by difficulty and by category (`eb-eval-breakdown-chart`, grouped bars, with a visually hidden table), every question (outcome, recall, score, F1 per part, execution, error) with outcome and difficulty filters; a question opens a right-hand drawer (`eb-eval-result-drawer`) with the drafted query JSON, the proposed dataset, the clarification and errors. Polls and can be cancelled while running |
| Compare runs | `/admin/ai-accuracy/compare?a=&b=` | Scores of A and B with the change in percentage points, setup differences, and the questions whose definition score moved |

**Wave-1 workarounds replaced**: user pickers search `GET /api/users/directory`
(non-platform admins; a 403 falls back to entering a user id), the policy on/off
switches use `PATCH /api/access/{row,column}-policies/{id}`, scan changes link to the
table by `tableId`, and search shows the AI badge from `aiStatus`.

## Shell, navigation and brand

- **Brand**: `eb-logo` (`shared/components/logo`, `variant="mark" | "wordmark"`, `size`,
  `decorative`), `public/favicon.svg` plus PNG icons and `site.webmanifest` (regenerate
  the PNGs with `node scripts/generate-icons.mjs`).
- **Rail** (`layout/rail.component.ts`, `nav aria-label="Main"`): large icon + label per
  section (Home, Ask, Library, Spaces, Feed, Routines, Data, Glossary; Admin at the bottom), Create
  menu, Help menu, account menu. Arrow keys, Home and End move between items; tooltips
  are linked with `aria-describedby`. The Feed item carries the unread count
  (`data-test="rail-badge-feed"`, from `core/feed/feed-unread.service.ts`, polled every
  60 s while signed in).
- **Section panel** (`layout/section-panel.component.ts`): the destinations of the
  current section (Library, Data, Admin), the list of spaces, or the saved conversations
  (Ask). It can be hidden; the choice is kept in `localStorage` (`easybi.sectionPanel`).
  Editors (`/reports/:id`, `/dashboards/:id`, `/datasets/:id`) never show it.
- **Top bar**: breadcrumbs, global search (⌘K / Ctrl+K), Ask AI, the Feed bell with the
  unread count, and on phones the logo and account menu.
- **Phones (< 900px)**: the rail gives way to a bottom tab bar (four primary sections +
  More, which opens a bottom sheet with the rest).
- **What's new**: shown once per release (`easybi.whatsNew` = `wave4`, set only after the
  dialog opened), and from Help at any time.

## Wave 4 screens and APIs

| Screen | Route | API (`core/api/*`) |
|---|---|---|
| Home: greeting, Ask composer with its own space choice, up to 4 suggested questions (shown as the server sends them), favorites, recent items, spaces, feed preview, recent conversations | `/` | `HomeApi.get()` → `GET /api/home` |
| Ask: saved conversations with follow-ups; rename, archive, delete; stored answers re-run their query for the preview | `/ask`, `/ask/:id` | `ConversationApi` → `/api/conversations` |
| Library: tabs Recent/All/Favorites/Shared, type chips, cards or list, stars | `/library` | `LibraryApi` → `/api/library`, `/api/favorites` |
| Spaces: cover cards with colour and icon, space page with tabs | `/workspaces`, `/workspaces/:id` | `WorkspaceApi` (`appearance`, `update`) |
| Feed: timeline by day, unread, mark read, refresh | `/feed` | `FeedApi` → `/api/feed` |
| Routines: scheduled checks on a report, run now, history, enable | `/routines` | `RoutineApi` → `/api/routines` |
| Follow a report | report viewer | `FeedApi.follows/setFollow` → `/api/follows` |

Home links a question to `/ask?q=…&send=1&workspaceId=…[&datasetId=…]`; the Ask page
starts the conversation and moves to `/ask/<id>`.

## Data sources

Data admins (`PLATFORM_ADMIN`, `DATA_ADMIN`: `CONNECTION_ADMINS` in `core/auth/roles.ts`)
connect databases, files and APIs. The Data rail area lists Get data and Connections above
the catalog and scans, and Create → Get data opens the gallery. `/data/**` is guarded by
`roleGuard(CONNECTION_ADMINS)`. API: `ConnectionApi` (`core/api/connection-api.service.ts`,
types in `connection-models.ts`) → `/api/connections`.

| Screen | Route | Notes |
|---|---|---|
| Get data: tiles from `GET /types`, grouped by Databases / Files / Online services, with search; unavailable types are disabled and show `unavailableReason` | `/data/get` | `gallery/` |
| Connection wizard: name and optional key (derived-key preview), the type's dynamic form, Test connection (latency, version or error), Save; a live source then offers "Scan tables now" | `/data/connections/new/:type`, `/data/connections/:id/edit` | `wizard/` |
| File import (CSV, Excel): drag-drop upload with progress, read options that re-run the preview, sheet picker, column edits (rename, type, date format, skip), table name, import (202), run polling | `/data/connections/:id/upload[?table=]` | `import/file-import` |
| Remote import (REST API, Google Sheets, BigQuery, Athena): the table to read from the type's `tableFields` (API path and paging; sheet tab or gid; dataset and table; database and table), Preview, column edits, table name (from the path, table or tab: `tableNameFromRequest`), refresh schedule, import, polling. The intro and buttons say "endpoint" for REST APIs and "table" for the others | `/data/connections/:id/api-import` | `import/api-import` |
| Connections: status, last test, tables and datasets, origin (server-defined ones are locked), category filter, search (`?q=`); test, scan, edit, enable/disable, delete | `/data/connections` | `list/` |
| Connection page: summary and settings (secrets only as Set / Not set), actions; import sources get Imported tables (schedule, Refresh now, new version, delete) and Run history tabs (`?tab=`); live databases get Custom SQL tables (`?tab=sql`) and Copies (`?tab=copies`) | `/data/connections/:id` | `detail/` |

**Dynamic form** (`dynamic-form/`, rules in `field-rules.ts`): one control per field kind
(`text`, `textarea`, `number`, `password`, `select`, `boolean`, `list` one value per line,
`keyvalue` rows, `file`), with `required`, `min`/`max`, `help`, `defaultValue`, `showWhen`
(evaluated in field order on the values with defaults applied, as the backend does) and
an Advanced fold that opens by itself when it holds an error. Secret fields go to
`secrets` and never to `config`. When editing, a stored secret shows "Set" with Change
(and Clear when it is optional, sent as `clearSecrets`); leaving it alone keeps it.
Server-defined connections (`origin: PROPERTIES`) only allow name and status changes.

**Imports** answer 202 with a run; `eb-run-progress` polls `GET /{id}/runs/{runId}` every
1.5 s until it is no longer `RUNNING`, then links to the table in the catalog
(`catalogTableId`, or `/catalog?connectionId=` while the scan catches up). Friendly
messages: 413 (file over the upload limit), `.xls` (refused before upload; save as
.xlsx), 404 on import (the upload expired or belongs to someone else).

**Copies (import mode)** (`detail/copies.component.ts`, `copy-table-dialog.component.ts`): the Copies tab of a
live connection lists its tables copied into the data store (`GET /api/connections/{id}/copy`) with rows, size,
row limit, a Truncated badge, last refresh, status, error and schedule, and the space used (`usedMb` of
`maxTotalMb`). "Copy a table" picks a catalogued table of this connection (`eb-table-picker` with `connectionId`,
custom SQL tables excluded), a name, a row limit within `maxRowLimit` and a schedule, then follows the run on the
copy connection. Refresh, schedule, delete (409 → "Delete anyway") and run history use the copy connection's
endpoints. A note says that copies keep the source's row and column policies and that a dataset can mix copies
with CSV, Excel and REST tables but not with the live tables. The copy connection (`DATABASE_COPY`) is labelled
"Database copy" everywhere (`typeLabel()` in `connector-meta.ts`) and links back to its source (found through its
tables' `options.sourceConnection` key, else its name without " (copy)": the connection view has no source id).

**Elsewhere:** the catalog groups schemas by connection with a connection filter
(`/catalog?connectionId=`) and shows a connection chip (`eb-connection-chip`) on tables
and search hits; Metadata scans take `?connectionId=` and show the connection per scan;
the feed has `DATA_REFRESH_FAILED` items with a link to the connection (found by the name
in the item body, as feed items carry no connection id); failed scan objects carry their `connectionId`, so
retries go straight to it. Connector icons
(`eb-connector-icon`) are inline SVG drawn with the chart palette tokens: generic pictograms with a short label, never
vendor logos (`ORA`, `RS`, `SNOW` cylinders for Oracle, Redshift and Snowflake; `BQ` and `ATH` clouds for BigQuery and
Athena; a `Sheet` grid for Google Sheets).

**More connectors:** Oracle, Redshift and Snowflake are live databases: their tiles open the same wizard (Oracle:
service name or SID; Snowflake: password or key pair, the PEM key in a secret field) and, once saved, the setup flow.
BigQuery and Athena sit under Databases but are imported (`importKind()` is `'api'` for any non-file import), and
Google Sheets is under Online services: after Save they go to the remote import page. Their imported tables are
refreshed from the source like API tables (`imported-tables.component.ts` treats every kind except `CSV` and `EXCEL`
as refreshable; the backend's kinds are `REST_API`, `GOOGLE_SHEETS`, `BIGQUERY`, `ATHENA` and `DATABASE`).

## Business glossary

Agreed business terms, reviewed by stewards and mapped to the data (`features/glossary`, API
`GlossaryApi` in `core/api/glossary-api.service.ts`, types in `glossary-models.ts`). The rail item
**Glossary** and the `/glossary` routes are for catalog readers (`GLOSSARY_READERS`); viewers get 403
from every glossary endpoint, so they see neither. Writes are for `GLOSSARY_STEWARDS`
(`PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`); other readers never see the buttons.

| Screen | Route | Notes |
|---|---|---|
| Glossary home | `/glossary?q=&status=&domainId=&page=` | Domain tree (`domains/domain-tree`, counts include sub-domains, like the filter), search (debounced 300 ms), status chips, paging (20); rows show status, certified mark, domain, first synonyms, mapping count and "Pending change". Stewards: New term, and per domain New sub-domain / Rename / Move / Delete (`domain-dialog`; a 409 delete says the domain still has terms or sub-domains) |
| Term detail | `/glossary/terms/:id?tab=overview\|mappings\|history` | Definition, synonyms, details, replacement / replaces links, review comment; a pending revision next to the live text with a word diff of the definition; mappings with a link to the table, column (`?column=`) or dataset and a Missing / Removed badge; history from `/versions` (`term-history`) |

**Workflow** (`glossary-meta.ts` `allowedActions`, mirrors the backend state machine): DRAFT → edit,
submit, delete · IN_REVIEW → approve, reject · APPROVED → edit (saves a revision), deprecate, and for a
pending revision submit / approve / reject / discard · DEPRECATED → restore. Synonyms and mappings change
directly except on deprecated terms. Steps go through `terms/term-action-dialog` (comment required to
reject; deprecate picks an optional replacement among APPROVED terms).

**Editing** (`terms/term-dialog`): sends `expectedVersion`; a stale version (409) shows "This term
changed" and the page reloads when the dialog closes. Editing an APPROVED term starts from its pending
revision. "Draft definition with AI" (existing terms only, the endpoint needs a term id) fills the
definition and offers the suggested synonyms as toggles that are added after Save; nothing is saved
before. 503 (AI off) shows a friendly note, other AI errors use `aiErrorMessage`.

**Mappings** (`terms/mapping-dialog`): Table / Column through `GET /api/catalog/search`, Dataset /
Dataset field through `GET /api/datasets?q=` (then the dataset's fields).

**Elsewhere:** `eb-term-chips` (`features/glossary/term-chips.component.ts`) shows the APPROVED terms
mapped to an object (reverse lookup `GET /api/glossary/mappings`) on the catalog table page (`TABLE`,
including column mappings) and the dataset builder (`DATASET`), each linking to the term with its
definition as a tooltip; nothing is shown to viewers or on any error. Catalog search lists the returned
`terms` as "Business terms" and marks hits with `matchedTerm` as "via term …".

## Custom SQL tables

A saved read-only SELECT on a live connection, used like a table in datasets (`features/virtual-tables`; API
`VirtualTableApi` in `core/api/virtual-table-api.service.ts`, types in `virtual-table-models.ts`). Readers
(`VIRTUAL_TABLE_READERS`: `PLATFORM_ADMIN`, `DATA_ADMIN`, `BI_DEVELOPER`, `DATA_STEWARD`, `AUDITOR`) see them;
authors (`VIRTUAL_TABLE_AUTHORS`: `PLATFORM_ADMIN`, `DATA_ADMIN`) write them, because the SQL bypasses the
policies of the tables it reads.

| Screen | Route | Notes |
|---|---|---|
| List | `/catalog/custom-sql` (Data panel → Custom SQL) | Every custom SQL table with connection, status, columns, datasets, policy warnings and last check; a filter; New for authors |
| On the connection | `/data/connections/:id?tab=sql` | The connection's tables (`eb-virtual-table-list`) and New |
| Editor | `/catalog/custom-sql/new?connectionId=`, `/catalog/custom-sql/:id` | Name (fixed after creation), description, SQL in `eb-sql-editor` (`shared/sql/`: monospace textarea, the error `position` underlined through a backdrop as in the formula editor, errors listed with code and line / column, Ctrl/Cmd + Enter checks). Check shows the columns, the tables read and the policy warnings (a prominent alert); Save creates (409: name taken) or updates; Refresh reports OK, SOURCE_CHANGED (with the drift) or ERROR (with the error); Delete confirms, and a 409 (datasets use it) asks again before `force`. Readers get the same page read-only |

In the catalog the `easybi_virtual` schema and its tables carry a "Custom SQL" badge (object type `VIRTUAL`),
the table page links to the SQL and has no Profile tab.

## Relationships, graph, lineage and profiling

How tables join, what depends on what, and per-column statistics (`features/graph`; APIs
`RelationshipApi`, `GraphApi` and `ProfileApi` in `core/api/graph-api.service.ts`, types in
`graph-models.ts`). Readers are the catalog readers; reviewing (`RELATIONSHIP_REVIEWERS`) and profiling
(`PROFILERS`) are for `PLATFORM_ADMIN`, `DATA_ADMIN` and `DATA_STEWARD` (`core/graph/graph-roles.ts`).
Others never see the buttons, and the Profile tab is not shown to them at all.

| Screen | Route | Notes |
|---|---|---|
| Relationships | `/catalog/relationships?state=&method=&tableId=&minConfidence=&q=&page=` | Pending review by default (`state=ALL` for every state); a search box (`q`, debounced) filters by table or column name. Approve, reject with a note, edit columns or cardinality (declared keys: cardinality only), create by hand (`relationship-dialog`, self-joins on different columns allowed), delete hand-made ones, bulk approve / reject of selected rows. The pending count shows as a badge on the Data panel's Relationships link (`PendingRelationships`) |
| Graph and join paths | `/catalog/graph?tab=explore\|join-path&table=&from=&to=` | Status card (state, scope, counts, recent failures; reviewers: Rebuild graph, polled until done). Explore: neighbourhood of a table as an echarts force graph; clicking a node re-centres it. Join path: two tables, "Include pending", the hops as a chain, alternatives when ambiguous. 503 (Neo4j down) shows a notice; join paths and lineage keep working from Postgres |
| Lineage | `/catalog/lineage/:type/:id` | `eb-lineage-panel`: layered echarts graph, depth 1–5, upstream / downstream link lists; quiet notes when `truncated` or computed from Postgres. Tables also get the Impact panel |

**Elsewhere:** the catalog table page has Lineage and Profile tabs (`eb-table-lineage`, `eb-profile-panel`:
run a profile, follow its progress (the panel's job list is filtered to the table, `tableId`), per-column nulls, distinct values, min / max and top values as small
bars; a 400 out-of-scope answer reads as a sentence). Datasets, reports and dashboards have a Lineage link
(`eb-lineage-link`). The dataset builder lists unverified joins (`eb-unverified-joins`) and publishes
through `DatasetPublisher`: a 409 with `unverifiedJoins` opens a confirm dialog and re-sends with
`acknowledgeUnverifiedJoins`; a rejected join cannot be acknowledged. The scans page lists failed objects
(`eb-failed-objects`) with Retry selected / Retry all for scan operators.

## Metadata import and export

Business metadata as files (`features/metadata-io`; API `MetadataIoApi` in `core/api/metadata-io-api.service.ts`,
types in `metadata-io-models.ts`, roles in `core/metadata/metadata-roles.ts`). Data panel → **Import & export**
(`/metadata`, guarded for catalog readers). Export is for every catalog reader; Import and History for
`METADATA_IMPORTERS` (`PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`); bundle imports for `PLATFORM_ADMIN` only.

| Screen | Route | Notes |
|---|---|---|
| Export | `/metadata/export[?artifact=]` | Cards: Glossary (XLSX or CSV), Catalog annotations (a connection and optional schema → XLSX), Relationships (connection, schema, state → CSV), Knowledge pack (a connection and optional schema → JSON; stewards only, `KNOWLEDGE_EXPORTERS`; others see who can), Environment bundle (sections, every space or chosen ones, members; Access rules only for `PLATFORM_ADMIN` / `DATA_ADMIN`). `?artifact=` marks and focuses a card. Files are saved with the server's name (`Content-Disposition`) through `SAVE_FILE` (`shared/export/save-file.ts`). Exports refer to connections by key: the page lists the connections behind the catalog schemas with the `connectionKey` of `GET /api/catalog/schemas`. The bundle has a Custom SQL tables section (`VIRTUAL_TABLES`) for `PLATFORM_ADMIN`, `DATA_ADMIN` and `BI_DEVELOPER`; its space picker uses each space's `key` |
| Import wizard | `/metadata/import[?artifact=]` | What → file (drag-drop, extension checked before upload, hint with the configured limits from `GET /api/metadata/imports/limits`, falling back to "up to 20 MB and 10,000 rows") → options (approve on import for glossary and bundle, members for bundle, the target connection key for a knowledge pack, skip rows with errors) → **Dry run** → plan (counts per action as filter chips, text filter, errors and conflicts first, 50 rows a page) → **Apply** → result. Apply is disabled while rows conflict or fail (unless skipped) and when every row is unchanged ("Nothing to change"). State machine in `import/import-wizard-state.ts`. 400 / 413 show the server's detail, 403 a role message |
| History | `/metadata/history?artifact=&page=` | Newest first (platform admins see everyone's), 20 a page |
| Import | `/metadata/history/:id` | File, format, size, options, user, timing, SHA-256, error, stored plan; 404 reads "Import not found" |

**Shortcuts:** `eb-metadata-io-menu` ("Import / Export") on the Glossary home and the Relationships page opens the
export card, the wizard with the artifact chosen, or its history (import entries for importers only).

**Downloads with errors:** `apiErrorInterceptor` reads a Blob error body as text, so a failed download keeps its
ProblemDetail (`The export would have … rows`).

## Export and email delivery

Code in `features/delivery` (shared by the dashboard and report viewers), `features/admin/mail`, and the APIs
`ExportApi`, `MailApi`, `SubscriptionApi` in `core/api` (types in `delivery-models.ts`).

| Where | What |
|---|---|
| Dashboard viewer toolbar | **Export** → Excel (.xlsx), PDF (A4 or Letter landscape), PNG image, Print; **Subscribe** (`eb-delivery-menu`) |
| Dashboard tile menu (⋯) | **Export data (CSV)** of the rows on screen, **Export data (Excel)** from the server with `tileId` |
| Report viewer toolbar | Export CSV (as before), plus `eb-delivery-menu` (Excel, PDF, PNG, Print) and **Subscribe** |
| Routines → **My subscriptions** tab (`/routines?tab=subscriptions`) | Own subscriptions (send now, pause/resume, edit, history with who was skipped and why, delete) and received ones (unsubscribe); an "email is off" notice |
| Routine dialog | With a condition: **Also email the alert** and recipients; the run history shows the email note |
| Admin → **Email settings** (`/admin/mail-settings`, `MAIL_SETTINGS_ADMINS` = platform admins) | SMTP host, port, encryption, from, username; write-only password (Replace, Remove, Use environment password); Save, Send test email (to your own address), Reset to environment |
| Admin → Users → **Email** | Sets the address a user is emailed at (blank: the identity provider's) |

- **Excel** always comes from the server, made with the caller's security and the same request as the screen
  (filters, selections, drills), so it has every row up to the server's cap, typed cells and an About sheet.
- **PDF and PNG** are pictures of what is on screen, made in the browser: `PageCaptureService` loads
  [html-to-image](https://github.com/bubkoo/html-to-image) (MIT, lazy-loaded on first use) to draw the dashboard
  grid or the report's visual card on a canvas, adds a header (title, export time, filters and selections) and saves
  a PNG, or cuts the canvas into landscape pages (below a tile where possible, `page-layout.ts`) and writes them with
  the small built-in PDF writer (`pdf-writer.ts`: JPEG pages and Helvetica text, no PDF library). Elements marked
  `data-export-hide` are left out. Very large dashboards are scaled down to stay under the browser's canvas limit.
- **Print** opens the browser's print dialog; `styles/_print.scss` hides the rail, top bar, panels and anything
  marked `data-print-hide` (the viewer toolbars), lets the page flow and prints landscape.
- **Subscribe** (`SubscribeDialogComponent`): subject, schedule (hourly, daily, weekly, monthly on a day, a time and
  a time zone), recipients (`eb-recipients-field`: chips plus the user picker; the caller by default; only workspace
  editors may add others, the server says so), attach Excel, on schedule. Says when email is off
  (`GET /api/mail/status`). Each recipient gets only their own data.
- Feed items of type `DELIVERY_FAILED` ("Email not delivered") tell owners who was skipped and why.


## Set up data (guided flow)

One page that takes a connection and schema from "connected" to "ready for questions" (`features/setup`; API
`SetupApi` in `core/api/setup-api.service.ts`, types in `setup-models.ts`). Guarded by `SETUP_ROLES`
(`PLATFORM_ADMIN`, `DATA_ADMIN`, `DATA_STEWARD`); everyone else lands on `/denied`.

| Route | Shows |
|---|---|
| `/setup` | Overview: a card per connection with its schemas, a progress bar per schema (required steps done of total) and its next step or "Ready". An AI-off banner and, with no connections, a Get data link for admins |
| `/setup/:connectionId[/:schemaId]` | The flow for one schema (the first in-scope schema with tables when none is given): connection and schema pickers, a summary card (progress, readiness score, next step) and seven step cards |
| `/setup?schema=ID` | Redirects to the schema's connection and schema (used by the Knowledge page) |

**Steps:** Connect, Scan, Describe with AI, Review, Relationships, Business terms (optional), Ready. Each card shows
its state (Done, In progress, Needs attention, Not started, Unavailable), the server's message, its counts and its
actions. The server decides states, messages and the next step (`GET /api/setup/status`); `setup-steps.ts` turns a
step into actions (`stepActions`). The next step's main action is the primary button. Actions run in place where an
API exists (test the connection, run a scan, Prepare, check joins) and otherwise deep-link to the existing page
(Knowledge inbox filtered to the schema, Relationships, preferred paths, Glossary, AI settings, Ask, a new report or
dashboard). Admin-only actions are disabled for stewards with a hint; Describe with AI is disabled with a link to
Admin → AI settings when the metadata channel is off. Review has the `aiUse` switch (admins) with an explanation of
"Approved only".

The page polls every 3 s while a step is in progress (a scan, a description job, a join check) and reloads when the
tab becomes visible again.

**Entry points:** Data panel → **Set up data**; a new live connection in Get data opens its flow; **Set up** on each
row of Connections and on a connection's page; **Set up** on the Knowledge page header and on each readiness card;
a callout on Home (`eb-setup-callout`) for these roles while no schema is ready.

## Sharing and embedding

Share one dashboard or report (`features/share`), and show one inside another site (`features/embed`). API
`ShareApi` in `core/api/share-api.service.ts`, types and URL helpers in `share-models.ts`. Backend rules:
backend/README.md, "Sharing and embedding".

- **Share button** (`<eb-share-button type [itemId] [name] [canAdmin]>`): on the dashboard viewer and editor and the
  report viewer and designer, for those who may edit the item. It opens the **Share dialog** with three tabs:
  - **People**: who has access (badges "via link" and "guest" for non-members), change Can view / Can edit (edit
    is disabled for non-members), remove, and add a person with the user picker. Users only (there are no groups).
  - **Link**: create the organisation link (shown once, with Copy), see who created it and how many opened it,
    revoke it (with a confirmation naming how many lose access).
  - **Embed**: the SECURE iframe snippet, always; and for workspace administrators (when the server allows it) a
    form to create a PUBLIC embed (label, expiry in days, allowed sites), whose snippet is shown once, plus the
    item's public embeds with status, use count and Revoke.
- `/share#<token>` (`ShareRedeemComponent`): opens an organisation link, then replaces itself with the item's page;
  a bad link shows an empty state pointing to Library → Shared with me.
- **Admin → Public embeds** (`/admin/embed-tokens`, `EMBED_ADMINS` = platform administrators): every public embed
  on the server, active only by default, with Revoke.

**Embed routes** (outside the shell: no rail, header or AI panel; the only pages the server lets other sites frame):

| Route | Shows |
|---|---|
| `/embed/dashboards/:dashboardId[?token=][&page=]` | The published dashboard: title, refresh, page tabs, filter bar, cross-filter chips (Esc clears), date and hierarchy drill and full screen per tile. No links into the app and no "Show details" (`DashboardTileComponent` `[embedded]`) |
| `/embed/reports/:reportId[?token=]` | The published report as one full-width tile, with drill and full screen |
| `/embed/signed-in` | Where the sign-in window lands: it tells the embed (`postMessage` on the same origin) and closes |

Without a token (SECURE) the page uses the viewer's own APIs; a signed-out viewer gets **Sign in**, which opens a
top-level window (identity providers refuse frames) and reloads the embed when it reports back or closes. If the
frame is still signed out after that (another site, or third-party cookies blocked) it says so and offers **Open in
EasyBI**. With `?token=` (PUBLIC) it calls only `/api/embed/public/...`, with the token in the `X-Embed-Token`
header and errors kept silent (never a redirect to sign-in); filters take typed values (no value lookups). An
invalid, revoked or expired token shows "This embed link is not valid any more". `EmbedBrowser` wraps the window
APIs so tests can replace it.

## Design tokens

All colours, sizes and spacing come from CSS custom properties in
`src/styles/_tokens.scss` (light on `:root`, dark on `[data-theme='dark']`; the theme
toggle is in the user menu). Never hard-code values in component styles.

| Group | Tokens |
|---|---|
| Type | `--eb-font-sans` (Inter Variable), `--eb-font-mono`; `--eb-fs-2xs` 10px, `xs` 11, `sm` 12, `base` 13, `md` 14, `lg` 16, `xl` 20, `2xl` 24, `3xl` 30, `4xl` 38, `5xl` 50; `--eb-fw-regular/medium/semibold/bold`, `--eb-fw-display` 720, `--eb-tracking-tight` |
| Spacing | `--eb-space-0` 2px, `1` 4, `2` 8, `3` 12, `4` 16, `5` 20, `6` 24, `8` 32, `10` 40, `12` 48 |
| Radius | `--eb-radius-sm` 5px, `--eb-radius` 8px, `--eb-radius-lg` 12px, `--eb-radius-xl` 16px, `--eb-radius-pill` |
| Shadow | `--eb-shadow-sm/md/lg` (`--eb-shadow-1/2/3` are aliases) |
| Layout | `--eb-topbar-h` 52px, `--eb-rail-w` 76px, `--eb-flyout-w` 240px (section panel), `--eb-tabbar-h` 62px, `--eb-panel-w` 360px, `--eb-content-max` 1440px, `--eb-row-h` 32px (compact 28px), `--eb-control-h` 32px (sm 26px) |
| Brand | `--eb-brand-indigo/violet/magenta`, `--eb-brand-gradient` (`-soft`), `--eb-ai-gradient`, `--eb-wordmark-gradient` |
| Surfaces | `--eb-bg` #f7f7fb (dark #0f1020), `--eb-surface` #fff, `--eb-surface-2`, `--eb-surface-3`, `--eb-nav-bg`, `--eb-flyout-bg`, `--eb-border` (`-subtle`, `-strong`) |
| Text | `--eb-text`, `--eb-text-2`, `--eb-text-3` |
| Accent | `--eb-accent` #6d4aff (dark #8b7bff) (`-hover`, `-active`, `-subtle`, `-subtle-2`), `--eb-accent-text`, `--eb-on-accent`, `--eb-focus-ring` |
| Semantic | `--eb-success`, `--eb-warning`, `--eb-danger` (+ `--eb-on-danger`), `--eb-info` (each with `-bg`), `--eb-ai` orchid (AI suggestions), `--eb-masked` (masked data) |
| Charts | `--eb-chart-1..8` categorical, `--eb-chart-seq-1..7` sequential, `--eb-chart-div-neg/mid/pos`, chart chrome `--eb-chart-surface/ink/ink-2/grid/axis` |
| Motion, z | `--eb-duration-fast` 80ms, `--eb-duration` 140ms, `--eb-duration-slow` 220ms, `--eb-ease`; `--eb-z-sticky/nav/dropdown/overlay/toast` |

Contrast is tested: `core/theme/contrast.spec.ts` reads the real stylesheet and checks
text pairs (≥ 4.5:1) and UI pairs (≥ 3:1) in both themes. Change a token, run the spec.

Charts: ngx-echarts is wired with a lazy `import('echarts')`. Build options with
`shared/charts/chart-theme.ts` (`echartsTheme()`, `chartPalette()`,
`sequentialPalette()`), which reads the tokens so charts follow the theme. Keep the
categorical palette for series and the accent for UI only.

Global classes (`_components.scss`): `.eb-btn` (`--primary`, `--danger`, `--ghost`,
`--sm`, `--icon`), `.eb-input`, `.eb-select`, `.eb-field`, `.eb-check`, `.eb-switch`,
`.eb-card`, `.eb-badge`, `.eb-banner`, `.eb-table` (`.is-num` for tabular numerals),
`.eb-tabs`, `.eb-dl`, `.eb-code`, `.eb-skeleton`, `.eb-dialog`, `.eb-menu`, plus layout
helpers `.eb-page`, `.eb-stack`, `.eb-row`, `.eb-muted`, `.eb-num`, `.eb-mono`.

Shared components: `eb-icon`, `eb-spinner`, `eb-skeleton`, `eb-empty-state`,
`eb-error-state`, `eb-page-header`, `eb-tabs`, `eb-stat-tile`, `eb-status-pill`,
`eb-role-select`, `eb-toast-host` (via `ToastService`), `DialogService` (`open`,
`confirm`), `eb-table-picker`, `eb-user-picker`; pipes `ebCount`, `ebBytes`, `ebAgo`,
`ebDateTime`, `ebDuration`.

## Tests

```bash
npm test             # Karma, watch mode
npm run test:ci      # headless, single run, coverage in coverage/frontend
```

Specs sit next to the code (`*.spec.ts`). Pure logic (query builder, filter rules,
chart options, value formats, grid layout, markdown, report/dataset drafts) is tested
first; main screens have component specs with fake APIs (`features/*/testing/`).
AI specs mock HTTP with `HttpTestingController` and the status with
`core/ai/testing/fake-ai-status.ts`; fixtures are in `features/ai/testing/ai-fixtures.ts`.
Shell specs use `layout/testing/shell-fakes.ts` (`shellAuth`, `memoryStorage`,
`shellDataFakes` for the unread count and conversations); Data sources fixtures are in
`features/data-sources/testing/connection-fixtures.ts`; Library/Spaces fixtures are in
`features/library/testing/library-fixtures.ts`, Feed/Routines in
`features/feed/testing/feed-fixtures.ts`. Run Karma with `CI=1` in front when running it
often: it turns off the persistent build cache, which otherwise grows by gigabytes
under `.angular/cache`.
Coverage target: 90% lines or more (about 97.1% lines at the last count). Report fixtures
(`features/reports/testing/report-fixtures.ts`) include `analyticReport()`, a saved report with a report formula,
"Show value as", Totals and Top N with Others. Metadata import/export fixtures are in
`features/metadata-io/testing/metadata-fixtures.ts`. Glossary fixtures are in
`features/glossary/testing/glossary-fixtures.ts`; graph fixtures (with a synchronous echarts provider, `ECHARTS`)
are in `features/graph/testing/graph-fixtures.ts`. Custom SQL fixtures (`virtualTable()`, `sqlError()`,
`fakeAuth(roles)`) are in `features/virtual-tables/testing/virtual-fixtures.ts`, copy fixtures (`copyConnection()`,
`copyOverview()`) with the data source ones, and AI admin fixtures (statuses, gold sets, runs) in
`features/ai/admin/testing/ai-admin-fixtures.ts`.

## End-to-end tests (Playwright)

```bash
npx playwright install chromium   # once
npm run e2e
```

They need the API on 8090 (dev profile, with a completed scan of the dev database),
Keycloak with the dev realm users, and they start `npm start` unless a server is
already running on 4200. Environment variables: `E2E_BASE_URL` (default
`http://localhost:4200`), `E2E_PASSWORD` (`Password-123!`), `E2E_ADMIN` (`bi.admin`),
`E2E_ANALYST` (`north.analyst`), `E2E_VIEWER` (`south.viewer`). The governed-data suite
creates its own row and column policies and deletes them at the end; the workspace test
archives the workspace it creates.

`graph.spec.ts`: the admin (a reviewer) defines a self-join on `bpa_final_1.act_business_calendar` by hand
and deletes it (left-overs are deleted first through the API), finds the join path `act_app_appdef` →
`act_app_deployment_resource`, opens Lineage on `act_ru_task`, runs a profile on `act_business_calendar`;
north.analyst sees no Profile tab, also with `?tab=profile`.

`analytics.spec.ts` (serial): admin creates an `e2e-analytics-…` workspace (analyst as
contributor, viewer as viewer), a dataset on `act_ru_task` joined to `act_re_procdef`, a
column report by month of creation, publishes it, exports CSV, duplicates it into a bar
report by process name; then a dashboard with both reports and a text tile, drag, resize,
keyboard resize, a dashboard filter, save, publish, view; then analyst and viewer open the
dashboard and report (only the contributor gets "Edit"). `afterAll` deletes the
dashboard, reports and dataset and archives the workspace through the API, also after a
failure. The viewer signs in once first, because users appear in the directory after
their first sign-in.

`analytics-advanced.spec.ts` (serial, admin): an `e2e-advanced-…` workspace and a dataset on
`bpa_final_1.act_ru_task`; a calculated field typed with a misspelt field (the span is underlined, Save stays
disabled), fixed with autocomplete; a column report by month with the formula (running total) and row count
(percent of total); Top 3 by row count with Others; save, reload (everything comes back); View SQL. `afterAll`
deletes the report and dataset and archives the workspace.

`interactions.spec.ts` (serial, admin; setup through the API): an `e2e-interactions-…` workspace, a dataset on
`bpa_final_1.act_ru_task`, a "by text field" and a "per year" column report on one dashboard. Cross-filter from a
data point (run request `crossFilters`, chip, Esc clears), drill the yearly tile (next level, drill up, drill into
a year: `drills`), "Show details" (details dialog), and drill in the report viewer. Points are chosen through the
"Data points" table, since canvas bars cannot be targeted reliably. `afterAll` removes everything.

`signIn()` in `e2e/support.ts` marks the What's new dialog as seen (pass
`{ whatsNew: true }` to see it). `shell.spec.ts`: sign-in page, rail and section panel,
phone tab bar and More sheet, theme toggle, What's new once. `library.spec.ts`,
`workspaces.spec.ts` (space with colour and icon, tabs, members, edit, star, archive) and
`feed-routines.spec.ts` (routine create/run/history/pause/edit/delete, feed read state,
follow) clean up what they create (`e2e-` prefix) and leave the demo data alone.

`ai.spec.ts` (serial) never uses a real model: `/api/ai/*` and the conversation API
(`/api/conversations…`, `mockConversations`) are answered in the browser
with `page.route` (`e2e/ai-support.ts`, status mocked before sign-in). The workspace,
datasets, queries and reports are real, named `e2e-ai-…`, and deleted in `afterAll`.
Flows: Ask → open in designer → save; Ask with a proposed dataset → save the dataset and
report in one step (real `POST /api/ai/ask/save`) → preview; Explain on a report (follow-up question, Escape returns focus);
descriptions review (approve with edit, reject, approve table, queue empties). The last
test uses the real backend with AI disabled and checks that no AI control is shown and
the admin hint lists the env vars.

`dashboard-ai.spec.ts`: "Create with AI" with `/api/ai/dashboards/*` answered in the browser: plan → remove a
chart → build → progress until "Partly built" with the failed chart's reason → open the (real, `e2e-dai-…`)
dashboard.

`data-sources.spec.ts`: three tests mock the connection writes with `page.route`
(`e2e/data-sources-support.ts`; connector types come from the real backend): gallery →
PostgreSQL → test → save → scan; CSV upload → preview → option change → column overrides
→ import with run polling; connections list test / disable / delete with the typed name.
Three use the real backend: a CSV connection is created, a file uploaded, previewed and
imported, and the table is found in the catalog, the Imported tables tab and Run history
(connections named `E2E …` are deleted with `force` after each test); the server-defined
source is locked; analysts cannot open `/data`. `data-sources-shots.spec.ts` takes light
and dark screenshots of the data sources pages, only when `E2E_SHOTS` names a folder.

`glossary.spec.ts` (serial, real backend): the admin acts as steward, creates an `E2E domain …` and an
`E2E Margin …` term, submits and approves it, adds a synonym and a mapping to
`bpa_final_1.act_business_calendar`, then finds the term chip (with its tooltip) on that catalog table
page, the "Business terms" suggestion in catalog search and the history; a viewer has no Glossary rail
item and `/glossary` sends them to `/denied`. `afterAll` deletes drafts; an approved term cannot be
deleted, so it is moved out of its domain (revision, submit, approve), its mappings removed and it is
deprecated, then the domain is deleted.

`metadata-io.spec.ts` (serial, real backend): the admin downloads the glossary as XLSX (a download event with a
`.xlsx` name), opens the wizard from the Glossary home's Import / Export menu, imports a generated CSV with an
`e2e_io_domain_…` domain and an `e2e_io_term_…` term (dry run shows 2 creates → apply), imports the same file again
("Nothing to change", Apply disabled) and finds it in the history. `afterAll` finds both by key and deletes the
draft term and the domain (`cleanUpGlossary`). north.analyst sees only the Export tab (`/metadata/import` →
`/denied`, no Import entry in the menu); south.viewer gets `/denied` for `/metadata`.

`wave7-admin.spec.ts` (real backend, AI off): the admin opens the primary connection's Custom SQL tables tab,
writes `e2e_open_tasks` with a deliberate syntax error (the error is listed), fixes it
(`select id_, name_ from bpa_final_1.act_ru_task`), checks it (two columns), creates it, finds it in the catalog
(badge, no Profile tab) and deletes it from the editor (confirm dialog). A BI developer (the admin with
`/api/auth/me` rewritten to `BI_DEVELOPER`, as the dev realm has none) sees the list without New and the editor
read-only. Search & embeddings reads "Keywords only"; Accuracy lists a gold set and starting a run (in an
`e2e-accuracy-…` space, deleted afterwards) shows "Configure an AI provider first". Custom SQL tables named `e2e_…`
are deleted with `force` after each test; no copies of bpa tables are made.
