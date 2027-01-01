const makeTv = require('../tv/tv.js'), assert = require('assert');
const A = 'aaaaaaaaaaa', B = 'bbbbbbbbbbb';
function rig(){ let t = null; const r = {loads:[], says:[], secs:() => t?.s, tick(){ const x = t; t = null; x.f(); }};
  r.tv = makeTv({player:{load:(id, s) => r.loads.push(id + (s ? '+' : ''))}, tell:s => r.says.push(s), later:(f, s) => (t = {f, s}), stop:x => { if (t === x) t = null; }}); r.last = () => r.says.at(-1); return r; }
const list = [{yt:A, name:'a'}, {yt:B, name:'b'}];
let r = rig(); r.tv.hear({type:'play', list:[list[0]], sound:true}); assert.deepEqual(r.loads, [A + '+']); r.tv.playing(); assert.equal(r.last().state, 'playing'); assert.equal(r.secs(), undefined, 'one camera stays on');
r.tv.waiting(); assert.equal(r.secs(), 90); r.tick(); assert.equal(r.loads.length, 2, 'loads again after a stop'); r.tick(); assert.equal(r.last().state, 'failed'); assert.equal(r.secs(), 60); r.tick(); assert.equal(r.loads.length, 3); r.tv.playing(); assert.equal(r.last().state, 'playing');
r = rig(); r.tv.hear({type:'play', list, secs:300}); r.tv.playing(); assert.equal(r.secs(), 300); r.tick(); assert.deepEqual(r.loads, [A, B]); r.tv.playing(); r.tick(); assert.equal(r.loads[2], A);
r.tv.hear({type:'next'}); assert.equal(r.loads.at(-1), B); r.tv.hear({type:'prev'}); assert.equal(r.loads.at(-1), A);
r = rig(); r.tv.hear({type:'play', list, secs:300}); for (let i = 0; i < 4; i++) r.tv.bad(); assert.deepEqual(r.loads, [A, A, B, B]); assert.equal(r.last().state, 'failed'); assert.equal(r.secs(), 60);
r = rig(); r.tv.hear({type:'play', list:[{yt:'"><script>'}]}); r.tv.hear(null); r.tv.hear({type:'next'}); r.tv.bad(); assert.equal(r.loads.length, 0); r.tv.hear({type:'ask'}); assert.equal(r.last().state, 'idle');
console.log('tv ok');
