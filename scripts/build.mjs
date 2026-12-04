import { build, context } from 'esbuild';
import fs from 'node:fs';
import { execFileSync, spawn } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const publicRoot = path.join(root, 'apps/server/public');
const tailwindBin = path.join(root, 'node_modules/.bin/tailwindcss');
const studioCssIn = path.join(root, 'apps/studio/src/tailwind.css');
const studioCssOut = path.join(root, 'apps/studio/src/tailwind.generated.css');

function compileStudioCss({ minify = true } = {}) {
  execFileSync(tailwindBin, ['-i', studioCssIn, '-o', studioCssOut, ...(minify ? ['--minify'] : [])], {
    cwd: root,
    stdio: 'inherit',
  });
}

const common = {
  bundle: true,
  sourcemap: true,
  logLevel: 'info',
  legalComments: 'none',
};

async function buildFrontend(name, entry, indexFile) {
  const outdir = path.join(publicRoot, name, 'assets');
  fs.rmSync(path.join(publicRoot, name), { recursive: true, force: true });
  fs.mkdirSync(outdir, { recursive: true });
  await build({
    ...common,
    entryPoints: [path.join(root, entry)],
    outdir,
    entryNames: 'app',
    assetNames: 'assets/[name]-[hash]',
    format: 'esm',
    platform: 'browser',
    target: ['chrome110', 'safari16', 'firefox115'],
    minify: true,
    jsx: 'automatic',
    loader: { '.woff2': 'file', '.svg': 'file' },
    define: { 'process.env.NODE_ENV': '"production"' },
  });
  fs.copyFileSync(path.join(root, indexFile), path.join(publicRoot, name, 'index.html'));
}

export async function buildAll({ minify = true } = {}) {
  compileStudioCss({ minify });
  fs.mkdirSync(publicRoot, { recursive: true });
  await buildFrontend('studio', 'apps/studio/src/main.tsx', 'apps/studio/index.html');
  await buildFrontend('receiver', 'apps/receiver/src/main.tsx', 'apps/receiver/index.html');
  fs.copyFileSync(path.join(root, 'apps/studio/public/favicon.svg'), path.join(publicRoot, 'favicon.svg'));

  fs.mkdirSync(path.join(root, 'dist/server'), { recursive: true });
  await build({
    ...common,
    entryPoints: [path.join(root, 'apps/server/src/index.ts')],
    outfile: path.join(root, 'dist/server/index.mjs'),
    platform: 'node',
    format: 'esm',
    target: 'node22',
    minify,
    sourcemap: true,
    packages: 'bundle',
    banner: {
      js: "import { createRequire as __createRequire } from 'node:module'; const require = __createRequire(import.meta.url);",
    },
  });

  const size = (dir) => {
    let total = 0;
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const target = path.join(dir, entry.name);
      if (entry.isDirectory()) total += size(target);
      else total += fs.statSync(target).size;
    }
    return total;
  };
  console.log(
    `Build complete: studio ${(size(path.join(publicRoot, 'studio')) / 1024).toFixed(0)} KB, ` +
      `receiver ${(size(path.join(publicRoot, 'receiver')) / 1024).toFixed(0)} KB, ` +
      `server ${(size(path.join(root, 'dist/server')) / 1024).toFixed(0)} KB`,
  );
}

export async function watchFrontends() {
  const options = (name, entry, indexFile) => ({
    ...common,
    entryPoints: [path.join(root, entry)],
    outdir: path.join(publicRoot, name, 'assets'),
    entryNames: 'app',
    format: 'esm',
    platform: 'browser',
    target: ['chrome110', 'safari16', 'firefox115'],
    minify: false,
    jsx: 'automatic',
    loader: { '.woff2': 'file', '.svg': 'file' },
    define: { 'process.env.NODE_ENV': '"development"' },
  });
  compileStudioCss({ minify: false });
  const cssWatch = spawn(tailwindBin, ['-i', studioCssIn, '-o', studioCssOut, '--watch'], {
    cwd: root,
    stdio: 'inherit',
  });
  fs.mkdirSync(path.join(publicRoot, 'studio/assets'), { recursive: true });
  fs.mkdirSync(path.join(publicRoot, 'receiver/assets'), { recursive: true });
  fs.copyFileSync(path.join(root, 'apps/studio/index.html'), path.join(publicRoot, 'studio/index.html'));
  fs.copyFileSync(path.join(root, 'apps/receiver/index.html'), path.join(publicRoot, 'receiver/index.html'));
  fs.copyFileSync(path.join(root, 'apps/studio/public/favicon.svg'), path.join(publicRoot, 'favicon.svg'));

  const studio = await context(options('studio', 'apps/studio/src/main.tsx', 'apps/studio/index.html'));
  const receiver = await context(options('receiver', 'apps/receiver/src/main.tsx', 'apps/receiver/index.html'));
  await Promise.all([studio.watch(), receiver.watch()]);
  return async () => {
    cssWatch.kill('SIGTERM');
    await Promise.all([studio.dispose(), receiver.dispose()]);
  };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  await buildAll();
}
