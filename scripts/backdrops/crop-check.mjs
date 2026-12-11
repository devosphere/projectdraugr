#!/usr/bin/env node
/**
 * #239 — DOES THE DEFINING GEOGRAPHY SURVIVE THE CROP?
 *
 * Every backdrop is 1672 × 941 and painted with `background-size: cover`, so a viewport that is not 16:9
 * throws part of the picture away. How much is not a matter of opinion:
 *
 *   - A viewport WIDER than the image (2560 × 720, ultrawide) scales to the width and crops top and bottom.
 *     2560/1672 = 1.531, so the image becomes 1441 tall and 720 of it survives: THE MIDDLE 50% OF THE HEIGHT.
 *   - A viewport NARROWER (375 × 812, every phone in portrait) scales to the height and crops left and
 *     right. 812/941 = 0.863, so the image becomes 1443 wide and 375 survives: THE MIDDLE 26% OF THE WIDTH.
 *
 * So a focal point is ONE NUMBER PER AXIS, and each is only ever consulted on the axis being cropped. That
 * much was settled on #239 long ago. What was missing was any way to see whether a centred crop actually
 * loses anything, for 151 images that were not in the repository.
 *
 * They are now: `frontend/src/backdrops/snapshots` holds a 512px WebP of every declared backdrop (#1089).
 * That is enough to see where a scene's subject sits — it is not enough to judge fine detail, and this tool
 * does not try to.
 *
 * WHAT THIS MEASURES, AND WHAT IT DOES NOT DECIDE.
 *
 * Per axis it computes the distribution of DETAIL — the mean absolute gradient of luminance along each
 * column and each row — and asks two questions of it:
 *
 *   1. Where is the centre of mass? Off-centre means the picture's content leans one way.
 *   2. What fraction of the total detail falls inside the crop window a centred crop would keep?
 *
 * Detail is a proxy for subject, not the subject itself. A sky is smooth and a scree slope is busy, so a
 * mountain under an empty sky reads as bottom-heavy whether or not its summit is the point of the picture.
 * This tool therefore FLAGS CANDIDATES AND SETTLES NOTHING. A flagged image gets looked at; an unflagged one
 * is one a centred crop demonstrably keeps the content of. Which half of a painting is the defining half is
 * a judgement, and the judgement is recorded in the manifest, by a person or by a reviewer who has looked —
 * never by this script.
 *
 * THE MEASUREMENT IS COMMITTED, AND THE GATE READS THE MEASUREMENT.
 *
 * `--write` emits `frontend/src/backdrops/crop-profiles.json`, carrying each backdrop's two centred-crop
 * ratios AND the sha256 of the snapshot they were taken from. `theCropKeepsTheGround.test.ts` then holds
 * the registry to it with plain Node and no image toolchain at all — because a gate that needs sharp
 * installed is a gate somebody eventually turns off, which is the rule `make-snapshots.mjs --check`
 * already follows and the reason CI can run it. The recorded hash is what makes the data honest: replace
 * an image without re-measuring and the gate says so rather than passing on a stale number.
 *
 * Usage:
 *   node scripts/backdrops/crop-check.mjs                 # measure every snapshot, report candidates
 *   node scripts/backdrops/crop-check.mjs --write         # (re)write crop-profiles.json
 *   node scripts/backdrops/crop-check.mjs --check         # re-measure and fail on any drift; write nothing
 *   node scripts/backdrops/crop-check.mjs --sheets <dir>  # also write contact sheets of the two crops
 *   node scripts/backdrops/crop-check.mjs --only <key>    # one record, verbosely
 *
 * Requires `sharp`, which is deliberately NOT a dependency of this repository (see make-snapshots.mjs):
 *   npx -y -p sharp node scripts/backdrops/crop-check.mjs
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const REPO = path.join(HERE, '..', '..');
const SNAPSHOTS = path.join(REPO, 'frontend', 'src', 'backdrops', 'snapshots');
const MANIFEST = path.join(REPO, 'frontend', 'src', 'backdrops', 'backdrop-manifest.json');

/**
 * THE TWO EXTREME SUPPORTED VIEWPORTS, which are the only ones that can lose anything. The Playwright
 * matrix (#647) runs 375 / 700 / 768 / 1024 / 1280 / 2560; everything between these two crops less than
 * one of them does, so proving the extremes proves the matrix.
 */
export const CROPS = [
  { name: 'ultrawide 2560x720', axis: 'y', kept: 720 / (941 * (2560 / 1672)) },
  { name: 'phone 375x812', axis: 'x', kept: 375 / (1672 * (812 / 941)) },
];

/** Centre of mass of a 1-D distribution, as a fraction of its length. 0.5 is dead centre. */
export function centreOfMass(weights) {
  let total = 0, moment = 0;
  for (let i = 0; i < weights.length; i++) { total += weights[i]; moment += weights[i] * (i + 0.5); }
  return total === 0 ? 0.5 : moment / total / weights.length;
}

/**
 * The share of a distribution that a window of `kept` width, centred on `at`, contains.
 *
 * Fractional at the edges on purpose: a window boundary falling halfway through a column should count half
 * of it, or a one-column shift in a 512-wide image would move the answer by a visible step.
 */
export function shareInsideWindow(weights, kept, at = 0.5) {
  const n = weights.length;
  const halfWidth = (kept * n) / 2;
  const lo = Math.max(0, at * n - halfWidth), hi = Math.min(n, at * n + halfWidth);
  let inside = 0, total = 0;
  for (let i = 0; i < n; i++) {
    total += weights[i];
    const overlap = Math.max(0, Math.min(i + 1, hi) - Math.max(i, lo));
    inside += weights[i] * overlap;
  }
  return total === 0 ? 1 : inside / total;
}

/**
 * Where a window of `kept` width must sit to contain the most detail, as a fraction 0..1.
 *
 * This is the number a focal point would be, IF detail were the subject — which is exactly the assumption
 * this tool is not entitled to make. Reported so a reviewer looking at a flagged image has a starting point
 * to agree or disagree with, never written to the manifest by this script.
 */
export function bestWindow(weights, kept, step = 0.005) {
  let best = 0.5, bestShare = -1;
  for (let at = kept / 2; at <= 1 - kept / 2 + 1e-9; at += step) {
    const share = shareInsideWindow(weights, kept, at);
    if (share > bestShare) { bestShare = share; best = at; }
  }
  return { at: Math.round(best * 1000) / 1000, share: bestShare };
}

/** Mean absolute luminance gradient per column and per row, from raw greyscale pixels. */
export function detailProfiles(grey, width, height) {
  const cols = new Float64Array(width), rows = new Float64Array(height);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const i = y * width + x;
      const dx = x + 1 < width ? Math.abs(grey[i + 1] - grey[i]) : 0;
      const dy = y + 1 < height ? Math.abs(grey[i + width] - grey[i]) : 0;
      const g = dx + dy;
      cols[x] += g; rows[y] += g;
    }
  }
  return { cols: Array.from(cols), rows: Array.from(rows) };
}

/**
 * HOW MUCH DETAIL A CENTRED CROP MAY LOSE BEFORE THE IMAGE IS WORTH LOOKING AT.
 *
 * A centred window of 26% of the width would contain 26% of the detail in a perfectly even picture, so the
 * bar cannot be an absolute share — it has to be measured against what an even picture would give. The
 * threshold is therefore a RATIO: the centred window holds less than this multiple of its fair share.
 *
 * 0.80 was chosen by measuring the whole registry and reading the distribution rather than by taste: the
 * great majority of images sit above 0.9, and the tail below 0.8 is where a subject genuinely sits off to
 * one side. It is a flag threshold for human attention, not a pass/fail gate, which is why it is generous.
 */
export const WORTH_A_LOOK = 0.80;

/**
 * sharp, from wherever it happens to be installed — the same resolver `make-snapshots.mjs` carries, and for
 * the same reason it explains there: ESM `import()` does not consult NODE_PATH, that being a CommonJS rule,
 * so a script telling you to set it has to honour it itself.
 */
async function loadSharp() {
  try { return (await import('sharp')).default; } catch { /* try the paths the caller named */ }
  for (const root of (process.env.NODE_PATH ?? '').split(path.delimiter).filter(Boolean)) {
    if (!fs.existsSync(path.join(root, 'sharp', 'lib', 'index.js'))) continue;
    try {
      const { createRequire } = await import('node:module');
      return createRequire(path.join(root, 'noop.js'))('sharp');
    } catch { /* keep looking */ }
  }
  console.error('sharp is not available. Install it anywhere and point NODE_PATH at it:');
  console.error('  mkdir -p /tmp/t && (cd /tmp/t && npm i sharp)');
  console.error('  NODE_PATH=/tmp/t/node_modules node scripts/backdrops/crop-check.mjs');
  process.exit(2);
}

async function main() {
  const sharp = await loadSharp();
  const args = process.argv.slice(2);
  const sheetsDir = args.includes('--sheets') ? args[args.indexOf('--sheets') + 1] : null;
  const only = args.includes('--only') ? args[args.indexOf('--only') + 1] : null;
  const write = args.includes('--write'), check = args.includes('--check');
  if ((write || check) && only) throw new Error('--write/--check measure the whole registry, not one record');
  const { createHash } = await import('node:crypto');

  const manifest = JSON.parse(fs.readFileSync(MANIFEST, 'utf8'));
  const entries = (manifest.backdrops ?? manifest.entries ?? manifest)
    .filter(e => !only || e.backdropKey === only);
  if (entries.length === 0) throw new Error(`no manifest entry matches ${only}`);

  const results = [];
  for (const e of entries) {
    const file = path.join(SNAPSHOTS, e.filename.replace(/\.png$/i, '.webp'));
    if (!fs.existsSync(file)) { console.log(`  (no snapshot) ${e.backdropKey}`); continue; }
    const img = sharp(file).greyscale();
    const { data, info } = await img.raw().toBuffer({ resolveWithObject: true });
    const { cols, rows } = detailProfiles(data, info.width, info.height);

    const per = {};
    for (const crop of CROPS) {
      const weights = crop.axis === 'x' ? cols : rows;
      const centred = shareInsideWindow(weights, crop.kept, 0.5);
      const fair = crop.kept;
      per[crop.axis] = {
        crop: crop.name,
        kept: Math.round(crop.kept * 1000) / 10 + '%',
        centredShare: Math.round(centred * 1000) / 10 + '%',
        ratioToFair: Math.round((centred / fair) * 100) / 100,
        centreOfMass: Math.round(centreOfMass(weights) * 1000) / 1000,
        best: bestWindow(weights, crop.kept),
      };
    }
    const worst = Math.min(per.x.ratioToFair, per.y.ratioToFair);
    const sha = createHash('sha256').update(fs.readFileSync(file)).digest('hex');
    results.push({ key: e.backdropKey, lifecycle: e.lifecycle, per, worst, sha });

    if (sheetsDir) {
      fs.mkdirSync(sheetsDir, { recursive: true });
      const w = info.width, h = info.height;
      await sharp(file).extract({ left: 0, top: Math.round(h * (1 - CROPS[0].kept) / 2),
                                  width: w, height: Math.round(h * CROPS[0].kept) })
        .toFile(path.join(sheetsDir, `${e.backdropKey}--ultrawide.webp`));
      await sharp(file).extract({ left: Math.round(w * (1 - CROPS[1].kept) / 2), top: 0,
                                  width: Math.round(w * CROPS[1].kept), height: h })
        .toFile(path.join(sheetsDir, `${e.backdropKey}--phone.webp`));
    }
  }

  // ---- the committed measurement ---------------------------------------------------------------
  if (write || check) {
    const profiles = {
      _comment: 'Generated by scripts/backdrops/crop-check.mjs --write. Each entry is how much of a '
        + "backdrop's DETAIL a centred crop keeps at the two extreme supported viewports, as a multiple "
        + 'of the fair share an evenly-detailed picture would give. snapshotSha256 is the snapshot the '
        + 'numbers were taken from, so replacing art without re-measuring is caught rather than passed.',
      crops: CROPS.map(c => ({ name: c.name, axis: c.axis, keptFraction: Math.round(c.kept * 1e4) / 1e4 })),
      worthALook: WORTH_A_LOOK,
      backdrops: Object.fromEntries(results.map(r => [r.key, {
        x: r.per.x.ratioToFair, y: r.per.y.ratioToFair, snapshotSha256: r.sha,
      }])),
    };
    const out = path.join(REPO, 'frontend', 'src', 'backdrops', 'crop-profiles.json');
    const text = JSON.stringify(profiles, null, 2) + '\n';
    if (check) {
      const current = fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '';
      if (current !== text) {
        console.error('crop-profiles.json is out of date. Regenerate with:');
        console.error('  NODE_PATH=<where sharp is>/node_modules node scripts/backdrops/crop-check.mjs --write');
        process.exit(1);
      }
      console.log(`crop-profiles.json is current (${results.length} backdrops)`);
    } else {
      fs.writeFileSync(out, text);
      console.log(`wrote ${path.relative(REPO, out)} (${results.length} backdrops)`);
    }
  }

  results.sort((a, b) => a.worst - b.worst);
  console.log(`\nmeasured ${results.length} backdrops against two crops\n`);
  const flagged = results.filter(r => r.worst < WORTH_A_LOOK);
  console.log(`candidates worth looking at (centred crop keeps < ${WORTH_A_LOOK} of its fair share): ${flagged.length}\n`);
  for (const r of flagged) {
    console.log(`${r.key}  [${r.lifecycle}]`);
    for (const axis of ['x', 'y']) {
      const p = r.per[axis];
      console.log(`   ${axis}: ${p.crop} keeps ${p.kept}; centred holds ${p.centredShare} `
                + `(${p.ratioToFair}x fair), mass at ${p.centreOfMass}, best window ${p.best.at}`);
    }
  }
  const buckets = [0.7, 0.8, 0.9, 0.95, 1.0, 10];
  console.log('\ndistribution of the worse axis:');
  let from = 0;
  for (const to of buckets) {
    console.log(`  ${from.toFixed(2)}-${to === 10 ? '  +' : to.toFixed(2)}  `
      + '#'.repeat(results.filter(r => r.worst >= from && r.worst < to).length));
    from = to;
  }
  if (only) console.log('\n' + JSON.stringify(results[0], null, 2));
}

if (process.argv[1] && import.meta.url.endsWith(path.basename(process.argv[1]))) {
  main().catch(e => { console.error(e.message); process.exit(1); });
}
