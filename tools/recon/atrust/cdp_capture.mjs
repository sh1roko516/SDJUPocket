// Minimal CDP driver: open aTrust CAS callback in headless Edge, capture the real
// portal login/enhance-auth network flow (URLs, headers, postData, responses).
// Usage: node cdp_capture.mjs <start-url> [waitMs]
import { spawn } from 'node:child_process';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const EDGE = 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe';
const PORT = 9333;
const startUrl = process.argv[2];
const waitMs = Number(process.argv[3] || 15000);
if (!startUrl) { console.error('need url'); process.exit(1); }

const profile = mkdtempSync(join(tmpdir(), 'atrust-cdp-'));
const child = spawn(EDGE, [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--ignore-certificate-errors', '--allow-insecure-localhost',
  '--remote-debugging-port=' + PORT,
  '--user-data-dir=' + profile,
  'about:blank',
], { stdio: 'ignore', detached: false });

const sleep = ms => new Promise(r => setTimeout(r, ms));
async function json(path) {
  for (let i = 0; i < 60; i++) {
    try { const r = await fetch('http://127.0.0.1:' + PORT + path); if (r.ok) return await r.json(); } catch {}
    await sleep(250);
  }
  throw new Error('devtools not up: ' + path);
}

const list = await json('/json/list');
const page = list.find(t => t.type === 'page');
console.log('PAGE', page ? page.id + ' ' + page.url : 'none');
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej; });

let idc = 0; const pending = new Map();
ws.onmessage = ev => {
  const msg = JSON.parse(ev.data);
  if (msg.id && pending.has(msg.id)) { pending.get(msg.id)(msg); pending.delete(msg.id); return; }
  onEvent(msg);
};
function send(method, params) {
  const id = ++idc;
  return new Promise(res => { pending.set(id, res); ws.send(JSON.stringify({ id, method, params: params || {} })); });
}

const reqs = new Map();   // requestId -> record
const order = [];
const events = [];
function onEvent(msg) {
  const { method, params } = msg;
  if (method === 'Network.requestWillBeSent') {
    let r = reqs.get(params.requestId);
    if (!r) { r = { id: params.requestId, redirects: [] }; reqs.set(params.requestId, r); order.push(r); }
    r.method = params.request.method; r.url = params.request.url;
    r.headers = params.request.headers; r.postData = params.request.postData;
    r.type = params.type;
  } else if (method === 'Network.requestWillBeSentExtraInfo') {
    const r = reqs.get(params.requestId); if (r) r.extra = params.headers;
  } else if (method === 'Network.responseReceived') {
    const r = reqs.get(params.requestId); if (r) { r.status = params.response.status; r.mime = params.response.mimeType; r.respHeaders = params.response.headers; }
  } else if (method === 'Network.loadingFinished') {
    const r = reqs.get(params.requestId); if (r) r.finished = true;
  } else if (method === 'Runtime.consoleAPICalled') {
    events.push({ at: Date.now(), console: params.type, text: (params.args || []).map(a => a.value ?? a.description ?? '').join(' ').slice(0, 300) });
  } else if (method === 'Runtime.exceptionThrown') {
    events.push({ at: Date.now(), exception: (params.exceptionDetails?.exception?.description || params.exceptionDetails?.text || '').slice(0, 300) });
  } else if (method === 'Page.frameNavigated' && !params.frame.parentId) {
    events.push({ at: Date.now(), nav: params.frame.url });
  }
}

await send('Network.enable');
await send('Page.enable');
await send('Runtime.enable');
await send('Network.setCacheDisabled', { cacheDisabled: true });
await send('Page.navigate', { url: startUrl });
await sleep(waitMs);

let state = {};
try {
  const r = await send('Runtime.evaluate', { expression: 'JSON.stringify({url:location.href,title:document.title,hash:location.hash,body:(document.body?document.body.innerText:"").slice(0,1500)})', returnByValue: true });
  state = JSON.parse(r.result?.result?.value || '{}');
} catch (e) { console.log('eval fail', e.message); }

const interesting = /atrust\.sdju\.edu\.cn|authserver\.sdju\.edu\.cn/;
const out = order.filter(r => r.url && interesting.test(r.url)).map(r => {
  const h = r.extra || r.headers || {};
  const pick = {};
  for (const k of Object.keys(h)) if (/^(x-sdp|x-csrf|content-type|referer|origin|cookie|accept$)/i.test(k)) pick[k] = String(h[k]).slice(0, 300);
  return { method: r.method, url: r.url.slice(0, 400), status: r.status, mime: r.mime, reqHeaders: pick, postData: (r.postData || '').slice(0, 600) };
});
console.log('\n===== NETWORK (' + out.length + ') =====');
for (const o of out) console.log(JSON.stringify(o));
console.log('\n===== EVENTS =====');
for (const e of events.slice(-40)) console.log(JSON.stringify(e));
console.log('\n===== FINAL STATE =====');
console.log(JSON.stringify(state, null, 1).slice(0, 4000));
try { ws.close(); } catch {}
try { child.kill(); } catch {}
process.exit(0);
