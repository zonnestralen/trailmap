'use strict';
// What the TV does, apart from Google's and YouTube's own code: tested in Node (test/tv.test.js).
// player: {load(id, sound)}; tell(state) goes to the phone; later(fn, s) and stop(timer) are the clock.
const START = 90, PAUSE = 60; // seconds: to get a picture (YouTube's adverts come first), and before trying again when no camera works
function makeTv({player, tell, later, stop}){
  let list = [], at = 0, secs = 0, sound = false, state = 'idle', tries = 0, failed = 0, timer = null;
  const wait = (fn, s) => { stop(timer); timer = fn ? later(fn, s) : null; };
  const say = () => tell({type:'state', state, at, count:list.length, secs, yt:list[at]?.yt || '', name:list[at]?.name || '', town:list[at]?.town || ''});
  function load(){ state = 'loading'; wait(bad, START); say(); player.load(list[at].yt, sound); }
  function go(step){ if (!list.length) return; at = (at + step + list.length) % list.length; tries = 0; load(); }
  /** No picture: once more, then the next camera. When none works, rest a minute instead of racing round. */
  function bad(){
    if (!list.length) return;
    if (tries++ < 1) return load();
    failed++;
    if (list.length > 1 && failed < list.length) return go(1);
    state = 'failed'; say(); wait(() => { failed = 0; go(list.length > 1 ? 1 : 0); }, PAUSE);
  }
  return {
    hear(m){
      if (m?.type === 'play' && Array.isArray(m.list)) {
        const l = m.list.filter(c => /^[\w-]{11}$/.test(c?.yt || '')).slice(0, 50); if (!l.length) return;
        list = l; at = 0; secs = l.length > 1 ? Math.max(20, +m.secs || 300) : 0; sound = !!m.sound; tries = failed = 0; load();
      } else if (m?.type === 'next') { failed = 0; go(1); } else if (m?.type === 'prev') { failed = 0; go(-1); } else if (m?.type === 'ask') say();
    },
    playing(){ if (state === 'playing' || !list.length) return; state = 'playing'; tries = failed = 0; wait(secs ? () => go(1) : null, secs); say(); },
    /** The picture stopped to load more: it gets the same time as a start. */
    waiting(){ if (state === 'playing') { state = 'loading'; wait(bad, START); say(); } },
    bad
  };
}
if (typeof module !== 'undefined') module.exports = makeTv;
