// Weerjaren: the two addresses the figures come from, shared by the app, the test and the snapshot tool.
(function(root){
'use strict';
const KNMI = 'https://www.daggegevens.knmi.nl/klimatologie/daggegevens';
/** KNMI's own form fields (a POST request). a and b are 'YYYY-MM-DD'. */
const knmiBody = (stn, a, b) => ({start:a.replace(/-/g, ''), end:b.replace(/-/g, ''), stns:String(stn), vars:'TG:TX:TN:RH:SQ:FG', fmt:'json'});
/** Days run in GMT, because KNMI's days do too. past = days back, to fill what KNMI hasn't published yet. */
const forecastUrl = (lat, lon, past) => `https://api.open-meteo.com/v1/forecast?latitude=${lat}&longitude=${lon}&timezone=GMT&forecast_days=14&past_days=${Math.max(1, Math.min(92, past))}`
  + '&daily=temperature_2m_mean,temperature_2m_max,temperature_2m_min,precipitation_sum,sunshine_duration,wind_speed_10m_mean';
root.Sources = {KNMI, knmiBody, forecastUrl};
if (typeof module !== 'undefined') module.exports = root.Sources;
})(typeof window !== 'undefined' ? window : globalThis);
