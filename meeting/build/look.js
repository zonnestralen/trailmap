// Copies the look all apps share (../look) into the page's folder, before a start or a build.
const fs = require('fs'), path = require('path');
const from = path.join(__dirname, '..', '..', 'look'), to = path.join(__dirname, '..', 'renderer', 'look');
fs.mkdirSync(to, { recursive: true });
for (const f of ['look.css', 'look.js', 'archivo.woff2', 'archivo-LICENSE.txt']) fs.copyFileSync(path.join(from, f), path.join(to, f));
