'use strict';
// The rules, without a screen: tested in Node (test/core.test.js).
const Core = (() => {
  const RAD = Math.PI / 180;
  function metres(a, b){ const x = (b[1] - a[1]) * RAD * Math.cos((a[0] + b[0]) / 2 * RAD), y = (b[0] - a[0]) * RAD; return Math.hypot(x, y) * 6371000; }
  const far = m => m < 950 ? `${Math.max(50, Math.round(m / 50) * 50)} m` : m < 9950 ? `${(m / 1000).toFixed(1)} km` : `${Math.round(m / 1000)} km`;
  /** A list from the internet is only used when every camera in it is complete. */
  const good = d => d?.v === 1 && Array.isArray(d.cams) && d.cams.length > 0 && new Set(d.cams.map(c => c.id)).size === d.cams.length &&
    d.cams.every(c => c.id && c.name && c.town && /^[\w-]{11}$/.test(c.yt) && c.at?.length === 2 && c.at[0] > 50 && c.at[0] < 54 && c.at[1] > 3 && c.at[1] < 8);
  /** Favourites first, in the order they were chosen; the rest by distance, or as listed without a location. */
  function order(cams, favs, me){
    const fav = favs.map(id => cams.find(c => c.id === id)).filter(Boolean), rest = cams.filter(c => !favs.includes(c.id));
    if (me) rest.sort((a, b) => metres(me, a.at) - metres(me, b.at));
    return {fav, rest};
  }
  const item = c => ({yt:c.yt, name:c.name, town:c.town});
  /** What the phone sends to the TV. One camera stays on; several change every few minutes. */
  const play = (cams, minutes, sound) => ({type:'play', list:cams.map(item), secs:cams.length > 1 ? minutes * 60 : 0, sound:!!sound});
  return {metres, far, good, order, play};
})();
if (typeof module !== 'undefined') module.exports = Core;
