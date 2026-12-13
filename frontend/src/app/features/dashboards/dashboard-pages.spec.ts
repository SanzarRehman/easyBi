import { Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { DashboardPage, DashboardTile } from '@core/api/models';
import {
  FIRST_PAGE_ID,
  MAX_PAGES,
  addPage,
  allTiles,
  deletePage,
  duplicatePage,
  layoutPages,
  movePage,
  moveTileToPage,
  newPageName,
  pageOf,
  renamePage,
} from './dashboard-pages';
import { PageAction, PageTabsComponent } from './page-tabs.component';

function tile(id: string, x = 0, y = 0, w = 6, h = 4): DashboardTile {
  return { id, type: 'REPORT', reportId: 1, x, y, w, h, titleOverride: null, markdown: null };
}

const PAGES: DashboardPage[] = [
  { id: 'a', name: 'Overview', tiles: [tile('t1'), tile('t2', 6)] },
  { id: 'b', name: 'Detail', tiles: [tile('t3')] },
];

describe('dashboard pages', () => {
  it('reads both layout shapes as pages', () => {
    expect(layoutPages({ tiles: [tile('t1')] })).toEqual([{ id: FIRST_PAGE_ID, name: 'Page 1', tiles: [tile('t1')] }]);
    expect(layoutPages(null)).toEqual([{ id: FIRST_PAGE_ID, name: 'Page 1', tiles: [] }]);
    expect(layoutPages({ pages: PAGES }).map((p) => p.id)).toEqual(['a', 'b']);
    expect(allTiles({ pages: PAGES }).map((t) => t.id)).toEqual(['t1', 't2', 't3']);
    expect(pageOf(PAGES, 'b').name).toBe('Detail');
    expect(pageOf(PAGES, 'zzz').id).toBe('a');
    expect(pageOf(PAGES, undefined).id).toBe('a');
  });

  it('adds, renames and reorders pages', () => {
    expect(newPageName(PAGES)).toBe('Page 3');
    expect(newPageName([{ id: 'x', name: 'Page 2', tiles: [] }])).toBe('Page 3');
    const added = addPage(PAGES);
    expect(added.length).toBe(3);
    expect(added[2]).toEqual(jasmine.objectContaining({ name: 'Page 3', tiles: [] }));
    const full = Array.from({ length: MAX_PAGES }, (_, i) => ({ id: `p${i}`, name: `P${i}`, tiles: [] }));
    expect(addPage(full).length).toBe(MAX_PAGES);
    expect(renamePage(PAGES, 'b', '  Orders  ')[1].name).toBe('Orders');
    expect(renamePage(PAGES, 'b', '   ')[1].name).toBe('Detail');
    expect(movePage(PAGES, 'b', -1).map((p) => p.id)).toEqual(['b', 'a']);
    expect(movePage(PAGES, 'a', -1).map((p) => p.id)).toEqual(['a', 'b']);
  });

  it('duplicates a page with new tile ids and deletes all but the last page', () => {
    const copy = duplicatePage(PAGES, 'a');
    expect(copy.map((p) => p.name)).toEqual(['Overview', 'Overview (copy)', 'Detail']);
    const ids = copy.flatMap((p) => p.tiles.map((t) => t.id));
    expect(new Set(ids).size).toBe(ids.length);
    expect(duplicatePage(PAGES, 'nope')).toEqual(PAGES);
    expect(deletePage(PAGES, 'a').map((p) => p.id)).toEqual(['b']);
    expect(deletePage([PAGES[0]], 'a').length).toBe(1);
  });

  it('moves a tile to a free place on another page', () => {
    const moved = moveTileToPage(PAGES, 't1', 'b');
    expect(moved[0].tiles.map((t) => t.id)).toEqual(['t2']);
    const placed = moved[1].tiles.find((t) => t.id === 't1')!;
    expect(placed.x === 0 && placed.y === 0).toBeFalse();
    expect(moveTileToPage(PAGES, 't1', 'a')).toEqual(PAGES);
    expect(moveTileToPage(PAGES, 'nope', 'b')).toEqual(PAGES);
  });
});

@Component({
  imports: [PageTabsComponent],
  template: `<eb-page-tabs [pages]="pages()" [selectedId]="selected()" [editable]="editable()" [counts]="true" (select)="selected.set($event)" (add)="added = added + 1" (action)="actions.push($event)" />`,
})
class HostComponent {
  pages = signal<DashboardPage[]>(PAGES);
  selected = signal('a');
  editable = signal(false);
  added = 0;
  actions: { id: string; action: PageAction }[] = [];
}

describe('PageTabsComponent', () => {
  let fixture: ComponentFixture<HostComponent>;
  let el: HTMLElement;

  beforeEach(() => {
    fixture = TestBed.createComponent(HostComponent);
    el = fixture.nativeElement;
    fixture.detectChanges();
  });

  function tabs(): HTMLButtonElement[] {
    return Array.from(el.querySelectorAll<HTMLButtonElement>('[role="tab"]'));
  }

  it('shows tabs, selects by click and moves with the arrow, Home and End keys', async () => {
    expect(tabs().map((t) => t.textContent!.replace(/\s+/g, ''))).toEqual(['Overview2', 'Detail1']);
    expect(tabs()[0].getAttribute('aria-selected')).toBe('true');
    expect(tabs()[1].tabIndex).toBe(-1);
    tabs()[1].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selected()).toBe('b');
    tabs()[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
    expect(fixture.componentInstance.selected()).toBe('a');
    fixture.detectChanges();
    tabs()[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'End', bubbles: true }));
    expect(fixture.componentInstance.selected()).toBe('b');
    fixture.detectChanges();
    tabs()[1].dispatchEvent(new KeyboardEvent('keydown', { key: 'Home', bubbles: true }));
    expect(fixture.componentInstance.selected()).toBe('a');
    fixture.detectChanges();
    tabs()[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowLeft', bubbles: true }));
    expect(fixture.componentInstance.selected()).toBe('b');
    tabs()[0].dispatchEvent(new KeyboardEvent('keydown', { key: 'x', bubbles: true }));
    expect(fixture.componentInstance.selected()).toBe('b');
    await Promise.resolve();
  });

  it('hides a single page for viewers, and offers add and page actions in the editor', () => {
    fixture.componentInstance.pages.set([PAGES[0]]);
    fixture.detectChanges();
    expect(el.querySelector('[data-test="page-tabs"]')).toBeNull();
    fixture.componentInstance.editable.set(true);
    fixture.detectChanges();
    expect(el.querySelector('[data-test="page-tabs"]')).not.toBeNull();
    el.querySelector<HTMLButtonElement>('[data-test="page-add"]')!.click();
    expect(fixture.componentInstance.added).toBe(1);
    el.querySelector<HTMLButtonElement>('[data-test="page-menu"]')!.click();
    fixture.detectChanges();
    const rename = document.querySelector<HTMLButtonElement>('[data-action="rename"]')!;
    expect(document.querySelector<HTMLButtonElement>('[data-action="delete"]')!.disabled).toBeTrue();
    rename.click();
    expect(fixture.componentInstance.actions).toEqual([{ id: 'a', action: 'rename' }]);
  });
});
