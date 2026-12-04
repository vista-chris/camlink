import fs from 'node:fs';
import path from 'node:path';
import type { IncomingMessage, ServerResponse } from 'node:http';

const PUBLIC_ROOT = path.resolve(process.cwd(), 'apps/server/public');

const MIME: Record<string, string> = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.woff2': 'font/woff2',
  '.ico': 'image/x-icon',
  '.txt': 'text/plain; charset=utf-8',
  '.map': 'application/json; charset=utf-8',
};

function sendNotFound(res: ServerResponse): void {
  res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
  res.end('Not found');
}

function sendFile(res: ServerResponse, filePath: string, cacheControl: string, method: string): boolean {
  let stat: fs.Stats;
  try {
    stat = fs.statSync(filePath);
  } catch {
    return false;
  }
  if (!stat.isFile()) return false;
  res.writeHead(200, {
    'Content-Type': MIME[path.extname(filePath).toLowerCase()] ?? 'application/octet-stream',
    'Content-Length': stat.size,
    'Cache-Control': cacheControl,
  });
  if (method === 'HEAD') {
    res.end();
    return true;
  }
  fs.createReadStream(filePath).pipe(res);
  return true;
}

function assetPath(prefix: string, relative: string): string | null {
  const decoded = decodeURIComponent(relative);
  if (decoded.includes('\0')) return null;
  const resolved = path.resolve(PUBLIC_ROOT, prefix, decoded);
  const root = path.resolve(PUBLIC_ROOT, prefix);
  if (!resolved.startsWith(root + path.sep)) return null;
  return resolved;
}

/**
 * Serves the built studio and receiver. The receiver is served at /r/<id> so a
 * session link is short enough to paste into OBS and easy to read aloud.
 */
export function serveStatic(req: IncomingMessage, res: ServerResponse, pathname: string): boolean {
  const method = req.method ?? 'GET';
  if (method !== 'GET' && method !== 'HEAD') return false;

  if (pathname === '/' || pathname === '') {
    res.writeHead(302, { Location: '/studio/' });
    res.end();
    return true;
  }

  if (pathname === '/studio' || pathname === '/studio/') {
    return sendFile(res, path.join(PUBLIC_ROOT, 'studio/index.html'), 'no-cache', method);
  }

  if (pathname.startsWith('/studio/assets/')) {
    const file = assetPath('studio', pathname.slice('/studio/'.length));
    if (!file) return false;
    return sendFile(res, file, 'no-cache', method);
  }

  if (pathname === '/receiver' || pathname === '/receiver/') {
    res.writeHead(302, { Location: '/studio/' });
    res.end();
    return true;
  }

  if (pathname.startsWith('/receiver/assets/')) {
    const file = assetPath('receiver', pathname.slice('/receiver/'.length));
    if (!file) return false;
    return sendFile(res, file, 'no-cache', method);
  }

  if (pathname.startsWith('/r/')) {
    const remainder = pathname.slice(3);
    // /r/<sessionId> loads the receiver. Any trailing path is tolerated for
    // embed convenience but the session is parsed client-side.
    if (!remainder || remainder.includes('/')) return false;
    return sendFile(res, path.join(PUBLIC_ROOT, 'receiver/index.html'), 'no-store', method);
  }

  if (pathname === '/favicon.svg') {
    return sendFile(res, path.join(PUBLIC_ROOT, 'favicon.svg'), 'public, max-age=86400', method);
  }


  if (pathname === '/healthz') {
    res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('ok');
    return true;
  }

  sendNotFound(res);
  return true;
}
