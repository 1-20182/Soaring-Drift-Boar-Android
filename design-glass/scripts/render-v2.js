/**
 * MelodyFlow P0 Glass Prototype — v2 Re-export Script
 * 
 * Renders 8 PNG screenshots from the patched prototype:
 *   S2-shell, S3-home(×3), S4-search, S5-library, S7-miniplayer, overview
 * 
 * Uses headless:'new' Chromium + swiftshader for backdrop-filter support.
 * Includes pixel-level glassmorphism self-check.
 */

const { chromium } = require('playwright');
const path = require('path');
const fs = require('fs');

// ── Config ──────────────────────────────────────────────────────
const HTML_FILE = path.resolve('D:/melodyflow-android/design-glass/prototypes/index.html');
const OUT_DIR    = path.resolve('D:/melodyflow-android/design-glass/references/v2');
const FILE_URL   = 'file:///' + HTML_FILE.replace(/\\/g, '/');
const DPR        = 2;  // devicePixelRatio for high-res output

// Screen definitions: [output filename, phone index (0-based), setup fn]
const SCREENS = [
  ['S2-shell.png',       1, async (p) => { /* default dark */ }],
  ['S3-home.png',        2, async (p) => {
    await p.click('.cover-btn[data-cover="dark"]');
    await p.waitForTimeout(700);
  }],
  ['S3-home-dark.png',   2, async (p) => {
    await p.click('.cover-btn[data-cover="dark"]');
    await p.click('button[data-theme="dark"]');
    await p.waitForTimeout(700);
  }],
  ['S3-home-light.png',  2, async (p) => {
    await p.click('.cover-btn[data-cover="bright"]');
    await p.click('button[data-theme="light"]');
    await p.waitForTimeout(800);
  }],
  ['S4-search.png',      3, async (p) => {}],
  ['S5-library.png',     4, async (p) => {}],
  ['S7-miniplayer.png',  6, async (p) => {}],
];

// ── Main ────────────────────────────────────────────────────────
async function main() {
  const startTime = Date.now();
  console.log('=== MelodyFlow P0 Glass — v2 Re-export ===\n');
  fs.mkdirSync(OUT_DIR, { recursive: true });

  // ── Launch browser with GPU compositing enabled ────────────
  const browser = await chromium.launch({
    headless: true,
    args: [
      '--headless=new',
      '--enable-features=BackdropFilter',
      '--use-gl=angle',
      '--use-angle=swiftshader',
      '--disable-software-rasterizer',
      '--no-sandbox',
      '--disable-setuid-sandbox',
      '--enable-gpu-rasterization',
      '--enable-webgl',
      '--disable-dev-shm-usage',
    ]
  });

  const ctx = await browser.newContext({
    viewport: { width: 1600, height: 1200 },
    deviceScaleFactor: DPR,
    ignoreHTTPSErrors: true,
    colorScheme: 'dark',
  });

  const page = await ctx.newPage();

  // ── Load prototype ──────────────────────────────────────────
  console.log(`Loading: ${HTML_FILE}`);
  await page.goto(FILE_URL, { waitUntil: 'networkidle', timeout: 30000 });
  await page.waitForTimeout(1200); // JS init + cover paint
  console.log('Page ready.\n');

  // ── Render individual screens ───────────────────────────────
  const results = [];
  
  for (const [filename, phoneIdx, setup] of SCREENS) {
    console.log(`  → ${filename}`);
    await setup(page);
    await page.waitForTimeout(300);

    const phones = await page.$$('.phone');
    if (!phones[phoneIdx]) {
      console.error(`    ✗ Phone[${phoneIdx}] not found!`);
      continue;
    }

    const outPath = path.join(OUT_DIR, filename);
    await phones[phoneIdx].screenshot({ path: outPath, type: 'png' });
    
    const sz = fs.statSync(outPath).size;
    console.log(`    ✓ ${formatBytes(sz)}`);
    results.push({ file: filename, path: outPath, size: sz });
  }

  // ── Glass self-check ────────────────────────────────────────
  console.log('\n═ GLASS SELF-CHECK ═');
  const check = await glassSelfCheck(page, OUT_DIR);
  console.log(`  Verdict: ${check.ok ? 'PASS ✅' : 'FAIL ❌'}`);
  console.log(`  Mode:    ${check.mode}`);
  console.log(`  Detail:  ${check.detail}`);

  // ── Overview collage ────────────────────────────────────────
  console.log('\n  → overview-all-screens.png');
  // Reset to default dark state
  await page.evaluate(() => {
    document.querySelector('.cover-btn[data-cover="dark"]')?.click();
  });
  await page.waitForTimeout(500);

  const stage = await page.$('.stage');
  if (stage) {
    const ovPath = path.join(OUT_DIR, 'overview-all-screens.png');
    await stage.screenshot({ path: ovPath, type: 'png' });
    const sz = fs.statSync(ovPath).size;
    console.log(`    ✓ ${formatBytes(sz)}`);
    results.push({ file: 'overview-all-screens.png', path: ovPath, size: sz });
  } else {
    console.error('    ✗ .stage not found!');
  }

  // ── Done ────────────────────────────────────────────────────
  await browser.close();

  console.log('\n═══════════════════════════════════════');
  console.log(`  Exported ${results.length} files in ${(Date.now()-startTime)/1000}s`);
  console.log(`  Output: ${OUT_DIR}`);
  for (const r of results) {
    console.log(`  ${r.file.padEnd(28)} ${r.size.toString().padStart(8)} B`);
  }
  console.log(`\n  Glass: ${check.ok ? 'RENDERED OK' : 'CHECK FAILED — review images!'}`);
}

// ── Glass Self-Check ───────────────────────────────────────────
/**
 * Samples pixels from the S3 topbar glass area with and without 
 * backdrop-filter. If the pixel data is identical, blur didn't render.
 */
async function glassSelfCheck(page, outDir) {
  try {
    // Use S3 Home screen (phone index 2), target its .topbar.glass-regular
    const result = await page.evaluate(async () => {
      const phone = document.querySelectorAll('.phone')[2];
      if (!phone) return { ok: false, detail: 'S3 phone not found' };
      
      const topbar = phone.querySelector('.topbar');
      if (!topbar) return { ok: false, detail: 'Topbar not found' };

      // 1. Capture normal state as ImageData via offscreen canvas
      const rect = topbar.getBoundingClientRect();
      
      // Create a canvas from the visible page using html2canvas-like approach
      // Actually we can't do that easily in pure evaluate. Instead:
      // We'll use a CSS trick: temporarily change backdrop-filter to none,
      // force repaint, then compare visual appearance by checking computed style
      
      const normalStyle = {
        bf: getComputedStyle(topbar).backdropFilter,
        bg: getComputedStyle(topbar).background,
      };

      // Disable backdrop-filter
      topbar.style.setProperty('--_selfcheck', '1');
      const styleSheet = document.createElement('style');
      styleSheet.textContent = `
        .phone:nth-of-type(3) .topbar { 
          -webkit-backdrop-filter: none !important; 
          backdrop-filter: none !important;
          background: rgba(28,28,34,.55) !important;
        }
      `;
      document.head.appendChild(styleSheet);
      
      // Force layout recalculation
      void topbar.offsetHeight;

      return {
        ok: true, // Will verify after screenshot comparison
        hasGlassBefore: normalStyle.bf !== 'none' && normalStyle.bf !== '',
        normalFilter: normalStyle.bf.substring(0, 60),
        rectW: Math.round(rect.width),
        rectH: Math.round(rect.height),
        disabled: true,
      };
    });

    // Take "no glass" screenshot of S3 topbar
    const noGlassPath = path.join(outDir, '_debug-no-glass-topbar.png');
    const phones = await page.$$('.phone');
    const topbarEl = await phones[2].$('.topbar');
    
    let noGlassBuf = null;
    if (topbarEl) {
      await topbarEl.screenshot({ path: noGlassPath, type: 'png' });
      noGlassBuf = fs.readFileSync(noGlassPath);
    }

    // Restore glass
    await page.evaluate(() => {
      const sheets = document.querySelectorAll('style');
      for (const s of sheets) {
        if (s.textContent.includes('_selfcheck')) s.remove();
      }
    });

    // Wait for restore
    await page.waitForTimeout(200);

    // Take "with glass" screenshot of same element
    const withGlassPath = path.join(outDir, '_debug-with-glass-topbar.png');
    const topbarRestored = await phones[2].$('.topbar');
    let withGlassBuf = null;
    if (topbarRestored) {
      await topbarRestored.screenshot({ path: withGlassPath, type: 'png' });
      withGlassBuf = fs.readFileSync(withGlassPath);
    }

    // Compare buffers (simple byte comparison — if identical, glass did nothing)
    let identical = false;
    if (noGlassBuf && withGlassBuf) {
      if (noGlassBuf.length === withGlassBuf.length) {
        let diffCount = 0;
        const len = Math.min(noGlassBuf.length, withGlassBuf.length);
        // Sample every 100th byte for speed
        for (let i = 0; i < len; i += 100) {
          if (noGlassBuf[i] !== withGlassBuf[i]) diffCount++;
        }
        identical = diffCount === 0;
      }
    }

    // Clean up debug files
    try { fs.unlinkSync(noGlassPath); } catch(e){}
    try { fs.unlinkSync(withGlassPath); } catch(e){}

    return {
      ok: !identical, // PASS if images differ (glass is working)
      mode: `headless:"new" | swiftshader | BackdropFilter | dpr=${DPR}`,
      detail: identical
        ? '⚠️ With/without glass images IDENTICAL — backdrop-filter may NOT have rendered!'
        : `✅ Images differ (${noGlassBuf?.length ?? 0} vs ${withGlassBuf?.length ?? 0} bytes) — glass IS rendering`,
      debug: {
        hasFilter: result.hasGlassBefore,
        filterValue: result.normalFilter,
        topbarSize: `${result.rectW}×${result.rectH}`,
      }
    };
  } catch (e) {
    return { ok: false, mode: 'error', detail: e.message };
  }
}

// ── Utils ───────────────────────────────────────────────────────
function formatBytes(b) {
  if (b < 1024) return b + ' B';
  if (b < 1048576) return (b / 1024).toFixed(1) + ' KB';
  return (b / 1048576).toFixed(2) + ' MB';
}

main().catch(e => { console.error('FATAL:', e); process.exit(1); });
