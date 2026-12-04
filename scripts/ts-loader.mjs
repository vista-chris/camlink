import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { transform } from 'esbuild';

/**
 * Minimal TypeScript ESM loader backed by esbuild.
 *
 * Node 22 builds shipped by some Linux distributions omit native TypeScript
 * support, so CamLink uses this loader for development and node:test runs.
 * Production builds bundle the server with esbuild (see scripts/build.mjs).
 */
export async function load(url, context, nextLoad) {
  if (url.endsWith('.ts') || url.endsWith('.tsx')) {
    const filename = fileURLToPath(url);
    const source = await readFile(filename, 'utf8');
    const result = await transform(source, {
      loader: url.endsWith('.tsx') ? 'tsx' : 'ts',
      format: 'esm',
      target: 'node22',
      sourcefile: filename,
      sourcemap: 'inline',
      jsx: 'automatic',
      tsconfigRaw: {
        compilerOptions: {
          jsx: 'react-jsx',
          target: 'ES2022',
          useDefineForClassFields: true,
        },
      },
    });
    return { format: 'module', source: result.code, shortCircuit: true };
  }
  return nextLoad(url, context);
}
