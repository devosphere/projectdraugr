/**
 * #239 — WHERE A BACKDROP IS ANCHORED WHEN THE VIEWPORT CROPS IT.
 *
 * Every backdrop is 1672 × 941 and painted with `background-size: cover`, so a viewport that is not 16:9
 * throws part of the picture away, and how much is arithmetic rather than opinion:
 *
 *   - WIDER than the image (2560 × 720, ultrawide): scaled to the width, cropped top and bottom. The image
 *     becomes 1441 tall and 720 survives — **the middle 50 % of the height**.
 *   - NARROWER (375 × 812, every phone in portrait): scaled to the height, cropped left and right. It
 *     becomes 1443 wide and 375 survives — **the middle 26 % of the width**.
 *
 * So an anchor is ONE NUMBER PER AXIS, and each is only ever consulted on the axis actually being cropped.
 *
 * THAT AXIS RULE IS NOT IMPLEMENTED HERE, AND DELIBERATELY SO. `background-position` already behaves
 * exactly this way: under `cover`, the axis with no overflow has nothing to position along, so its
 * component has no effect. Writing a rule to pick the axis ourselves would mean the browser's geometry and
 * ours both deciding the same thing — two readers of one question, which is the defect this project keeps
 * finding. We pass both numbers and let the one that matters be the one that matters.
 *
 * WHAT THE REGISTRY ACTUALLY DECLARES TODAY: nothing. All 132 ACTIVE backdrops survive both extreme crops
 * with their defining geography intact — measured over every snapshot by `scripts/backdrops/crop-check.mjs`
 * and then looked at, for the worst-scoring image and for the hardest subjects on each axis (discrete
 * features a horizontal crop could cut out; tall subjects a vertical crop could behead). `focalPoint` is
 * therefore OPTIONAL and unset everywhere, which is the honest state: a field carrying 151 invented
 * numbers would look authoritative and crop the wrong part of every picture.
 *
 * It exists because `theCropKeepsTheGround.test.ts` fails the day a replaced or added image stops
 * surviving a centred crop, and a gate whose only remedy is "commission different art" is a weaker gate
 * than one that can also be answered with a number.
 */

/** Where a backdrop is anchored, as fractions of its own width and height. 0.5 is dead centre. */
export interface FocalPoint {
  /** Consulted only when the viewport is NARROWER than the image, i.e. when left and right are cropped. */
  x: number;
  /** Consulted only when the viewport is WIDER than the image, i.e. when top and bottom are cropped. */
  y: number;
}

/** Dead centre: what every backdrop uses today, and what anything without an anchor gets. */
export const CENTRED: FocalPoint = { x: 0.5, y: 0.5 };

/** The CSS `background-position` for a scene with no anchor of its own. */
export const CENTRED_POSITION = '50% 50%';

/**
 * A declared anchor, cleaned up — or null if there isn't a usable one.
 *
 * Refuses anything outside 0..1 rather than clamping it. A focal point of 1.4 is not an anchor slightly
 * too far right; it is a value somebody wrote in the wrong units, and silently reading it as the edge
 * would bury the mistake in a picture nobody checks. Both axes must be present: half an anchor is a
 * question about the other half that nothing would ever ask.
 */
export function focalPointOf(record: { focalPoint?: { x?: number; y?: number } | null }): FocalPoint | null {
  const f = record.focalPoint;
  if (!f) return null;
  const { x, y } = f;
  if (typeof x !== 'number' || typeof y !== 'number') return null;
  if (!Number.isFinite(x) || !Number.isFinite(y)) return null;
  if (x < 0 || x > 1 || y < 0 || y > 1) return null;
  return { x, y };
}

/**
 * The CSS `background-position` a scene is painted with.
 *
 * Percentages, not pixels, because under `cover` a percentage positions the OVERFLOW: 0 % puts the image's
 * left edge at the box's left edge, 100 % puts its right edge at the box's right edge, and 50 % centres it.
 * That is the same meaning the focal fraction has, so the two map onto each other exactly and no geometry
 * has to be computed here at all.
 */
export function backgroundPositionFor(record: { focalPoint?: { x?: number; y?: number } | null }): string {
  const f = focalPointOf(record);
  if (!f) return CENTRED_POSITION;
  const pct = (n: number) => `${Math.round(n * 1000) / 10}%`;
  return `${pct(f.x)} ${pct(f.y)}`;
}

/**
 * WHICH AXIS A VIEWPORT CROPS, given the image's aspect ratio and the viewport's.
 *
 * Not used to position anything — `background-position` does that. It exists so a test can state the axis
 * rule as a fact about geometry and check it, and so the gate can say WHICH anchor a failing backdrop
 * needs rather than leaving a reviewer to work it out from two ratios.
 */
export function axisCropped(viewportW: number, viewportH: number, imageW = 1672, imageH = 941): 'x' | 'y' | 'neither' {
  const viewport = viewportW / viewportH, image = imageW / imageH;
  if (Math.abs(viewport - image) < 1e-6) return 'neither';
  return viewport > image ? 'y' : 'x';
}

/** What fraction of the cropped axis survives. 1 when nothing is cropped. */
export function fractionKept(viewportW: number, viewportH: number, imageW = 1672, imageH = 941): number {
  const axis = axisCropped(viewportW, viewportH, imageW, imageH);
  if (axis === 'neither') return 1;
  return axis === 'y'
    ? viewportH / (imageH * (viewportW / imageW))
    : viewportW / (imageW * (viewportH / imageH));
}
