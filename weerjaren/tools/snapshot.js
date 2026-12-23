// Saves the full KNMI history of one station to data/<station>.json, which ships inside the app:
// it opens at once on first use, and keeps its history if KNMI ever stops this service.
// Usage: node tools/snapshot.js 344 1956-10-01
const fs = require('fs'), path = require('path'), Y = require('../years.js'), S = require('../sources.js');
const stn = +process.argv[2] || 344, from = process.argv[3] || '1956-10-01', until = Y.iso(Math.floor(Date.now() / Y.DAY) - 1);
(async () => {
  let st = Y.empty();
  for (let y = +from.slice(0, 4); y <= +until.slice(0, 4); y += 10) {
    const a = y === +from.slice(0, 4) ? from : y + '-01-01', b = y + 9 >= +until.slice(0, 4) ? until : (y + 9) + '-12-31';
    const r = await fetch(S.KNMI, {method:'POST', body:new URLSearchParams(S.knmiBody(stn, a, b))});
    if (!r.ok) throw new Error('KNMI status ' + r.status);
    const l = Y.rows(await r.json()); console.log(a, b, l.length, 'days'); st = Y.merge(st, l);
  }
  const f = path.join(__dirname, '..', 'data', stn + '.json');
  fs.writeFileSync(f, JSON.stringify(st)); console.log(f, st.days, 'days from', Y.iso(st.start), 'to', Y.iso(Y.lastDay(st)));
})().catch(e => { console.error(e); process.exit(1); });
