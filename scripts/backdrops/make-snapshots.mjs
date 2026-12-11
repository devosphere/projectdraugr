#!/usr/bin/env node
/**
 * #222 / #229 — SMALL-SCALE SNAPSHOTS OF EVERY BACKDROP, SO CI CAN SEE THEM.
 *
 * The full art is 174 files and 455 MB, and it is deliberately not in the repository: the remote is 27 MB
 * and committing the art would take it to ~480 MB, which every clone and all nine CI checkouts would then
 * pay for on every run — and PNGs do not delta-compress, so each regenerated image adds a complete new
 * blob forever. A pass over all 174 would add another 455 MB that can never be removed.
 *
 * So CI could not see the backdrops at all, and every gate built on them — coverage (#229), the decode and
 * bundle budgets (#243), the creature governance (#228/#240) — was either impossible or would have passed
 * vacuously against the six images a clean checkout happens to have.
 *
 * THESE SNAPSHOTS ARE THE ANSWER: 512px WebP, about 24 KB each and 3.6 MB for the whole set, which takes
 * the remote from 27 MB to roughly 31 MB. At that size a person — or a reviewer reading a pull request —
 * can still see what the scene is and whether a living creature stands in it, which is the only thing the
 * governance gate needs to look at. The full art stays where it belongs, outside git.
 *
 * WHAT THIS IS NOT: a shipped asset. Nothing in the frontend imports these. They exist so the repository
 * can be checked against itself.
 *
 * Usage:
 *   node scripts/backdrops/make-snapshots.mjs [--assets <dir>] [--check]
 *
 *   --assets  where the full-size art lives (default: frontend/src/assets)
 *   --check   report what would change and exit non-zero if anything is missing or stale; write nothing
 *
 * Requires `sharp`, which is NOT a dependency of this repository: install it where you run this
 * (`npm i sharp` in a scratch directory and run with NODE_PATH set, or `npx -y -p sharp node ...`).
 * Keeping it out of package.json is deliberate — the frontend build has no business depending on an
 * image-processing toolchain for a developer script that runs a few times a year.
 */
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

// fileURLToPath rather than import.meta.dirname: the latter arrived in Node 20.11 and this repository
// builds on 18, where it is quietly undefined and every path below would resolve against the wrong root.
const HERE = fileURLToPath(import.meta.url);
const ROOT = path.resolve(path.join(path.dirname(HERE), '..', '..'));
const MANIFEST = path.join(ROOT, 'frontend', 'src', 'backdrops', 'backdrop-manifest.json');
const SNAPSHOTS = path.join(ROOT, 'frontend', 'src', 'backdrops', 'snapshots');

/** The width every snapshot is rendered at. Wide enough to judge a scene; small enough to be free. */
export const SNAPSHOT_WIDTH = 512;
export const SNAPSHOT_QUALITY = 74;

const args = process.argv.slice(2);
const checkOnly = args.includes('--check');
const assetsAt = args.includes('--assets') ? args[args.indexOf('--assets') + 1]
                                           : path.join(ROOT, 'frontend', 'src', 'assets');

/** Every entry the manifest declares, whatever shape the file is wrapped in. */
export function entriesOf(manifest) {
  if (Array.isArray(manifest)) return manifest;
  for (const key of ['backdrops', 'entries', 'items']) if (Array.isArray(manifest[key])) return manifest[key];
  throw new Error('the manifest declares no array of backdrops');
}

/** The snapshot a declared file is stored under: its own stem, so a v1 and a v2 are different snapshots. */
export function snapshotNameFor(filename) {
  return filename.replace(/\.(png|jpe?g|webp)$/i, '') + '.webp';
}

/**
 * sharp, from wherever it happens to be installed.
 *
 * <p>ESM {@code import()} does NOT consult NODE_PATH — that is a CommonJS resolution rule, and a script
 * that told you to set it would be telling you something untrue. So NODE_PATH is honoured explicitly here,
 * because installing an image toolchain into a scratch directory is exactly how this gets run.
 */
async function loadSharp() {
  try {
    return (await import('sharp')).default;
  } catch { /* not resolvable from this file; try the paths the caller named */ }
  const roots = (process.env.NODE_PATH ?? '').split(path.delimiter).filter(Boolean);
  for (const root of roots) {
    const entry = path.join(root, 'sharp', 'lib', 'index.js');
    if (!fs.existsSync(entry)) continue;
    try {
      const { createRequire } = await import('node:module');
      return createRequire(path.join(root, 'noop.js'))('sharp');
    } catch { /* keep looking */ }
  }
  console.error('sharp is not available. Install it anywhere and point NODE_PATH at it:');
  console.error('  mkdir -p /tmp/t && (cd /tmp/t && npm i sharp)');
  console.error('  NODE_PATH=/tmp/t/node_modules node scripts/backdrops/make-snapshots.mjs');
  process.exit(2);
}

/**
 * THE GATE CI RUNS (#243), with no sharp, no art and no network.
 *
 * #243's own words: "CI does not run the on-disk manifest integrity check, which currently reports 147
 * missing filenames". It reported them because `backdrops:check` compares the manifest against the full
 * PNGs, and a clean checkout has six of them. That gate verifies each image's sha256 and dimensions
 * against the manifest — real integrity, and impossible without the 455 MB.
 *
 * This is the half that can travel. It cannot see the art, so it cannot catch a silently edited PNG; it
 * CAN catch everything that happens to the snapshots in the repository:
 *
 *   - a backdrop declared with no snapshot, or a snapshot belonging to no backdrop (the bijection)
 *   - a snapshot edited, swapped, truncated or regenerated at a different size (its hash moves)
 *   - the set quietly growing past its budget
 *
 * Source-byte drift is still `backdrops:check`'s job, run where the art actually lives.
 */
function verify() {
  const entries = entriesOf(JSON.parse(fs.readFileSync(MANIFEST, 'utf8')));
  const recordAt = path.join(SNAPSHOTS, 'snapshots.json');
  const problems = [];

  if (!fs.existsSync(SNAPSHOTS)) problems.push('there is no snapshots directory at all');
  if (!fs.existsSync(recordAt)) problems.push('snapshots/snapshots.json is missing — regenerate the snapshots');

  const onDisk = fs.existsSync(SNAPSHOTS)
    ? fs.readdirSync(SNAPSHOTS).filter(f => f.endsWith('.webp')).sort() : [];
  const wanted = entries.map(e => snapshotNameFor(e.filename)).sort();

  for (const w of wanted) if (!onDisk.includes(w)) problems.push(`declared but has no snapshot: ${w}`);
  for (const d of onDisk) if (!wanted.includes(d)) problems.push(`snapshot belongs to no manifest entry: ${d}`);

  let bytes = 0;
  if (fs.existsSync(recordAt)) {
    const record = JSON.parse(fs.readFileSync(recordAt, 'utf8'));
    const byName = new Map((record.snapshots ?? []).map(r => [r.name, r]));
    for (const name of onDisk) {
      const expected = byName.get(name);
      if (!expected) { problems.push(`snapshot is not in snapshots.json: ${name}`); continue; }
      const buf = fs.readFileSync(path.join(SNAPSHOTS, name));
      bytes += buf.length;
      const actual = crypto.createHash('sha256').update(buf).digest('hex');
      if (actual !== expected.sha256)
        problems.push(`snapshot has changed without being regenerated: ${name}`);
    }
    for (const r of record.snapshots ?? [])
      if (!onDisk.includes(r.name)) problems.push(`snapshots.json names a snapshot that is gone: ${r.name}`);
  }

  // The budget lives in budgets.json with the others, because a limit kept in two places is a limit that
  // drifts — and #243 exists to stop numbers drifting.
  const budgets = JSON.parse(fs.readFileSync(path.join(path.dirname(HERE), 'budgets.json'), 'utf8'));
  const cap = budgets.snapshots?.maxTotalBytes;
  if (typeof cap !== 'number') problems.push('budgets.json declares no snapshots.maxTotalBytes');
  else if (bytes > cap)
    problems.push(`the snapshot set is ${(bytes / 1048576).toFixed(2)} MB, over its ${(cap / 1048576).toFixed(2)} MB budget`);
  // Empty is the failure mode that makes every check above pass for free.
  if (onDisk.length < (budgets.snapshots?.minCount ?? 1))
    problems.push(`only ${onDisk.length} snapshots — the set is empty or truncated, which would make every check above vacuous`);

  if (problems.length) {
    console.error(`✗ backdrop snapshot check FAILED — ${problems.length} problem(s):`);
    for (const p of problems) console.error(`  - ${p}`);
    console.error('\nRegenerate with: node scripts/backdrops/make-snapshots.mjs');
    process.exit(1);
  }
  console.log(`✓ backdrop snapshots OK — ${onDisk.length} snapshots, bijection with the manifest, every hash `
    + `matches, ${(bytes / 1048576).toFixed(2)} MB of ${(cap / 1048576).toFixed(2)} MB budget.`);
}

async function main() {
  // --check NEVER LOADS SHARP, which is the whole point of it: CI must be able to run this gate with no
  // image toolchain and no 455 MB of art, on a plain `node`. Only generation needs sharp.
  const sharp = checkOnly ? null : await loadSharp();
  if (checkOnly) return verify();

  const entries = entriesOf(JSON.parse(fs.readFileSync(MANIFEST, 'utf8')));
  fs.mkdirSync(SNAPSHOTS, { recursive: true });

  const wanted = new Set(entries.map(e => snapshotNameFor(e.filename)));
  const missingArt = [];
  let written = 0, unchanged = 0;

  for (const entry of entries) {
    const source = path.join(assetsAt, entry.filename);
    const target = path.join(SNAPSHOTS, snapshotNameFor(entry.filename));
    if (!fs.existsSync(source)) { missingArt.push(entry.filename); continue; }
    if (fs.existsSync(target)) { unchanged++; continue; }
    if (checkOnly) { written++; continue; }
    await sharp(source).resize({ width: SNAPSHOT_WIDTH }).webp({ quality: SNAPSHOT_QUALITY }).toFile(target);
    written++;
  }

  // A snapshot for a backdrop the manifest no longer declares is dead weight, and silently keeping it is
  // how a v1 lingers after a v2 replaces it.
  const orphans = fs.readdirSync(SNAPSHOTS).filter(f => f.endsWith('.webp') && !wanted.has(f));
  if (!checkOnly) for (const o of orphans) fs.unlinkSync(path.join(SNAPSHOTS, o));

  const total = fs.existsSync(SNAPSHOTS)
    ? fs.readdirSync(SNAPSHOTS).filter(f => f.endsWith('.webp'))
        .reduce((n, f) => n + fs.statSync(path.join(SNAPSHOTS, f)).size, 0)
    : 0;

  // THE SNAPSHOTS' OWN RECORD (#243), so CI can check them without the art.
  //
  // `backdrops:check` verifies each image's sha256 and dimensions against the manifest, which needs the
  // original bytes — 455 MB that CI will never have. That is why the bijection gate was left unwired and
  // why the integrity check reported 147 missing filenames. It cannot check the ART in CI, but it can
  // check THESE: a snapshot that is edited, swapped or truncated changes its hash, and a snapshot that is
  // deleted or orphaned breaks the bijection. Source-byte drift is still caught by `backdrops:check` where
  // the art lives; this is the half of it that can travel.
  if (!checkOnly) {
    const record = fs.readdirSync(SNAPSHOTS).filter(f => f.endsWith('.webp')).sort().map(name => {
      const bytes = fs.readFileSync(path.join(SNAPSHOTS, name));
      return { name, bytes: bytes.length, sha256: crypto.createHash('sha256').update(bytes).digest('hex') };
    });
    fs.writeFileSync(path.join(SNAPSHOTS, 'snapshots.json'),
      JSON.stringify({ _comment: 'Written by scripts/backdrops/make-snapshots.mjs (#243). One row per snapshot: '
        + 'its size and the hash of its bytes. CI verifies these, which is the integrity check that can run '
        + 'without the 455 MB of original art. Do not hand-edit — regenerate.',
        width: SNAPSHOT_WIDTH, quality: SNAPSHOT_QUALITY, snapshots: record }, null, 2) + '\n');
  }

  console.log(`manifest entries   ${entries.length}`);
  console.log(`snapshots written  ${written}`);
  console.log(`already present    ${unchanged}`);
  console.log(`orphans removed    ${orphans.length}${orphans.length ? ' (' + orphans.join(', ') + ')' : ''}`);
  console.log(`total on disk      ${(total / 1048576).toFixed(2)} MB`);
  if (missingArt.length) {
    console.error(`\nDECLARED BUT THE ART IS NOT THERE (${missingArt.length}):`);
    for (const m of missingArt) console.error('   ' + m);
    console.error('\nEither the manifest names a file that no longer exists, or the art has not been copied in.');
    process.exit(1);
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === path.resolve(HERE)) main();

export { crypto };
