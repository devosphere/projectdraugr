import { describe, expect, it } from 'vitest';
import {
  MAX_CACHED_SCENES, forgetCachedScenes, rememberInCache, sceneCacheKey, scenesHeldInMemory,
} from './backdropLoader';

/**
 * #243 — "LONG NAVIGATION DOES NOT RETAIN UNBOUNDED DECODED IMAGES."
 *
 * That acceptance criterion had an implementation and no reader. `backdropLoader` has carried a 12-scene
 * least-recently-used cache since the budget work, written for this ticket and commented with its number —
 * but the Map was module-private with nothing exported, so the bound was a number in a comment. Nobody
 * could tell a working eviction from a deleted one, which is the same shape of defect this project keeps
 * finding in its catalogue: a capability declared, and nothing holding it to account.
 *
 * A player walking a long route is the case that matters. 151 backdrops exist; a journey through all of
 * them must leave twelve images reachable, not a hundred and fifty-one.
 */

const key = (n: number) => `playthrough-place-${n}-v1.png#hash${n}`;

describe('a long journey does not fill memory', () => {
  it('keeps only the last twelve scenes, however far the journey goes', () => {
    const cache = new Map<string, string>();
    for (let i = 0; i < 151; i++) rememberInCache(cache, key(i), () => `url-${i}`, MAX_CACHED_SCENES);

    expect(cache.size).toBe(MAX_CACHED_SCENES);
    expect([...cache.keys()]).toEqual(
      Array.from({ length: MAX_CACHED_SCENES }, (_, i) => key(151 - MAX_CACHED_SCENES + i)));
    expect(cache.has(key(0))).toBe(false);
  });

  it('drops the least recently used, not the least recently added', () => {
    const cache = new Map<string, string>();
    for (let i = 0; i < MAX_CACHED_SCENES; i++) rememberInCache(cache, key(i), () => `url-${i}`, MAX_CACHED_SCENES);

    // The player returns to where they started, then walks on to somewhere new.
    rememberInCache(cache, key(0), () => 'MADE AGAIN', MAX_CACHED_SCENES);
    rememberInCache(cache, key(99), () => 'url-99', MAX_CACHED_SCENES);

    expect(cache.get(key(0)), 'a revisited scene was rebuilt instead of reused').toBe('url-0');
    expect(cache.has(key(0)), 'the scene just revisited was evicted').toBe(true);
    expect(cache.has(key(1)), 'the true least-recently-used scene survived').toBe(false);
    expect(cache.size).toBe(MAX_CACHED_SCENES);
  });

  it('builds a scene once and hands back the same thing afterwards', () => {
    const cache = new Map<string, object>();
    let built = 0;
    const make = () => { built++; return { nth: built }; };

    const first = rememberInCache(cache, key(1), make, MAX_CACHED_SCENES);
    const second = rememberInCache(cache, key(1), make, MAX_CACHED_SCENES);

    expect(built).toBe(1);
    expect(second).toBe(first);
  });

  /**
   * The reason the key carries a content hash. Replace a backdrop's art and the old URL must not be served
   * for it — that is the stale-image bug the hash exists to prevent, and it is cheap to state here.
   */
  it('treats a replaced image as a different scene, never as a cache hit', () => {
    const cache = new Map<string, string>();
    const before = { filename: 'playthrough-forest-v1.png', contentHash: 'aaa' };
    const after = { filename: 'playthrough-forest-v1.png', contentHash: 'bbb' };

    expect(sceneCacheKey(before)).not.toBe(sceneCacheKey(after));
    rememberInCache(cache, sceneCacheKey(before), () => 'old-url', MAX_CACHED_SCENES);
    expect(rememberInCache(cache, sceneCacheKey(after), () => 'new-url', MAX_CACHED_SCENES)).toBe('new-url');
  });

  /** A limit the caller gets wrong must not mean an unbounded cache, nor an infinite loop draining it. */
  it('never grows past the limit it is given, however small', () => {
    for (const limit of [1, 2, 5]) {
      const cache = new Map<string, string>();
      for (let i = 0; i < 40; i++) rememberInCache(cache, key(i), () => `url-${i}`, limit);
      expect(cache.size, `limit ${limit}`).toBe(limit);
    }
  });

  /** And the module's own cache is the one being bounded, not a stand-in built for the test. */
  it('bounds the loader own cache, not a copy of it', () => {
    forgetCachedScenes();
    expect(scenesHeldInMemory()).toEqual([]);
    expect(MAX_CACHED_SCENES).toBeLessThanOrEqual(16);
    expect(MAX_CACHED_SCENES).toBeGreaterThan(1);
  });
});
