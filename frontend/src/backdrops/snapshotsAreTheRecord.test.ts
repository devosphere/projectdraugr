import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import manifest from './backdrop-manifest.json';

/**
 * #222 / #229 — CI CAN SEE THE BACKDROPS NOW, AND THESE ARE THE CHECKS THAT BUYS.
 *
 * The full art is 174 files and 455 MB and is deliberately not in the repository: the remote is 27 MB, and
 * committing the art would take it to roughly 480 MB — paid by every clone and by all nine CI checkouts on
 * every run, forever, because PNGs do not delta-compress and each regenerated image stores a complete new
 * blob. One pass over all 174 would add another 455 MB that can never be taken out again.
 *
 * So a clean checkout had six of the hundred and fifty-one images, and every gate that needed to look at a
 * backdrop was either impossible or would have passed vacuously against those six. That is worse than no
 * gate: a check that cannot fail is a check that lies.
 *
 * `scripts/backdrops/make-snapshots.mjs` renders every declared backdrop to a 512px WebP — about 24 KB each
 * and under 4 MB for the whole set. At that size a reviewer can still see what the scene is and whether a
 * living creature stands in it, which is all #228's governance needs to look at. The art stays outside git.
 *
 * Nothing in the application imports these. They exist so the repository can be checked against itself.
 */

const HERE = path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const SNAPSHOTS = path.join(HERE, 'snapshots');

type Entry = {
  backdropKey: string;
  filename: string;
  lifecycle: string;
  creatureFree: boolean;
  review?: {
    state?: string;
    reviewedBy?: string | null;
    reviewedAt?: string | null;
    findings?: { issue?: string; disposition?: string; source?: string }[];
  };
};

const entries: Entry[] = (Array.isArray(manifest) ? manifest : ((manifest as Record<string, unknown>).backdrops
  ?? (manifest as Record<string, unknown>).entries)) as Entry[];

/**
 * A snapshot's name, derived from the asset's. Only the one asset extension is stripped, deliberately: this used
 * to accept `.jpg`, `.jpeg` and `.webp` too, which made it the widest of the three places the asset-naming rule
 * was written and the one that made the gap reachable (#238). A declared `.webp` would have been snapshotted
 * here, passed the bijection below and the review gates above it, and been invisible to the loader forever. Now
 * an asset the application cannot load fails `everyDeclaredBackdropIsOneTheAppCanLoad` instead of passing here.
 */
const snapshotNameFor = (filename: string) => filename.replace(/\.(png)$/i, '') + '.webp';

const onDisk = () => (fs.existsSync(SNAPSHOTS) ? fs.readdirSync(SNAPSHOTS).filter(f => f.endsWith('.webp')) : []);

describe('the snapshots are the record CI reads', () => {
  it('has a snapshot for every backdrop the manifest declares', () => {
    const have = new Set(onDisk());
    const missing = entries.filter(e => !have.has(snapshotNameFor(e.filename)))
      .map(e => `${e.lifecycle}  ${e.backdropKey}  ->  ${snapshotNameFor(e.filename)}`);
    expect(missing, `${missing.length} declared backdrops have no snapshot. Regenerate with:\n`
      + '  node scripts/backdrops/make-snapshots.mjs\n' + missing.join('\n')).toEqual([]);
  });

  /**
   * A snapshot of a backdrop the manifest no longer declares is dead weight, and keeping it quietly is how a
   * v1 lingers after a v2 replaces it — the reviewer then approves a picture that is not the one being shown.
   */
  it('keeps no snapshot of a backdrop the manifest has stopped declaring', () => {
    const wanted = new Set(entries.map(e => snapshotNameFor(e.filename)));
    const orphans = onDisk().filter(f => !wanted.has(f));
    expect(orphans, `${orphans.length} snapshots belong to no manifest entry:\n` + orphans.join('\n')).toEqual([]);
  });

  /**
   * THE WHOLE POINT WAS TO STAY SMALL, so the size is a check and not a hope. The budget is roughly double
   * what the set costs today: room for the registry to grow by half again before anyone has to think about
   * it, and far too little room for the full art to be committed here by accident.
   */
  it('stays small enough that nobody has to think about it', () => {
    // READ FROM budgets.json, not written here: #243's whole complaint is numbers that drift, and a
    // ceiling kept in two places is a ceiling that drifts. The CI gate reads the same two figures.
    const budgets = JSON.parse(fs.readFileSync(
      path.join(HERE, '..', '..', '..', 'scripts', 'backdrops', 'budgets.json'), 'utf8'));
    const bytes = onDisk().reduce((n, f) => n + fs.statSync(path.join(SNAPSHOTS, f)).size, 0);
    expect(bytes, `the snapshot set is ${(bytes / 1048576).toFixed(2)} MB`)
      .toBeLessThanOrEqual(budgets.snapshots.maxTotalBytes);
    // And it must not be empty, which is the failure mode that makes every check above pass for free.
    expect(onDisk().length).toBeGreaterThanOrEqual(budgets.snapshots.minCount);
  });

  /**
   * #228's governance, read from the manifest alone: a backdrop that is SHOWN must be neutral ground —
   * unless a PERSON looked at that image and accepted the creature in it.
   *
   * <p>The owner did exactly that on 2026-12-10 for the nineteen the #240 audit had held out: the creatures
   * are distant and few in frame, and each site is dedicated to the species shown — a reindeer herd on a
   * reindeer highland range. #228 asks that the SIMULATION own encounters, and a site depicting the species
   * it is named for invents no encounter; it shows the place.
   *
   * <p>So the guarantee is unchanged in what it forbids: an ACTIVE image may carry a creature only where a
   * person signed for it on the record. An image that merely declares {@code creatureFree: false} and hopes
   * to walk in is still an offender, which is what the second list below holds.
   */
  it('shows no backdrop that is not creature-free, unless a person accepted the creature on it', () => {
    const shown = entries.filter(e => e.lifecycle === 'ACTIVE');
    const acceptedByAPerson = (e: Entry) => (e.review?.findings ?? []).some(
      f => (f.issue === 'CREATURE' || f.issue === 'AMBIGUOUS')
        && f.disposition === 'OWNER_ACCEPTED' && f.source === 'HUMAN');
    const offenders = shown
      .filter(e => e.creatureFree !== true && !acceptedByAPerson(e))
      .map(e => e.backdropKey);
    expect(offenders, 'an ACTIVE backdrop carrying a creature needs acceptance from a person on the record')
      .toEqual([]);
    expect(shown.length).toBeGreaterThan(100);
  });

  /**
   * AND THE EXCEPTION IS NOT A BLANK CHEQUE. Every image shown with a creature must name the person who
   * accepted it and when — otherwise the clause above would let any record through by carrying a finding
   * nobody signed, which is the one way a per-image exception becomes a general one.
   */
  it('every shown backdrop carrying a creature names who accepted it', () => {
    const withCreature = entries.filter(e => e.lifecycle === 'ACTIVE' && e.creatureFree !== true);
    expect(withCreature.length, 'the owner accepted nineteen; a zero here means this proves nothing')
      .toBeGreaterThan(0);
    for (const e of withCreature) {
      const by = e.review?.reviewedBy ?? '';
      expect(by, `${e.backdropKey} is shown with a creature and must name its reviewer`).toBeTruthy();
      expect(by.toUpperCase(), `${e.backdropKey} cannot be accepted by automated vision`)
        .not.toContain('AUTOMATED');
      expect(e.review?.reviewedAt ?? '', `${e.backdropKey} must say when it was accepted`)
        .toMatch(/^\d{4}-\d{2}-\d{2}/);
    }
  });

  /**
   * And an ACTIVE entry must have been reviewed — APPROVED against #241's checklist, or LEGACY for a key
   * that went ACTIVE before the contract existed. PENDING is exactly what must not be on show.
   */
  it('shows no backdrop whose review has not been settled one way or the other', () => {
    const unsettled = entries
      .filter(e => e.lifecycle === 'ACTIVE')
      .filter(e => !['APPROVED', 'LEGACY'].includes(e.review?.state ?? 'PENDING'))
      .map(e => `${e.backdropKey} (${e.review?.state ?? 'none'})`);
    expect(unsettled, 'an ACTIVE backdrop is either reviewed or frozen as pre-contract').toEqual([]);
  });
});
