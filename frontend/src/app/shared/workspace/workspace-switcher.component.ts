import { ChangeDetectionStrategy, Component, computed, effect, inject, input, output, untracked } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { WorkspaceView } from '@core/api/models';
import { WorkspaceApi } from '@core/api/workspace-api.service';
import { WorkspaceContext } from './workspace-context.service';

/**
 * Workspace select bound to the remembered workspace (WorkspaceContext). `allowAll` adds "All workspaces".
 * Emits the loaded workspaces so pages can read `myRole`. Falls back to "all" (or the first workspace) when the
 * remembered one is gone.
 */
@Component({
  selector: 'eb-workspace-switcher',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<label class="eb-visually-hidden" [for]="inputId()">Workspace</label>
    <select class="eb-select" [id]="inputId()" [value]="selectValue()" (change)="choose($any($event.target).value)" [disabled]="!list().length">
      @if (allowAll()) {
        <option value="">All workspaces</option>
      }
      @for (ws of list(); track ws.id) {
        <option [value]="ws.id" [selected]="ws.id === context.current()">{{ ws.name }}</option>
      }
    </select>`,
  styles: `
    :host {
      display: inline-block;
      min-width: 200px;
    }
    select {
      width: 100%;
    }
  `,
})
export class WorkspaceSwitcherComponent {
  private readonly api = inject(WorkspaceApi);
  protected readonly context = inject(WorkspaceContext);
  readonly allowAll = input(true);
  readonly inputId = input('eb-workspace-switcher');
  readonly loaded = output<WorkspaceView[]>();

  private readonly workspaces = rxResource({ loader: () => this.api.list() });
  protected readonly list = computed(() => this.workspaces.value() ?? []);
  protected readonly selectValue = computed(() => String(this.context.current() ?? ''));

  constructor() {
    effect(() => {
      const list = this.workspaces.value();
      if (!list) return;
      untracked(() => {
        const current = this.context.current();
        if (current !== null && !list.some((w) => w.id === current)) {
          this.context.set(this.allowAll() ? null : (list[0]?.id ?? null));
        } else if (current === null && !this.allowAll() && list.length) {
          this.context.set(list[0].id);
        }
        this.loaded.emit(list);
      });
    });
  }

  protected choose(value: string): void {
    this.context.set(value ? Number(value) : null);
  }
}
