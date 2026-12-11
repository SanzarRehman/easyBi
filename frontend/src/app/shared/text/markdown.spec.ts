import { escapeHtml, renderMarkdown } from './markdown';

describe('renderMarkdown (safe subset)', () => {
  it('renders nothing for empty input', () => {
    expect(renderMarkdown(null)).toBe('');
    expect(renderMarkdown('')).toBe('');
  });

  it('renders headings, paragraphs and inline formatting', () => {
    expect(renderMarkdown('# Title')).toBe('<h3>Title</h3>');
    expect(renderMarkdown('### Small')).toBe('<h5>Small</h5>');
    expect(renderMarkdown('Hello **bold** and *it* and `x*y*`')).toBe('<p>Hello <strong>bold</strong> and <em>it</em> and <code>x*y*</code></p>');
    expect(renderMarkdown('one\ntwo\n\nthree')).toBe('<p>one<br>two</p><p>three</p>');
  });

  it('renders lists, quotes and rules', () => {
    expect(renderMarkdown('- a\n- b')).toBe('<ul><li>a</li><li>b</li></ul>');
    expect(renderMarkdown('1. a\n2. b')).toBe('<ol><li>a</li><li>b</li></ol>');
    expect(renderMarkdown('> note')).toBe('<blockquote>note</blockquote>');
    expect(renderMarkdown('a\n\n---')).toBe('<p>a</p><hr>');
  });

  it('escapes raw HTML', () => {
    const html = renderMarkdown('<script>alert(1)</script> <img src=x onerror=alert(1)>');
    expect(html).not.toContain('<script');
    expect(html).not.toContain('<img');
    expect(html).toContain('&lt;script&gt;');
  });

  it('allows only safe link targets', () => {
    expect(renderMarkdown('[docs](https://example.com/a?b=1&c=2)')).toBe(
      '<p><a href="https://example.com/a?b=1&amp;c=2" target="_blank" rel="noopener noreferrer">docs</a></p>',
    );
    expect(renderMarkdown('[home](/reports/1)')).toContain('href="/reports/1"');
    expect(renderMarkdown('[x](javascript:alert(1))')).not.toContain('href');
    expect(renderMarkdown('[x](//evil.example)')).not.toContain('href');
    expect(renderMarkdown('[x](https://a" onclick="b)')).not.toContain('onclick="');
  });

  it('escapes all special characters', () => {
    expect(escapeHtml(`&<>"'`)).toBe('&amp;&lt;&gt;&quot;&#39;');
  });
});
