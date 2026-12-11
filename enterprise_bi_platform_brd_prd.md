# Enterprise Business Intelligence Platform

## Business Requirements Document (BRD) and Product Requirements Document (PRD)

**Document status:** Draft for technical discovery and estimation\
**Version:** 1.0\
**Date:** 10 December 2026\
**Product type:** Self-hosted, fixed-source enterprise BI platform\
**Working name:** Enterprise BI Studio

------------------------------------------------------------------------

# 1. Executive Summary

The organization requires a self-hosted Business Intelligence (BI)
platform that provides capabilities comparable to the core authoring,
reporting, dashboarding, data exploration, governance, and distribution
features of Microsoft Power BI and Amazon QuickSight.

The platform will operate against one existing enterprise database
containing approximately 4,000 tables. It is **not a multi-tenant SaaS
product** and will not provide public customer onboarding, subscription
billing, arbitrary customer database connections, or a marketplace of
database connectors.

The product will provide:

-   A governed metadata catalog for the existing database.
-   Automated schema discovery, profiling, classification, and
    relationship discovery.
-   A semantic layer of business-friendly datasets, dimensions,
    measures, metrics, and relationships.
-   Self-service visual report authoring.
-   Interactive dashboards with filters, drill-down, cross-filtering,
    and layout editing.
-   Scheduled, parameterized, exportable, and distributable reports.
-   Workspace, role, row-level, and object-level access control.
-   An AI-assisted report creation and insight experience.
-   Administrative monitoring, query governance, audit, and operational
    controls.

AI is an assistant to the BI experience, not the only way to use the
product. Users must be able to create, edit, save, publish, explore, and
consume reports through conventional visual interfaces without using
chat.

## 1.1 Product vision

Enable authorized business users and analysts to discover trusted data
and independently create, publish, interact with, and distribute
enterprise reports and dashboards without needing to understand the
physical structure of thousands of database tables.

## 1.2 Product principles

1.  **Fixed source, governed access:** One configured enterprise data
    source for the initial release.
2.  **Metadata before AI:** Structural facts come from database
    catalogs; AI enriches but does not replace verified metadata.
3.  **Semantic-first reporting:** Business users work with curated
    datasets and measures rather than raw physical tables by default.
4.  **Visual-first, AI-assisted:** Every AI-created report is editable
    in the visual report designer.
5.  **Trust and traceability:** Reports expose data lineage,
    definitions, filters, refresh/execution time, and query provenance.
6.  **Secure by default:** Permissions are enforced by the backend and
    database, never by prompt instructions alone.
7.  **Performance-aware:** Analytical workloads must not destabilize the
    operational database.
8.  **Self-hosted deployment:** Application, metadata store, graph,
    model-serving components, and supporting services run in the
    organization's controlled environment.

------------------------------------------------------------------------

# 2. Business Requirements Document (BRD)

## 2.1 Business problem

The enterprise database contains approximately 4,000 tables. Data is
difficult for business users to discover and understand. Report creation
may require technical SQL knowledge or assistance from engineering/data
teams. Similar reports may be recreated repeatedly, business definitions
may vary, and users may lack a consistent way to publish, share,
schedule, and govern analytics.

The platform will address these challenges through a centrally governed
metadata and semantic layer, a self-service BI interface, and optional
AI-assisted workflows.

## 2.2 Business objectives

  -----------------------------------------------------------------------
  ID                      Objective               Expected outcome
  ----------------------- ----------------------- -----------------------
  BO-01                   Improve data            Users can find relevant
                          discoverability         approved datasets
                                                  without browsing 4,000
                                                  physical tables

  BO-02                   Reduce report           Analysts create
                          development effort      reusable reports
                                                  through visual
                                                  authoring

  BO-03                   Standardize business    Common metrics and
                          definitions             dimensions have
                                                  centrally managed
                                                  definitions

  BO-04                   Improve decision        Users access
                          support                 interactive dashboards
                                                  and timely reports

  BO-05                   Reduce repetitive work  Reports can be saved,
                                                  duplicated, scheduled,
                                                  and reused

  BO-06                   Introduce AI-assisted   Users can describe a
                          analytics               desired report and
                                                  receive an editable
                                                  draft

  BO-07                   Strengthen governance   Access, execution,
                                                  sharing, and changes
                                                  are auditable

  BO-08                   Protect source systems  Query limits, workload
                                                  controls, caching, and
                                                  optional reporting
                                                  replicas protect the
                                                  source database
  -----------------------------------------------------------------------

## 2.3 Stakeholders and user groups

  -----------------------------------------------------------------------
  Persona                 Responsibilities        Main needs
  ----------------------- ----------------------- -----------------------
  Platform Administrator  Operates platform,      System configuration,
                          configures source and   monitoring, security
                          services                

  Data Administrator      Manages catalog,        Discovery, profiling,
                          domains, relationships, approval, lineage
                          metadata quality        

  Data Steward / Business Defines business terms  Glossary, semantic
  Owner                   and validates metrics   definitions, approvals

  BI Developer            Builds datasets,        Modeling, calculations,
                          reports, and dashboards advanced authoring

  Business Analyst        Explores data and       Visual query builder,
                          creates reports         charts, filters

  Business Viewer         Consumes published      Dashboards, filtering,
                          reports                 exports, subscriptions

  Auditor / Compliance    Reviews access and      Audit trails, lineage,
  User                    activity                evidence

  Executive               Consumes curated KPIs   Reliable summaries and
                          and dashboards          drill-down
  -----------------------------------------------------------------------

## 2.4 Scope

### In scope

-   One configured enterprise database for the initial product release.
-   Automated metadata extraction for approximately 4,000 tables and
    associated views.
-   Database schema, table, column, constraint, index, and view
    discovery.
-   Metadata profiling and AI-assisted enrichment.
-   Relationship graph using Neo4j.
-   Semantic catalog and curated datasets.
-   Visual dataset exploration and report authoring.
-   Dashboard composition and consumption.
-   Calculated columns, measures, filters, sorting, grouping,
    aggregations, and parameters.
-   Interactive filtering, drill-down, cross-filtering, and detail
    views.
-   Report and dashboard lifecycle management.
-   PDF, CSV, and Excel exports, subject to implementation and rendering
    constraints.
-   Scheduled report execution and distribution.
-   User, group, role, workspace, and object permissions.
-   Row-level and column-level access enforcement.
-   AI-assisted report generation, explanations, chart suggestions, and
    metadata search.
-   Query execution governance, caching, audit, and monitoring.
-   Self-hosted installation, backup, recovery, and upgrades.

### Out of scope for initial release

-   Public multi-tenant SaaS onboarding and tenant billing.
-   Arbitrary end-user database connections.
-   A general-purpose ETL/data integration marketplace.
-   Full data warehouse replacement.
-   Full pixel-perfect paginated reporting parity with every Power BI
    Report Builder feature.
-   Native mobile applications; responsive web experience is required.
-   Automatic write-back to source business tables.
-   Unreviewed AI-created business metrics being treated as
    authoritative.
-   Unrestricted natural-language execution against all physical tables.
-   Guaranteed parity with every proprietary Power BI or QuickSight
    feature.

## 2.5 Business success measures

Targets below are proposed and must be confirmed during discovery and
load testing.

  -----------------------------------------------------------------------
  KPI                                 Proposed target
  ----------------------------------- -----------------------------------
  Initial structural metadata         100% of accessible in-scope
  coverage                            schemas/tables

  Metadata scan completeness          100% of supported catalog objects,
                                      with failures reported

  Catalog search response             p95 under 3 seconds under agreed
                                      test load

  Common dashboard load               p95 under 5 seconds with warm cache
                                      and bounded queries

  Report query reliability            At least 99% successful executions
                                      excluding source outages and
                                      invalid user definitions

  AI report draft success             At least 80% of benchmark prompts
                                      produce a valid editable draft
                                      before human correction

  Permission enforcement              100% of tested unauthorized access
                                      attempts denied

  Audit coverage                      100% of report publication,
                                      permission, schedule, and query
                                      execution events logged

  Metadata refresh                    Incremental schema change detection
                                      within agreed refresh interval

  User adoption                       Defined after pilot baseline
  -----------------------------------------------------------------------

These are engineering targets, not guaranteed performance claims. They
must be validated against source database capacity, network latency,
concurrency, and data volume.

## 2.6 Business assumptions and dependencies

-   The organization can provide a read-only database account for
    metadata discovery and report queries.
-   Database type, version, schemas, and access constraints will be
    confirmed.
-   Database constraints may be incomplete or missing; relationship
    inference therefore requires confidence and approval workflows.
-   Business owners can validate critical metrics and definitions.
-   A separate platform metadata database can be provisioned.
-   Neo4j can be deployed for relationship and lineage graph storage.
-   A local H200 GPU server may be available for a limited
    model-enrichment or inference window; production AI serving capacity
    must be planned separately.
-   The source database may be operational (OLTP). Workload isolation or
    a reporting replica may be required before broad user rollout.
-   Identity provider integration (for example, Keycloak or enterprise
    SSO) will be confirmed during solution design.

------------------------------------------------------------------------

# 3. Product Requirements Document (PRD)

## 3.1 Product modules

1.  Identity, users, groups, roles, and workspaces.
2.  Source database integration.
3.  Metadata discovery and catalog.
4.  Data profiling and quality signals.
5.  Relationship knowledge graph.
6.  Business glossary and semantic model.
7.  Dataset builder and data explorer.
8.  Visual report designer.
9.  Dashboard designer and viewer.
10. AI-assisted BI.
11. Report lifecycle, sharing, and subscriptions.
12. Export and distribution.
13. Query execution, caching, and workload governance.
14. Administration, audit, monitoring, and operations.

## 3.2 Navigation and information architecture

Proposed main navigation:

-   Home
-   Dashboards
-   Reports
-   Explore Data
-   Datasets
-   Data Catalog
-   Business Glossary
-   AI Report Assistant
-   Schedules and Subscriptions
-   Shared with Me
-   Favorites
-   Administration

Navigation and actions must be filtered by user permissions.

------------------------------------------------------------------------

# 4. Functional Requirements

Priority definitions:

-   **P0:** Required for a usable controlled first release.
-   **P1:** Important for the first production release.
-   **P2:** Advanced capability or later enhancement.

## 4.1 Identity, access, and workspaces

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  IAM-01                  Authenticate users      P0
                          through configured      
                          enterprise identity     
                          provider or supported   
                          local authentication    

  IAM-02                  Support users, groups,  P0
                          roles, and workspace    
                          membership              

  IAM-03                  Provide roles for       P0
                          platform admin, data    
                          admin, data steward, BI 
                          developer, analyst,     
                          viewer, and auditor     

  IAM-04                  Enforce permissions in  P0
                          backend APIs and query  
                          execution services      

  IAM-05                  Support workspace-level P0
                          access to reports,      
                          dashboards, and         
                          datasets                

  IAM-06                  Support object-level    P0
                          permissions: view,      
                          edit, publish, share,   
                          delete, administer      

  IAM-07                  Support row-level       P0
                          security rules based on 
                          user/group attributes   

  IAM-08                  Support column-level    P0
                          restrictions and        
                          masking for sensitive   
                          fields                  

  IAM-09                  Prevent users from      P0
                          bypassing application   
                          permissions through     
                          direct query APIs       

  IAM-10                  Record permission       P0
                          changes in audit logs   

  IAM-11                  Support report and      P1
                          dashboard sharing with  
                          named users or groups   

  IAM-12                  Support workspace       P1
                          folders, ownership      
                          transfer, and archival  
  -----------------------------------------------------------------------

## 4.2 Fixed source database integration

The initial platform uses a single configured enterprise database.
Source connectivity is an administrator-controlled system configuration,
not an end-user SaaS connection workflow.

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  SRC-01                  Configure one primary   P0
                          source database         
                          connection              

  SRC-02                  Store credentials in an P0
                          approved secrets        
                          manager or encrypted    
                          configuration           

  SRC-03                  Use separate            P0
                          least-privilege         
                          accounts for metadata   
                          discovery and report    
                          execution where         
                          possible                

  SRC-04                  Support connection      P0
                          health checks           

  SRC-05                  Support configurable    P0
                          schema                  
                          inclusion/exclusion     
                          lists                   

  SRC-06                  Support configurable    P0
                          object types: tables,   
                          views, materialized     
                          views where supported   

  SRC-07                  Support connection      P0
                          pooling and bounded     
                          concurrency             

  SRC-08                  Support query timeout,  P0
                          cancellation, and       
                          maximum result-row      
                          limits                  

  SRC-09                  Support                 P1
                          database-specific       
                          metadata adapters       
                          behind a normalized     
                          interface               

  SRC-10                  Support optional        P1
                          reporting replica or    
                          read replica            
                          configuration           

  SRC-11                  Record source database  P1
                          version and adapter     
                          compatibility           
  -----------------------------------------------------------------------

## 4.3 Metadata discovery and catalog

### Discovery requirements

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  META-01                 Discover all accessible P0
                          schemas                 

  META-02                 Discover tables, views, P0
                          and supported database  
                          objects                 

  META-03                 Extract columns,        P0
                          ordinal position, data  
                          types, precision,       
                          scale, nullability, and 
                          defaults                

  META-04                 Extract primary keys,   P0
                          unique constraints,     
                          foreign keys, and check 
                          constraints where       
                          available               

  META-05                 Extract indexes and     P1
                          indexed columns where   
                          available               

  META-06                 Extract                 P0
                          database/table/column   
                          comments where          
                          available               

  META-07                 Extract view            P1
                          definitions subject to  
                          database permissions    

  META-08                 Capture row-count       P0
                          estimates and           
                          statistics without      
                          forcing full table      
                          scans                   

  META-09                 Record discovery        P0
                          timestamp, source       
                          version, and extraction 
                          status                  

  META-10                 Support initial full    P0
                          scan and incremental    
                          metadata scans          

  META-11                 Detect added, changed,  P0
                          and removed objects     

  META-12                 Retain metadata history P1
                          and schema change       
                          events                  

  META-13                 Allow administrators to P0
                          trigger a scan manually 

  META-14                 Schedule periodic       P1
                          metadata scans          

  META-15                 Show failed objects and P0
                          allow retry             
  -----------------------------------------------------------------------

### Catalog UI requirements

-   Search by schema, table, column, data type, description, domain, and
    synonym.
-   Browse schemas and tables hierarchically.
-   Display table and column definitions.
-   Display key and relationship information.
-   Show row-count estimates and data freshness signals.
-   Show whether descriptions are database-provided, AI-suggested, or
    human-approved.
-   Show metadata scan status and last updated time.
-   Allow authorized stewards to edit descriptions and business tags.
-   Allow users to report incorrect metadata.
-   Show lineage and downstream datasets/reports where known.

## 4.4 Data profiling

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  PROF-01                 Calculate approximate   P0
                          row counts and table    
                          size where supported    

  PROF-02                 Calculate null          P1
                          percentage for selected 
                          columns                 

  PROF-03                 Calculate               P1
                          distinct-count          
                          estimates               

  PROF-04                 Identify minimum and    P1
                          maximum values for      
                          appropriate data types  

  PROF-05                 Identify common         P1
                          categorical values      
                          using bounded           
                          sampling/aggregation    

  PROF-06                 Detect likely date,     P1
                          identifier, amount,     
                          status, and geographic  
                          fields                  

  PROF-07                 Apply profiling         P0
                          policies to exclude or  
                          mask sensitive columns  

  PROF-08                 Run profiling           P0
                          asynchronously with     
                          resource limits         

  PROF-09                 Store profiling         P0
                          timestamp and method    

  PROF-10                 Allow admins to         P1
                          configure profiling     
                          scope and frequency     
  -----------------------------------------------------------------------

Profiling must not issue uncontrolled full-table scans. Use database
statistics, approximate methods, sampling, and workload windows as
appropriate. Sensitive values must not be sent to external model
providers.

## 4.5 Relationship discovery and Neo4j knowledge graph

### Graph objective

Neo4j will store the structural and semantic relationship graph used by
the catalog, dataset builder, lineage explorer, and AI retrieval system.
It is not the sole system of record for metadata; the relational
metadata catalog remains authoritative for extracted metadata and
approval state.

### Proposed graph node types

-   `Database`
-   `Schema`
-   `Table`
-   `Column`
-   `Constraint`
-   `Index`
-   `View`
-   `BusinessDomain`
-   `BusinessTerm`
-   `Metric`
-   `Dimension`
-   `Dataset`
-   `Report`
-   `Dashboard`
-   `UserGroup` (only if graph-based access use cases are approved)

### Proposed relationship types

-   `CONTAINS_SCHEMA`
-   `CONTAINS_TABLE`
-   `HAS_COLUMN`
-   `HAS_PRIMARY_KEY`
-   `HAS_FOREIGN_KEY`
-   `REFERENCES`
-   `POSSIBLE_JOIN`
-   `BELONGS_TO_DOMAIN`
-   `HAS_BUSINESS_TERM`
-   `IMPLEMENTS_METRIC`
-   `USES_DIMENSION`
-   `DERIVED_FROM`
-   `USED_BY_DATASET`
-   `USED_BY_REPORT`
-   `CONTAINS_VISUAL`
-   `DEPENDS_ON`

### Relationship provenance

Every relationship must include:

-   Discovery method: `DATABASE_CONSTRAINT`, `VIEW_LINEAGE`,
    `SQL_LINEAGE`, `NAME_INFERENCE`, `VALUE_PROFILE`, `AI_SUGGESTION`,
    or `HUMAN_DEFINED`.
-   Confidence score where applicable.
-   Verification state: `VERIFIED`, `PENDING_REVIEW`, `REJECTED`, or
    `INFERRED`.
-   Evidence and source object identifiers.
-   Created/updated timestamps.
-   Reviewer and approval timestamp when manually verified.

Database-declared foreign keys are structurally verified, but their
business meaning may still require validation. Inferred joins must never
be silently treated as verified.

### Functional requirements

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  KG-01                   Create graph nodes for  P0
                          discovered database     
                          objects                 

  KG-02                   Create graph edges from P0
                          declared constraints    

  KG-03                   Support candidate       P1
                          relationship inference  

  KG-04                   Detect candidate joins  P1
                          from normalized column  
                          names and compatible    
                          data types              

  KG-05                   Optionally use bounded  P2
                          value profiling to      
                          assess candidate joins  

  KG-06                   Use AI to explain or    P1
                          rank candidate          
                          relationships, not      
                          independently certify   
                          them                    

  KG-07                   Provide graph           P1
                          visualization and       
                          relationship            
                          exploration             

  KG-08                   Allow authorized users  P1
                          to approve, reject, or  
                          edit inferred           
                          relationships           

  KG-09                   Find shortest or        P0
                          approved join paths     
                          between selected tables 

  KG-10                   Prevent ambiguous or    P0
                          unapproved joins from   
                          being silently selected 
                          in production reports   

  KG-11                   Track lineage from      P1
                          source tables to        
                          datasets, reports, and  
                          dashboards              

  KG-12                   Synchronize graph       P0
                          changes idempotently    
                          from the metadata       
                          catalog                 
  -----------------------------------------------------------------------

### Example relationship record

``` json
{
  "source": "FINANCE.TRANSACTIONS.CUSTOMER_ID",
  "target": "CRM.CUSTOMERS.CUSTOMER_ID",
  "relationship": "MANY_TO_ONE",
  "discovery_method": "DATABASE_CONSTRAINT",
  "confidence": 1.0,
  "verification_state": "VERIFIED"
}
```

The confidence value is illustrative. Do not assign 1.0 to inferred
relationships.

## 4.6 AI metadata enrichment

AI enrichment adds descriptions and candidate semantic labels to
deterministic metadata.

  ------------------------------------------------------------------------
  ID                      Requirement              Priority
  ----------------------- ------------------------ -----------------------
  AI-META-01              Generate suggested table P0
                          descriptions             

  AI-META-02              Generate suggested       P0
                          column descriptions      

  AI-META-03              Classify tables into     P1
                          configurable business    
                          domains                  

  AI-META-04              Suggest business         P1
                          synonyms and search      
                          terms                    

  AI-META-05              Identify likely          P1
                          identifiers, dates,      
                          amounts, statuses, and   
                          measures                 

  AI-META-06              Suggest candidate        P1
                          relationships with       
                          evidence and confidence  

  AI-META-07              Produce                  P0
                          schema-constrained       
                          structured output        

  AI-META-08              Record model, prompt     P0
                          version, timestamp, and  
                          enrichment status        

  AI-META-09              Allow human review and   P0
                          approval                 

  AI-META-10              Re-enrich only changed   P1
                          or incomplete metadata   

  AI-META-11              Support local model      P1
                          serving through an       
                          OpenAI-compatible API    

  AI-META-12              Prevent secrets and      P0
                          restricted sample data   
                          from entering model      
                          prompts                  

  AI-META-13              Provide                  P0
                          confidence/uncertainty   
                          indicators and abstain   
                          when context is          
                          insufficient             
  ------------------------------------------------------------------------

### AI enrichment input

The model may receive:

-   Table and column names.
-   Data types and nullability.
-   Database comments.
-   Constraint and relationship metadata.
-   Approved business glossary entries.
-   Sanitized profiling summaries.
-   Relevant view definitions or approved SQL lineage.
-   Existing curated dataset definitions.

The model must not receive unrestricted production records. Any sample
values must be sanitized, minimized, and governed by data policy.

### AI enrichment output

Structured output should include:

-   Suggested description.
-   Suggested business domain.
-   Suggested category.
-   Column descriptions.
-   Synonyms.
-   Candidate entity type.
-   Candidate dimensions and measures.
-   Ambiguities and confidence.
-   Evidence references.
-   Review status.

AI output is a suggestion until approved where business correctness
matters.

## 4.7 Business glossary and semantic layer

The semantic layer is central to the product. It maps technical database
objects to business concepts.

### Semantic objects

-   Business domains.
-   Business terms and synonyms.
-   Datasets.
-   Dimensions.
-   Measures.
-   Metrics/KPIs.
-   Relationships and join paths.
-   Calculated fields.
-   Time dimensions and calendar rules.
-   Default filters.
-   Formatting and aggregation rules.
-   Security policies.

### Functional requirements

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  SEM-01                  Create and manage       P0
                          business domains        

  SEM-02                  Create glossary terms   P0
                          and synonyms            

  SEM-03                  Map glossary terms to   P0
                          physical tables and     
                          columns                 

  SEM-04                  Define curated datasets P0
                          from approved           
                          tables/views            

  SEM-05                  Define joins and        P0
                          cardinality explicitly  

  SEM-06                  Define dimensions and   P0
                          default display labels  

  SEM-07                  Define measures with    P0
                          aggregation rules       

  SEM-08                  Define reusable         P0
                          business metrics and    
                          KPIs                    

  SEM-09                  Support calculated      P1
                          fields and expressions  

  SEM-10                  Support date            P1
                          hierarchies and fiscal  
                          calendars               

  SEM-11                  Define default filters  P1
                          and exclusion rules     

  SEM-12                  Version semantic models P1
                          and track changes       

  SEM-13                  Provide draft, review,  P0
                          approved, and           
                          deprecated states       

  SEM-14                  Prevent unapproved      P0
                          critical metrics from   
                          being published as      
                          certified               

  SEM-15                  Show source lineage for P1
                          every semantic field    
  -----------------------------------------------------------------------

### Example semantic metric

``` yaml
metric:
  name: net_transaction_value
  label: Net Transaction Value
  description: Total value of completed, non-reversed transactions
  dataset: finance_transactions
  expression:
    type: aggregate
    function: SUM
    field: transaction_amount
  filters:
    - field: transaction_status
      operator: equals
      value: COMPLETED
    - field: is_reversed
      operator: equals
      value: false
  format:
    type: currency
  owner: Finance
  status: draft
```

The example is illustrative. Actual formulas, filters, currency rules,
and accounting definitions must be approved by the business owner.

## 4.8 Dataset builder and data explorer

Users should work with curated datasets rather than directly selecting
from all physical tables by default.

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  DS-01                   Browse datasets by      P0
                          domain and workspace    

  DS-02                   Search datasets,        P0
                          dimensions, measures,   
                          and descriptions        

  DS-03                   Preview authorized      P0
                          sample records          

  DS-04                   Display dataset fields  P0
                          with labels,            
                          descriptions, and data  
                          types                   

  DS-05                   Allow authorized        P0
                          developers to create    
                          datasets from approved  
                          tables/views            

  DS-06                   Support joins through   P0
                          approved relationships  

  DS-07                   Support filters,        P0
                          grouping, sorting, and  
                          aggregation             

  DS-08                   Support calculated      P1
                          fields                  

  DS-09                   Support dataset         P0
                          validation and preview  
                          before publication      

  DS-10                   Support dataset         P1
                          ownership, versioning,  
                          and certification       

  DS-11                   Show lineage and        P1
                          downstream report usage 

  DS-12                   Support reusable        P0
                          datasets across reports 
  -----------------------------------------------------------------------

The dataset builder must validate join cardinality and warn about
many-to-many joins, fan-out risks, and ambiguous paths.

## 4.9 Visual report designer

The visual report designer is a core product feature and must work
without AI.

### Authoring experience

-   Select a curated dataset.
-   Add fields to a report.
-   Drag dimensions to category/axis/grouping shelves.
-   Drag measures to values.
-   Select visualization type.
-   Configure chart properties.
-   Add filters and parameters.
-   Configure sorting, grouping, totals, and formatting.
-   Preview results.
-   Save as draft.
-   Publish to a workspace.
-   Reopen and edit a saved report.

### Required visualizations

**P0** - Table. - Bar/column chart. - Line/area chart. - Pie/donut
chart. - KPI card. - Basic filters and date range controls.

**P1** - Stacked and 100% stacked charts. - Scatter plot. - Histogram. -
Heatmap. - Treemap. - Funnel. - Waterfall. - Combo chart. - Pivot/matrix
table. - Gauge/bullet chart. - Map/geospatial visualization where
location data and mapping policy permit.

### Report configuration

A report is stored as a versioned structured definition, not merely a
saved SQL string.

Example:

``` json
{
  "name": "Monthly Branch Revenue",
  "datasetId": "finance_branch_transactions",
  "visualization": {
    "type": "bar",
    "category": "branch_name",
    "measures": [
      {
        "field": "net_transaction_value",
        "aggregation": "semantic_metric"
      }
    ]
  },
  "filters": [
    {
      "field": "transaction_date",
      "operator": "relative_date",
      "value": "last_12_months"
    }
  ],
  "sort": [
    {
      "field": "net_transaction_value",
      "direction": "desc"
    }
  ]
}
```

### Functional requirements

  -----------------------------------------------------------------------
  ID                      Requirement             Priority
  ----------------------- ----------------------- -----------------------
  RPT-01                  Create report from a    P0
                          published dataset       

  RPT-02                  Add, remove, and        P0
                          reorder fields          

  RPT-03                  Select chart type       P0

  RPT-04                  Configure dimensions,   P0
                          measures, axes,         
                          legends, labels, and    
                          formatting              

  RPT-05                  Configure filters,      P0
                          sorting, grouping, and  
                          aggregation             

  RPT-06                  Support report-level    P0
                          and visual-level        
                          filters                 

  RPT-07                  Support parameters and  P1
                          user-selectable values  

  RPT-08                  Support calculated      P1
                          fields and expressions  

  RPT-09                  Preview and refresh     P0
                          report data             

  RPT-10                  Save draft and          P0
                          published versions      

  RPT-11                  Duplicate and reuse     P1
                          reports                 

  RPT-12                  Support table totals,   P1
                          subtotals, and          
                          pagination              

  RPT-13                  Support drill-through   P1
                          to detail reports       

  RPT-14                  Show applied filters    P0
                          and last execution time 

  RPT-15                  Show data lineage and   P1
                          metric definitions      

  RPT-16                  Support responsive      P1
                          viewing and             
                          print-friendly layout   

  RPT-17                  Support undo/redo for   P2
                          authoring operations    

  RPT-18                  Support report version  P1
                          history and restore     
  -----------------------------------------------------------------------

## 4.10 Dashboard designer and viewer

### Dashboard capabilities

-   Create dashboards from saved reports/visuals.
-   Add KPI cards, charts, tables, text, images/logos, and filter
    controls.
-   Arrange, resize, align, and group components on a grid canvas.
-   Configure global, page-level, and visual-level filters.
-   Configure cross-filtering and interactions.
-   Configure dashboard tabs/pages.
-   Add titles, descriptions, legends, and explanatory text.
-   Save drafts and publish dashboards.
-   Share dashboards with users/groups.
-   Set a default landing dashboard for a workspace or role.
-   Support responsive viewing.
-   Support full-screen/presentation mode.
-   Support dashboard refresh and data freshness indicators.

### Functional requirements

  ID      Requirement                                              Priority
  ------- -------------------------------------------------------- ----------
  DB-01   Create dashboard from saved visuals/reports              P0
  DB-02   Add, remove, move, and resize dashboard components       P0
  DB-03   Support multiple dashboard pages/tabs                    P1
  DB-04   Support global and visual-level filters                  P0
  DB-05   Support cross-filtering between compatible visuals       P1
  DB-06   Support drill-down and drill-through                     P1
  DB-07   Support full-screen viewing                              P1
  DB-08   Support dashboard refresh and last-refreshed indicator   P0
  DB-09   Support dashboard sharing and permissions                P0
  DB-10   Support dashboard versioning and restore                 P1
  DB-11   Support responsive layout                                P1
  DB-12   Support PDF export or print layout                       P1

## 4.11 Filters, interactions, and analytical exploration

The platform should support:

-   Visual-level filters.
-   Report-level filters.
-   Dashboard-level filters.
-   Include/exclude values.
-   Searchable categorical filters.
-   Single-select and multi-select filters.
-   Date range and relative date filters.
-   Numeric range filters.
-   Cascading filters where supported by dataset relationships.
-   Cross-highlighting and cross-filtering.
-   Drill-down hierarchies.
-   Drill-through to another report or detail view.
-   Sorting and top-N filters.
-   Bookmarks or saved view states (P2).
-   URL parameters for controlled embedding/navigation (P1).

All filters must be applied in the backend query plan and must not
override row-level security.

## 4.12 AI-assisted BI

AI is an optional productivity layer across the product. It must not be
required for normal report authoring.

### AI capabilities

1.  Natural-language report creation.
2.  Dataset recommendation.
3.  Dimension and measure recommendation.
4.  Chart type recommendation.
5.  SQL/query plan generation from approved semantic definitions.
6.  Explanation of report results.
7.  Follow-up questions using the current report context.
8.  Suggested filters and comparisons.
9.  Narrative summaries of trends.
10. Anomaly or outlier explanation, with statistical evidence.
11. Metadata search using natural language.
12. Assistance with business glossary and descriptions.
13. Report configuration editing through natural language.
14. AI-generated report titles, descriptions, and annotations.

### AI report creation workflow

1.  User describes the desired report.
2.  Intent and business domain are identified.
3.  Relevant approved datasets and semantic objects are retrieved.
4.  The system proposes dimensions, measures, filters, and
    visualization.
5.  A structured report definition is generated.
6.  The report definition is validated against the semantic model and
    permissions.
7.  SQL is compiled by the trusted query engine.
8.  The query executes under the user's authorization.
9.  Results are rendered in the report designer as an editable draft.
10. User reviews, edits, and publishes.

### AI safety requirements

-   AI cannot execute arbitrary SQL directly against the source
    database.
-   AI-generated SQL must pass parsing, semantic validation,
    authorization, and query policy checks.
-   Only read-only query operations are permitted.
-   Query execution must use the authenticated user's effective
    permissions.
-   AI cannot bypass row-level or column-level security.
-   AI must cite the datasets, fields, metrics, and filters used.
-   AI must indicate ambiguity and ask a clarifying question when
    required.
-   AI must not invent metrics or business definitions.
-   AI-generated business definitions remain unapproved until reviewed.
-   Prompt injection in database comments, table names, and
    user-provided content must be treated as untrusted data.
-   Sensitive data must be minimized or masked before model inference.
-   Model prompts, model versions, and outputs must be auditable
    according to policy.

### AI acceptance examples

-   "Create a monthly revenue report by branch for the last 12 months."
-   "Compare this quarter's transaction count with the previous
    quarter."
-   "Show the top 20 customers by completed transaction value."
-   "Add a region filter to this dashboard."
-   "Explain why revenue declined in the North region."
-   "Create a table showing employees by department and joining year."

The system must use approved semantic definitions and must not infer
accounting or HR policy solely from column names.

## 4.13 Report lifecycle, collaboration, and distribution

  ID        Requirement                                            Priority
  --------- ------------------------------------------------------ ----------
  LIFE-01   Save reports and dashboards as drafts                  P0
  LIFE-02   Publish approved reports and dashboards                P0
  LIFE-03   Share with users and groups                            P0
  LIFE-04   Duplicate reports and dashboards                       P1
  LIFE-05   Favorite and pin commonly used content                 P1
  LIFE-06   Organize content in folders/workspaces                 P0
  LIFE-07   Track owner, creator, editor, and timestamps           P0
  LIFE-08   Maintain version history                               P1
  LIFE-09   Support comments or annotations                        P2
  LIFE-10   Support subscriptions to dashboards/reports            P1
  LIFE-11   Support scheduled report delivery                      P1
  LIFE-12   Notify users of failed schedules or execution errors   P1

## 4.14 Export and distribution

Required export formats:

-   CSV for tabular data.
-   XLSX for tabular data and supported formatting.
-   PDF for report/dashboard snapshots.
-   PNG or image export for individual visuals where supported.

Requirements:

-   Respect user permissions and row-level security during export.
-   Apply export size limits and timeouts.
-   Record export events.
-   Support scheduled delivery to approved destinations.
-   Avoid emailing sensitive data to unauthorized recipients.
-   Provide clear errors for unsupported visual or layout features.

Email distribution should use the organization's approved SMTP or mail
service. Other delivery channels may be added later.

## 4.15 Scheduling and subscriptions

-   Schedule report or dashboard refresh at specified times.
-   Support daily, weekly, monthly, and custom cron schedules subject to
    administrator policy.
-   Support timezone-aware scheduling.
-   Support parameterized report runs.
-   Support delivery to authorized users/groups.
-   Support PDF, XLSX, or CSV attachments where allowed.
-   Record execution status, duration, output size, and failure reason.
-   Retry transient failures with bounded retry policies.
-   Prevent duplicate overlapping executions.
-   Provide schedule pause, resume, edit, and delete controls.
-   Provide subscription management and unsubscribe rules.

## 4.16 Query execution and performance governance

The query engine compiles a validated report definition or semantic
query into database-specific read-only SQL.

### Requirements

-   Use parameterized SQL.
-   Allow only approved read-only statements.
-   Reject DDL, DML, stored procedure execution, and multi-statement
    requests.
-   Validate identifiers against the metadata/semantic catalog.
-   Apply row-level and column-level security.
-   Enforce statement timeout.
-   Enforce maximum rows and response size.
-   Enforce concurrency limits per user, workspace, and system.
-   Support cancellation.
-   Record generated SQL and execution metadata according to access
    policy.
-   Cache safe, permission-aware query results.
-   Invalidate cache on configured data refresh or semantic model
    changes.
-   Provide query plan inspection for administrators where database
    permissions allow.
-   Detect expensive queries and warn or block according to policy.
-   Avoid N+1 query patterns for dashboard rendering.
-   Batch compatible dashboard queries where feasible.

### Source database protection

Because the source may be an OLTP database:

-   Prefer a reporting replica/read replica for analytical workloads
    where available.
-   Otherwise, establish DBA-approved workload windows and concurrency
    limits.
-   Use database resource governance where supported.
-   Do not run full-table profiling scans during business-critical
    periods.
-   Establish query budgets and alerts.
-   Test realistic dashboard concurrency before production rollout.

## 4.17 Caching

-   Cache metadata catalog reads.
-   Cache semantic model definitions.
-   Cache query results with user/role/security context in the cache
    key.
-   Configure TTL per dataset or report.
-   Support manual cache invalidation.
-   Invalidate affected cache entries when semantic definitions change.
-   Never share cached results across users if their effective data
    permissions differ.

## 4.18 Audit and monitoring

Audit events should include:

-   Authentication and session events.
-   User/group/role changes.
-   Dataset creation and modification.
-   Semantic metric changes and approvals.
-   Report/dashboard creation, edit, publish, share, and delete.
-   Query execution, cancellation, timeout, and failure.
-   Export and scheduled delivery.
-   Metadata scan and enrichment jobs.
-   Relationship approvals/rejections.
-   AI request metadata, model version, and outcome, subject to privacy
    policy.

Operational dashboards should expose:

-   API latency and error rate.
-   Query latency and failures.
-   Active and queued queries.
-   Database connection pool usage.
-   Cache hit rate.
-   Scheduled job health.
-   Metadata scan progress.
-   AI inference latency and token usage.
-   Model-serving health and GPU utilization.
-   Neo4j health and synchronization status.
-   Storage and backup health.

------------------------------------------------------------------------

# 5. Technical Solution Architecture

## 5.1 Proposed technology stack

The stack is a proposal and should be validated against the
organization's existing standards.

  -----------------------------------------------------------------------
  Layer                   Proposed technology     Responsibility
  ----------------------- ----------------------- -----------------------
  Frontend                Angular                 BI application and
                                                  authoring UI

  Visualization           Apache ECharts          Charts and interactive
                                                  visuals

  Drag/drop layout        Angular CDK or          Report/dashboard canvas
                          equivalent              

  Backend                 Spring Boot             APIs, domain services,
                                                  security, orchestration

  Source access           JDBC and                Metadata and read-only
                          database-specific       query execution
                          adapter                 

  Platform metadata DB    PostgreSQL              Catalog, semantic
                                                  models, reports, users,
                                                  schedules

  Graph                   Neo4j                   Relationships, semantic
                                                  links, and lineage

  Vector search           pgvector                Semantic metadata
                                                  retrieval

  Cache                   Redis                   Query and metadata
                                                  cache

  Async processing        RabbitMQ                Discovery, profiling,
                                                  export, scheduling,
                                                  enrichment jobs

  LLM serving             vLLM                    Local OpenAI-compatible
                                                  inference endpoint

  LLM                     Qwen family model       Metadata enrichment and
                                                  AI-assisted BI

  Embeddings              BGE-M3 or evaluated     Semantic retrieval
                          equivalent              

  Identity                Keycloak or enterprise  Authentication and SSO
                          IdP                     

  Observability           OpenTelemetry plus      Logs, metrics, traces
                          existing monitoring     
                          stack                   

  Export                  Apache POI and approved XLSX/PDF generation
                          PDF renderer            
  -----------------------------------------------------------------------

## 5.2 Logical architecture

``` text
                         BI WEB APPLICATION
                Angular / ECharts / Report Designer
                                |
                                v
                       SPRING BOOT API LAYER
       -------------------------------------------------------
       | Identity | Workspace | Catalog | Dataset | Reports |
       | Dashboard | Query API | AI Orchestrator | Scheduler |
       -------------------------------------------------------
             |              |              |
             v              v              v
       METADATA/SEMANTIC   QUERY ENGINE   ASYNC WORKERS
          SERVICES          + POLICY      RabbitMQ
             |              |              |
       -----------          |        --------------------
       |         |          |        |       |          |
       v         v          v        v       v          v
   PostgreSQL  Neo4j     JDBC Pool  Scanner  Profiler  AI Jobs
   + pgvector             Read-only                    |
       |                     |                         v
       |                     v                     vLLM / Qwen
       |                SOURCE DATABASE
       |                 ~4,000 tables
       |
       +---- Reports, dashboards, semantic definitions,
             audit events, schedules, catalog, embeddings
```

## 5.3 Service boundaries

Suggested Spring Boot modules or services:

1.  `identity-service`
2.  `workspace-service`
3.  `source-metadata-service`
4.  `metadata-catalog-service`
5.  `profiling-service`
6.  `relationship-graph-service`
7.  `semantic-model-service`
8.  `dataset-service`
9.  `query-planner-service`
10. `query-execution-service`
11. `report-service`
12. `dashboard-service`
13. `ai-orchestration-service`
14. `export-service`
15. `scheduler-service`
16. `audit-service`
17. `admin-observability-service`

These may initially be implemented as modular components in one
deployable Spring Boot application. Avoid premature microservice
decomposition. Split services only when independent scaling, deployment,
security, or ownership justifies it.

------------------------------------------------------------------------

# 6. Metadata Catalog Data Model

The platform metadata database is the system of record for extracted and
curated metadata. Neo4j is a query-optimized graph projection.

## 6.1 Core tables

  -----------------------------------------------------------------------
  Table                               Key fields / purpose
  ----------------------------------- -----------------------------------
  `source_connections`                Fixed source configuration
                                      reference, DB type, version,
                                      status; secrets stored externally

  `bi_schemas`                        Source schema identity and metadata

  `bi_tables`                         Schema, table name, object type,
                                      description, row estimate, scan
                                      state

  `bi_columns`                        Table, column name, ordinal, type,
                                      precision, scale, nullable, default

  `bi_constraints`                    Primary, foreign, unique, check
                                      constraints

  `bi_indexes`                        Index metadata

  `bi_relationships`                  Verified and inferred relationships
                                      with provenance

  `bi_profiles`                       Profiling summaries and timestamps

  `bi_domains`                        Business domains

  `bi_glossary_terms`                 Business terms and definitions

  `bi_synonyms`                       Synonyms mapped to terms, fields,
                                      metrics, or datasets

  `bi_datasets`                       Curated dataset definitions

  `bi_dataset_fields`                 Exposed fields and semantic
                                      mappings

  `bi_metrics`                        Metric definitions and expressions

  `bi_dimensions`                     Dimension definitions and
                                      hierarchies

  `bi_semantic_relationships`         Approved joins in semantic models

  `bi_metadata_embeddings`            Object reference, embedding model,
                                      vector, content hash

  `bi_scan_jobs`                      Scan status, duration, errors,
                                      cursor

  `bi_enrichment_jobs`                Model, prompt version, input hash,
                                      status, output

  `bi_audit_events`                   Security and business audit events
  -----------------------------------------------------------------------

## 6.2 Report and dashboard tables

  -----------------------------------------------------------------------
  Table                               Purpose
  ----------------------------------- -----------------------------------
  `bi_workspaces`                     Workspace definitions

  `bi_workspace_members`              Workspace access

  `bi_folders`                        Content organization

  `bi_reports`                        Report identity, owner, workspace,
                                      state

  `bi_report_versions`                Versioned JSON report definition

  `bi_dashboards`                     Dashboard identity and metadata

  `bi_dashboard_versions`             Versioned dashboard layout and
                                      visual references

  `bi_dashboard_items`                Optional normalized dashboard
                                      components

  `bi_permissions`                    Object and workspace grants

  `bi_favorites`                      User favorites

  `bi_schedules`                      Scheduled report/dashboard jobs

  `bi_subscriptions`                  User/group subscriptions

  `bi_export_jobs`                    Export status and output metadata

  `bi_query_history`                  Query execution metadata and
                                      governed SQL reference

  `bi_query_cache_metadata`           Cache key, expiry, dependencies

  `bi_comments`                       Optional comments and annotations
  -----------------------------------------------------------------------

## 6.3 Catalog identity

Every discovered source object must have a stable canonical identifier,
for example:

`source-id/schema-name/object-name/column-name`

Use database-native identifiers where available and preserve
case/quoting rules. Do not assume table names are globally unique.

------------------------------------------------------------------------

# 7. Metadata Discovery and Enrichment Pipeline

## 7.1 Pipeline stages

1.  Validate source connectivity and privileges.
2.  Discover schemas and object types.
3.  Extract table/view metadata.
4.  Extract columns and data types.
5.  Extract constraints, keys, indexes, and comments.
6.  Normalize into platform catalog schema.
7.  Detect schema changes.
8.  Create/update graph nodes and verified edges.
9.  Run bounded data profiling.
10. Build metadata documents.
11. Generate embeddings.
12. Run AI enrichment.
13. Validate structured model output.
14. Store AI suggestions separately from source metadata.
15. Route ambiguous or important suggestions for human review.
16. Publish approved semantic objects and graph relationships.

## 7.2 Initial scan and incremental scan

### Initial scan

-   Full inventory of supported schemas and objects.
-   Record unsupported objects and permission failures.
-   Extract all accessible columns and constraints.
-   Build initial Neo4j projection.
-   Queue profiling and enrichment jobs.
-   Produce a scan report with coverage and errors.

### Incremental scan

-   Recheck object definitions and database modification metadata where
    supported.
-   Compare schema fingerprints.
-   Re-extract changed objects.
-   Rebuild only affected graph nodes/edges and embeddings.
-   Mark removed source objects as deprecated/removed.
-   Identify affected datasets, reports, and dashboards.
-   Notify administrators of breaking changes.

## 7.3 AI batching strategy

-   Group related tables by schema/domain where possible.
-   Limit prompt size by token budget.
-   Use deterministic JSON schemas.
-   Include only necessary metadata and approved context.
-   Apply bounded parallelism based on vLLM throughput and GPU memory.
-   Retry transient failures with bounded backoff.
-   Validate every output against a JSON schema.
-   Store prompt/model versions and input hashes.
-   Make jobs idempotent.
-   Do not regenerate unchanged content unless explicitly requested.

## 7.4 H200 and local model strategy

The H200 is a useful accelerator for initial enrichment and
benchmarking, but a six-hour GPU allocation is not a production
availability plan.

Proposed use:

-   Benchmark a suitable Qwen instruct model using vLLM.
-   Process metadata descriptions and domain suggestions.
-   Generate candidate synonyms and semantic labels.
-   Evaluate structured-output validity.
-   Test retrieval quality using representative business questions.
-   Save all generated outputs and model/prompt metadata to persistent
    storage.

Do not spend the entire GPU window downloading a model if network speed
is uncertain. Check available disk, model cache, CUDA, driver, vLLM
compatibility, and network access first.

The model should not be responsible for: - Extracting authoritative
foreign keys. - Deciding permissions. - Executing SQL. - Certifying
business definitions. - Approving inferred relationships.

These are deterministic application or human-governance
responsibilities.

------------------------------------------------------------------------

# 8. Query Engine Design

## 8.1 Query lifecycle

1.  Receive report definition or AI-generated draft.
2.  Authenticate user and resolve effective permissions.
3.  Load approved dataset and semantic model version.
4.  Validate fields, filters, aggregations, and relationships.
5.  Resolve join graph and check ambiguity/cardinality.
6.  Apply row-level and column-level security.
7.  Compile a parameterized database-specific SQL query.
8.  Parse and validate SQL using a SQL parser and allowlist.
9.  Apply query budget, timeout, and result limits.
10. Execute through a bounded read-only connection pool.
11. Record execution metadata.
12. Return data and schema to visualization renderer.
13. Cache result only when safe under effective security context.

## 8.2 Query safety

-   Read-only database credentials.
-   Read-only transaction/session where supported.
-   SQL AST validation and allowlisted query forms.
-   No DDL/DML or procedure execution.
-   Parameter binding for values.
-   Identifier resolution from approved catalog objects.
-   Query timeout and cancellation.
-   Maximum rows and response bytes.
-   Concurrency and workload quotas.
-   Query cost or explain-plan checks where supported.
-   Audit logging.
-   No reliance on an LLM-generated safety statement.

## 8.3 Join correctness

The query engine must guard against:

-   Ambiguous join paths.
-   Many-to-many relationships.
-   Fan-out multiplication.
-   Duplicate counting.
-   Incorrect date joins.
-   Slowly changing dimensions, if present.
-   Null and unmatched key behavior.
-   Unapproved inferred joins.

Dataset definitions should explicitly state join type, cardinality, and
approved relationship. The UI should warn users when a join may
duplicate measures.

------------------------------------------------------------------------

# 9. User Journeys

## 9.1 Administrator initializes platform

1.  Administrator deploys platform.
2.  Configures the fixed source database secret and connection.
3.  Selects schemas and object types to scan.
4.  Runs metadata discovery.
5.  Reviews scan coverage and failures.
6.  Configures AI model endpoint and embedding model.
7.  Starts profiling and enrichment jobs.
8.  Reviews suggested domains and relationships.
9.  Configures users, groups, and workspaces.

## 9.2 Data steward certifies a dataset

1.  Steward opens the metadata catalog.
2.  Selects a business domain.
3.  Reviews table and column descriptions.
4.  Reviews foreign keys and inferred relationships.
5.  Approves/rejects candidate relationships.
6.  Defines business terms and synonyms.
7.  Defines or reviews metrics.
8.  Creates a curated dataset.
9.  Tests sample queries.
10. Publishes the dataset as certified.

## 9.3 Analyst creates a report visually

1.  Analyst opens Explore Data.
2.  Selects an approved dataset.
3.  Adds dimensions and measures.
4.  Chooses a chart type.
5.  Configures filters, sorting, and formatting.
6.  Previews the result.
7.  Saves the report.
8.  Adds it to a dashboard or publishes it.

## 9.4 Analyst creates a report using AI

1.  Analyst enters a natural-language request.
2.  AI retrieves approved datasets and semantic definitions.
3.  AI proposes a report configuration.
4.  Backend validates the configuration.
5.  Query engine compiles and executes the query.
6.  Report designer opens an editable draft.
7.  Analyst reviews and adjusts the report.
8.  Analyst saves or publishes it.

## 9.5 Viewer consumes a dashboard

1.  Viewer opens an authorized dashboard.
2.  Applies filters.
3.  Selects a chart to cross-filter other visuals.
4.  Drills into a hierarchy or detail report.
5.  Exports permitted data.
6.  Subscribes to scheduled delivery if allowed.

------------------------------------------------------------------------

# 10. Non-Functional Requirements

  -----------------------------------------------------------------------
  Category                            Requirement
  ----------------------------------- -----------------------------------
  Security                            Enterprise authentication, least
                                      privilege, row/column security,
                                      encrypted secrets

  Performance                         Agreed p95 latency targets
                                      established through representative
                                      load tests

  Scalability                         Support 4,000 tables and growing
                                      catalog size without loading all
                                      metadata into each prompt

  Availability                        Production availability target to
                                      be agreed with infrastructure
                                      owners

  Reliability                         Retryable background jobs,
                                      idempotent scans, recoverable
                                      schedules

  Maintainability                     Modular code, documented APIs,
                                      versioned semantic definitions

  Observability                       Centralized logs, metrics, traces,
                                      and alerts

  Auditability                        Trace report and dashboard output
                                      to dataset, semantic version,
                                      filters, and query execution

  Accessibility                       Keyboard navigation, readable
                                      contrast, accessible chart
                                      descriptions where feasible

  Usability                           Business-friendly names and guided
                                      visual authoring

  Portability                         Containerized deployment in
                                      approved self-hosted infrastructure

  Backup                              Backup/restore for metadata DB,
                                      Neo4j, report definitions, and
                                      configuration

  Privacy                             Minimize sensitive data in prompts,
                                      logs, exports, and caches

  Extensibility                       Database adapter abstraction,
                                      visualization plugin pattern, model
                                      endpoint abstraction
  -----------------------------------------------------------------------

------------------------------------------------------------------------

# 11. Deployment Architecture and Environments

## 11.1 Deployment components

-   Angular frontend.
-   Spring Boot application/API.
-   PostgreSQL platform metadata database with pgvector.
-   Neo4j.
-   Redis.
-   RabbitMQ.
-   vLLM model-serving endpoint when AI inference is enabled.
-   Embedding service.
-   Reverse proxy/API gateway.
-   Identity provider.
-   Monitoring and logging stack.
-   Backup and object/file storage for exports.

## 11.2 Environments

-   Development.
-   Integration/test.
-   Staging/UAT.
-   Production.

Production secrets, user data, and report results must not be copied to
development environments without approved masking.

## 11.3 H200 operational note

A temporary H200 server can support model evaluation and bulk metadata
enrichment. For production, choose one of:

1.  Dedicated GPU inference server.
2.  Shared internal model-serving infrastructure.
3.  Approved external inference service with data governance controls.
4.  AI disabled while conventional BI features remain fully functional.

The core BI product must continue to operate if the LLM service is
unavailable.

------------------------------------------------------------------------

# 12. Testing and Acceptance Criteria

## 12.1 Metadata acceptance

-   All accessible in-scope schemas and tables are inventoried.
-   Column metadata includes data type, nullability, and ordinal
    position.
-   Primary and foreign keys are extracted where permissions and
    database support allow.
-   Unsupported objects and failures are explicitly reported.
-   Repeated scans do not create duplicate catalog or graph objects.
-   Incremental scan identifies controlled test schema changes.
-   Catalog search finds objects by exact name and description.

## 12.2 Graph acceptance

-   Declared foreign keys create correct graph relationships.
-   Relationship provenance and verification state are visible.
-   Inferred relationships remain unapproved until reviewed.
-   Join path retrieval returns approved paths.
-   Ambiguous and many-to-many paths trigger warnings.
-   Graph synchronization is repeatable and idempotent.

## 12.3 Semantic layer acceptance

-   A steward can create and approve a dataset.
-   Measures and dimensions have labels, definitions, and source
    lineage.
-   Metric definitions compile to expected SQL.
-   Changes are versioned.
-   Unapproved critical metrics cannot be marked certified.

## 12.4 Report designer acceptance

-   Analyst can create a table, bar chart, line chart, KPI, and
    pie/donut chart.
-   Filters and sorting change the displayed result correctly.
-   Report can be saved, reopened, edited, and duplicated.
-   Published report permissions are enforced.
-   Report definition can be versioned and restored.

## 12.5 Dashboard acceptance

-   User can compose a dashboard from saved visuals.
-   Components can be moved and resized.
-   Global filters affect compatible visuals.
-   Cross-filtering and drill-through work as configured.
-   Unauthorized dashboard access is denied.
-   Dashboard can be shared with an authorized group.

## 12.6 AI acceptance

-   AI can retrieve relevant approved datasets for benchmark questions.
-   AI report drafts conform to report-definition JSON schema.
-   Invalid fields and unapproved joins are rejected.
-   AI cannot execute DML/DDL or bypass permissions.
-   AI clearly indicates ambiguity.
-   Generated report remains editable without further AI calls.
-   Model outage does not disable normal BI authoring and consumption.

## 12.7 Performance and security acceptance

-   Load tests use realistic data volumes and dashboard concurrency.
-   Query timeouts and cancellation are verified.
-   Cache isolation across different permission contexts is verified.
-   Row-level and column-level security are tested for positive and
    negative cases.
-   Export permission enforcement is tested.
-   Query load does not exceed agreed source database budgets.
-   Backup and restore procedures are exercised.

------------------------------------------------------------------------

# 13. Delivery Roadmap

## Phase 0 --- Discovery and technical validation

Deliverables:

-   Confirm database engine/version and access.
-   Review schemas, object counts, constraints, and source workload.
-   Confirm identity provider and deployment environment.
-   Select model and embedding strategy.
-   Validate Neo4j and pgvector design.
-   Define initial business domains and pilot use cases.

Exit criteria: approved architecture, access, security model, and pilot
scope.

## Phase 1 --- Metadata foundation

Deliverables:

-   JDBC metadata scanner.
-   Normalized metadata catalog.
-   Full scan and incremental scan.
-   Scan status and error reporting.
-   Basic catalog UI.
-   Initial Neo4j graph projection.

Exit criteria: all accessible in-scope objects inventoried with
repeatable scans.

## Phase 2 --- Profiling, enrichment, and semantic catalog

Deliverables:

-   Bounded data profiling.
-   Qwen/vLLM enrichment pipeline.
-   Embeddings and hybrid metadata search.
-   Business domains and glossary.
-   Relationship review UI.
-   Curated dataset and metric builder.

Exit criteria: pilot domains have approved datasets and metrics.

## Phase 3 --- Core visual BI

Deliverables:

-   Dataset explorer.
-   Visual report designer.
-   Core charts and tables.
-   Filters, sorting, grouping, and aggregation.
-   Report save/edit/publish.
-   Dashboard builder and viewer.

Exit criteria: users can independently create and consume conventional
reports without AI.

## Phase 4 --- Enterprise reporting and governance

Deliverables:

-   Workspace and object permissions.
-   Row/column security.
-   Report sharing.
-   Export.
-   Scheduling and subscriptions.
-   Audit and operational monitoring.
-   Query governance and caching.

Exit criteria: controlled UAT with representative business users and
security tests.

## Phase 5 --- AI-assisted BI

Deliverables:

-   Natural-language report generation.
-   Dataset and metric recommendation.
-   Chart recommendation.
-   Narrative explanations.
-   AI report editing.
-   Benchmark and evaluation suite.

Exit criteria: AI produces valid, traceable, editable drafts and cannot
bypass governance.

## Phase 6 --- Production hardening

Deliverables:

-   Load and concurrency tests.
-   Backup/restore validation.
-   Disaster recovery procedures.
-   Performance tuning.
-   Security review and penetration testing.
-   Runbooks and administrator training.
-   Production deployment and support handover.

------------------------------------------------------------------------

# 14. Key Risks and Mitigations

  -----------------------------------------------------------------------
  Risk                    Impact                  Mitigation
  ----------------------- ----------------------- -----------------------
  Missing or incorrect    Wrong joins and         Inference with
  foreign keys            misleading reports      evidence, review
                                                  workflow, approved
                                                  semantic joins

  Ambiguous business      Inconsistent KPIs       Business glossary,
  definitions                                     metric owners,
                                                  certification

  OLTP source overload    Production degradation  Read replica, query
                                                  budgets, concurrency
                                                  limits, workload
                                                  windows

  AI hallucination        Incorrect datasets,     Semantic constraints,
                          metrics, or SQL         structured output,
                                                  validation, human
                                                  review

  Sensitive data exposure Compliance/security     Least privilege,
                          incident                masking, prompt
                                                  minimization, audit

  Large metadata context  Slow or inaccurate AI   Domain routing, hybrid
                          responses               retrieval, graph
                                                  traversal, compact
                                                  context

  Model unavailable       AI feature interruption BI core remains
                                                  functional without AI

  Schema drift            Broken reports          Incremental scans,
                                                  lineage impact
                                                  analysis, alerts

  Query fan-out           Incorrect aggregations  Join cardinality
                                                  checks, semantic
                                                  modeling, test fixtures

  Excessive feature scope Delayed delivery        Phased rollout and
                                                  explicit P0/P1/P2
                                                  priorities

  GPU allocation is       Enrichment/serving      Persist artifacts and
  temporary               interruption            model outputs; plan
                                                  production inference
                                                  separately

  Neo4j/catalog           Inconsistent graph      Catalog as source of
  divergence                                      truth, idempotent
                                                  synchronization and
                                                  reconciliation
  -----------------------------------------------------------------------

------------------------------------------------------------------------

# 15. Important Product Decisions to Confirm

These decisions should be resolved before final implementation
estimates:

1.  **Database engine and version:** Oracle, PostgreSQL, SQL Server,
    DB2, MySQL, or other.
2.  **Source workload:** OLTP production database, reporting replica, or
    warehouse.
3.  **Identity:** Keycloak, Active Directory, another enterprise IdP, or
    local authentication.
4.  **Initial business domains:** Which domains should be included in
    the first pilot?
5.  **Data access model:** Which users may see which rows and columns?
6.  **Deployment:** On-premises, private cloud, or internal
    Kubernetes/VM environment.
7.  **AI serving:** Dedicated GPU, shared H200, local CPU fallback, or
    external model endpoint.
8.  **Distribution:** SMTP/email, internal portal, shared file storage,
    or other approved delivery mechanism.
9.  **Refresh expectations:** Live/direct query, cached results, or
    scheduled extracts.
10. **Paginated reporting:** Is pixel-perfect multi-page operational
    reporting required in the first release?

------------------------------------------------------------------------

# 16. Recommended MVP

The first release should not attempt to reproduce every Power BI
feature. It should establish a reliable end-to-end BI workflow.

### MVP scope

1.  Fixed database connection.
2.  Full metadata scanner for tables, columns, and constraints.
3.  Metadata catalog and search.
4.  Neo4j graph with verified relationships.
5.  AI descriptions and domain suggestions.
6.  Human-approved semantic datasets.
7.  Dataset explorer and preview.
8.  Visual report designer with tables, bar, line, pie/donut, and KPI
    visuals.
9.  Basic filters, sorting, and aggregations.
10. Dashboard builder with layout editing.
11. Save, edit, publish, and share.
12. Read-only query execution with timeout and row limits.
13. Basic CSV/XLSX/PDF export as validated.
14. Essential user and workspace permissions.
15. AI-assisted report draft generation.
16. Audit logs and operational monitoring.

### MVP demonstration scenario

A finance analyst should be able to:

1.  Sign in.
2.  Open the Finance domain.
3.  Find an approved Transactions dataset.
4.  Select Branch, Transaction Date, and Net Transaction Value.
5.  Create a monthly branch revenue chart.
6.  Add a date filter.
7.  Save the report.
8.  Add it to a dashboard.
9.  Share the dashboard with the Finance group.
10. Ask AI to add a comparison with the previous month.
11. Review and publish the modified report.
12. Export the dashboard/report within their permissions.

This demonstrates the complete product value without requiring AI for
every action.

------------------------------------------------------------------------

# 17. Final Recommendation

Build the product as a **self-hosted enterprise BI application with a
fixed source database**, not as a SaaS database-connectivity platform.

The most important architectural decisions are:

-   Keep PostgreSQL as the authoritative platform metadata and semantic
    catalog.
-   Use Neo4j for relationship discovery, graph exploration, and
    lineage.
-   Use pgvector for semantic metadata retrieval.
-   Use deterministic JDBC/catalog extraction for structural facts.
-   Use Qwen through vLLM for AI enrichment and AI-assisted report
    authoring.
-   Use Angular and ECharts for the visual BI experience.
-   Use Spring Boot for the application, semantic query compilation,
    permissions, and orchestration.
-   Store reports and dashboards as versioned structured definitions.
-   Enforce security and query governance outside the LLM.
-   Keep normal visual BI features fully usable when AI is unavailable.

**The product's foundation is not the LLM. It is the combination of a
trustworthy metadata catalog, an approved semantic layer, a safe query
engine, and a capable visual report designer.**

That foundation is what will make the platform useful across 4,000
tables and reliable enough for enterprise reporting.
