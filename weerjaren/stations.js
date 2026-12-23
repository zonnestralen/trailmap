// KNMI stations to choose from: number, name, latitude, longitude (the place the forecast is asked for).
(function(root){
root.STATIONS = [
  [344, 'Rotterdam', 51.962, 4.447], [330, 'Hoek van Holland', 51.992, 4.122], [215, 'Voorschoten', 52.141, 4.437],
  [240, 'Schiphol', 52.318, 4.790], [260, 'De Bilt', 52.100, 5.180], [235, 'De Kooy', 52.928, 4.781], [270, 'Leeuwarden', 53.224, 5.752],
  [280, 'Eelde', 53.125, 6.585], [290, 'Twente', 52.274, 6.891], [310, 'Vlissingen', 51.442, 3.596], [350, 'Gilze-Rijen', 51.566, 4.936],
  [370, 'Eindhoven', 51.451, 5.377], [380, 'Maastricht', 50.906, 5.762]];
if (typeof module !== 'undefined') module.exports = root.STATIONS;
})(typeof window !== 'undefined' ? window : globalThis);
