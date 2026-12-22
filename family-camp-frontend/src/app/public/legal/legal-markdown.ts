/**
 * A tiny parser for the organisers' policy documents (public/legal/*.md). It understands only what those files
 * use: # / ## / ### headings, paragraphs, "- " and "1. " lists, **bold**, "---" rules and trailing-double-space
 * line breaks. The output is plain data rendered by Angular templates, so no HTML from the file is ever inserted.
 */
export interface Inline {
  text: string;
  bold: boolean;
}

export type Block =
  | { kind: 'h1' | 'h3' | 'p'; lines: Inline[][] }
  | { kind: 'h2'; lines: Inline[][]; id: string; title: string }
  | { kind: 'ul' | 'ol'; items: Inline[][] }
  | { kind: 'hr' };

export function parseInline(text: string): Inline[] {
  const out: Inline[] = [];
  const parts = text.split('**');
  parts.forEach((t, i) => {
    if (t) {
      out.push({ text: t, bold: i % 2 === 1 && i < parts.length - 1 });
    }
  });
  return out;
}

export function slug(text: string): string {
  return text.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
}

export function parseLegal(source: string): Block[] {
  const blocks: Block[] = [];
  let para: string[] = [];
  let list: { kind: 'ul' | 'ol'; items: Inline[][] } | null = null;

  const flushPara = () => {
    if (para.length) {
      blocks.push({ kind: 'p', lines: para.map(parseInline) });
      para = [];
    }
  };
  const flushList = () => {
    if (list) {
      blocks.push(list);
      list = null;
    }
  };

  for (const raw of source.replace(/\r\n?/g, '\n').split('\n')) {
    const hardBreak = / {2,}$/.test(raw);
    const line = raw.trim();
    const heading = /^(#{1,3})\s+(.*)$/.exec(line);
    const bullet = /^[-*]\s+(.*)$/.exec(line);
    const numbered = /^\d+\.\s+(.*)$/.exec(line);
    if (!line) {
      flushPara();
      flushList();
    } else if (line === '---') {
      flushPara();
      flushList();
      blocks.push({ kind: 'hr' });
    } else if (heading) {
      flushPara();
      flushList();
      const level = heading[1].length;
      const title = heading[2].replace(/\*\*/g, '');
      if (level === 2) {
        blocks.push({ kind: 'h2', lines: [parseInline(heading[2])], id: slug(title), title });
      } else {
        blocks.push({ kind: level === 1 ? 'h1' : 'h3', lines: [parseInline(heading[2])] });
      }
    } else if (bullet || numbered) {
      flushPara();
      const kind = bullet ? 'ul' : 'ol';
      if (list && list.kind !== kind) {
        flushList();
      }
      list ??= { kind, items: [] };
      list.items.push(parseInline((bullet ?? numbered)![1]));
    } else {
      flushList();
      para.push(line);
      if (hardBreak) {
        flushPara(); // "Effective Date:  " lines stay on their own line
      }
    }
  }
  flushPara();
  flushList();
  return blocks;
}
