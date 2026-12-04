import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { chromium } from 'playwright-core';

const root = process.cwd();
const port = Number(process.env.E2E_PORT ?? 8899);
const baseUrl = `http://127.0.0.1:${port}`;
const dbPath = path.join(root, '.cache', 'e2e.sqlite');
const screenshotDir = path.join(root, 'screenshots');
fs.mkdirSync(screenshotDir, { recursive: true });
fs.mkdirSync(path.dirname(dbPath), { recursive: true });
for (const suffix of ['', '-shm', '-wal']) fs.rmSync(`${dbPath}${suffix}`, { force: true });

if (!fs.existsSync(path.join(root, 'dist/server/index.mjs'))) {
  throw new Error('Build output missing. Run `npm run build` before the browser test.');
}

const server = spawn(process.execPath, ['dist/server/index.mjs'], {
  cwd: root,
  env: {
    ...process.env,
    PORT: String(port),
    HOST: '127.0.0.1',
    PUBLIC_BASE_URL: baseUrl,
    DATABASE_PATH: dbPath,
    GRANT_SECRET: 'e2e-test-secret-e2e-test-secret-e2e-test-secret',
    CORS_ORIGINS: baseUrl,
    LOG_LEVEL: 'warn',
    NODE_ENV: 'test',
  },
  stdio: ['ignore', 'pipe', 'pipe'],
});
let serverLog = '';
server.stdout.on('data', (chunk) => (serverLog += String(chunk)));
server.stderr.on('data', (chunk) => (serverLog += String(chunk)));

async function waitForServer() {
  for (let attempt = 0; attempt < 80; attempt += 1) {
    try {
      const response = await fetch(`${baseUrl}/api/health`);
      if (response.ok) return;
    } catch {
      // not up yet
    }
    await new Promise((resolve) => setTimeout(resolve, 150));
  }
  throw new Error(`Server did not start.\n${serverLog}`);
}

async function main() {
  await waitForServer();
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH ?? '/usr/bin/google-chrome',
    headless: true,
    args: [
      '--no-sandbox',
      '--disable-dev-shm-usage',
      '--use-fake-device-for-media-stream',
      '--use-fake-ui-for-media-stream',
      '--autoplay-policy=no-user-gesture-required',
    ],
  });

  const consoleErrors = [];
  try {
    const context = await browser.newContext({
      viewport: { width: 1280, height: 900 },
      permissions: ['camera', 'microphone'],
    });
    const studio = await context.newPage();
    studio.on('pageerror', (error) => consoleErrors.push(`studio pageerror: ${error.message}`));
    studio.on('console', (message) => {
      if (message.type() === 'error') consoleErrors.push(`studio console: ${message.text()}`);
    });

    await studio.goto(`${baseUrl}/studio/`, { waitUntil: 'networkidle' });
    await studio.waitForFunction(
      () => {
        const video = document.querySelector('video');
        return Boolean(video && video.videoWidth > 0 && !video.paused);
      },
      null,
      { timeout: 20_000 },
    );
    const cameraInfo = await studio.locator('video').evaluate((video) => ({
      width: video.videoWidth,
      height: video.videoHeight,
    }));
    assert.ok(cameraInfo.width >= 640, `unexpected camera width ${cameraInfo.width}`);
    await studio.screenshot({ path: path.join(screenshotDir, '01-studio-camera.png') });

    await studio.locator('.pro-live-button').click();
    await studio.waitForFunction(() => document.querySelector('.pro-live-button__label')?.textContent?.includes('END'), null, {
      timeout: 20_000,
    });
    await studio.waitForFunction(() => document.body.textContent?.includes('ON AIR'), null, { timeout: 15_000 });

    await studio.locator('.nav-item').nth(1).click();
    const urlInput = studio.locator('input[aria-label="Viewer URL"]').first();
    await urlInput.waitFor();
    const viewerUrl = await urlInput.inputValue();
    assert.match(viewerUrl, /\/r\/[A-Za-z0-9_-]{16}\?token=vt_/);
    await studio.waitForSelector('.pro-qr img', { timeout: 10_000 });

    const receiver = await context.newPage();
    receiver.on('pageerror', (error) => consoleErrors.push(`receiver pageerror: ${error.message}`));
    receiver.on('console', (message) => {
      if (message.type() === 'error') consoleErrors.push(`receiver console: ${message.text()}`);
    });
    const cleanUrl = new URL(viewerUrl);
    cleanUrl.searchParams.set('clean', '1');
    cleanUrl.searchParams.set('audio', '1');
    await receiver.goto(cleanUrl.toString(), { waitUntil: 'networkidle' });
    await receiver.waitForFunction(
      () => {
        const video = document.querySelector('video');
        return Boolean(video && video.videoWidth > 0 && !video.paused);
      },
      null,
      { timeout: 25_000 },
    );
    const remoteInfo = await receiver.locator('video').evaluate((video) => ({
      width: video.videoWidth,
      height: video.videoHeight,
      paused: video.paused,
    }));
    assert.ok(remoteInfo.width > 0, 'receiver has no video frames');
    assert.equal(remoteInfo.paused, false);
    await receiver.waitForTimeout(2200);
    await receiver.screenshot({ path: path.join(screenshotDir, '03-receiver-clean.png') });

    await studio.waitForFunction(
      () => document.body.textContent?.includes('1 /'),
      null,
      { timeout: 15_000 },
    );
    await studio.screenshot({ path: path.join(screenshotDir, '02-connections.png') });

    // Photo capture must not interrupt an active WebRTC stream.
    await studio.locator('.nav-item').nth(0).click();
    const [download] = await Promise.all([
      studio.waitForEvent('download'),
      studio.locator('.pro-photo-button').click(),
    ]);
    assert.match(download.suggestedFilename(), /^camlink-.+\.jpg$/);
    await studio.waitForFunction(
      () => document.body.textContent?.includes('Saved to device') || document.body.textContent?.includes('Captured '),
      null,
      { timeout: 15_000 },
    );
    await receiver.waitForTimeout(1200);
    assert.equal(
      await receiver.locator('video').evaluate((video) => video.paused),
      false,
      'receiver paused after a photo capture',
    );
    await studio.locator('.nav-item').nth(3).click();
    await studio.waitForSelector('.pro-gallery__item', { timeout: 10_000 });
    await studio.screenshot({ path: path.join(screenshotDir, '04-gallery.png') });

    await studio.locator('.nav-item').nth(2).click();
    await studio.waitForSelector('.pro-preset', { timeout: 10_000 });
    await studio.screenshot({ path: path.join(screenshotDir, '07-presets.png') });

    // Pause/resume from the connection panel.
    await studio.locator('.nav-item').nth(1).click();
    await studio.getByRole('button', { name: 'Pause', exact: true }).click();
    await receiver.waitForFunction(() => document.body.textContent?.includes('Paused'), null, { timeout: 10_000 });
    await studio.getByRole('button', { name: 'Resume', exact: true }).click();
    await receiver.waitForTimeout(700);

    // Rotating invalidates the previous URL and disconnects the receiver.
    await studio.getByRole('button', { name: 'Rotate link' }).click();
    await studio.getByRole('button', { name: 'Rotate link and disconnect viewers' }).click();
    await receiver.waitForFunction(() => document.body.textContent?.includes('Broadcast ended'), null, {
      timeout: 12_000,
    });
    const oldJoin = await fetch(`${baseUrl}/api/sessions/${new URL(viewerUrl).pathname.split('/').pop()}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: new URL(viewerUrl).searchParams.get('token') }),
    });
    assert.equal(oldJoin.status, 401, 'old token should be rejected after rotation');

    const rotatedUrl = await studio.locator('input[aria-label="Viewer URL"]').first().inputValue();
    assert.notEqual(rotatedUrl, viewerUrl);
    const receiver2 = await context.newPage();
    const rotatedClean = new URL(rotatedUrl);
    rotatedClean.searchParams.set('clean', '1');
    await receiver2.goto(rotatedClean.toString(), { waitUntil: 'networkidle' });
    await receiver2.waitForFunction(
      () => {
        const video = document.querySelector('video');
        return Boolean(video && video.videoWidth > 0 && !video.paused);
      },
      null,
      { timeout: 25_000 },
    );

    await studio.getByRole('button', { name: 'End broadcast' }).click();
    await studio.getByRole('button', { name: 'End broadcast' }).last().click();
    await studio.waitForFunction(() => document.body.textContent?.includes('No active broadcast'), null, {
      timeout: 15_000,
    });
    await receiver2.waitForFunction(() => document.body.textContent?.includes('Broadcast ended'), null, {
      timeout: 12_000,
    });

    // Tablet/mobile layout check.
    const mobileContext = await browser.newContext({
      viewport: { width: 390, height: 844 },
      deviceScaleFactor: 2,
      isMobile: true,
      hasTouch: true,
      permissions: ['camera', 'microphone'],
    });
    const mobile = await mobileContext.newPage();
    mobile.on('pageerror', (error) => consoleErrors.push(`mobile pageerror: ${error.message}`));
    await mobile.goto(`${baseUrl}/studio/`, { waitUntil: 'networkidle' });
    await mobile.waitForFunction(
      () => {
        const video = document.querySelector('video');
        return Boolean(video && video.videoWidth > 0);
      },
      null,
      { timeout: 20_000 },
    );
    await mobile.screenshot({ path: path.join(screenshotDir, '05-studio-mobile.png') });
    await mobile.locator('.nav-item').nth(4).click();
    await mobile.waitForTimeout(400);
    await mobile.screenshot({ path: path.join(screenshotDir, '06-settings-mobile.png') });
    await mobileContext.close();

    assert.deepEqual(consoleErrors, [], `browser errors: ${consoleErrors.join('\n')}`);
    console.log('E2E OK');
    console.log(`  camera: ${cameraInfo.width}x${cameraInfo.height}`);
    console.log(`  receiver: ${remoteInfo.width}x${remoteInfo.height}`);
    console.log(`  viewer URL: ${viewerUrl}`);
    console.log('  screenshots: screenshots/01..07');
  } finally {
    await browser.close();
  }
}

try {
  await main();
} finally {
  server.kill('SIGTERM');
  await new Promise((resolve) => setTimeout(resolve, 400));
  if (!server.killed) server.kill('SIGKILL');
}
