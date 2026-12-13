import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { ToastService } from '@core/notify/toast.service';
import { ToastHostComponent } from './toast-host.component';

describe('ToastHostComponent', () => {
  function render() {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(ToastHostComponent);
    fixture.detectChanges();
    return { fixture, el: fixture.nativeElement as HTMLElement, toasts: TestBed.inject(ToastService) };
  }

  it('shows a toast with its title, and an in-app link that dismisses it when followed', () => {
    const { fixture, el, toasts } = render();
    toasts.show('success', 'Dashboard "CFO" is ready.', 'Built with AI', 0, { label: 'Open dashboard', url: '/dashboards/23' });
    toasts.show('info', 'Plain note');
    fixture.detectChanges();
    const items = el.querySelectorAll('.toast');
    expect(items.length).toBe(2);
    expect(items[0].getAttribute('role')).toBe('status');
    expect(items[0].textContent).toContain('Built with AI');
    const link = items[0].querySelector('a')!;
    expect(link.getAttribute('href')).toBe('/dashboards/23');
    expect(items[1].querySelector('a')).toBeNull();
    link.click();
    fixture.detectChanges();
    expect(el.querySelectorAll('.toast').length).toBe(1);
  });

  it('passes the link query parameters and announces errors as alerts', () => {
    const { fixture, el, toasts } = render();
    toasts.show('danger', 'Failed', undefined, 0, { label: 'Review the build', url: '/dashboards/ai', queryParams: { build: 4 } });
    fixture.detectChanges();
    expect(el.querySelector('.toast')!.getAttribute('role')).toBe('alert');
    expect(el.querySelector('a')!.getAttribute('href')).toBe('/dashboards/ai?build=4');
    (el.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(el.querySelector('.toast')).toBeNull();
  });
});
