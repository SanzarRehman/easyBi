import { PAPER, buildPdf, fitText, pdfString, textWidth } from './pdf-writer';

const decoder = new TextDecoder('latin1');

describe('pdf writer', () => {
  const jpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xd9]);

  it('writes a valid PDF with pages, images, text and a correct cross-reference table', () => {
    const page = (n: number) => ({
      width: PAPER.A4.width,
      height: PAPER.A4.height,
      images: [{ jpeg, pixelWidth: 10, pixelHeight: 5, x: 28, y: 60, width: 786, height: 393 }],
      texts: [{ x: 28, y: 43, size: 15, bold: true, text: `Sales (page ${n})` }, { x: 28, y: 60, size: 9, text: 'Filters: none', color: [0.4, 0.4, 0.5] as const }],
    });
    const bytes = buildPdf([page(1), page(2)], { title: 'Sales' });
    const text = decoder.decode(bytes);
    expect(text.startsWith('%PDF-1.4\n')).toBeTrue();
    expect(text.trimEnd().endsWith('%%EOF')).toBeTrue();
    expect(text).toContain('/Type /Pages /Count 2');
    expect(text).toContain('/Filter /DCTDecode');
    expect(text).toContain('(Sales \\(page 1\\)) Tj');
    expect(text).toContain('/F2 15 Tf');
    expect(text).toContain('/Title (Sales)');
    // Every offset in the xref table points at "<n> 0 obj".
    const xrefAt = Number(/startxref\n(\d+)/.exec(text)![1]);
    expect(text.slice(xrefAt, xrefAt + 4)).toBe('xref');
    const entries = text.slice(xrefAt).split('\n').slice(3).filter((l) => / n $/.test(l));
    entries.forEach((line, i) => {
      const offset = Number(line.slice(0, 10));
      expect(text.slice(offset, offset + `${i + 1} 0 obj`.length)).toBe(`${i + 1} 0 obj`);
    });
    expect(entries.length).toBe(5 + 2 * 3);
  });

  it('writes text pages without images', () => {
    const text = decoder.decode(buildPdf([{ width: 100, height: 100, images: [], texts: [] }]));
    expect(text).not.toContain('/XObject');
    expect(text).toContain('/Title (EasyBI export)');
  });

  it('escapes and maps text for the standard font', () => {
    expect(pdfString('a (b) \\ c')).toBe('a \\(b\\) \\\\ c');
    expect(pdfString('“Q” – ‘x’…')).toBe('"Q" - \'x\'...');
    expect(pdfString('café')).toBe('caf\\351');
    expect(pdfString('数据\tx')).toBe('?? x');
  });

  it('fits text into a width', () => {
    expect(textWidth('abcd', 10)).toBe(20);
    expect(fitText('short', 10, 100)).toBe('short');
    expect(fitText('a much longer title than fits', 10, 50)).toBe('a much...');
  });
});
