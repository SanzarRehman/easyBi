// Renders public/favicon.svg to the PNG fallbacks with Playwright's Chromium (already a dev dependency).
// Run after changing the mark:  node scripts/generate-icons.mjs
// Output is committed: public/favicon-32.png, apple-touch-icon.png (180, opaque), icon-192.png, icon-512.png.
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const pub = join(dirname(fileURLToPath(import.meta.url)), '..', 'public');
const svg = readFileSync(join(pub, 'favicon.svg'), 'utf8');

const targets = [
  { file: 'favicon-32.png', size: 32, background: null, inset: 0 },
  { file: 'icon-192.png', size: 192, background: null, inset: 0 },
  { file: 'icon-512.png', size: 512, background: null, inset: 0 },
  // iOS masks the icon itself and shows black behind transparency: full-bleed on a white plate.
  { file: 'apple-touch-icon.png', size: 180, background: '#ffffff', inset: 0 },
];

const browser = await chromium.launch();
const page = await browser.newPage({ deviceScaleFactor: 1 });
for (const { file, size, background } of targets) {
  await page.setViewportSize({ width: size, height: size });
  await page.setContent(
    `<html><body style="margin:0;background:${background ?? 'transparent'}">` +
      svg.replace('<svg ', `<svg width="${size}" height="${size}" style="display:block" `) +
      '</body></html>',
  );
  await page.screenshot({ path: join(pub, file), omitBackground: !background, clip: { x: 0, y: 0, width: size, height: size } });
  console.log('wrote', file);
}
await browser.close();
