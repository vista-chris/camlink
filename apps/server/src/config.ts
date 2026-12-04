import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import type { IceServer } from '../../../shared/protocol.ts';

try {
  // Node 22's built-in .env loader keeps the project dependency-free.
  if (fs.existsSync(path.resolve('.env'))) process.loadEnvFile('.env');
} catch {
  // .env is optional; environment variables always win.
}

function int(name: string, fallback: number): number {
  const raw = process.env[name];
  if (!raw) return fallback;
  const parsed = Number.parseInt(raw, 10);
  if (!Number.isFinite(parsed)) throw new Error(`${name} must be an integer`);
  return parsed;
}

function bool(name: string, fallback: boolean): boolean {
  const raw = process.env[name];
  if (raw === undefined) return fallback;
  return raw === '1' || raw.toLowerCase() === 'true';
}

function list(name: string, fallback: string[]): string[] {
  const raw = process.env[name];
  if (!raw) return fallback;
  return raw
    .split(',')
    .map((entry) => entry.trim())
    .filter(Boolean);
}

function parseIceServers(): IceServer[] {
  const raw = process.env.ICE_SERVERS;
  if (!raw) return [{ urls: 'stun:stun.l.google.com:19302' }];
  if (raw.trim().startsWith('[')) {
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) throw new Error('ICE_SERVERS must be a JSON array');
    return parsed as IceServer[];
  }
  return raw
    .split(',')
    .map((url) => ({ urls: url.trim() }))
    .filter((server) => Boolean(server.urls));
}

const nodeEnv = process.env.NODE_ENV ?? 'development';
const isProduction = nodeEnv === 'production';

let grantSecret = process.env.GRANT_SECRET;
if (!grantSecret) {
  grantSecret = crypto.randomBytes(48).toString('base64url');
  if (isProduction) {
    throw new Error('GRANT_SECRET is required in production');
  }
  console.warn('[config] GRANT_SECRET not set; generated an ephemeral development secret');
}
if (isProduction && (grantSecret.length < 32 || /change-me/i.test(grantSecret))) {
  throw new Error('GRANT_SECRET must be a random secret of at least 32 characters in production');
}

if (process.env.PUBLIC_BASE_URL && process.env.PUBLIC_BASE_URL.trim()) {
  try {
    const parsed = new URL(process.env.PUBLIC_BASE_URL.trim());
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') throw new Error('protocol');
  } catch {
    throw new Error('PUBLIC_BASE_URL must be an absolute http(s) URL');
  }
}

const turnUrls = list('TURN_URLS', []);
const turnSecret = process.env.TURN_SECRET ?? '';
if (turnUrls.length > 0 && turnSecret.length < 16) {
  throw new Error('TURN_SECRET must be at least 16 characters when TURN_URLS is configured');
}

export const config = {
  nodeEnv,
  isProduction,
  port: int('PORT', 8787),
  host: process.env.HOST ?? '0.0.0.0',
  publicBaseUrl: (process.env.PUBLIC_BASE_URL ?? '').replace(/\/+$/, ''),
  grantSecret,
  databasePath: process.env.DATABASE_PATH ?? './data/camlink.sqlite',
  corsOrigins: list('CORS_ORIGINS', ['http://localhost:8787', 'http://127.0.0.1:8787']),
  sessionTtlMinutes: int('SESSION_TTL_MINUTES', 480),
  maxSessionTtlMinutes: int('MAX_SESSION_TTL_MINUTES', 1440),
  rateLimitPerMinute: int('RATE_LIMIT_PER_MINUTE', 180),
  createLimitPerMinute: int('CREATE_LIMIT_PER_MINUTE', 12),
  joinLimitPerMinute: int('JOIN_LIMIT_PER_MINUTE', 60),
  staticIceServers: parseIceServers(),
  turnUrls,
  turnSecret,
  turnTtlSeconds: int('TURN_TTL_SECONDS', 3600),
  trustProxy: bool('TRUST_PROXY', true),
  logLevel: process.env.LOG_LEVEL ?? 'info',
} as const;
