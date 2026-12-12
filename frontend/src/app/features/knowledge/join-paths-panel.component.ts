import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { KnowledgeApi } from '@core/api/knowledge-api.service';
import { JoinAmbiguity, JoinPreference, PathOption } from '@core/api/knowledge-models';
import { ToastService } from '@core/notify/toast.service';
import { IconComponent } from '@shared/components/icon/icon.component';
import { ErrorStateComponent } from '@shared/components/states/error-state.component';
import { AgoPipe } from '@shared/pipes/format.pipes';
import { forkJoin } from 'rxjs';

/**
 * Where tables join in several equally short verified ways, Ask asks the user which one. Stewards see those
 * questions (and what users picked) and choose the path Ask should use from then on; they can drop it again.
 */
@Component({
  selector: 'eb-join-paths-panel',
  imports: [IconComponent, ErrorStateComponent, AgoPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './join-paths-panel.component.html',
  styleUrl: './join-paths-panel.component.scss',
})
export class JoinPathsPanelComponent {
  private readonly api = inject(KnowledgeApi);
  private readonly toast = inject(ToastService);

  readonly schemaId = input<number | null>(null);

  protected readonly busy = signal<string | null>(null);
  protected readonly data = rxResource({
    request: () => this.schemaId(),
    loader: ({ request }) => forkJoin({ asked: this.api.joinAmbiguities(request), preferences: this.api.joinPreferences(request) }),
  });
  protected readonly asked = computed(() => this.data.value()?.asked ?? []);
  protected readonly preferences = computed(() => this.data.value()?.preferences ?? []);

  protected prefer(a: JoinAmbiguity, index: number): void {
    const option = a.options[index];
    this.busy.set(`${a.fromTableId}-${a.toTableId}`);
    this.api.prefer(option.relationshipIds).subscribe({
      next: () => {
        this.busy.set(null);
        this.toast.success(`Ask now joins ${a.fromTable} and ${a.toTable} this way without asking.`);
        this.data.reload();
      },
      error: () => this.busy.set(null),
    });
  }

  protected remove(p: JoinPreference): void {
    this.busy.set(`p${p.id}`);
    this.api.removePreference(p.id).subscribe({
      next: () => {
        this.busy.set(null);
        this.toast.success(`Ask will ask again how to join ${p.tableAName} and ${p.tableBName}.`);
        this.data.reload();
      },
      error: () => this.busy.set(null),
    });
  }

  protected picks(a: JoinAmbiguity, index: number): string {
    const n = a.chosen[index] ?? 0;
    return n === 0 ? 'not picked yet' : `picked ${n} ${n === 1 ? 'time' : 'times'}`;
  }

  protected trackOption(_: number, o: PathOption): string {
    return o.relationshipIds.join('-');
  }
}
