import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { ToastService } from './toast.service';

describe('ToastService', () => {
  let service: ToastService;

  beforeEach(() => {
    service = TestBed.inject(ToastService);
  });

  afterEach(() => service.clear());

  it('shows toasts of each kind', () => {
    service.success('Saved');
    service.info('FYI');
    service.warning('Careful');
    service.error('Broken', 'Title');
    expect(service.toasts().map((t) => t.kind)).toEqual(['success', 'info', 'warning', 'danger']);
    expect(service.toasts()[3].title).toBe('Title');
  });

  it('does not stack the same message twice', () => {
    const a = service.error('Same');
    const b = service.error('Same');
    expect(a).toBe(b);
    expect(service.toasts().length).toBe(1);
  });

  it('keeps at most five toasts', () => {
    for (let i = 0; i < 8; i++) service.info(`m${i}`);
    expect(service.toasts().length).toBe(5);
    expect(service.toasts()[4].message).toBe('m7');
  });

  it('dismisses after the duration, or on demand', fakeAsync(() => {
    service.show('info', 'auto', undefined, 1000);
    const manual = service.show('info', 'manual', undefined, 0);
    tick(999);
    expect(service.toasts().length).toBe(2);
    tick(1);
    expect(service.toasts().map((t) => t.message)).toEqual(['manual']);
    service.dismiss(manual);
    expect(service.toasts()).toEqual([]);
  }));
});
