import { config } from './config.ts';
import { createApp } from './app.ts';
import { log } from './logger.ts';
import { SqliteSessionStore } from './store/sessions.ts';
import { SessionService } from './sessions/service.ts';
import { SignalingHub } from './signaling/hub.ts';
import { turnConfigured } from './webrtc/ice.ts';
import { lanUrls } from './network.ts';

const store = new SqliteSessionStore(config.databasePath);
let hub: SignalingHub;

const sessions = new SessionService(store, {
  viewerCount: (sessionId) => hub?.viewerCount(sessionId) ?? 0,
  broadcasterConnected: (sessionId) => hub?.broadcasterConnected(sessionId) ?? false,
  kickViewers: (sessionId, reason) => hub?.kickViewers(sessionId, reason),
  closeSession: (sessionId, reason) => hub?.closeSession(sessionId, reason),
});

hub = new SignalingHub(sessions);
const server = createApp({ sessions, hub });

const cleanup = setInterval(() => {
  try {
    const removed = sessions.cleanup();
    if (removed > 0) log.info('expired sessions removed', { removed });
  } catch (error) {
    log.error('session cleanup failed', { error: error instanceof Error ? error.message : String(error) });
  }
}, 5 * 60_000);
cleanup.unref();

server.listen(config.port, config.host, () => {
  const suffix = config.publicBaseUrl || `http://localhost:${config.port}`;
  log.info('CamLink signaling server listening', {
    port: config.port,
    host: config.host,
    studio: `${suffix}/studio/`,
    lanUrls: lanUrls(config.port),
    health: `${suffix}/api/health`,
    turnConfigured: turnConfigured(),
  });
});

server.on('error', (error) => {
  log.error('server error', { error: error.message });
  process.exitCode = 1;
});

let shuttingDown = false;
function shutdown(signal: string): void {
  if (shuttingDown) return;
  shuttingDown = true;
  log.info('shutting down', { signal });
  clearInterval(cleanup);
  hub.close();
  server.close(() => {
    try {
      store.close();
    } finally {
      process.exit(0);
    }
  });
  setTimeout(() => process.exit(1), 10_000).unref();
}

process.on('SIGINT', () => shutdown('SIGINT'));
process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('unhandledRejection', (reason) => {
  log.error('unhandled rejection', { error: reason instanceof Error ? reason.message : String(reason) });
});
