// Small, safe Markdown renderer for Claude's answers and the summary (escapes all HTML first).
'use strict';
window.renderMarkdown = function renderMarkdown(src) {
  const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  const inline = (s) => esc(s)
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<b>$1</b>')
    .replace(/(^|[^*])\*([^*\s][^*]*)\*/g, '$1<i>$2</i>');
  const out = [];
  let list = '', para = [];
  const flushPara = () => { if (para.length) { out.push('<p>' + para.map(inline).join('<br>') + '</p>'); para = []; } };
  const closeList = () => { if (list) { out.push(`</${list}>`); list = ''; } };
  const openList = (kind, start) => { if (list === kind) return; closeList(); out.push(start > 1 ? `<${kind} start="${start}">` : `<${kind}>`); list = kind; };
  for (const raw of String(src || '').split('\n')) {
    const line = raw.replace(/\s+$/, '');
    let m;
    if (!line.trim()) { flushPara(); closeList(); continue; }
    if ((m = /^(#{1,4})\s+(.*)$/.exec(line))) {
      flushPara(); closeList();
      const lv = Math.min(3, m[1].length);
      out.push(`<h${lv}>${inline(m[2])}</h${lv}>`);
    } else if ((m = /^\s*[-*]\s+\[( |x|X)\]\s+(.*)$/.exec(line))) {
      flushPara(); openList('ul');
      out.push(`<li class="task"><input type="checkbox" disabled${m[1] === ' ' ? '' : ' checked'}>${inline(m[2])}</li>`);
    } else if ((m = /^\s*(\d+)[.)]\s+(.*)$/.exec(line))) {
      flushPara(); openList('ol', Number(m[1]));
      out.push(`<li>${inline(m[2])}</li>`);
    } else if ((m = /^\s*[-*]\s+(.*)$/.exec(line))) {
      flushPara(); openList('ul');
      out.push(`<li>${inline(m[1])}</li>`);
    } else {
      closeList(); para.push(line.trim());
    }
  }
  flushPara(); closeList();
  return out.join('');
};
