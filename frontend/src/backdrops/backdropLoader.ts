/**
 * #238 — load a backdrop by manifest key, lazily.
 *
 * The playthrough screen used to import four PNGs by hand and pick one from a seven-row table, so 147 of the
 * registry's images could never be shown. This loads whichever image the manifest and the backend's candidate chain
 * call for, and only when it is called for:
 *
 *   - Assets are discovered with a lazy `import.meta.glob`, so nothing is fetched or decoded until a scene wants it.
 *     A build only contains the images actually present in `src/assets`; every other key walks its fallback chain
 *     to one that is, ending at the registry root.
 *   - URLs are cached by filename and content hash, so a replaced image (new hash) is never served from the cache.
 *   - An image that fails to load or decode is rejected for the session and the next choice is taken, so a missing
 *     or corrupt file degrades to a valid neutral scene rather than a blank one.
 */
import { ASSET_DIR, loadableName, whyUnloadable } from './assetNaming';
import { backgroundPositionFor } from './cropFraming';
import { decodeArt } from './latestScene';
import { namesTheGround, pickBackdrop, type RuntimeRecord } from './resolveBackdrop';

// The registry is loaded on first use, as its own chunk. Imported statically it rode in the main bundle — the whole
// manifest, review history and all, downloaded before the title screen — for a screen that needs it only once a
// scene is asked for.
let records: Promise<RuntimeRecord[]> | null = null;
function loadRecords(): Promise<RuntimeRecord[]> {
  if (!records) {
    records = import('./backdrop-manifest.json').then(module => (module.default as { backdrops: RuntimeRecord[] }).backdrops.map(b => ({
      backdropKey: b.backdropKey, filename: b.filename, contentHash: b.contentHash, label: b.label,
      lifecycle: b.lifecycle, fallbackKey: b.fallbackKey, precedenceWeight: b.precedenceWeight,
      contexts: b.contexts ?? [],
      // #239. Absent on every record today, and read field-by-field like the rest so that the day one
      // carries an anchor it is one number in the manifest and no code change at all.
      focalPoint: (b as { focalPoint?: { x: number; y: number } | null }).focalPoint ?? null,
    })));
    records.catch(() => { records = null; }); // a failed fetch is retried next time rather than remembered
  }
  return records;
}

// The pattern is spelled out because Vite reads this argument from the source text at build time; a computed
// one resolves to nothing. `ASSET_GLOB` in ./assetNaming is the one statement of what it must say, and
// everyDeclaredBackdropIsOneTheAppCanLoad.test.ts reads this line to hold the two together — three copies of this
// rule drifting apart is how a declared backdrop can become one the application is unable to load (#238).
const ASSET_URLS = import.meta.glob('../assets/playthrough-*.png', { query: '?url', import: 'default' }) as
  Record<string, () => Promise<string>>;
const assetPath = (filename: string) => `${ASSET_DIR}${filename}`;

/**
 * Whether this image can be shown: a name the glob could match, AND a file that is actually in the build.
 *
 * The name check is not redundant with the lookup. Both failures read as `false` here, but they are different
 * facts and only one of them is fine: art absent from a checkout is routine and falls back by design, while a
 * name the glob can never match is a registry claiming an image it cannot produce — silently, for the life of the
 * build. {@link unloadableNames} is how that one gets said out loud instead of looking like missing art.
 */
const available = (filename: string) => loadableName(filename) && assetPath(filename) in ASSET_URLS;

/**
 * Declared backdrops whose names the application could never load, whatever art is present, with the reason.
 *
 * Empty in a healthy registry, including one with none of the art — which is the point: it separates "not in this
 * checkout" from "not loadable by any checkout", and only the second is a defect.
 */
export function unloadableNames(records: readonly { filename: string }[]): string[] {
  return records.filter(r => !loadableName(r.filename))
    .map(r => `${r.filename} — ${whyUnloadable(r.filename)}`);
}

/** The backdrop filenames this build actually carries. Exported so a budget or a gate can count them. */
export function filenamesInThisBuild(): string[] {
  return Object.keys(ASSET_URLS).map(p => p.slice(ASSET_DIR.length));
}

/**
 * How many scenes the cache remembers (#243). A long journey passes through many places, and an unbounded cache
 * would hold a reference to every image the browser ever decoded. Least-recently-used is evicted; an evicted URL is
 * simply fetched again, and the browser's own HTTP cache usually answers that without touching the network.
 */
export const MAX_CACHED_SCENES = 12;
const urlCache = new Map<string, Promise<string>>();
const rejected = new Set<string>();

/** The key a scene is cached under. Content hash included, so a replaced image is never served from the cache. */
export function sceneCacheKey(record: { filename: string; contentHash: string }): string {
  return `${record.filename}#${record.contentHash}`;
}

/**
 * THE EVICTION ITSELF, AS ARITHMETIC ON A MAP (#243).
 *
 * Pulled out of `urlFor` so that the bound this project promises — "long navigation does not retain unbounded
 * decoded images" — is something a test can actually hold it to. It was unobservable before: the cache was a
 * module-private Map with no reader, so the 12-scene limit was a number in a comment that nothing checked.
 * Nothing about the behaviour changed here; what changed is that it can now be proved.
 *
 * `Map` iterates in insertion order, so the oldest key is simply the first. A hit is deleted and re-inserted to
 * move it to the young end — which is what makes this least-RECENTLY-used rather than least-recently-ADDED, and
 * is the difference between a scene you keep returning to surviving and being dropped on its twelfth neighbour.
 */
export function rememberInCache<T>(cache: Map<string, T>, key: string, make: () => T, limit: number): T {
  const cached = cache.get(key);
  if (cached !== undefined) {
    cache.delete(key);               // re-insert so Map iteration order stays least-recently-used first
    cache.set(key, cached);
    return cached;
  }
  const made = make();
  cache.set(key, made);
  while (cache.size > limit) {
    const oldest = cache.keys().next();
    if (oldest.done) break;
    cache.delete(oldest.value);
  }
  return made;
}

/** Which scenes the cache is holding, oldest first. The only reader of this is the test that bounds it. */
export function scenesHeldInMemory(): string[] {
  return [...urlCache.keys()];
}

/** Empties the cache, so a test owns what it measures instead of inheriting another test's journey. */
export function forgetCachedScenes(): void {
  urlCache.clear();
}

function urlFor(record: RuntimeRecord): Promise<string> {
  return rememberInCache(urlCache, sceneCacheKey(record),
    () => ASSET_URLS[assetPath(record.filename)](), MAX_CACHED_SCENES);
}

export interface Scene {
  backdropKey: string;
  label: string;
  art: string;
  /**
   * Whether this scene NAMES THE GROUND IT IS STANDING ON (#932).
   *
   * <p>False for the registry's root, which is what every candidate falling through ends at: a stand-in
   * image, not a place. Its label is "Forest", and shown as a locality it put "Forest" under the heading of
   * a cave interior — and under every heading at all in a build without the generated art, which is the
   * symptom #878 was filed about. The ground is already named above it; a stand-in needs no name.
   */
  namesTheGround: boolean;
  /**
   * The CSS `background-position` this scene is painted with (#239).
   *
   * `50% 50%` for everything in the registry today, because everything in it survives a centred crop. It
   * is carried on the scene rather than left to the stylesheet so that an anchored image is anchored in
   * BOTH places it is painted — the ground and the cross-fade layer above it — which is the kind of thing
   * that otherwise gets fixed in one and not the other and shows as a jump mid-fade.
   */
  focus: string;
}

/**
 * The scene a place is shown with, decoded and ready to paint, or null if not even the root can be shown. Tries each
 * choice in turn and rejects one that will not load, so the answer is always an image that actually painted.
 */
export async function loadScene(candidates: string[]): Promise<Scene | null> {
  const RECORDS = await loadRecords();
  for (let attempt = 0; attempt <= RECORDS.length; attempt++) {
    const pick = pickBackdrop(candidates, RECORDS, available, rejected);
    if (!pick) return null;
    try {
      const art = await urlFor(pick.record);
      await decodeArt(art);
      return { backdropKey: pick.record.backdropKey, label: pick.record.label, art,
               namesTheGround: namesTheGround(pick),
               focus: backgroundPositionFor(pick.record) };
    } catch {
      rejected.add(pick.record.filename);
      urlCache.delete(`${pick.record.filename}#${pick.record.contentHash}`);
    }
  }
  return null;
}

/** Warm the URLs of a few likely next scenes without decoding them. Bounded, so it can never fetch the catalogue. */
export async function preloadScenes(candidateLists: string[][], limit = 2): Promise<void> {
  const RECORDS = await loadRecords();
  for (const candidates of candidateLists.slice(0, limit)) {
    const pick = pickBackdrop(candidates, RECORDS, available, rejected);
    if (pick) urlFor(pick.record).catch(() => rejected.add(pick.record.filename));
  }
}
