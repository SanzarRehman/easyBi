import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { ThemeService } from '@core/theme/theme.service';
import { ToastHostComponent } from '@shared/components/toast/toast-host.component';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, ToastHostComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<router-outlet /><eb-toast-host />`,
})
export class AppComponent {
  // Instantiated here so the stored theme is applied before the first screen renders.
  private readonly theme = inject(ThemeService);
}
