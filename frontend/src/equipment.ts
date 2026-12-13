// WHERE A WORN THING SHOWS (#1170).
//
// The Equipment panel listed everything at the torso under "Inner layer" and never read the layer the game had
// put it in, so a hide coat worn OVER the shirt read as worn beside it, inner. And the Load panel called every
// owned thing "Carried directly", a worn coat included. Both are answered from the same equipped list.

export type Worn = { id: string; displayName: string; bodyPosition: string; layer: string };

/** The game's layers, as the panel's rows name them. Held and hung things are not garment layers. */
const ROW_OF_LAYER: Record<string, 'inner' | 'body' | 'outer' | 'protective'> = {
  UNDER: 'inner',
  INNER: 'inner',
  CLOTHING: 'body',
  OUTER: 'outer',
  PROTECTION: 'protective',
};

/** The torso's four garment rows, each the names worn in it joined, or 'Empty'. */
export function torsoRows(equipped: Worn[] | undefined): { inner: string; body: string; outer: string; protective: string } {
  const rows = { inner: [] as string[], body: [] as string[], outer: [] as string[], protective: [] as string[] };
  for (const item of equipped ?? []) {
    if (item.bodyPosition !== 'TORSO') continue;
    // Something at the torso that is not a garment layer (strapped on, held against it) still shows somewhere:
    // the body layer, rather than vanishing from the panel.
    rows[ROW_OF_LAYER[item.layer] ?? 'body'].push(item.displayName);
  }
  const said = (names: string[]) => (names.length ? names.join(', ') : 'Empty');
  return { inner: said(rows.inner), body: said(rows.body), outer: said(rows.outer), protective: said(rows.protective) };
}

/** How the Load panel describes one owned thing: worn, held, hung, stored, or carried directly. */
export function howItIsCarried(item: { id: string; containerId: string | null }, equipped: Worn[] | undefined): string {
  const on = (equipped ?? []).find(e => e.id === item.id);
  if (on && ROW_OF_LAYER[on.layer]) return 'Worn';
  // A thing in a hand is held, whichever layer records it (a knife in the hand is ATTACHED there).
  if (on && on.bodyPosition.startsWith('HAND_')) return 'Held in your ' + (on.bodyPosition === 'HAND_LEFT' ? 'left' : 'right') + ' hand';
  if (on && on.layer === 'CARRIED') return 'Held';
  if (on && on.layer === 'ATTACHED') return 'Hung at your ' + on.bodyPosition.toLowerCase().replace(/_/g, ' ');
  return item.containerId ? 'Stored inside a carried container' : 'Carried directly';
}
