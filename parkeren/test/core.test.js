// node test/core.test.js [tariffs.json]   With a file: also checks the real register against prices the towns publish.
const C = require('../core.js'), fs = require('fs'), assert = require('assert');
let n = 0; const is = (what, a, b) => { n++; assert.deepStrictEqual(a, b, what); };
const at = (d, t) => Date.parse(d + 'T' + t + 'Z') / 6e4, clock = m => new Date(m * 6e4).toISOString().slice(0, 16);
const F = 99999999, MF = 31, ALL = 127, square = (la, lo, d) => [[[la, lo], [la, lo + d], [la + d, lo + d], [la + d, lo], [la, lo]]];
const enc = ring => { let o = '', py = 0, px = 0; const put = v => { v = v < 0 ? ~(v << 1) : v << 1; while (v >= 32) { o += String.fromCharCode((32 | v & 31) + 63); v >>= 5; } o += String.fromCharCode(v + 63); }; for (const [a, b] of ring) { const y = Math.round(a * 1e5), x = Math.round(b * 1e5); put(y - py); put(x - px); py = y; px = x; } return o; };
const poly = (...a) => [square(...a).map(enc)];
const make = () => C.open({towns:{1:{n:'Town', paid:3, drawn:3, days:{20261225:'FEESTDAG', 20261226:6, 20270101:'OTHER'}}},
  fares:[[[20200101, 20270101, [[0, 999999, .05, 1]]], [20270101, F, [[0, 999999, .06, 1]]]], [[0, F, [[0, 60, .2, 60], [60, 120, .00333333, 1], [120, 999999, .05166667, 1]]]], [[0, F, [[0, 999999, 25, 1440]]]], [[0, F, [[0, 999999, 0, 1]]]], [[0, F, [[0, 999999, .02, 1]]]]],
  rules:[{t:[[MF, 540, 1170, 0, 0, 0, F], [32, 540, 1440, 0, 120, 0, F], [64, 0, 120, 0, 120, 0, F], ['FEESTDAG', 600, 660, 0, 0, 0, F]]}, {t:[[MF, 540, 1170, 1, 0, 0, F]]}, {a:1, t:[[ALL, 0, 1440, 2, 0, 0, F]]}, {t:[[ALL, 0, 1440, 3, 0, 0, F]]}, {t:[[ALL, 0, 1440, -1, 0, 0, F]]}, {t:[[ALL, 0, 1440, 4, 0, 0, F]]}],
  areas:[{m:'1', id:'big', n:'Big', r:[[0, 0, F]], p:poly(52, 4, .02)}, {m:'1', id:'small', n:'Small', r:[[1, 0, F], [2, 0, F]], p:poly(52.005, 4.005, .002)}, {m:'1', id:'permit', n:'Permit', k:'permit', p:poly(52, 4, .03)}, {m:'1', id:'later', n:'Later', f:20270101, r:[[0, 0, F]], p:poly(52.005, 4.005, .001)}, {m:'1', id:'none', n:'None', p:poly(53, 5, .01)}, {m:'1', id:'x', n:'X', r:[[4, 0, F]], p:poly(53, 6, .01)}],
  spots:[{m:'1', id:'g', n:'Old', k:'garage', at:[52.004, 4.004], r:[[5, 0, F]], s:20150101}, {m:'1', id:'h', n:'New', k:'garage', at:[52.0041, 4.004], r:[[5, 0, F]], s:20260101}]});
const D = make(), [big, small, , , none, x] = D.areas;

// clock and shapes
is('winter time', clock(C.wall(Date.parse('2026-12-26T12:00Z'))), '2026-12-26T13:00'); is('summer time', clock(C.wall(Date.parse('2026-07-01T22:30Z'))), '2026-07-02T00:30');
is('a Saturday', C.weekday(at('2026-12-26', '00:00') / 1440), 5);
is('smallest area counts', C.areaAt(D, 52.0055, 4.0055, at('2026-12-28', '12:00')).id, 'small'); is('an area of next year appears on its day', C.areaAt(D, 52.0055, 4.0055, at('2027-01-04', '12:00')).id, 'later');
is('a price goes before a permit', C.areaAt(D, 52.001, 4.001, at('2026-12-28', '12:00')).id, 'big'); is('permit only', C.areaAt(D, 52.025, 4.025, at('2026-12-28', '12:00')).id, 'permit'); is('nothing', C.areaAt(D, 51, 4, at('2026-12-28', '12:00')), null);
// money
is('per minute', C.price([[0, 9e5, .05166667, 1]], 60), 3.1); is('one amount for a whole day', C.hourly([[0, 9e5, 20, 720]]).kind, 'day'); is('per started step', C.price([[0, 9e5, .5, 20]], 61), 2);
is('rising price of Den Haag', [20, 30, 40, 50, 60, 70, 80, 90].map(m => C.price([[0, 20, .35, 1], [20, 30, .3, 1], [30, 40, .4, 1], [40, 50, .5, 1], [50, 60, .6, 1], [60, 70, .7, 1], [70, 80, .8, 1], [80, 999999, 1, 1]], m)), [7, 10, 14, 19, 25, 32, 40, 50]);
// a Monday
let s = C.status(D, big, at('2026-12-28', '18:30'));
is('paid', [s.state, s.hour, s.kind, clock(s.until), s.cost], ['paid', 3, 'hour', '2026-12-28T19:30', [3, 3, 3]]);
s = C.status(D, big, at('2026-12-28', '08:30')); is('free first', [s.state, clock(s.from), s.next.hour, s.cost], ['free', '2026-12-28T09:00', 3, [1.5, 4.5, 10.5]]);
s = C.status(D, big, at('2026-12-31', '20:00')); is('next price after New Year is the new one', [s.state, clock(s.from), s.next.hour], ['free', '2027-01-01T09:00', 3.6]);
s = C.status(D, big, at('2026-12-19', '23:00')); is('past midnight, with a longest stay', [s.state, clock(s.until), s.max, s.cost], ['paid', '2026-12-20T02:00', 120, [3, 6, undefined]]);
s = C.status(D, small, at('2026-12-28', '10:00')); is('cheap first hours', [s.hour, s.kind, s.cost, s.ticket.price], [.2, 'first', [.2, .4, 6.6], 25]);
is('a long stay', C.cost(D, small, at('2026-12-28', '09:00'), 480), 19); is('never more than a day ticket', C.cost(D, small, at('2026-12-28', '09:00'), 1440), 25);
// special days
s = C.status(D, big, at('2026-12-25', '10:30')); is('holiday with its own hours', [s.state, clock(s.until), s.holiday], ['paid', '2026-12-25T11:00', false]);
s = C.status(D, big, at('2026-12-26', '12:00')); is('holiday that counts as a Sunday', [s.state, s.holiday], ['free', false]);
s = C.status(D, big, at('2027-01-01', '12:00')); is('holiday without hours is flagged', [s.state, s.holiday], ['paid', true]);
// not known is never free
is('no price', C.status(D, none, at('2026-12-28', '12:00')).state, 'unsure'); is('price missing', C.status(D, x, at('2026-12-28', '12:00')).state, 'unsure'); is('no cost either', C.cost(D, x, at('2026-12-28', '12:00'), 60), null);
// garages and what is cheaper
const now = at('2026-12-28', '10:00'), old = C.garage(D, D.spots[0], now), fresh = C.garage(D, D.spots[1], now);
is('an old price is not trusted', [old.known, old.hour, old.since], [false, 1.2, 20150101]); is('a new one is', [fresh.known, fresh.cost(2)], [true, 2.4]);
const c = C.cheaper(D, [52.0035, 4.004], big, now); is('nearest cheaper first, then cheaper still, never an old price', c.map(f => [(f.spot || f.area).id, f.cost]), [['h', 2.4], ['small', .4]]); is('nothing cheaper than free', C.cheaper(D, [52.0035, 4.004], big, at('2026-12-28', '20:00')), []);
const two = C.garage(D, {own:{fare:[[0, 120, 0, 120], [120, 999999, 2, 30]], day:25, note:'x', on:'2026-12-20', by:'y'}}, now); is('first hours free is not free', [two.known, two.hour, two.later, two.note, two.cost(2), two.cost(4), two.cost(24)], [true, 0, true, 'x', 0, 8, 25]);
// Q-Park's website: ranges, days, hours and a heading that belongs to its lines
const qp = (...l) => ({live:{...C.qpark([{GroupName:'Regulier tarief', Tariffs:l.map(([Name, FormattedPrice]) => ({Name, FormattedPrice}))}]), at:1}}), mon10 = at('2026-12-28', '10:00'), sat10 = at('2027-01-02', '10:00');
let q = C.garage(D, qp(['Per 15 minuten of een gedeelte hiervan', '€ 0,90 - € 2,40'], ['Maximaal dagtarief', '€ 40,00']), mon10); is('Q-Park range', [q.known, q.hour, q.low, q.day, q.cost(4), q.cost(9)], [true, 9.6, 3.6, 40, 38.4, 40]);
const byDay = qp(['Maandag t/m woensdag, per 30 minuten of een gedeelte hiervan', '€ 1,50'], ['Donderdag, vrijdag & zondag, per 20 minuten of een gedeelte hiervan', '€ 1,50'], ['Zaterdag\r\n(per 15 minuten of een gedeelte hiervan)', '€ 1,50'], ['Maximaal dagtarief zaterdag', '€ 30,00'], ['Maximaal dagtarief zondag t/m vrijdag', '€ 20,00']);
is('Q-Park per weekday', [C.garage(D, byDay, mon10).hour, C.garage(D, byDay, sat10).hour, C.garage(D, byDay, sat10).day, C.garage(D, byDay, mon10).day], [3, 6, 30, 20]);
q = C.garage(D, qp(['Eerste 2 uur, per 20 minuten of een gedeelte hiervan', '€ 0,70'], ['Na 2 uur, per 60 minuten of een gedeelte hiervan', '€ 2,00']), mon10); is('Q-Park first two hours', [q.cost(1), q.cost(2), q.cost(4)], [2.1, 4.2, 8.2]);
const hours = {live:{...C.qpark([{GroupName:'Per 15 minuten of een gedeelte hiervan', Tariffs:[{Name:'Maandag t/m zondag, 6.00 - 18.00 uur', FormattedPrice:'€ 1,00'}, {Name:'Zondag, 18.00 - 6.00 uur', FormattedPrice:'€ 0,50'}]}, {GroupName:'Avondtarief', Tariffs:[{Name:'Maximaal avondtarief, 18.00 - 06.00 uur', FormattedPrice:'€ 15,00'}]}]), at:1}};
q = C.garage(D, hours, at('2026-12-28', '05:00')); is('Q-Park by the hour, from Sunday night into Monday', [q.hour, q.cost(2), q.more.length], [2, 6, 1]); is('Q-Park with a gap is unknown', C.garage(D, hours, at('2026-12-28', '17:00')).known, false);
is('Q-Park says something else', [C.qpark([]), C.qpark(null), C.garage(D, qp(['Bel ons', '€ 5,00']), mon10).known], [null, null, false]);
is('town', [C.townOf(D, 'town')?.n, C.townOf(D, 'Leiderdorp')], ['Town', null]);

const file = process.argv[2];
if (file) { // prices the towns publish, looked up on 26 December 2026
  const R = C.open(JSON.parse(fs.readFileSync(file))), mon = at('2026-12-28', '11:00'), spot = (la, lo, t = mon) => { const a = C.areaAt(R, la, lo, t); return a && {id:a.id, ...C.status(R, a, t)}; };
  const show = (what, v) => console.log(what.padEnd(34), v && [v.id, v.state, v.hour, v.kind, v.until && clock(v.until), v.from && clock(v.from), v.max, JSON.stringify(v.cost), v.ticket?.price].join(' '));
  for (const [w, la, lo] of [['Leiden, Lammenschansweg', 52.1475, 4.4925], ['Leiden, Professorenwijk', 52.1520, 4.5040], ['Leiden, Pieterskerk', 52.1580, 4.4880], ['Leiden, Kooi', 52.1690, 4.5050], ['Leiderdorp, Winkelhof', 52.1575, 4.5270], ['Den Haag, Oude Centrum', 52.0745, 4.3110], ['Den Haag, Grote Marktstraat', 52.0766, 4.3135], ['Den Haag, Statenkwartier', 52.0930, 4.2790], ['Den Haag, Strandweg', 52.1080, 4.2730], ['Amsterdam, Dam', 52.3730, 4.8930], ['Utrecht, Neude', 52.0930, 5.1190], ['Rotterdam, Witte de With', 51.9160, 4.4770], ['Delft, Markt', 52.0115, 4.3590]]) show(w, spot(la, lo));
  const leiden = R.areas.find(a => a.id === 'ZONE_B2_8'), hague = R.areas.find(a => a.id === 'T01I'), t10 = R.areas.find(a => a.m === '518' && a.id === 'T10');
  s = C.status(R, leiden, mon); is('Leiden zone B2', [s.state, s.hour, s.kind, clock(s.until).slice(11)], ['paid', 3.1, 'hour', '19:30']);
  is('Den Haag, rising price', C.status(R, hague, mon).hour, 25); is('Den Haag, Benoordenhout', C.status(R, t10, mon).hour, 2.75); is('and in 2027', C.status(R, t10, at('2027-01-04', '11:00')).hour, 2.85);
  const g = R.spots.find(g => g.id === '546_LAM' && g.m === '546'); is('Garage Lammermarkt', [C.garage(R, g, mon).known, C.garage(R, g, mon).cost(1)], [true, 3.7]);
  const own = (m, id) => C.garage(R, R.spots.find(g => g.id === id && g.m === m), mon), costs = i => [1, 2, 4].map(i.cost);
  is('P+R Haagweg', costs(own('546', '546_PRHAA')), [4.5, 6.5, 12.5]); is('LUMC', costs(own('546', 'LUMC')), [2.8, 5.6, 11.2]); is('Breestraat', costs(own('2062', '546_BREE')), [3.05, 6.15, 12.35]);
  is('Soestdijkkade', costs(own('546', '546_SOES')), [.2, 2.6, 7.4]); is('Kijkduin', [...costs(own('518', 'KIJKDUIN')), own('518', 'KIJKDUIN').later], [0, 4.4, 13.2, true]); is('Helicon', [own('518', '518_HELIC').cost(1), own('518', '518_HELIC').day], [6, 37.5]);
  is('Rotterdam Museumpark', costs(own('599', 'MUSEUMPARK')), [5, 9, 18]); is('Hoog Catharijne P1', costs(own('2449', '344_P1')), [5.7, 10.45, 20.9]); is('IJburg', costs(own('2449', '363_IJBU')), [2, 2, 6]);
  is('Springweg, 2026 or 2027', [7.12, 7.38].includes(own('2449', '344_SPRI').cost(1)), true); is('no garage lower than 1.50 m', R.spots.some(g => g.h < 150), false); is('Q-Park garages have a number', R.spots.filter(g => /^[0-9a-f-]{36}$/.test(g.q)).length > 40, true);
  const hand = JSON.parse(require('fs').readFileSync(__dirname + '/../garages.json', 'utf8')); is('every hand-checked garage is in the list', hand.filter(h => !R.spots.some(g => g.own && g.m + '/' + g.id === h.id)).map(h => h.id), []);
  for (const p of [[52.1580, 4.4880], [52.0745, 4.3110]]) console.log('cheaper near', p.join(), C.cheaper(R, p, C.areaAt(R, ...p, mon), mon).map(f => `${(f.spot || f.area).n} ${Math.round(f.m)} m €${f.cost}`).join(' | '));
  console.time('area and cheaper'); C.cheaper(R, [52.0745, 4.3110], C.areaAt(R, 52.0745, 4.3110, mon), mon); console.timeEnd('area and cheaper');
}
console.log(n + ' checks passed');
