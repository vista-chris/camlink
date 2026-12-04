import { spawn } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildAll, watchFrontends } from './build.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

console.log('Building initial bundles...');
await buildAll({ minify: false });
const stopWatching = await watchFrontends();

const server = spawn(
  process.execPath,
  ['--watch', '--import', './scripts/register-ts.mjs', 'apps/server/src/index.ts'],
  {
    cwd: root,
    stdio: 'inherit',
    env: { ...process.env, NODE_ENV: process.env.NODE_ENV ?? 'development' },
  },
);

let stopping = false;
async function shutdown() {
  if (stopping) return;
  stopping = true;
  server.kill('SIGTERM');
  await stopWatching();
  setTimeout(() => process.exit(0), 250).unref();
}

process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
server.on('exit', (code) => {
  if (!stopping) {
    console.error(`Server exited with code ${code ?? 'unknown'}`);
    shutdown();
    process.exitCode = code ?? 1;
  }
});
