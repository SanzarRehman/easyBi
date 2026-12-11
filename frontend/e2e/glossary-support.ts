import { Page, expect } from '@playwright/test';

/** Ids the glossary suite creates; `cleanUpGlossary` removes or retires them. */
export interface GlossaryCreated {
  terms: number[];
  domains: number[];
}

async function xsrf(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies();
  return { 'X-XSRF-TOKEN': cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' };
}

interface Term {
  id: number;
  name: string;
  definition: string;
  status: string;
  version: number;
  mappings: { id: number }[];
}

/**
 * Drafts are deleted. An approved term cannot be deleted, so it is moved out of its domain (a revision, submitted
 * and approved), its mappings are removed and it is deprecated; then the empty domains are deleted.
 */
export async function cleanUpGlossary(page: Page, created: GlossaryCreated): Promise<void> {
  const headers = await xsrf(page);
  const post = (path: string, data: unknown = {}) => page.request.post(path, { headers, data });
  for (const id of created.terms) {
    const response = await page.request.get(`/api/glossary/terms/${id}`);
    if (response.status() === 404) continue;
    let term = (await response.json()) as Term;
    const base = `/api/glossary/terms/${id}`;
    if (term.status === 'IN_REVIEW') {
      term = await (await post(`${base}/reject`, { comment: 'e2e clean-up' })).json();
    }
    if (term.status === 'DRAFT') {
      expect((await page.request.delete(base, { headers })).status()).toBe(204);
      continue;
    }
    for (const m of term.mappings) await page.request.delete(`${base}/mappings/${m.id}`, { headers });
    // Each mapping change bumps the version: read it again before the versioned edit.
    term = (await (await page.request.get(base)).json()) as Term;
    if (term.status === 'APPROVED') {
      const moved = await page.request.put(base, { headers, data: { name: term.name, definition: term.definition, domainId: null, expectedVersion: term.version, comment: 'e2e clean-up' } });
      expect(moved.status(), `PUT term ${id} → ${moved.status()}`).toBe(200);
      await post(`${base}/submit`);
      await post(`${base}/approve`);
      await post(`${base}/deprecate`, { comment: 'e2e clean-up' });
    }
  }
  for (const id of [...created.domains].reverse()) {
    const deleted = await page.request.delete(`/api/glossary/domains/${id}`, { headers });
    expect([204, 404], `DELETE domain ${id} → ${deleted.status()}`).toContain(deleted.status());
  }
}
