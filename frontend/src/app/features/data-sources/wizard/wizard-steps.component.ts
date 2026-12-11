import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { IconComponent } from '@shared/components/icon/icon.component';

export type WizardStep = 'source' | 'connect' | 'load';

const STEPS: readonly { id: WizardStep; label: string }[] = [
  { id: 'source', label: 'Choose a source' },
  { id: 'connect', label: 'Connect' },
  { id: 'load', label: 'Load data' },
];

/** Where the user is in "Get data": source → connect → load. The current step is marked with aria-current. */
@Component({
  selector: 'eb-wizard-steps',
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<ol class="steps" aria-label="Progress">
    @for (s of steps(); track s.id; let i = $index) {
      <li [class.done]="s.state === 'done'" [class.current]="s.state === 'current'" [attr.aria-current]="s.state === 'current' ? 'step' : null">
        <span class="dot" aria-hidden="true">
          @if (s.state === 'done') {
            <eb-icon name="check" [size]="12" [stroke]="2.6" />
          } @else {
            {{ i + 1 }}
          }
        </span>
        <span class="label">{{ s.label }}</span>
        @if (s.state === 'done') {
          <span class="eb-visually-hidden">(done)</span>
        }
      </li>
    }
  </ol>`,
  styles: `
    .steps {
      display: flex;
      flex-wrap: wrap;
      gap: var(--eb-space-2) var(--eb-space-5);
      margin: 0 0 var(--eb-space-5);
      padding: 0;
      list-style: none;
      counter-reset: none;
    }
    li {
      display: flex;
      align-items: center;
      gap: var(--eb-space-2);
      color: var(--eb-text-3);
      font-size: var(--eb-fs-sm);
      font-weight: var(--eb-fw-medium);
    }
    li:not(:last-child)::after {
      content: '';
      width: 28px;
      height: 1px;
      margin-left: var(--eb-space-3);
      background: var(--eb-border-strong);
    }
    .dot {
      display: grid;
      place-items: center;
      width: 22px;
      height: 22px;
      border-radius: 50%;
      border: 1px solid var(--eb-border-strong);
      font-size: var(--eb-fs-xs);
    }
    .done {
      color: var(--eb-text-2);
    }
    .done .dot {
      border-color: transparent;
      background: var(--eb-accent-subtle-2);
      color: var(--eb-accent-text);
    }
    .current {
      color: var(--eb-text);
    }
    .current .dot {
      border-color: transparent;
      background: var(--eb-accent);
      color: var(--eb-on-accent);
    }
  `,
})
export class WizardStepsComponent {
  readonly current = input.required<WizardStep>();
  protected readonly steps = computed(() => {
    const index = STEPS.findIndex((s) => s.id === this.current());
    return STEPS.map((s, i) => ({ ...s, state: i < index ? 'done' : i === index ? 'current' : 'todo' }));
  });
}
