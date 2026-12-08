import { describe, expect, it } from 'vitest';
import manifest from './backdrop-manifest.json';
import { pickBackdrop, recordsFor, type RuntimeContext, type RuntimeRecord } from './resolveBackdrop';

/**
 * #240 / #228 — A BACKDROP THAT FAILED ITS REVIEW MUST NEVER REACH A PLAYER'S SCREEN.
 *
 * #240's acceptance asks for "rejected-key resolver negative tests", and there were none. The resolver does
 * the right thing — {@code servable} requires {@code lifecycle === 'ACTIVE'} — but nothing held it to that,
 * so the whole quarantine mechanism rested on one unguarded clause. The eighteen images the audit rejected
 * for a visible creature are still in the registry by design: the record of WHY an image was rejected is
 * worth keeping, and a key that is merely deleted is a key somebody re-adds.
 *
 * <p>Which makes "kept but never shown" a load-bearing promise, and this is the file that holds it.
 *
 * <p>Both directions are checked. A quarantined record must not be selectable even when it is the only
 * candidate and its file is sitting right there on disk — the usual way a guard like this fails is that it
 * only works when something else happens to be available to pick instead.
 */

type Entry = RuntimeRecord & { lifecycle: string; filename: string; review?: { state?: string } };

const entries = (Array.isArray(manifest) ? manifest : ((manifest as Record<string, unknown>).backdrops
  ?? (manifest as Record<string, unknown>).entries)) as Entry[];

/** The candidate a context answers to; an edge-or-beside setting names none of its own. */
const candidateOf = (c: RuntimeContext | string): string =>
  typeof c === 'string' ? c : ('candidate' in c ? c.candidate : '');

/** Every file exists as far as the resolver is concerned: nothing here is testing availability. */
const everythingIsOnDisk = () => true;

describe('a backdrop that failed its review is never shown', () => {
  it('has quarantined records to test with, or this file proves nothing', () => {
    const quarantined = entries.filter(e => e.lifecycle === 'QUARANTINED');
    expect(quarantined.length, 'the #240 audit quarantined eighteen; a zero here means the fixture is empty '
      + 'and every assertion below passes for free').toBeGreaterThan(0);
  });

  it('never picks a quarantined record, even as the only candidate with its file to hand', () => {
    for (const rejected of entries.filter(e => e.lifecycle === 'QUARANTINED')) {
      // Its own contexts are what would summon it, so ask with exactly those.
      const candidates = (rejected.contexts ?? []).map(candidateOf)
        .filter(Boolean);
      const asked = candidates.length > 0 ? candidates : [rejected.backdropKey];
      const pick = pickBackdrop(asked, [rejected], everythingIsOnDisk);
      expect(pick?.record?.backdropKey, `${rejected.backdropKey} is QUARANTINED and must not be selectable, `
        + 'even when it is the only record offered').not.toBe(rejected.backdropKey);
    }
  });

  it('never picks a record that is merely awaiting review either', () => {
    const unreviewed = entries.filter(e => e.lifecycle === 'PENDING_REVIEW');
    for (const waiting of unreviewed) {
      const pick = pickBackdrop([waiting.backdropKey], [waiting], everythingIsOnDisk);
      expect(pick?.record?.backdropKey, `${waiting.backdropKey} has not been reviewed and must not be shown`)
        .not.toBe(waiting.backdropKey);
    }
  });

  /**
   * And the other half, without which the first is satisfied by a resolver that shows nothing at all:
   * a sound ACTIVE record IS picked from the same call. The guard rejects what it should and nothing else.
   */
  it('still shows a sound record asked for the same way', () => {
    const sound = entries.find(e => e.lifecycle === 'ACTIVE' && (e.contexts ?? []).length > 0);
    expect(sound, 'the registry must contain at least one showable ACTIVE record').toBeTruthy();
    const candidates = (sound!.contexts ?? []).map(candidateOf)
      .filter(Boolean);
    const pick = pickBackdrop(candidates.length ? candidates : [sound!.backdropKey], [sound!], everythingIsOnDisk);
    expect(pick?.record?.backdropKey, 'an ACTIVE record must still be selectable, or the guard above is '
      + 'only passing because nothing is ever shown').toBe(sound!.backdropKey);
  });

  /**
   * The registry-wide statement: whatever the world asks for, nothing non-ACTIVE comes back. Run over every
   * candidate any record declares, against the whole registry at once, which is how the resolver is really
   * used — a quarantined record sitting beside a sound one is exactly the case a single-record test misses.
   */
  it('shows nothing non-ACTIVE for any candidate the registry itself declares', () => {
    const all = entries as RuntimeRecord[];
    const everyCandidate = [...new Set(entries.flatMap(e => (e.contexts ?? [])
      .map(candidateOf).filter(Boolean)))];
    expect(everyCandidate.length, 'no candidates to ask about').toBeGreaterThan(0);

    const shown: string[] = [];
    for (const candidate of everyCandidate) {
      const pick = pickBackdrop([candidate], all, everythingIsOnDisk);
      const key = pick?.record?.backdropKey;
      if (!key) continue;
      const record = entries.find(e => e.backdropKey === key);
      if (record && record.lifecycle !== 'ACTIVE') shown.push(`${candidate} -> ${key} (${record.lifecycle})`);
    }
    expect(shown, 'these candidates resolved to a backdrop that is not ACTIVE:\n' + shown.join('\n')).toEqual([]);
  });

  /** And `recordsFor` must not hand a rejected record to a caller that trusts what it is given. */
  it('is the resolver that enforces it, so what recordsFor offers is still filtered downstream', () => {
    const all = entries as RuntimeRecord[];
    const quarantined = entries.filter(e => e.lifecycle === 'QUARANTINED');
    for (const rejected of quarantined.slice(0, 5)) {
      const candidates = (rejected.contexts ?? []).map(candidateOf)
        .filter(Boolean);
      for (const candidate of candidates) {
        const offered = recordsFor(candidate, all, []);
        const pick = pickBackdrop([candidate], offered, everythingIsOnDisk);
        expect(pick?.record?.backdropKey).not.toBe(rejected.backdropKey);
      }
    }
  });
});
