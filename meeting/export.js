// Turns a saved meeting into Markdown or a Word document.
'use strict';
const { Document, Packer, Paragraph, TextRun, HeadingLevel } = require('docx');

function speakerName(m, sp) {
  if (!sp) return 'Unknown';
  if (m.speakers && m.speakers[sp]) return m.speakers[sp];
  const n = /(\d+)$/.exec(sp);
  return n ? `Speaker ${Number(n[1]) + 1}` : sp;
}
// Several speaker labels can carry the same name (labels start again after a pause): one person.
function samePerson(m, a, b) {
  const n = m.speakers || {};
  return a === b || (!!n[a] && n[a] === n[b]);
}
function mmss(ms) {
  const s = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(s / 3600), mm = Math.floor((s % 3600) / 60), ss = s % 60;
  const p = (x) => String(x).padStart(2, '0');
  return h ? `${h}:${p(mm)}:${p(ss)}` : `${p(mm)}:${p(ss)}`;
}
// Consecutive segments of one speaker become one paragraph.
function transcriptBlocks(m) {
  const out = [];
  for (const s of m.segments || []) {
    const last = out[out.length - 1];
    if (last && samePerson(m, last.sp, s.sp)) last.text += ' ' + s.text;
    else out.push({ sp: s.sp, t: s.t, text: s.text });
  }
  return out;
}
function transcriptText(m) {
  return transcriptBlocks(m).map((b) => `[${mmss(b.t)}] ${speakerName(m, b.sp)}: ${b.text}`).join('\n');
}
function header(m) {
  const d = m.started ? new Date(m.started) : null;
  const date = d ? d.toLocaleString('en-GB', { dateStyle: 'long', timeStyle: 'short' }) : '';
  const dur = m.durationSec ? `${Math.max(1, Math.round(m.durationSec / 60))} min` : "";
  const people = [...new Set((m.segments || []).map((s) => speakerName(m, s.sp)))].join(', ');
  return { date, dur, people };
}
function summaryBody(m) {
  // The summary starts with its own "# title" line; the export uses the meeting title instead.
  return (m.summary || '').replace(/^\s*#\s+[^\n]*\n/, '').trim();
}

function exportMarkdown(m) {
  const h = header(m);
  const parts = [`# ${m.title || 'Meeting'}`, '', [h.date, h.dur, h.people && `Speakers: ${h.people}`].filter(Boolean).join(' · '), ''];
  if (m.notes) parts.push('## Notes / agenda', '', m.notes.trim(), '');
  if (m.summary) parts.push(summaryBody(m), '');
  if ((m.chat || []).length) {
    parts.push('## Questions asked during the meeting', '');
    for (const c of m.chat) parts.push(`**Q:** ${c.q}`, '', c.a, '');
  }
  parts.push('## Transcript', '');
  for (const b of transcriptBlocks(m)) parts.push(`**[${mmss(b.t)}] ${speakerName(m, b.sp)}:** ${b.text}`, '');
  return parts.join('\n');
}

// Minimal Markdown to Word: headings, bullets, checkboxes, **bold**.
function runs(text) {
  const out = [];
  const re = /\*\*([^*]+)\*\*/g;
  let i = 0, x;
  while ((x = re.exec(text))) {
    if (x.index > i) out.push(new TextRun(text.slice(i, x.index)));
    out.push(new TextRun({ text: x[1], bold: true }));
    i = x.index + x[0].length;
  }
  if (i < text.length) out.push(new TextRun(text.slice(i)));
  return out;
}
function mdToParagraphs(md) {
  const out = [];
  for (const raw of md.split('\n')) {
    const line = raw.trimEnd();
    if (!line.trim()) continue;
    let x;
    if ((x = /^(#{1,4})\s+(.*)$/.exec(line))) {
      const lv = [HeadingLevel.HEADING_1, HeadingLevel.HEADING_2, HeadingLevel.HEADING_3, HeadingLevel.HEADING_4][x[1].length - 1];
      out.push(new Paragraph({ heading: lv, children: runs(x[2]) }));
    } else if ((x = /^(\s*)[-*]\s+\[( |x|X)\]\s+(.*)$/.exec(line))) {
      out.push(new Paragraph({ bullet: { level: Math.min(3, Math.floor(x[1].length / 2)) }, children: [new TextRun(x[2] === ' ' ? '☐ ' : '☑ '), ...runs(x[3])] }));
    } else if ((x = /^(\s*)[-*]\s+(.*)$/.exec(line))) {
      out.push(new Paragraph({ bullet: { level: Math.min(3, Math.floor(x[1].length / 2)) }, children: runs(x[2]) }));
    } else if ((x = /^\s*\d+[.)]\s+(.*)$/.exec(line))) {
      out.push(new Paragraph({ numbering: undefined, children: runs(line.trim()) }));
    } else {
      out.push(new Paragraph({ children: runs(line) }));
    }
  }
  return out;
}

async function exportDocx(m) {
  const h = header(m);
  const ch = [
    new Paragraph({ heading: HeadingLevel.TITLE, children: [new TextRun(m.title || 'Meeting')] }),
    new Paragraph({ children: [new TextRun({ text: [h.date, h.dur, h.people && `Speakers: ${h.people}`].filter(Boolean).join(' · '), color: '666666' })] }),
  ];
  if (m.notes) ch.push(new Paragraph({ heading: HeadingLevel.HEADING_2, text: 'Notes / agenda' }), ...mdToParagraphs(m.notes));
  if (m.summary) ch.push(...mdToParagraphs(summaryBody(m)));
  if ((m.chat || []).length) {
    ch.push(new Paragraph({ heading: HeadingLevel.HEADING_2, text: 'Questions asked during the meeting' }));
    for (const c of m.chat) {
      ch.push(new Paragraph({ children: [new TextRun({ text: 'Q: ', bold: true }), new TextRun(c.q)] }));
      ch.push(...mdToParagraphs(c.a));
    }
  }
  ch.push(new Paragraph({ heading: HeadingLevel.HEADING_2, text: 'Transcript' }));
  for (const b of transcriptBlocks(m)) {
    ch.push(new Paragraph({ spacing: { after: 120 }, children: [
      new TextRun({ text: `[${mmss(b.t)}] ${speakerName(m, b.sp)}: `, bold: true }), new TextRun(b.text)] }));
  }
  const doc = new Document({ creator: 'AI Meeting assist', title: m.title || 'Meeting', sections: [{ children: ch }] });
  return Packer.toBuffer(doc);
}

// A Markdown text on its own (the list of all action points) as a Word document.
async function exportMarkdownDocx(md, title) {
  const doc = new Document({ creator: 'AI Meeting assist', title, sections: [{ children: mdToParagraphs(md) }] });
  return Packer.toBuffer(doc);
}

module.exports = { exportDocx, exportMarkdown, exportMarkdownDocx, transcriptText, speakerName, mmss };
