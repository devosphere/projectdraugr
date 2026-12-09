import { describe, expect, it } from 'vitest';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import manifest from './backdrop-manifest.json';
import profiles from './crop-profiles.json';
import review from '../../../scripts/backdrops/crop-review.json';
import {
  axisCropped, backgroundPositionFor, CENTRED_POSITION, focalPointOf, fractionKept,
} from './cropFraming';

/**
 * #239 — DOES THE DEFINING GEOGRAPHY SURVIVE THE CROP, AND WILL ANYONE KNOW WHEN IT STOPS?
 *
 * This task was closed once as asset-gated and reopened when the art became recoverable. Both states were
 * right at the time: the question is "does a centred crop lose the point of the picture", and for 147 of
 * 151 images that nobody could see, any answer would have been invented.
 *
 * It is answerable now. `frontend/src/backdrops/snapshots` holds a 512px WebP of every declared backdrop
 * (#1089), `scripts/backdrops/crop-check.mjs` measures all 151 against the two extreme supported
 * viewports, and the result is committed as `crop-profiles.json`. THE ANSWER IS THAT NO ACTIVE BACKDROP
 * NEEDS AN ANCHOR — measured, and then looked at for the worst-scoring image and for the hardest subjects
 * on each axis.
 *
 * So what this file guards is not today's answer but tomorrow's: art gets replaced, art gets added, and
 * the day one of them stops surviving a centred crop, something has to say so. Without that, #239 is a
 * sentence in a closed ticket.
 *
 * NO IMAGE TOOLCHAIN HERE, deliberately. `crop-profiles.json` carries the sha256 of the snapshot each
 * measurement was taken from, so staleness is caught with `node:crypto` and nothing else — the same rule
 * `make-snapshots.mjs --check` follows, and for the reason its CI step gives: a gate that needs sharp
 * installed is a gate somebody eventually turns off.
 */

const HERE = path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const SNAPSHOTS = path.join(HERE, 'snapshots');

type Entry = {
  backdropKey: string; filename: string; lifecycle: string;
  focalPoint?: { x: number; y: number } | null;
};
const entries: Entry[] = (Array.isArray(manifest) ? manifest
  : ((manifest as Record<string, unknown>).backdrops ?? (manifest as Record<string, unknown>).entries)) as Entry[];
const active = entries.filter(e => e.lifecycle === 'ACTIVE');

const measured = profiles.backdrops as Record<string, { x: number; y: number; snapshotSha256: string }>;
const snapshotFor = (filename: string) => path.join(SNAPSHOTS, filename.replace(/\.png$/i, '.webp'));
const sha = (file: string) => crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');

describe('the crop keeps the ground', () => {
  it('has a measurement for every backdrop the manifest declares', () => {
    const missing = entries.filter(e => !measured[e.backdropKey]).map(e => e.backdropKey);
    expect(missing, `${missing.length} backdrops have never been measured. Regenerate with:\n`
      + '  NODE_PATH=<where sharp is>/node_modules node scripts/backdrops/crop-check.mjs --write\n'
      + missing.join('\n')).toEqual([]);
    expect(active.length).toBeGreaterThan(100); // an empty registry would pass everything here for free
  });

  /**
   * AND THE MEASUREMENT IS OF THE IMAGE THAT IS ACTUALLY THERE. Replace a backdrop's art and its old
   * ratios would otherwise stand, so the gate below would be judging a picture that no longer exists —
   * which is worse than no gate, because it reads as a check that passed.
   */
  it('was measured from the snapshots that are in the tree now', () => {
    const stale = entries
      .filter(e => fs.existsSync(snapshotFor(e.filename)))
      .filter(e => measured[e.backdropKey] && measured[e.backdropKey].snapshotSha256 !== sha(snapshotFor(e.filename)))
      .map(e => e.backdropKey);
    expect(stale, `${stale.length} backdrops changed since they were measured. Re-measure with:\n`
      + '  NODE_PATH=<where sharp is>/node_modules node scripts/backdrops/crop-check.mjs --write\n'
      + stale.join('\n')).toEqual([]);
  });

  /**
   * THE GATE ITSELF. An ACTIVE backdrop whose centred crop keeps materially less than its fair share of
   * the picture's detail is one somebody should look at. There are three ways to answer it, and all three
   * are real work: re-frame the art, declare a `focalPoint`, or LOOK AT IT and record in
   * `scripts/backdrops/crop-review.json` what you saw.
   *
   * <p>The third exists because detail is a proxy for subject and not the subject, and the tool says so
   * itself. `forest-lakebank` is the standing example: it scores 0.78 down because its fern-and-litter
   * forest floor carries far more edge detail than the still water above it, while the ultrawide crop
   * keeps the lake, the far shore and the near bank in full. The honest answer there was neither a new
   * anchor nor a lowered threshold — tuning the instrument to the result is how a gate stops meaning
   * anything — but a note of what was actually on screen.
   */
  it('shows no backdrop whose centred crop loses the picture, unless it says where to anchor it', () => {
    const needsALook = active
      .filter(e => measured[e.backdropKey])
      .map(e => ({ e, m: measured[e.backdropKey] }))
      .filter(({ m }) => Math.min(m.x, m.y) < profiles.worthALook)
      .filter(({ e }) => !focalPointOf(e))
      .filter(({ e }) => !(e.backdropKey in review.keptItsSubject))
      .map(({ e, m }) => `${e.backdropKey}: a centred crop keeps ${m.x}x its share across and ${m.y}x down `
        + `(below ${profiles.worthALook}). Look at it, then either re-frame the art, give it a focalPoint `
        + `on the ${m.x < m.y ? 'x' : 'y'} axis, or record what you saw in `
        + 'scripts/backdrops/crop-review.json.');
    expect(needsALook, needsALook.join('\n')).toEqual([]);
  });

  /**
   * AND A REVIEW IS ONLY A REVIEW IF IT SAYS SOMETHING. An empty note, or one left behind for a key that
   * no longer scores badly, is how a waiver quietly becomes a blanket exemption — so each must be about a
   * backdrop that really is below the line, and each must actually describe what was on screen.
   */
  it('keeps no crop review that is empty or no longer about anything', () => {
    for (const [key, note] of Object.entries(review.keptItsSubject)) {
      expect(measured[key], `${key} is reviewed but not measured`).toBeDefined();
      expect(Math.min(measured[key].x, measured[key].y),
        `${key} no longer scores below ${profiles.worthALook}; its review is stale and should be removed`)
        .toBeLessThan(profiles.worthALook);
      expect(note.length, `${key}'s review says nothing about what was seen`).toBeGreaterThan(80);
    }
  });

  it('declares no anchor that is not a real one', () => {
    for (const e of entries) {
      if (e.focalPoint == null) continue;
      expect(focalPointOf(e), `${e.backdropKey} declares a focalPoint the loader would refuse: `
        + JSON.stringify(e.focalPoint)).not.toBeNull();
    }
  });
});

/**
 * The geometry the whole thing rests on, stated as arithmetic rather than as a comment. These numbers
 * decide which anchor is even consulted, and getting one backwards would anchor every phone on the axis
 * phones do not crop — a mistake that is invisible on a desktop and wrong on every handset.
 */
describe('which axis a viewport crops', () => {
  it('crops top and bottom when the viewport is wider than the image', () => {
    expect(axisCropped(2560, 720)).toBe('y');
    expect(fractionKept(2560, 720)).toBeCloseTo(0.4997, 3); // the middle half of the height
  });

  it('crops left and right when the viewport is narrower', () => {
    expect(axisCropped(375, 812)).toBe('x');
    expect(fractionKept(375, 812)).toBeCloseTo(0.2599, 3);  // about a quarter of the width
  });

  it('crops nothing at the image own ratio', () => {
    expect(axisCropped(1672, 941)).toBe('neither');
    expect(fractionKept(1672, 941)).toBe(1);
  });

  /** Every width the Playwright matrix (#647) runs, so the two extremes really are the extremes. */
  it('loses least at the middle widths the framing matrix walks', () => {
    const kept = [375, 700, 768, 1024, 1280, 2560].map(w => fractionKept(w, 812));
    expect(Math.min(...kept)).toBeCloseTo(fractionKept(375, 812), 6);
  });
});

describe('an anchor becomes a background-position, and a bad one does not', () => {
  it('centres anything with no anchor of its own', () => {
    expect(backgroundPositionFor({})).toBe(CENTRED_POSITION);
    expect(backgroundPositionFor({ focalPoint: null })).toBe(CENTRED_POSITION);
  });

  it('passes both numbers through as percentages, and lets CSS consult the one that matters', () => {
    expect(backgroundPositionFor({ focalPoint: { x: 0.25, y: 0.75 } })).toBe('25% 75%');
    expect(backgroundPositionFor({ focalPoint: { x: 0, y: 1 } })).toBe('0% 100%');
  });

  /**
   * Refused rather than clamped. A focal point of 1.4 is not an anchor slightly too far right; it is a
   * number written in the wrong units, and reading it as the edge would bury the mistake in a picture
   * nobody checks.
   */
  it('refuses an anchor that is out of range, the wrong type, or only half there', () => {
    for (const bad of [{ x: 1.4, y: 0.5 }, { x: -0.1, y: 0.5 }, { x: 0.5, y: 2 },
                       { x: 0.5 }, { y: 0.5 }, { x: NaN, y: 0.5 },
                       { x: '0.5' as unknown as number, y: 0.5 }]) {
      expect(focalPointOf({ focalPoint: bad }), JSON.stringify(bad)).toBeNull();
      expect(backgroundPositionFor({ focalPoint: bad })).toBe(CENTRED_POSITION);
    }
  });
});
