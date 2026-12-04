import crypto from 'node:crypto';
import type { IceServer } from '../../../../shared/protocol.ts';
import { config } from '../config.ts';

/**
 * Returns the ICE servers advertised to a participant.
 *
 * TURN credentials are minted per request using the coturn REST API scheme:
 * username = "<expiry unix seconds>:camlink", credential = base64(HMAC-SHA1(secret, username)).
 * This avoids shipping a long-lived TURN password to every viewer.
 */
export function getIceServers(now = Date.now()): IceServer[] {
  const servers: IceServer[] = [...config.staticIceServers];
  if (config.turnUrls.length > 0 && config.turnSecret) {
    const expires = Math.floor(now / 1000) + config.turnTtlSeconds;
    const username = `${expires}:camlink`;
    const credential = crypto.createHmac('sha1', config.turnSecret).update(username).digest('base64');
    servers.push({
      urls: config.turnUrls,
      username,
      credential,
    });
  }
  return servers;
}

export function turnConfigured(): boolean {
  if (config.turnUrls.length > 0 && config.turnSecret) return true;
  return config.staticIceServers.some((server) => {
    const urls = Array.isArray(server.urls) ? server.urls : [server.urls];
    return urls.some((entry) => entry.startsWith('turn:') || entry.startsWith('turns:'));
  });
}
