/**
 * WHAT A BACKDROP ASSET IS CALLED — one statement of it (#238).
 *
 * "All manifest keys resolve to buildable assets" was the criterion, and the reason it could not be checked is
 * that the rule was written down THREE TIMES, in three languages, and nothing held any copy to the others:
 *
 *   1. `backdropLoader.ts`     `import.meta.glob('../assets/playthrough-*.png')`  — what the APP can load
 *   2. `build-manifest.mjs`    `FILE_RE = /^playthrough-(.+)-v(\d+)\.png$/`       — what the BUILDER will admit
 *   3. `snapshotsAreTheRecord` `.replace(/\.(png|jpe?g|webp)$/i, …)`              — what the SNAPSHOT pass admits
 *
 * (3) is strictly wider than (1) and (2), and that gap is a working route to the #878 symptom. Drop a
 * `playthrough-brook-v1.webp` into the assets — a smaller file, which is the very thing the snapshot decision
 * was about — and: the snapshot pass renders it, the snapshot bijection passes, the review gates pass, the
 * manifest can carry it, and the loader's glob never sees it. `available()` returns false forever, every
 * candidate chain steps over it, and it falls through to the registry root. Every gate green, and the player
 * sees "Forest" under a heading that is not a forest.
 *
 * So the rule lives here, once. The loader must still spell its pattern inline — Vite resolves
 * `import.meta.glob` statically and a computed argument gets it nothing — so {@link ASSET_GLOB} is the literal
 * it must carry, and `everyDeclaredBackdropIsOneTheAppCanLoad.test.ts` reads the loader's own source to hold it
 * to that. The builder's regex is held to {@link ASSET_FILENAME} the same way, because a `.mjs` script cannot
 * import this file.
 *
 * Kept free of Vite and the DOM, like `resolveBackdrop.ts`, so the rule can be tested without a build.
 */

/** Where the art lives, relative to this directory — the loader's glob is resolved from here. */
export const ASSET_DIR = '../assets/';

/**
 * The prefix that marks a file as a world backdrop. `onboarding-*`, `overseer-*` and `reference-*` images sit in
 * the same directory and are deliberately NOT backdrops: the title screen's own background and the atlas are not
 * chosen from the world, and must not ride into the backdrop registry or the initial payload (`budgets.json`
 * holds `maxBackdropImages` at a hard zero for exactly that reason).
 */
export const ASSET_PREFIX = 'playthrough-';

/**
 * The one format. Not a preference — a constraint the loader's glob enforces whether anybody meant it to or not,
 * so it is written down where it can be checked instead of being discovered by a backdrop that never appears.
 * Widening it is a real change: this constant, the loader's literal glob, and the builder's regex move together,
 * and the test will not let two of the three move without the third.
 */
export const ASSET_EXTENSION = '.png';

/**
 * The literal pattern `backdropLoader.ts` must pass to `import.meta.glob`. Vite reads that argument at build time
 * from the source text, so the loader cannot import this value and use it — it has to spell it out. What it can
 * be made to do is spell out THIS string and nothing else, which a test can verify by reading the file.
 */
export const ASSET_GLOB = `${ASSET_DIR}${ASSET_PREFIX}*${ASSET_EXTENSION}`;

/**
 * A backdrop filename in full: the prefix, a slug, and a `-vN` revision.
 *
 * The revision is not decoration. A replaced image gets a new filename, so a browser that cached the old one can
 * never serve it for the new — the same reason the URL cache is keyed on content hash. An asset without `-vN`
 * would be a file whose contents can change behind a name that cannot, which is the one thing the cache cannot
 * survive. Kept in step with `build-manifest.mjs`'s own `FILE_RE`, by test.
 */
export const ASSET_FILENAME = /^playthrough-(.+)-v(\d+)\.png$/;

/** Whether this is a name the built application could load at all, art present or absent. */
export function loadableName(filename: string): boolean {
  return ASSET_FILENAME.test(filename);
}

/**
 * WHY a declared backdrop could never be loaded, or null if its name is fine.
 *
 * The distinction this draws is the whole point. "The art is not in this checkout" and "this name is one the
 * application can never load" both show up as `available() === false`, and the first is correct and routine — the
 * full art is 455 MB and stays out of git, so a clean checkout falls back by design. The second is a lying
 * registry, and it is invisible unless something names it.
 */
export function whyUnloadable(filename: string): string | null {
  if (loadableName(filename)) return null;
  if (!filename.startsWith(ASSET_PREFIX)) {
    return `does not start with "${ASSET_PREFIX}", so the loader's glob cannot see it`;
  }
  if (!filename.endsWith(ASSET_EXTENSION)) {
    return `is not a ${ASSET_EXTENSION}, so the loader's glob cannot see it`;
  }
  return `carries no -vN revision, so a replaced image could not be told from the cached one`;
}

/**
 * The glob read as a matcher, for holding a pattern to the filenames it claims to cover.
 *
 * Only `*` is given meaning, which is all `import.meta.glob` is being asked for here; it matches within one path
 * segment and so must not cross a `/`.
 */
export function globMatches(pattern: string, path: string): boolean {
  const re = new RegExp('^' + pattern.split('*')
    .map(part => part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
    .join('[^/]*') + '$');
  return re.test(path);
}
