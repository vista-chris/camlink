import os from 'node:os';

/**
 * IPv4 addresses that another device on the same Wi-Fi/LAN can use to reach
 * this server. No DNS name or public domain is required.
 */
export function lanUrls(port: number): string[] {
  const results: string[] = [];
  for (const entries of Object.values(os.networkInterfaces())) {
    for (const entry of entries ?? []) {
      if (entry.internal || entry.family !== 'IPv4') continue;
      if (entry.address.startsWith('169.254.')) continue;
      results.push(`http://${entry.address}:${port}`);
    }
  }
  return [...new Set(results)];
}
