# Backdrop creature audit — automated vision pass, 2026-12-08

**Reviewer:** Claude (automated vision). **Under #240 this pass MAY FLAG BUT NEVER APPROVE** — nothing here
sets a record to APPROVED, and no lifecycle was changed by it. Creator review under #241 is still required for
every ACTIVE entry.

**Material:** the 512 px snapshots committed in `frontend/src/backdrops/snapshots/`, plus full-resolution crops
of the owner's art for anything that needed a closer look.

## Method

1. **Whole-registry sweep.** All 151 declared backdrops laid out in 3×3 contact sheets at native snapshot
   resolution (512 px per tile), seventeen sheets, every tile examined.
2. **Targeted second pass at 1.5× detail.** The 46 ACTIVE entries whose key names a creature or a creature's
   home — `badger-sett`, `bear-den`, `deer-range`, `raven-scavenging-range`, `trout-spawning-run` and so on —
   re-rendered **from the original art** at 768 px per tile and examined again. These are where a depicted
   animal is most likely to hide.
3. **Full-resolution crops**, brightened where the scene is dark, for every candidate either pass raised.

## Result

| | |
|---|---|
| backdrops examined | 151 |
| ACTIVE examined | 132 |
| **creatures found in an ACTIVE backdrop** | **0** |
| ambiguous, flagged for creator review | 1 |
| creatures confirmed in already-excluded records | 6 |

### Nothing ACTIVE shows a creature

Every creature this pass found was in a record that is already QUARANTINED. The existing quarantine decisions
were independently re-derived rather than taken on trust:

| record | what is actually visible |
|---|---|
| `golden-jackal-scrub-territory` | a standing jackal facing the viewer in the mid-ground, with further animal forms beside it |
| `reindeer-highland-range` | a line of quadrupeds crossing the middle distance |
| `giant-hornet-queen-nest` | flying insects around the nest |
| `nocturnal-firefly-marsh` | lit insects over the water |
| `wolverine-talus-territory` | a quadruped on the rock slope |
| `crocodilian-river-ambush-bank` | a submerged form in the channel |

All six were confirmed QUARANTINED in the manifest before being written down here, rather than recalled from
the sweep: the keys above are read back from the registry, not from my notes on which tile was which.

The habitat backdrops do exactly what the design asks: `badger-sett` is sett entrances under tree roots,
`arctic-fox-snowfield-den` is a den mouth and paw tracks in snow, `beaver-colony` is a dam and gnawed stumps.
Tracks, bones, nests, shed antlers, gnawed wood and burrow mouths are non-living habitat evidence and are
**not** findings — the simulation owns the encounter, the backdrop owns the place.

### One flagged: `gloom-moth-colony` (ACTIVE)

Cocoons hang from the underside of a fallen log — roughly a dozen, clearly rendered as pupal cases.

This is **genuinely on the line and is not mine to settle**:

- *for a finding* — a pupa is a living organism, and these are the subject of the frame rather than incidental;
- *against* — a cocoon is a built structure, the same category as the nests and burrow mouths that appear
  throughout the approved set, and nothing is moving or looking at the viewer.

Recorded as **AMBIGUOUS** per #240's "flag ambiguous ... for creator review". The schema's own note says a
CREATURE or AMBIGUOUS finding should block the image until resolved, which is a disposition only the creator
can set — so the record is left ACTIVE and untouched, and this file is the flag.

### Also flagged, separately: `undercut-riverbank-catfish-eel` v2 (PENDING_REVIEW)

Examined at full resolution in halves, brightened so the dark water reads. The elongated shape in the river is
a **waterlogged log** — bark texture, a splintered break, a snapped branch stub — and the dark beneath the
roots is a shadowed hollow. **No creature in either half.**

Offered as a finding, not a sign-off: lifecycle and the #241 checklist stay exactly as the creator set them.

## What this pass cannot do

It cannot approve anything. All 133 ACTIVE records carry review state LEGACY, and #241 requires APPROVED
against its six-point checklist, which only the creator can tick. This pass narrows that work: of 132 ACTIVE
backdrops, 131 were found clean on the creature criterion and one needs a decision.
