import { TestBed } from '@angular/core/testing';
import { SAVE_FILE } from '@shared/export/save-file';
import { HTML_TO_IMAGE, PRINT_PAGE, PageCaptureService } from './page-capture.service';

describe('PageCaptureService', () => {
  let saved: { blob: Blob; name: string }[];
  let printed: jasmine.Spy;
  let toCanvas: jasmine.Spy;
  let host: HTMLElement;

  function canvas(width: number, height: number): HTMLCanvasElement {
    const c = document.createElement('canvas');
    c.width = width;
    c.height = height;
    const ctx = c.getContext('2d')!;
    ctx.fillStyle = '#6d28d9';
    ctx.fillRect(0, 0, width, height);
    return c;
  }

  beforeEach(() => {
    saved = [];
    printed = jasmine.createSpy('print');
    toCanvas = jasmine.createSpy('toCanvas').and.callFake(async () => canvas(400, 1800));
    TestBed.configureTestingModule({
      providers: [
        { provide: SAVE_FILE, useValue: (blob: Blob, name: string) => saved.push({ blob, name }) },
        { provide: PRINT_PAGE, useValue: printed },
        { provide: HTML_TO_IMAGE, useValue: async () => ({ toCanvas }) },
      ],
    });
    host = document.createElement('div');
    host.style.width = '200px';
    host.innerHTML = '<div class="cell" style="height:300px"></div><div class="cell" style="height:300px" data-export-hide></div><div class="cell" style="height:300px"></div>';
    document.body.appendChild(host);
  });

  afterEach(() => host.remove());

  it('prints through the browser', () => {
    TestBed.inject(PageCaptureService).print();
    expect(printed).toHaveBeenCalled();
  });

  it('saves a PNG with a header above the snapshot', async () => {
    await TestBed.inject(PageCaptureService).png(host, { title: 'Sales', lines: ['Exported now', 'No filters'] }, 'sales.png');
    expect(saved.length).toBe(1);
    expect(saved[0].name).toBe('sales.png');
    expect(saved[0].blob.type).toBe('image/png');
    const options = toCanvas.calls.mostRecent().args[1];
    expect(options.pixelRatio).toBeGreaterThan(0);
    expect(options.backgroundColor).toBe('#ffffff');
    const hidden = host.querySelector('[data-export-hide]')!;
    expect(options.filter(hidden)).toBeFalse();
    expect(options.filter(host.firstElementChild)).toBeTrue();
    expect(options.filter(document.createTextNode('x'))).toBeTrue();
  });

  it('saves a multi-page PDF that breaks below tiles', async () => {
    await TestBed.inject(PageCaptureService).pdf(host, { title: 'Sales', lines: ['Exported now'] }, 'sales.pdf', { paper: 'LETTER', breakSelector: '.cell' });
    expect(saved[0].name).toBe('sales.pdf');
    expect(saved[0].blob.type).toBe('application/pdf');
    const text = new TextDecoder('latin1').decode(new Uint8Array(await saved[0].blob.arrayBuffer()));
    expect(text.startsWith('%PDF-1.4')).toBeTrue();
    const pages = Number(/\/Count (\d+)/.exec(text)![1]);
    expect(pages).toBeGreaterThan(1);
    expect(text).toContain('/MediaBox [0 0 792 612]');
    expect(text).toContain(`page 1 of ${pages}`);
  });

  it('uses A4 by default and the element background when it has one', async () => {
    host.style.background = 'rgb(10, 20, 30)';
    toCanvas.and.callFake(async () => canvas(400, 100));
    await TestBed.inject(PageCaptureService).pdf(host, { title: 'One page', lines: [] }, 'one.pdf');
    const text = new TextDecoder('latin1').decode(new Uint8Array(await saved[0].blob.arrayBuffer()));
    expect(text).toContain('/Count 1');
    expect(text).toContain('/MediaBox [0 0 842 595]');
    expect(toCanvas.calls.mostRecent().args[1].backgroundColor).toBe('rgb(10, 20, 30)');
  });
});

describe('PageCaptureService defaults', () => {
  it('loads html-to-image only when asked, and prints with the browser', async () => {
    const load = TestBed.inject(HTML_TO_IMAGE);
    const lib = await load();
    expect(typeof lib.toCanvas).toBe('function');
    const print = spyOn(window, 'print');
    TestBed.inject(PRINT_PAGE)();
    expect(print).toHaveBeenCalled();
  });
});
