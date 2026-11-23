// Run: node web-test-server.cjs; adb reverse tcp:8881 tcp:8881
const http = require('http');
const page = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><meta charset="utf-8"><title>QuickText Web Test</title>
<style>body{font:18px sans-serif;margin:24px}input,textarea,[contenteditable]{display:block;box-sizing:border-box;width:95%;min-height:70px;border:1px solid #999;margin:12px 0;font:20px sans-serif}</style>
<label>QT input<input id="qt-input" aria-label="QT input" placeholder="Input placeholder"></label>
<label>QT textarea<textarea id="qt-area" aria-label="QT textarea" placeholder="Textarea placeholder"></textarea></label>
<label>QT rich text<div id="qt-rich" aria-label="QT rich text" contenteditable="true" role="textbox"></div></label>
<label>Password<input type="password" aria-label="QT password"></label>`;
const results = Array.from({length: 150}, (_, i) =>
  `<article><h2><a href="#result-${i}">Result ${i}</a></h2><p>Description ${i}</p><button>Details ${i}</button></article>`
).join('');
http.createServer((req, res) => {
  const complex = new URL(req.url, 'http://127.0.0.1').searchParams.has('complex');
  res.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'});
  res.end(complex ? page + '<main aria-label="Search results">' + results + '</main>' : page);
}).listen(8881, '127.0.0.1');
