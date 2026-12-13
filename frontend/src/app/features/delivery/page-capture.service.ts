import { Injectable, InjectionToken, inject } from '@angular/core';
import { SAVE_FILE } from '@shared/export/save-file';
import { PAPER, Paper, PdfPage, buildPdf, fitText } from './pdf-writer';
import { pageSlices } from './page-layout';

/** The part of html-to-image the export uses (MIT; loaded only when someone exports). */
export interface HtmlToImage {
  toCanvas(node: HTMLElement, options?: Record<string, unknown>): Promise<HTMLCanvasElement>;
}

export const HTML_TO_IMAGE = new InjectionToken<() => Promise<HtmlToImage>>('HTML_TO_IMAGE', {
  providedIn: 'root',
  factory: () => () => import('html-to-image'),
});

/** Opens the browser's print dialog; a token so tests do not print. */
export const PRINT_PAGE = new InjectionToken<() => void>('PRINT_PAGE', {
  providedIn: 'root',
  factory: () => () => window.print(),
});

/** What goes above the snapshot: the title and short lines (export time, filters). */
export interface SnapshotHeader {
  title: string;
  lines: string[];
}

export interface PdfOptions {
  paper?: Paper;
  /** Elements below which a page may break (e.g. the dashboard's tiles), so visuals are not cut in two. */
  breakSelector?: string;
}

/** Browsers refuse larger canvases; snapshots are scaled down to stay below this many pixels per side. */
export const MAX_CANVAS_SIDE = 16000;
const MARGIN = 28;
const FONT = '"Inter Variable", "Segoe UI", Helvetica, Arial, sans-serif';

/**
 * Pictures of what is on screen: PNG and PDF snapshots of an element (a dashboard grid, a report visual) with a
 * header, and printing. Everything happens in the browser from what the user already sees, so it shows exactly their
 * data with their security; nothing is sent to the server. Elements marked `data-export-hide` are left out.
 */
@Injectable({ providedIn: 'root' })
export class PageCaptureService {
  private readonly load = inject(HTML_TO_IMAGE);
  private readonly save = inject(SAVE_FILE);
  private readonly printPage = inject(PRINT_PAGE);

  print(): void {
    this.printPage();
  }

  async png(element: HTMLElement, header: SnapshotHeader, fileName: string): Promise<void> {
    const { canvas } = await this.capture(element);
    const scale = canvas.width / Math.max(1, element.getBoundingClientRect().width || canvas.width);
    const pad = Math.round(24 * scale);
    const titleSize = Math.round(20 * scale);
    const lineSize = Math.round(12 * scale);
    const headerHeight = pad + titleSize + header.lines.length * Math.round(lineSize * 1.5) + pad / 2;
    const out = document.createElement('canvas');
    out.width = canvas.width + pad * 2;
    out.height = canvas.height + headerHeight + pad;
    const ctx = out.getContext('2d')!;
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, out.width, out.height);
    ctx.fillStyle = '#1f1d2b';
    ctx.textBaseline = 'top';
    ctx.font = `600 ${titleSize}px ${FONT}`;
    ctx.fillText(header.title, pad, pad, out.width - pad * 2);
    ctx.fillStyle = '#6b6880';
    ctx.font = `${lineSize}px ${FONT}`;
    header.lines.forEach((line, i) => {
      ctx.fillText(line, pad, pad + titleSize + Math.round(lineSize * 0.6) + i * Math.round(lineSize * 1.5), out.width - pad * 2);
    });
    ctx.drawImage(canvas, pad, headerHeight);
    const blob = await new Promise<Blob>((resolve, reject) =>
      out.toBlob((b) => (b ? resolve(b) : reject(new Error('The image could not be made'))), 'image/png'),
    );
    this.save(blob, fileName);
  }

  async pdf(element: HTMLElement, header: SnapshotHeader, fileName: string, options: PdfOptions = {}): Promise<void> {
    const { canvas, ratio } = await this.capture(element);
    const paper = PAPER[options.paper ?? 'A4'];
    const width = paper.width - MARGIN * 2;
    const titleSize = 15;
    const lineSize = 9;
    const headerHeight = titleSize + 6 + header.lines.length * (lineSize + 3) + 8;
    const available = paper.height - MARGIN * 2 - headerHeight - 14;
    const scale = width / canvas.width; // points per canvas pixel
    const candidates = options.breakSelector ? this.breaks(element, options.breakSelector, ratio) : [];
    const slices = pageSlices(canvas.height, Math.floor(available / scale), candidates);
    const pages: PdfPage[] = slices.map(([start, end], i) => {
      const jpeg = this.jpeg(canvas, start, end);
      const texts: PdfPage['texts'] = [
        { x: MARGIN, y: MARGIN + titleSize, size: titleSize, bold: true, text: fitText(header.title, titleSize, width) },
        ...header.lines.map((text, n) => ({
          x: MARGIN,
          y: MARGIN + titleSize + 6 + (n + 1) * (lineSize + 3),
          size: lineSize,
          text: fitText(text, lineSize, width),
          color: [0.42, 0.41, 0.5] as const,
        })),
        {
          x: MARGIN,
          y: paper.height - MARGIN / 2,
          size: 8,
          text: `${fitText(header.title, 8, width - 120)} - page ${i + 1} of ${slices.length} - EasyBI`,
          color: [0.42, 0.41, 0.5] as const,
        },
      ];
      return {
        width: paper.width,
        height: paper.height,
        texts,
        images: [{ jpeg, pixelWidth: canvas.width, pixelHeight: end - start, x: MARGIN, y: MARGIN + headerHeight, width, height: (end - start) * scale }],
      };
    });
    const bytes = buildPdf(pages, { title: header.title });
    this.save(new Blob([bytes as BlobPart], { type: 'application/pdf' }), fileName);
  }

  private async capture(element: HTMLElement): Promise<{ canvas: HTMLCanvasElement; ratio: number }> {
    const lib = await this.load();
    const rect = element.getBoundingClientRect();
    const side = Math.max(rect.width, rect.height, element.scrollHeight, 1);
    const ratio = Math.max(0.5, Math.min(2, MAX_CANVAS_SIDE / side));
    const background = getComputedStyle(element).backgroundColor;
    const canvas = await lib.toCanvas(element, {
      pixelRatio: ratio,
      backgroundColor: !background || background === 'rgba(0, 0, 0, 0)' || background === 'transparent' ? '#ffffff' : background,
      filter: (node: Node) => !(node instanceof HTMLElement && node.hasAttribute('data-export-hide')),
    });
    return { canvas, ratio };
  }

  /** Tile bottoms in canvas pixels. */
  private breaks(element: HTMLElement, selector: string, ratio: number): number[] {
    const top = element.getBoundingClientRect().top;
    return Array.from(element.querySelectorAll<HTMLElement>(selector)).map((el) => (el.getBoundingClientRect().bottom - top) * ratio);
  }

  /** One page's strip of the snapshot as JPEG bytes. */
  private jpeg(canvas: HTMLCanvasElement, start: number, end: number): Uint8Array {
    const strip = document.createElement('canvas');
    strip.width = canvas.width;
    strip.height = Math.max(1, end - start);
    const ctx = strip.getContext('2d')!;
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, strip.width, strip.height);
    ctx.drawImage(canvas, 0, start, canvas.width, strip.height, 0, 0, canvas.width, strip.height);
    const base64 = strip.toDataURL('image/jpeg', 0.92).split(',')[1] ?? '';
    const binary = atob(base64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
    return bytes;
  }
}
