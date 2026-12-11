import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

/** Placeholder rows while a list or table loads; reserves the space so nothing jumps when data arrives. */
@Component({
  selector: 'eb-skeleton',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<div class="rows" role="status" aria-live="polite">
    <span class="eb-visually-hidden">Loading…</span>
    @for (row of list(); track $index) {
      <span class="eb-skeleton" [style.height.px]="rowHeight() - 12" [style.width]="row"></span>
    }
  </div>`,
  styles: `
    .rows {
      display: flex;
      flex-direction: column;
      gap: 12px;
      padding: 6px 0;
    }
  `,
})
export class SkeletonComponent {
  readonly rows = input(5);
  readonly rowHeight = input(32);
  readonly list = computed(() =>
    Array.from({ length: this.rows() }, (_, i) => `${[92, 76, 84, 64, 88, 70][i % 6]}%`),
  );
}
