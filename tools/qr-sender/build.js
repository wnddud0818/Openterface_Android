// Builds app/src/main/assets/qr/qr-send-installer.html from qr-send.html.
//
// The app types this page on a target computer without network access, so it has to be short,
// ASCII only and free of words an editor might "correct". The original page is compressed; gzip's
// checksum catches keys that got lost while typing.
//
// qr-send.html is web/qr-send.html of https://github.com/wnddud0818/qr-drop.
// Usage: node tools/qr-sender/build.js
const fs = require('fs'), path = require('path'), zlib = require('zlib');

const page = fs.readFileSync(path.join(__dirname, 'qr-send.html'));
const data = zlib.gzipSync(page, { level: 9 });
data[9] = 0xff; // "unknown" instead of the OS of the build machine
const installer = `<!doctype html><meta charset="utf-8"><title>QR</title><p id="s">...</p><script>`
  + `(async()=>{try{let a=Uint8Array.from(atob("${data.toString('base64')}"),c=>c.charCodeAt(0)),`
  + `t=await new Response(new Blob([a]).stream().pipeThrough(new DecompressionStream("gzip"))).text();`
  + `document.open();document.write(t);document.close()}`
  + `catch(e){document.getElementById("s").textContent="Damaged input or old browser. Type it again. "+e.message}})()</script>\n`;
if (!/^[\x20-\x7e\n]+$/.test(installer)) throw new Error('installer is not ASCII');
fs.writeFileSync(path.join(__dirname, '../../app/src/main/assets/qr/qr-send-installer.html'), installer);
console.log(`${page.length} -> ${installer.length} characters`);
