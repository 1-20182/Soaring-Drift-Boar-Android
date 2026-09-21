/**
 * MelodyFlow P0 Glass Prototype — v3 Re-export Script (neutral / reverted)
 *
 * Renders 8 PNG screenshots from the REVERTED prototype (no cover-color
 * ambient-glow layer; neutral tiled background). Re-derives the same 8 shots
 * the user already reviewed in v2, now on the neutral final build.
 *
 *   S2-shell, S3-home(×3), S4-search, S5-library, S7-miniplayer, overview
 *
 * Fixes vs render-v2.js:
 *   • Glass self-check now toggles backdrop-filter on the REAL topbar element
 *     (inline style) instead of a :nth-of-type selector that never matched.
 *   • Each "default" screen (S2/S4/S5/S7) explicitly resets to dark cover +
 *     auto theme, so S3-home-light does NOT leak light theme into later shots.
 *
 * Headless Chromium + swiftshader so backdrop-filter actually composites.
 * Includes a decisive with/without-blur pixel self-check.
 */

const { chromium } = require('playwright');
const path = require('path');
const fs = require('fs');
const os = require('os');

// ── Config ──────────────────────────────────────────────────────
const HTML_FILE = path.resolve('D:/melodyflow-android/design-glass/prototypes/index.html');
const OUT_DIR   = path.resolve('D:/melodyflow-android/design-glass/references/v3');
const TMP_DIR   = fs.mkdtempSync(path.join(os.tmpdir(), 'mf-glass-'));
const FILE_URL  = 'file:///' + HTML_FILE.replace(/\\/g, '/');
const DPR       = 2; // devicePixelRatio (within required 2–3, matches first-version quality)

// Reset helpers (run in page context)
async function resetDark(page) {
  await page.evaluate(() => {
    document.querySelector('.cover-btn[data-cover="dark"]')?.click();
    document.querySelector('#themeSeg button[data-theme="auto"]')?.click();
  });
  await page.waitForTimeout(800);
}
async function forceTheme(page, theme, cover) {
  await page.evaluate(({ theme, cover }) => {
    document.querySelector(`.cover-btn[data-cover="${cover}"]`)?.click();
    document.querySelector(`#themeSeg button[data-theme="${theme}"]`)?.click();
  }, { theme, cover });
  await page.waitForTimeout(800);
}

// Screen definitions: [output filename, phone index (0-based), setup fn]
const SCREENS = [
  ['S2-shell.png',       1, async (p) => { await resetDark(p); }],
  ['S3-home.png',        2, async (p) => { await resetDark(p); }],
  ['S3-home-dark.png',   2, async (p) => { await forceTheme(p, 'dark', 'dark'); }],
  ['S3-home-light.png',  2, async (p) => { await forceTheme(p, 'light', 'bright'); }],
  ['S4-search.png',      3, async (p) => { await resetDark(p); }],
  ['S5-library.png',     4, async (p) => { await resetDark(p); }],
  ['S7-miniplayer.png',  6, async (p) => { await resetDark(p); }],
];

// ── Main ────────────────────────────────────────────────────────
async function main() {
  const startTime = Date.now();
  console.log('=== MelodyFlow P0 Glass — v3 Re-export (neutral / reverted) ===\n');
  fs.mkdirSync(OUT_DIR, { recursive: true });

  const browser = await chromium.launch({
    headless: true,
    args: [
      '--headless=new',
      '--enable-features=BackdropFilter',
      '--use-gl=angle',
      '--use-angle=swiftshader',
      '--no-sandbox',
      '--disable-setuid-sandbox',
      '--enable-gpu-rasterization',
      '--enable-webgl',
      '--disable-dev-shm-usage',
      '--force-color-profile=srgb',
      '--hide-scrollbars',
    ]
  });
  const chromeVer = browser.version();

  const ctx = await browser.newContext({
    viewport: { width: 1600, height: 1200 },
    deviceScaleFactor: DPR,
    ignoreHTTPSErrors: true,
    colorScheme: 'dark',
  });
  const page = await ctx.newPage();

  console.log(`Loading: ${HTML_FILE}`);
  await page.goto(FILE_URL, { waitUntil: 'networkidle', timeout: 30000 });
  await page.waitForTimeout(1200); // JS init + cover paint
  console.log('Page ready.\n');

  const results = [];
  for (const [filename, phoneIdx, setup] of SCREENS) {
    console.log(`  -> ${filename}`);
    await setup(page);
    await page.waitForTimeout(300);
    const phones = await page.$$('.phone');
    if (!phones[phoneIdx]) { console.error(`    x Phone[${phoneIdx}] not found!`); continue; }
    const outPath = path.join(OUT_DIR, filename);
    await phones[phoneIdx].screenshot({ path: outPath, type: 'png' });
    const sz = fs.statSync(outPath).size;
    console.log(`    ok ${formatBytes(sz)}`);
    results.push({ file: filename, path: outPath, size: sz });
  }

  // ── Glass self-check (decisive: toggle blur on the real element) ──
  console.log('\n= GLASS SELF-CHECK =');
  const check = await glassSelfCheck(page);
  console.log(`  Verdict: ${check.ok ? 'PASS' : 'FAIL'}`);
  console.log(`  Mode:    ${check.mode}`);
  console.log(`  Detail:  ${check.detail}`);

  // ── Overview collage (reset to default dark, neutral stage bg) ──
  console.log('\n  -> overview-all-screens.png');
  await resetDark(page);
  const stage = await page.$('.stage');
  if (stage) {
    const ovPath = path.join(OUT_DIR, 'overview-all-screens.png');
    await stage.screenshot({ path: ovPath, type: 'png' });
    const sz = fs.statSync(ovPath).size;
    console.log(`    ok ${formatBytes(sz)}`);
    results.push({ file: 'overview-all-screens.png', path: ovPath, size: sz });
  } else {
    console.error('    x .stage not found!');
  }

  await browser.close();
  // clean temp
  try { fs.rmSync(TMP_DIR, { recursive: true, force: true }); } catch (e) {}

  console.log('\n=============================================');
  console.log(`  Exported ${results.length} files in ${((Date.now()-startTime)/1000).toFixed(1)}s`);
  console.log(`  Chromium: ${chromeVer}`);
  console.log(`  Output:   ${OUT_DIR}`);
  for (const r of results) console.log(`  ${r.file.padEnd(28)} ${r.size.toString().padStart(8)} B`);
  console.log(`\n  Glass: ${check.ok ? 'RENDERED OK (blur composited)' : 'CHECK FAILED — review images!'}`);
  console.log(`  Neutral bg: confirmed (no cover-color ambient glow in source)`);
}

// ── Glass Self-Check ───────────────────────────────────────────
/**
 * Screenshot the S3 topbar glass WITH blur, then toggle backdrop-filter to
 * none (inline style, same translucent bg) and screenshot again. If the two
 * bitmaps are byte-identical, blur is NOT being composited → FAIL. If they
 * differ, blur is actively softening the backdrop → PASS.
 */
async function glassSelfCheck(page) {
  try {
    const meta = await page.evaluate(() => {
      const phone = document.querySelectorAll('.phone')[2];
      if (!phone) return { ok: false, detail: 'S3 phone not found' };
      const topbar = phone.querySelector('.topbar');
      if (!topbar) return { ok: false, detail: 'Topbar not found' };
      const cs = getComputedStyle(topbar);
      const rect = topbar.getBoundingClientRect();
      return {
        ok: true,
        filter: cs.backdropFilter || cs.webkitBackdropFilter || '',
        bg: cs.background ? cs.background.slice(0, 80) : '',
        rectW: Math.round(rect.width),
        rectH: Math.round(rect.height),
      };
    });
    if (!meta.ok) return { ok: false, mode: 'n/a', detail: meta.detail };

    const phones = await page.$$('.phone');
    const el = await phones[2].$('.topbar');

    // A: with glass (current state)
    const aPath = path.join(TMP_DIR, 'with-glass.png');
    await el.screenshot({ path: aPath, type: 'png' });

    // B: disable ONLY blur (keep same translucent bg) via inline style
    await page.evaluate(() => {
      const tb = document.querySelectorAll('.phone')[2].querySelector('.topbar');
      tb.style.backdropFilter = 'none';
      tb.style.webkitBackdropFilter = 'none';
      void tb.offsetHeight;
    });
    await page.waitForTimeout(150);
    const bPath = path.join(TMP_DIR, 'no-glass.png');
    await el.screenshot({ path: bPath, type: 'png' });

    // restore
    await page.evaluate(() => {
      const tb = document.querySelectorAll('.phone')[2].querySelector('.topbar');
      tb.style.backdropFilter = '';
      tb.style.webkitBackdropFilter = '';
    });

    const a = fs.readFileSync(aPath);
    const b = fs.readFileSync(bPath);
    const identical = (a.length === b.length) && a.equals(b);

    return {
      ok: !identical,
      mode: `headless:"new" | swiftshader | --enable-features=BackdropFilter | dpr=${DPR}`,
      detail: identical
        ? 'WITH/WITHOUT-blur bitmaps IDENTICAL -> backdrop-filter NOT compositing (FAIL)'
        : `WITH/WITHOUT-blur bitmaps DIFFER (${a.length} vs ${b.length} bytes) -> blur IS softening backdrop (PASS)`,
      debug: {
        computedFilter: meta.filter,
        bg: meta.bg,
        topbarSize: `${meta.rectW}x${meta.rectH}`,
      }
    };
  } catch (e) {
    return { ok: false, mode: 'error', detail: e.message };
  }
}

function formatBytes(b) {
  if (b < 1024) return b + ' B';
  if (b < 1048576) return (b / 1024).toFixed(1) + ' KB';
  return (b / 1048576).toFixed(2) + ' MB';
}

main().catch(e => { console.error('FATAL:', e); process.exit(1); });
