import { parseInline, parseLegal } from './legal-markdown';

describe('parseLegal', () => {
  const doc = `# PRIVACY NOTICE\r\n**MGH – Family Camp 2027**\r\n\r\n**Effective Date:** 26 December 2026  \r\n**Last Updated:** 23 December 2026\r\n\r\n`
    + `## 1. Introduction\r\n\r\nWe respect <b>your</b> privacy.\r\n\r\n- One.\r\n- Two.\r\n\r\n1. First\r\n2. Second\r\n\r\n### 5.1 Fee\r\n\r\n---\r\n`;

  it("turns the organisers' markdown into headings, paragraphs and lists", () => {
    const blocks = parseLegal(doc);
    expect(blocks.map((b) => b.kind)).toEqual(['h1', 'p', 'p', 'p', 'h2', 'p', 'ul', 'ol', 'h3', 'hr']);
    const h2 = blocks[4] as { id: string; title: string };
    expect(h2.id).toBe('1-introduction');
    expect(h2.title).toBe('1. Introduction');
  });

  it('keeps any HTML in the file as plain text and marks bold runs', () => {
    const p = parseLegal(doc)[5] as { lines: { text: string }[][] };
    expect(p.lines[0][0].text).toBe('We respect <b>your</b> privacy.');
    expect(parseInline('**Effective Date:** 26 Dec')).toEqual([{ text: 'Effective Date:', bold: true }, { text: ' 26 Dec', bold: false }]);
  });
});
