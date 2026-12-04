import assert from 'node:assert/strict';
import test from 'node:test';
import {
  constantTimeEqual,
  hashPassword,
  hashToken,
  issueViewerGrant,
  randomId,
  randomToken,
  verifyPassword,
  verifyTokenHash,
  verifyViewerGrant,
} from '../../apps/server/src/security/tokens.ts';

test('random credentials are URL-safe and unique', () => {
  const ids = new Set(Array.from({ length: 200 }, () => randomId(12)));
  assert.equal(ids.size, 200);
  const token = randomToken('vt', 32);
  assert.match(token, /^vt_[A-Za-z0-9_-]{43}$/);
  assert.ok(!token.includes('='));
});

test('token hashes verify without storing the secret', () => {
  const token = randomToken('bsk', 16);
  const hash = hashToken(token);
  assert.notEqual(hash, token);
  assert.equal(verifyTokenHash(token, hash), true);
  assert.equal(verifyTokenHash(`${token}x`, hash), false);
  assert.equal(constantTimeEqual('abc', 'abc'), true);
  assert.equal(constantTimeEqual('abc', 'abd'), false);
  assert.equal(constantTimeEqual('abc', 'abcd'), false);
});

test('passwords use salted scrypt and reject wrong input', () => {
  const first = hashPassword('correct horse battery staple');
  const second = hashPassword('correct horse battery staple');
  assert.notEqual(first, second, 'salt should make hashes unique');
  assert.equal(verifyPassword('correct horse battery staple', first), true);
  assert.equal(verifyPassword('wrong password', first), false);
  assert.equal(verifyPassword('anything', 'not-a-hash'), false);
});

test('viewer grants are signed, scoped and expiring', () => {
  const secret = randomToken('test', 32);
  const { grant, payload } = issueViewerGrant(secret, 'session_abcdef', 60);
  const verified = verifyViewerGrant(secret, grant, 'session_abcdef');
  assert.ok(verified);
  assert.equal(verified.sid, 'session_abcdef');
  assert.equal(verified.role, 'viewer');
  assert.equal(verified.exp, payload.exp);
  assert.equal(verifyViewerGrant(secret, grant, 'other_session'), null);
  assert.equal(verifyViewerGrant(`${secret}x`, grant, 'session_abcdef'), null);
  const [body] = grant.split('.');
  assert.equal(verifyViewerGrant(secret, `${body}.tampered`, 'session_abcdef'), null);

  const expired = issueViewerGrant(secret, 'session_abcdef', -1);
  assert.equal(verifyViewerGrant(secret, expired.grant, 'session_abcdef'), null);
});
