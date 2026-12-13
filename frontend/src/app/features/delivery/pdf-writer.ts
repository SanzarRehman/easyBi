/**
 * A minimal PDF writer for page snapshots: each page holds JPEG images (DCTDecode, so the browser's own JPEG
 * encoder does the compression) and lines of Helvetica text. Enough for "Export to PDF" of a dashboard without a
 * PDF library. Coordinates are in points from the top-left corner (converted to PDF's bottom-left).
 */

export interface PdfImage {
  /** JPEG file bytes. */
  jpeg: Uint8Array;
  /** Pixel size of the JPEG. */
  pixelWidth: number;
  pixelHeight: number;
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface PdfText {
  x: number;
  /** Baseline, from the top. */
  y: number;
  size: number;
  text: string;
  bold?: boolean;
  /** RGB 0–1; default near-black. */
  color?: readonly [number, number, number];
}

export interface PdfPage {
  width: number;
  height: number;
  images: PdfImage[];
  texts: PdfText[];
}

export interface PdfInfo {
  title?: string;
}

/** Page sizes in points, landscape. */
export const PAPER = {
  A4: { width: 842, height: 595 },
  LETTER: { width: 792, height: 612 },
} as const;
export type Paper = keyof typeof PAPER;

const encoder = new TextEncoder();

/**
 * Text for the standard Helvetica font (WinAnsi): Latin-1 kept, typographic quotes and dashes mapped, anything
 * else becomes "?", and the PDF string delimiters escaped.
 */
export function pdfString(text: string): string {
  const mapped = text
    .replace(/[‘’]/g, "'")
    .replace(/[“”]/g, '"')
    .replace(/[–—]/g, '-')
    .replace(/…/g, '...')
    .replace(/ /g, ' ');
  let out = '';
  for (const ch of mapped) {
    const code = ch.codePointAt(0)!;
    if (code === 0x5c || code === 0x28 || code === 0x29) out += '\\' + ch;
    else if (code < 0x20) out += ' ';
    else if (code <= 0xff) out += code < 0x7f ? ch : '\\' + code.toString(8).padStart(3, '0');
    else out += '?';
  }
  return out;
}

function num(n: number): string {
  return Number.isInteger(n) ? String(n) : n.toFixed(2);
}

/** Builds the PDF file. */
export function buildPdf(pages: readonly PdfPage[], info: PdfInfo = {}): Uint8Array {
  const chunks: Uint8Array[] = [];
  const offsets: number[] = [];
  let length = 0;
  const push = (data: string | Uint8Array) => {
    const bytes = typeof data === 'string' ? encoder.encode(data) : data;
    chunks.push(bytes);
    length += bytes.length;
  };
  // Object numbers: 1 catalog, 2 pages, 3 Helvetica, 4 Helvetica-Bold, 5 info, then per page: page, content, images.
  let next = 6;
  const plan = pages.map((page) => {
    const pageId = next++;
    const contentId = next++;
    const imageIds = page.images.map(() => next++);
    return { page, pageId, contentId, imageIds };
  });
  const object = (id: number, body: string | (string | Uint8Array)[]) => {
    offsets[id] = length;
    push(`${id} 0 obj\n`);
    for (const part of Array.isArray(body) ? body : [body]) push(part);
    push('\nendobj\n');
  };

  push('%PDF-1.4\n');
  push(new Uint8Array([0x25, 0xe2, 0xe3, 0xcf, 0xd3, 0x0a])); // binary marker comment
  object(1, '<< /Type /Catalog /Pages 2 0 R >>');
  object(2, `<< /Type /Pages /Count ${plan.length} /Kids [${plan.map((p) => `${p.pageId} 0 R`).join(' ')}] >>`);
  object(3, '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>');
  object(4, '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>');
  object(5, `<< /Producer (EasyBI) /Title (${pdfString(info.title ?? 'EasyBI export')}) >>`);

  for (const { page, pageId, contentId, imageIds } of plan) {
    const xObjects = imageIds.map((id, i) => `/Im${i} ${id} 0 R`).join(' ');
    object(
      pageId,
      `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${num(page.width)} ${num(page.height)}] ` +
        `/Resources << /Font << /F1 3 0 R /F2 4 0 R >>${xObjects ? ` /XObject << ${xObjects} >>` : ''} >> /Contents ${contentId} 0 R >>`,
    );
    const ops: string[] = [];
    page.images.forEach((img, i) => {
      ops.push(`q ${num(img.width)} 0 0 ${num(img.height)} ${num(img.x)} ${num(page.height - img.y - img.height)} cm /Im${i} Do Q`);
    });
    for (const t of page.texts) {
      const [r, g, b] = t.color ?? [0.12, 0.11, 0.17];
      ops.push(`BT /${t.bold ? 'F2' : 'F1'} ${num(t.size)} Tf ${num(r)} ${num(g)} ${num(b)} rg ${num(t.x)} ${num(page.height - t.y)} Td (${pdfString(t.text)}) Tj ET`);
    }
    const stream = encoder.encode(ops.join('\n'));
    object(contentId, [`<< /Length ${stream.length} >>\nstream\n`, stream, '\nendstream']);
    page.images.forEach((img, i) => {
      object(imageIds[i], [
        `<< /Type /XObject /Subtype /Image /Width ${img.pixelWidth} /Height ${img.pixelHeight} /ColorSpace /DeviceRGB ` +
          `/BitsPerComponent 8 /Filter /DCTDecode /Length ${img.jpeg.length} >>\nstream\n`,
        img.jpeg,
        '\nendstream',
      ]);
    });
  }

  const xref = length;
  const count = next;
  let table = `xref\n0 ${count}\n0000000000 65535 f \n`;
  for (let id = 1; id < count; id++) table += `${String(offsets[id]).padStart(10, '0')} 00000 n \n`;
  push(table);
  push(`trailer\n<< /Size ${count} /Root 1 0 R /Info 5 0 R >>\nstartxref\n${xref}\n%%EOF\n`);

  const out = new Uint8Array(length);
  let at = 0;
  for (const c of chunks) {
    out.set(c, at);
    at += c.length;
  }
  return out;
}

/** Text width in points, roughly (Helvetica averages about half the font size per character). */
export function textWidth(text: string, size: number): number {
  return text.length * size * 0.5;
}

/** Cuts text to fit `width` points, with an ellipsis. */
export function fitText(text: string, size: number, width: number): string {
  const max = Math.max(1, Math.floor(width / (size * 0.5)));
  return text.length <= max ? text : text.slice(0, Math.max(0, max - 3)).trimEnd() + '...';
}
