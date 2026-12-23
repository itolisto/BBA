// The e2e web server over the production build (web/playwright.config.ts starts it when BBA_E2E_DIST=1, scripts/e2e.sh builds
// dist/web/browser first): it serves the files of the build, falls back to index.html for the routes of the single-page app and
// forwards /api to the e2e API. Node built-ins only, so the e2e run adds no dependency and no `ng serve`.
//   node e2e/support/serve-dist.mjs --port 14200        BBA_E2E_API_URL=http://localhost:18080 (required, no default)
// /api is forwarded as the dev proxy (proxy.e2e.conf.mjs) does it: same method, path, query and headers (Host, Origin, Cookie,
// X-XSRF-TOKEN and the X-Forwarded-For a spec sends included), nothing added; status and headers come back as they are.
// With BBA_E2E_API_LOG=<file> it appends one line per /api request, `<epoch ms> <METHOD> <path without query>`, and nothing else (no
// header, body or query string, which can hold the demo password, tokens and personal data): scripts/e2e-affected.mjs joins the
// lines to the tests of Playwright's JSON report to learn which backend modules each spec calls.
import { createReadStream, createWriteStream } from 'node:fs';
import { stat } from 'node:fs/promises';
import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const target = process.env['BBA_E2E_API_URL'];
if (!target) throw new Error('BBA_E2E_API_URL is not set: the e2e web server is started by Playwright (scripts/e2e.sh).');
const upstream = new URL(target);

const argPort = process.argv.includes('--port') ? process.argv[process.argv.indexOf('--port') + 1] : undefined;
const webUrl = process.env['BBA_E2E_WEB_URL'];
const port = Number(argPort ?? process.env['BBA_E2E_WEB_PORT'] ?? (webUrl ? new URL(webUrl).port : ''));
if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('No port: pass --port N (or BBA_E2E_WEB_PORT).');

// From the script's own location (web/e2e/support), never from the working directory.
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../dist/web/browser');

const types = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.txt': 'text/plain; charset=utf-8',
  '.map': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json'
};

const text = (res, status, body) => {
  res.writeHead(status, { 'Content-Type': 'text/plain; charset=utf-8', 'Cache-Control': 'no-cache' });
  res.end(body);
};

const apiLog = process.env['BBA_E2E_API_LOG'] ? createWriteStream(process.env['BBA_E2E_API_LOG'], { flags: 'a' }) : null;
apiLog?.on('error', () => {});

/** /api and /api/...: streamed both ways, the dev proxy's behaviour. */
const forward = (req, res) => {
  apiLog?.write(`${Date.now()} ${req.method} ${(req.url ?? '').split('?')[0]}\n`);
  const out = http.request(
    {
      protocol: upstream.protocol,
      hostname: upstream.hostname,
      port: upstream.port,
      method: req.method,
      path: req.url,
      headers: req.headers
    },
    (back) => {
      // rawHeaders keeps what came back as it came: duplicates such as two Set-Cookie included.
      res.writeHead(back.statusCode ?? 502, back.statusMessage, back.rawHeaders);
      back.pipe(res);
    }
  );
  out.on('error', () => {
    if (res.headersSent) res.destroy();
    else text(res, 502, 'Bad gateway: the e2e API did not answer.');
  });
  res.on('close', () => out.destroy());
  req.pipe(out);
};

/** The file a request path names, or null (outside the root, or not a file). */
const fileOf = async (pathname) => {
  let decoded;
  try {
    decoded = decodeURIComponent(pathname);
  } catch {
    return null;
  }
  if (decoded.includes('\0')) return null;
  const file = path.resolve(root, '.' + decoded);
  if (file !== root && !file.startsWith(root + path.sep)) return null;
  const info = await stat(file).catch(() => null);
  return info?.isFile() ? { file, size: info.size } : null;
};

const serve = async (req, res) => {
  const pathname = (req.url ?? '/').split('?')[0];
  if (pathname === '/api' || pathname.startsWith('/api/')) return forward(req, res);
  if (req.method !== 'GET' && req.method !== 'HEAD') return text(res, 405, 'Method not allowed');

  let found = await fileOf(pathname.endsWith('/') ? pathname + 'index.html' : pathname);
  const last = pathname.slice(pathname.lastIndexOf('/') + 1);
  // A route of the app (no extension in its last segment) is index.html; a missing file with an extension is a 404.
  if (!found && !last.includes('.')) found = await fileOf('/index.html');
  if (!found) return text(res, 404, 'Not found');

  res.writeHead(200, {
    'Content-Type': types[path.extname(found.file).toLowerCase()] ?? 'application/octet-stream',
    'Content-Length': found.size,
    'Cache-Control': 'no-cache'
  });
  if (req.method === 'HEAD') return res.end();
  const body = createReadStream(found.file);
  body.on('error', () => res.destroy());
  res.on('close', () => body.destroy());
  body.pipe(res);
};

const handler = (req, res) => {
  serve(req, res).catch(() => (res.headersSent ? res.destroy() : text(res, 500, 'Internal error')));
};

// Both loopbacks, never every interface: WEB_URL is http://localhost:<port> and the browser may resolve localhost to either.
const listen = (host, required) =>
  new Promise((resolve, reject) => {
    const server = http.createServer(handler);
    server.on('error', (error) => {
      if (!required && (error.code === 'EADDRNOTAVAIL' || error.code === 'EAFNOSUPPORT')) {
        console.log(`serve-dist: no IPv6 loopback here (${error.code}), serving on 127.0.0.1 only`);
        resolve();
      } else reject(error);
    });
    server.listen(port, host, resolve);
  });

await listen('127.0.0.1', true);
await listen('::1', false);
console.log(`serve-dist: http://localhost:${port} → ${root}, /api → ${upstream.origin}`);
