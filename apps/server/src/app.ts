import http from 'node:http';
import crypto from 'node:crypto';
import type { IncomingMessage, ServerResponse } from 'node:http';
import {
  API_PREFIX,
  PROTOCOL_VERSION,
  type ApiErrorBody,
  type CreateSessionRequest,
  type JoinSessionRequest,
} from '../../../shared/protocol.ts';
import { config } from './config.ts';
import { log } from './logger.ts';
import { RateLimiter } from './http/rate-limit.ts';
import { serveStatic } from './http/static.ts';
import { ApiError, bearerToken, SessionService } from './sessions/service.ts';
import type { SignalingHub } from './signaling/hub.ts';
import { getIceServers, turnConfigured } from './webrtc/ice.ts';

const JSON_BODY_LIMIT = 32 * 1024;
const VERSION = '0.1.0';

interface AppDependencies {
  sessions: SessionService;
  hub: SignalingHub;
  startedAt?: number;
}

interface RequestContext {
  req: IncomingMessage;
  res: ServerResponse;
  url: URL;
  ip: string;
  requestOrigin: string;
}

function clientIp(req: IncomingMessage): string {
  if (config.trustProxy) {
    const forwarded = req.headers['x-forwarded-for'];
    const raw = Array.isArray(forwarded) ? forwarded[0] : forwarded;
    if (raw) return raw.split(',')[0]?.trim() || 'unknown';
  }
  return req.socket.remoteAddress ?? 'unknown';
}

function requestOrigin(req: IncomingMessage): string {
  if (config.publicBaseUrl) return config.publicBaseUrl;
  if (config.trustProxy) {
    const protoHeader = req.headers['x-forwarded-proto'];
    const hostHeader = req.headers['x-forwarded-host'] ?? req.headers.host;
    const proto = (Array.isArray(protoHeader) ? protoHeader[0] : protoHeader)?.split(',')[0]?.trim();
    const host = (Array.isArray(hostHeader) ? hostHeader[0] : hostHeader)?.split(',')[0]?.trim();
    if (host && /^[a-z0-9.\-:\[\]]+$/i.test(host)) {
      return `${proto === 'https' ? 'https' : 'http'}://${host}`;
    }
  }
  const host = req.headers.host;
  if (host && /^[a-z0-9.\-:\[\]]+$/i.test(host)) return `http://${host}`;
  return `http://localhost:${config.port}`;
}

function securityHeaders(res: ServerResponse, origin: string): void {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'SAMEORIGIN');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Permissions-Policy', 'camera=(self), microphone=(self), display-capture=(self)');
  res.setHeader(
    'Content-Security-Policy',
    "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self' ws: wss:; font-src 'self' data:; object-src 'none'; base-uri 'none'; form-action 'self'",
  );
  if (origin.startsWith('https://')) {
    res.setHeader('Strict-Transport-Security', 'max-age=31536000; includeSubDomains');
  }
}

function applyCors(req: IncomingMessage, res: ServerResponse, origin: string): boolean {
  const requestOriginHeader = req.headers.origin;
  if (!requestOriginHeader) return true;
  const allowed = config.corsOrigins.includes(requestOriginHeader) || requestOriginHeader === origin;
  res.setHeader('Vary', 'Origin');
  if (allowed) {
    res.setHeader('Access-Control-Allow-Origin', requestOriginHeader);
    res.setHeader('Access-Control-Allow-Credentials', 'false');
    res.setHeader('Access-Control-Allow-Methods', 'GET,POST,OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Content-Type,Authorization');
    res.setHeader('Access-Control-Max-Age', '600');
    return true;
  }
  return false;
}

function sendJson(res: ServerResponse, status: number, body: unknown, extraHeaders?: Record<string, string>): void {
  const payload = JSON.stringify(body);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(payload),
    'Cache-Control': 'no-store',
    ...extraHeaders,
  });
  res.end(payload);
}

function sendError(res: ServerResponse, error: ApiError): void {
  const body: ApiErrorBody = {
    error: {
      code: error.code,
      message: error.message,
      ...(error.details ? { details: error.details } : {}),
    },
  };
  sendJson(res, error.status, body);
}

async function readJson(req: IncomingMessage): Promise<Record<string, unknown>> {
  const declared = Number(req.headers['content-length'] ?? 0);
  if (declared > JSON_BODY_LIMIT) {
    throw new ApiError(413, 'body_too_large', 'Request body is too large.');
  }
  const chunks: Buffer[] = [];
  let total = 0;
  for await (const chunk of req) {
    const buffer = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
    total += buffer.length;
    if (total > JSON_BODY_LIMIT) throw new ApiError(413, 'body_too_large', 'Request body is too large.');
    chunks.push(buffer);
  }
  if (total === 0) return {};
  try {
    const parsed: unknown = JSON.parse(Buffer.concat(chunks).toString('utf8'));
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('not an object');
    }
    return parsed as Record<string, unknown>;
  } catch {
    throw new ApiError(400, 'invalid_json', 'Request body must be a JSON object.');
  }
}

function str(value: unknown): string | undefined {
  return typeof value === 'string' ? value : undefined;
}

function routeApi(
  ctx: RequestContext,
  deps: AppDependencies,
  limits: { global: RateLimiter; create: RateLimiter; join: RateLimiter },
): Promise<boolean> | boolean {
  const { req, res, url, ip } = ctx;
  const pathname = url.pathname;

  if (!pathname.startsWith(`${API_PREFIX}/`)) return false;

  const hit = limits.global.consume(`global:${ip}`, config.rateLimitPerMinute);
  res.setHeader('X-RateLimit-Remaining', String(hit.remaining));
  if (!hit.allowed) {
    sendJson(
      res,
      429,
      { error: { code: 'rate_limited', message: 'Too many requests. Try again shortly.' } } satisfies ApiErrorBody,
      { 'Retry-After': String(hit.resetSeconds) },
    );
    return true;
  }

  if (pathname === `${API_PREFIX}/health` && (req.method === 'GET' || req.method === 'HEAD')) {
    const counts = deps.sessions.counts();
    sendJson(res, 200, {
      status: 'ok',
      version: VERSION,
      protocolVersion: PROTOCOL_VERSION,
      uptimeSeconds: Math.floor((Date.now() - (deps.startedAt ?? Date.now())) / 1000),
      activeSessions: counts.activeSessions,
      turnConfigured: turnConfigured(),
    });
    return true;
  }

  if (pathname === `${API_PREFIX}/config` && (req.method === 'GET' || req.method === 'HEAD')) {
    sendJson(res, 200, {
      protocolVersion: PROTOCOL_VERSION,
      iceServers: getIceServers(),
      maxViewers: 12,
      maxSessionTtlMinutes: config.maxSessionTtlMinutes,
    });
    return true;
  }

  if (pathname === `${API_PREFIX}/sessions` && req.method === 'POST') {
    const createHit = limits.create.consume(`create:${ip}`, config.createLimitPerMinute);
    if (!createHit.allowed) {
      sendJson(
        res,
        429,
        { error: { code: 'create_rate_limited', message: 'Too many sessions created. Try again shortly.' } } satisfies ApiErrorBody,
        { 'Retry-After': String(createHit.resetSeconds) },
      );
      return true;
    }
    return readJson(req).then((body) => {
      const input: CreateSessionRequest = {
        displayName: str(body.displayName),
        visibility: body.visibility === 'private' ? 'private' : 'public',
        password: str(body.password),
        maxViewers: typeof body.maxViewers === 'number' ? body.maxViewers : undefined,
        expiresInMinutes: typeof body.expiresInMinutes === 'number' ? body.expiresInMinutes : undefined,
      };
      const result = deps.sessions.create(input, ctx.requestOrigin);
      log.info('session created', { sessionId: result.session.id, visibility: result.session.visibility });
      sendJson(res, 201, result);
      return true;
    });
  }

  const sessionMatch = pathname.match(/^\/api\/sessions\/([A-Za-z0-9_-]{8,64})(?:\/(join|status|rotate|revoke))?$/);
  if (!sessionMatch) {
    sendJson(res, 404, { error: { code: 'not_found', message: 'API route not found.' } } satisfies ApiErrorBody);
    return true;
  }
  const sessionId = sessionMatch[1]!;
  const action = sessionMatch[2];

  if (!action && req.method === 'GET') {
    sendJson(res, 200, { session: deps.sessions.getPublic(sessionId) });
    return true;
  }

  if (action === 'join' && req.method === 'POST') {
    const joinHit = limits.join.consume(`join:${ip}`, config.joinLimitPerMinute);
    if (!joinHit.allowed) {
      sendJson(
        res,
        429,
        { error: { code: 'join_rate_limited', message: 'Too many join attempts. Try again shortly.' } } satisfies ApiErrorBody,
        { 'Retry-After': String(joinHit.resetSeconds) },
      );
      return true;
    }
    return readJson(req).then((body) => {
      const input = body as unknown as JoinSessionRequest;
      if (typeof input.token !== 'string') {
        throw new ApiError(400, 'missing_token', 'A viewer token is required.');
      }
      const result = deps.sessions.join(sessionId, input.token, str(input.password));
      sendJson(res, 200, result);
      return true;
    });
  }

  if (action === 'status' && req.method === 'GET') {
    const status = deps.sessions.status(sessionId, bearerToken(req.headers.authorization));
    sendJson(res, 200, status);
    return true;
  }

  if (action === 'rotate' && req.method === 'POST') {
    const result = deps.sessions.rotate(sessionId, bearerToken(req.headers.authorization), ctx.requestOrigin);
    sendJson(res, 200, result);
    return true;
  }

  if (action === 'revoke' && req.method === 'POST') {
    deps.sessions.revoke(sessionId, bearerToken(req.headers.authorization));
    sendJson(res, 200, { revoked: true });
    return true;
  }

  sendJson(res, 405, { error: { code: 'method_not_allowed', message: 'Method not allowed for this route.' } } satisfies ApiErrorBody);
  return true;
}

export function createApp(deps: AppDependencies): http.Server {
  const startedAt = deps.startedAt ?? Date.now();
  const resolved: AppDependencies = { ...deps, startedAt };
  const limits = {
    global: new RateLimiter(60_000),
    create: new RateLimiter(60_000),
    join: new RateLimiter(60_000),
  };
  const sweep = setInterval(() => {
    limits.global.sweep();
    limits.create.sweep();
    limits.join.sweep();
  }, 60_000);
  sweep.unref();

  const server = http.createServer(async (req, res) => {
    const requestId = crypto.randomUUID();
    const origin = requestOrigin(req);
    const url = new URL(req.url ?? '/', origin);
    const ip = clientIp(req);
    securityHeaders(res, origin);
    res.setHeader('X-Request-Id', requestId);

    const corsOk = applyCors(req, res, origin);
    if (req.method === 'OPTIONS') {
      res.writeHead(corsOk ? 204 : 403);
      res.end();
      return;
    }
    if (!corsOk) {
      sendJson(res, 403, { error: { code: 'origin_not_allowed', message: 'Origin not allowed.' } });
      return;
    }

    if (url.pathname.startsWith(`${API_PREFIX}/`)) {
      try {
        const handled = await routeApi({ req, res, url, ip, requestOrigin: origin }, resolved, limits);
        if (!handled) {
          sendJson(res, 404, { error: { code: 'not_found', message: 'Route not found.' } });
        }
      } catch (error) {
        if (error instanceof ApiError) {
          sendError(res, error);
        } else {
          log.error('unhandled request error', {
            requestId,
            method: req.method,
            path: url.pathname,
            error: error instanceof Error ? error.message : String(error),
          });
          sendJson(res, 500, { error: { code: 'internal_error', message: 'An internal error occurred.' } });
        }
      }
      return;
    }

    try {
      if (!serveStatic(req, res, url.pathname)) {
        res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
        res.end('Not found');
      }
    } catch (error) {
      log.error('static file error', {
        requestId,
        path: url.pathname,
        error: error instanceof Error ? error.message : String(error),
      });
      if (!res.headersSent) {
        res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
      }
      res.end('Internal server error');
    }
  });

  server.on('upgrade', (req, socket, head) => {
    deps.hub.handleUpgrade(req, socket, head);
  });

  server.on('close', () => clearInterval(sweep));
  return server;
}
