const C = require('../core.js'), assert = require('assert'), d = JSON.parse(require('fs').readFileSync(__dirname + '/../cams.json', 'utf8'));
assert(C.good(d)); assert(!C.good({v:1, cams:[]})); assert(!C.good({v:1, cams:[{...d.cams[0], yt:'short'}]})); assert(!C.good({v:1, cams:[d.cams[0], d.cams[0]]})); assert(!C.good(null));
const leiden = [52.1583, 4.4931], km = C.metres(leiden, [52.3731, 4.8926]) / 1000; assert(km > 35 && km < 37, km);
assert.equal(C.far(120), '100 m'); assert.equal(C.far(1440), '1.4 km'); assert.equal(C.far(36300), '36 km');
const o = C.order(d.cams, ['adam-dam', 'gone', 'katwijk-cees'], leiden);
assert.deepEqual(o.fav.map(c => c.id), ['adam-dam', 'katwijk-cees']); assert.equal(o.rest[0].town, 'Leiden'); assert.equal(o.rest.length, d.cams.length - 2);
assert.equal(C.order(d.cams, [], null).rest[0].id, d.cams[0].id);
assert.equal(C.play([d.cams[0]], 5, false).secs, 0); assert.equal(C.play(d.cams, 5, true).secs, 300);
console.log('core ok');
