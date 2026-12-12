import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import {
  AiTermDraft,
  DomainRequest,
  DomainView,
  MappingRequest,
  TargetType,
  TermCreateRequest,
  TermForObject,
  TermOntology,
  TermQuery,
  TermRelation,
  TermRelationKind,
  TermRule,
  TermRuleCheck,
  TermRuleRequest,
  TermSummary,
  TermUpdateRequest,
  TermVersion,
  TermView,
} from './glossary-models';
import { Page } from './models';
import { WriteOptions, params, readContext, writeContext } from './http-options';

const BASE = '/api/glossary';

/**
 * Business glossary: domains, terms with their review workflow, synonyms, mappings, history and the reverse lookup
 * for term chips (/api/glossary). Reads are open to catalog readers; writes need a steward role.
 */
@Injectable({ providedIn: 'root' })
export class GlossaryApi {
  private readonly http = inject(HttpClient);

  // ---- domains ----

  domains(): Observable<DomainView[]> {
    return this.http.get<DomainView[]>(`${BASE}/domains`, { context: readContext() });
  }

  createDomain(request: DomainRequest, options?: WriteOptions): Observable<DomainView> {
    return this.http.post<DomainView>(`${BASE}/domains`, request, { context: writeContext(options) });
  }

  updateDomain(id: number, request: DomainRequest, options?: WriteOptions): Observable<DomainView> {
    return this.http.put<DomainView>(`${BASE}/domains/${id}`, request, { context: writeContext(options) });
  }

  deleteDomain(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`${BASE}/domains/${id}`, { context: writeContext(options) });
  }

  // ---- terms ----

  terms(query: TermQuery = {}): Observable<Page<TermSummary>> {
    return this.http.get<Page<TermSummary>>(`${BASE}/terms`, {
      params: params({
        status: query.status,
        domainId: query.domainId,
        q: query.q?.trim(),
        mappedType: query.mappedType,
        mappedId: query.mappedId,
        mappedField: query.mappedField,
        page: query.page ?? 0,
        size: query.size ?? 20,
      }),
      context: readContext(),
    });
  }

  term(id: number): Observable<TermView> {
    return this.http.get<TermView>(`${BASE}/terms/${id}`, { context: readContext() });
  }

  createTerm(request: TermCreateRequest, options?: WriteOptions): Observable<TermView> {
    return this.http.post<TermView>(`${BASE}/terms`, request, { context: writeContext(options) });
  }

  updateTerm(id: number, request: TermUpdateRequest, options?: WriteOptions): Observable<TermView> {
    return this.http.put<TermView>(`${BASE}/terms/${id}`, request, { context: writeContext(options) });
  }

  /** DRAFT terms only. */
  deleteTerm(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`${BASE}/terms/${id}`, { context: writeContext(options) });
  }

  discardRevision(id: number, options?: WriteOptions): Observable<TermView> {
    return this.http.delete<TermView>(`${BASE}/terms/${id}/revision`, { context: writeContext(options) });
  }

  versions(id: number): Observable<TermVersion[]> {
    return this.http.get<TermVersion[]>(`${BASE}/terms/${id}/versions`, { context: readContext() });
  }

  // ---- workflow ----

  submit(id: number, comment?: string | null, options?: WriteOptions): Observable<TermView> {
    return this.action(id, 'submit', { comment: comment || null }, options);
  }

  approve(id: number, comment?: string | null, options?: WriteOptions): Observable<TermView> {
    return this.action(id, 'approve', { comment: comment || null }, options);
  }

  /** The comment is required (400 without it). */
  reject(id: number, comment: string, options?: WriteOptions): Observable<TermView> {
    return this.action(id, 'reject', { comment }, options);
  }

  /** `replacementTermId` must be another APPROVED term. */
  deprecate(id: number, replacementTermId: number | null, comment?: string | null, options?: WriteOptions): Observable<TermView> {
    return this.action(id, 'deprecate', { replacementTermId, comment: comment || null }, options);
  }

  restore(id: number, comment?: string | null, options?: WriteOptions): Observable<TermView> {
    return this.action(id, 'restore', { comment: comment || null }, options);
  }

  // ---- synonyms and mappings ----

  addSynonym(id: number, synonym: string, options?: WriteOptions): Observable<TermView> {
    return this.http.post<TermView>(`${BASE}/terms/${id}/synonyms`, { synonym }, { context: writeContext(options) });
  }

  removeSynonym(id: number, synonymId: number, options?: WriteOptions): Observable<TermView> {
    return this.http.delete<TermView>(`${BASE}/terms/${id}/synonyms/${synonymId}`, { context: writeContext(options) });
  }

  addMapping(id: number, request: MappingRequest, options?: WriteOptions): Observable<TermView> {
    return this.http.post<TermView>(`${BASE}/terms/${id}/mappings`, request, { context: writeContext(options) });
  }

  removeMapping(id: number, mappingId: number, options?: WriteOptions): Observable<TermView> {
    return this.http.delete<TermView>(`${BASE}/terms/${id}/mappings/${mappingId}`, { context: writeContext(options) });
  }

  // ---- AI and reverse lookup ----

  /** A suggested definition and synonyms; nothing is saved. Silent: the form explains 503 (AI off) and friends. */
  aiDraft(id: number): Observable<AiTermDraft> {
    return this.http.post<AiTermDraft>(`${BASE}/terms/${id}/ai-draft`, null, { context: readContext() });
  }

  /** Terms mapped to a table (and its columns), a column, a dataset (and its fields) or a dataset field. */
  termsFor(type: TargetType, id: number, field?: string | null): Observable<TermForObject[]> {
    return this.http.get<TermForObject[]>(`${BASE}/mappings`, { params: params({ type, id, field }), context: readContext() });
  }

  // ---- Ontology: what a term is and how Ask computes it

  ontology(id: number): Observable<TermOntology> {
    return this.http.get<TermOntology>(`${BASE}/terms/${id}/ontology`, { context: readContext() });
  }

  saveRule(id: number, request: TermRuleRequest, options?: WriteOptions): Observable<TermRule> {
    return this.http.put<TermRule>(`${BASE}/terms/${id}/rule`, request, { context: writeContext(options) });
  }

  deleteRule(id: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`${BASE}/terms/${id}/rule`, { context: writeContext(options) });
  }

  /** Validates a rule without saving it. Silent: the form shows the answer. */
  checkRule(request: TermRuleRequest): Observable<TermRuleCheck> {
    return this.http.post<TermRuleCheck>(`${BASE}/rules/check`, request, { context: readContext() });
  }

  relate(id: number, toTermId: number, relation: TermRelationKind, options?: WriteOptions): Observable<TermRelation> {
    return this.http.post<TermRelation>(`${BASE}/terms/${id}/relations`, { toTermId, relation }, { context: writeContext(options) });
  }

  unrelate(relationId: number, options?: WriteOptions): Observable<void> {
    return this.http.delete<void>(`${BASE}/relations/${relationId}`, { context: writeContext(options) });
  }

  private action(id: number, name: string, body: object, options?: WriteOptions): Observable<TermView> {
    return this.http.post<TermView>(`${BASE}/terms/${id}/${name}`, body, { context: writeContext(options) });
  }
}
