import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import manifest from './backdrop-manifest.json';
import {
  ASSET_DIR, ASSET_EXTENSION, ASSET_FILENAME, ASSET_GLOB, ASSET_PREFIX,
  globMatches, loadableName, whyUnloadable,
} from './assetNaming';

/**
 * #238 — IMPORT-MAP COMPLETENESS: every key the registry declares is one the application can load.
 *
 * The task's criterion was "all manifest keys resolve to buildable assets", and it could not be checked because
 * the question had three answers in three languages that nothing held together (see ./assetNaming.ts). The
 * criterion as literally written also cannot be met by a checkout: the art is 455 MB and deliberately stays out
 * of git, so a clean tree has six of the hundred and fifty-one images and `available()` is false for the rest.
 * That is correct behaviour, not a defect — a missing file walks its fallback chain by design.
 *
 * So the check splits along the line that actually matters, which `whyUnloadable` draws:
 *
 *   - ART ABSENT       — routine, and already proven everywhere it can be: the snapshot bijection (#1089) shows a
 *                        canonical asset was rendered for every declared key, and `npm run backdrops:check` runs
 *                        the full directory-manifest bijection against the art where the art is.
 *   - NAME UNLOADABLE  — a defect, invisible until something names it, and what this file checks. A registry
 *                        entry the glob can never match is an image the app cannot produce in ANY build.
 *
 * Every assertion below therefore holds with none of the art present, which is the only way it can run in CI.
 */

const HERE = path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const read = (...parts: string[]) => fs.readFileSync(path.join(HERE, ...parts), 'utf8');

type Entry = { backdropKey: string; filename: string; lifecycle: string };
const entries: Entry[] = (Array.isArray(manifest) ? manifest
  : ((manifest as Record<string, unknown>).backdrops ?? (manifest as Record<string, unknown>).entries)) as Entry[];

describe('every declared backdrop is one the application can load', () => {
  it('declares nothing the loader could never see', () => {
    const unloadable = entries.map(e => ({ e, why: whyUnloadable(e.filename) })).filter(x => x.why)
      .map(x => `${x.e.lifecycle}  ${x.e.backdropKey}  ->  ${x.e.filename}  ${x.why}`);
    expect(unloadable, `${unloadable.length} declared backdrops can never be loaded by any build:\n`
      + unloadable.join('\n')).toEqual([]);
    expect(entries.length).toBeGreaterThan(100); // an empty manifest would pass the above for free
  });

  /**
   * And the same claim made through the glob itself rather than through the filename rule, because those are
   * two statements too. The rule says `playthrough-<slug>-vN.png`; the glob says `playthrough-*.png`. A name
   * satisfying one and not the other is exactly the drift this file exists to catch.
   */
  it('declares nothing the glob pattern itself would miss', () => {
    const missed = entries.filter(e => !globMatches(ASSET_GLOB, `${ASSET_DIR}${e.filename}`))
      .map(e => `${e.backdropKey} -> ${e.filename}`);
    expect(missed, `${missed.length} declared backdrops fall outside ${ASSET_GLOB}:\n` + missed.join('\n'))
      .toEqual([]);
  });

  /**
   * THE LOADER MUST SPELL THE PATTERN THIS FILE'S CONSTANT SPELLS. Vite resolves `import.meta.glob` from the
   * source text at build time, so the loader cannot import `ASSET_GLOB` and use it; it has to write the literal
   * out. Reading the file back is therefore the only way the two can be held together, and without this the
   * constant is a comment that happens to compile.
   */
  it('keeps the loader glob and the naming rule as one fact', () => {
    const source = read('backdropLoader.ts');
    const globs = [...source.matchAll(/import\.meta\.glob\(\s*(['"])(.*?)\1/g)].map(m => m[2]);
    expect(globs, 'the loader must call import.meta.glob exactly once').toHaveLength(1);
    expect(globs[0], `backdropLoader.ts globs "${globs[0]}" but assetNaming.ts says "${ASSET_GLOB}" — `
      + 'widening one without the other is how a declared backdrop becomes unloadable').toBe(ASSET_GLOB);
  });

  /**
   * AND THE BUILDER MUST ADMIT EXACTLY WHAT THE APP CAN LOAD. `build-manifest.mjs generate` is what puts a
   * filename into the registry in the first place; if its regex were the wider one, it would admit a name the
   * loader cannot see and the manifest would carry it from then on. It is a `.mjs` script and cannot import a
   * `.ts` module, so this is held by source too.
   */
  it('keeps the builder filename rule and the naming rule as one fact', () => {
    const source = read('..', '..', '..', 'scripts', 'backdrops', 'build-manifest.mjs');
    const found = source.match(/^const FILE_RE = (\/.*\/)[a-z]*;$/m);
    expect(found, 'build-manifest.mjs must declare FILE_RE on one line').not.toBeNull();
    expect(found![1], `build-manifest.mjs admits ${found![1]} but assetNaming.ts says /${ASSET_FILENAME.source}/`)
      .toBe(`/${ASSET_FILENAME.source}/`);
  });

  /**
   * THE WIDEST OF THE THREE WAS THE SNAPSHOT PASS, and it is the one that made the gap reachable: it mapped
   * `.png`, `.jpg`, `.jpeg` and `.webp` source names to a snapshot, so a `.webp` asset would be rendered,
   * pass the snapshot bijection, pass the review gates — and be invisible to the loader forever. Holding it to
   * the one rule means a name it would have accepted now fails the first test in this file instead.
   */
  it('leaves the snapshot pass nothing wider to accept', () => {
    const source = read('snapshotsAreTheRecord.test.ts');
    const widened = [...source.matchAll(/\\\.\(([a-z|?()]+)\)/g)].map(m => m[1]);
    for (const alternation of widened) {
      const extras = alternation.split('|').map(x => x.replace(/[()?]/g, ''))
        .filter(ext => `.${ext}` !== ASSET_EXTENSION && ext !== 'jpe');
      expect(extras, `snapshotsAreTheRecord.test.ts still maps ${extras.join(', ')} to a snapshot, which the `
        + `loader cannot load — a declared .${extras[0]} would pass every snapshot gate and never appear`)
        .toEqual([]);
    }
  });

  /** The directory holds images that are deliberately NOT backdrops, and the prefix is what keeps them out. */
  it('claims none of the images that are not backdrops at all', () => {
    for (const notABackdrop of ['onboarding-forest-v1.png', 'overseer-atlas-v1.png', 'reference-mountain-v1.png']) {
      expect(loadableName(notABackdrop), `${notABackdrop} is not a world backdrop`).toBe(false);
      expect(entries.some(e => e.filename === notABackdrop)).toBe(false);
    }
  });
});

/**
 * The guards above are only worth having if they bite, so each failure they exist to catch is constructed here
 * and shown to fail. A gate that cannot fail is a gate that lies, and this registry has already had one.
 */
describe('the rule refuses what it was written to refuse', () => {
  it('refuses the smaller format that would otherwise pass every other gate', () => {
    expect(loadableName('playthrough-brook-v1.webp')).toBe(false);
    expect(whyUnloadable('playthrough-brook-v1.webp')).toContain(ASSET_EXTENSION);
    // and the glob agrees, by the other route
    expect(globMatches(ASSET_GLOB, `${ASSET_DIR}playthrough-brook-v1.webp`)).toBe(false);
  });

  it('refuses a name with no revision, because a cache keyed on the name could not tell it apart', () => {
    expect(loadableName('playthrough-brook.png')).toBe(false);
    expect(whyUnloadable('playthrough-brook.png')).toContain('revision');
    expect(loadableName('playthrough-brook-v2.png')).toBe(true);
  });

  it('refuses a path that climbs out of the asset directory', () => {
    expect(globMatches(ASSET_GLOB, `${ASSET_DIR}nested/playthrough-brook-v1.png`)).toBe(false);
  });

  it('names an unloadable declaration as unloadable rather than as missing art', async () => {
    const { unloadableNames } = await import('./backdropLoader');
    expect(unloadableNames(entries)).toEqual([]);
    const reported = unloadableNames([{ filename: 'playthrough-brook-v1.webp' }, { filename: 'elsewhere-v1.png' }]);
    expect(reported).toHaveLength(2);
    expect(reported[0]).toContain(ASSET_EXTENSION);
    expect(reported[1]).toContain(ASSET_PREFIX);
  });
});
