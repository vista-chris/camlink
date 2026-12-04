import crypto from 'node:crypto';

export type GrantPayload = {
  v: 1;
  sid: string;
  role: 'viewer';
  iat: number;
  exp: number;
  jti: string;
};

export function randomId(bytes = 12): string {
  return crypto.randomBytes(bytes).toString('base64url');
}

export function randomToken(prefix: string, bytes = 32): string {
  return `${prefix}_${crypto.randomBytes(bytes).toString('base64url')}`;
}

export function sha256(value: string): string {
  return crypto.createHash('sha256').update(value, 'utf8').digest('base64url');
}

export function constantTimeEqual(a: string, b: string): boolean {
  const left = Buffer.from(a);
  const right = Buffer.from(b);
  if (left.length !== right.length) return false;
  return crypto.timingSafeEqual(left, right);
}

export function hashToken(value: string): string {
  return sha256(value);
}

export function verifyTokenHash(value: string, expectedHash: string): boolean {
  return constantTimeEqual(sha256(value), expectedHash);
}

/** scrypt password hashing, stored as scrypt$N$r$p$salt$hash. */
export function hashPassword(password: string): string {
  const salt = crypto.randomBytes(16);
  const derived = crypto.scryptSync(password, salt, 32, { N: 16384, r: 8, p: 1 });
  return `scrypt$16384$8$1$${salt.toString('base64url')}$${derived.toString('base64url')}`;
}

export function verifyPassword(password: string, stored: string): boolean {
  const parts = stored.split('$');
  if (parts.length !== 6 || parts[0] !== 'scrypt') return false;
  const [, nRaw, rRaw, pRaw, saltRaw, hashRaw] = parts;
  const N = Number(nRaw);
  const r = Number(rRaw);
  const p = Number(pRaw);
  if (!Number.isInteger(N) || !Number.isInteger(r) || !Number.isInteger(p)) return false;
  const salt = Buffer.from(saltRaw!, 'base64url');
  const expected = Buffer.from(hashRaw!, 'base64url');
  const actual = crypto.scryptSync(password, salt, expected.length, { N, r, p });
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

function sign(secret: string, body: string): string {
  return crypto.createHmac('sha256', secret).update(body).digest('base64url');
}

export function issueViewerGrant(
  secret: string,
  sessionId: string,
  ttlSeconds = 600,
): { grant: string; payload: GrantPayload } {
  const now = Math.floor(Date.now() / 1000);
  const payload: GrantPayload = {
    v: 1,
    sid: sessionId,
    role: 'viewer',
    iat: now,
    exp: now + ttlSeconds,
    jti: randomId(9),
  };
  const body = Buffer.from(JSON.stringify(payload), 'utf8').toString('base64url');
  return { grant: `${body}.${sign(secret, body)}`, payload };
}

export function verifyViewerGrant(
  secret: string,
  grant: string,
  sessionId: string,
): GrantPayload | null {
  const dot = grant.indexOf('.');
  if (dot <= 0) return null;
  const body = grant.slice(0, dot);
  const signature = grant.slice(dot + 1);
  const expected = sign(secret, body);
  if (!constantTimeEqual(signature, expected)) return null;
  try {
    const parsed = JSON.parse(Buffer.from(body, 'base64url').toString('utf8')) as GrantPayload;
    if (parsed.v !== 1 || parsed.role !== 'viewer' || parsed.sid !== sessionId) return null;
    if (!Number.isFinite(parsed.exp) || parsed.exp < Math.floor(Date.now() / 1000)) return null;
    return parsed;
  } catch {
    return null;
  }
}
