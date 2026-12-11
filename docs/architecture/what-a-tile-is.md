# What a tile is — the distance convention, and one cost model for crossing one

**#1042.** A player making short out-and-back supply trips between a wetland camp and a wooded river bank
asked a fair question the codebase could not answer: *what physical distance does a tile crossing
represent?* A repository search found no metres-per-tile anywhere. Movement had a cost and no scale behind
it, which makes every argument about whether that cost is fair unresolvable.

## The convention: one tile is one kilometre

This is **read out of the existing table, not invented to rationalise it.** `terrain_going` already says
grassland takes **15 minutes** to cross. One kilometre in fifteen minutes is **4 km/h** — an ordinary
walking pace over open ground, the figure every hiking table in the world uses. Fix the scale there and
every other row falls out as a real speed:

| biome | minutes/tile | implied speed | what that is |
|---|---|---|---|
| grassland | 15 | 4.0 km/h | an ordinary walk over open ground |
| coast | 18 | 3.3 km/h | shingle and soft sand |
| temperate forest | 22 | 2.7 km/h | picking a line through undergrowth |
| river bank | 24 | 2.5 km/h | broken, wet footing |
| highland / cave mouth | 26 | 2.3 km/h | climbing, uneven rock |
| cave interior | 34 | 1.8 km/h | dark, hands needed |
| wetland | 36 | 1.7 km/h | wading |
| mountain | 40 | 1.5 km/h | real climbing with a load |
| ocean | 60 | 1.0 km/h | swimming or a raft |

Not one of those is implausible, which is the test of a scale chosen honestly: it had to make **all ten**
rows reasonable at once, and a kilometre is the only round figure that does. Half a kilometre would make
mountain crossing 0.75 km/h — slower than crawling. Two kilometres would make grassland 8 km/h, which is
running.

A kilometre is also the right order of size for what a chunk *holds*: a camp, a stand of willow, a stretch
of river bank and a wildlife site, without them being on top of one another.

## Chunk positions are an abstraction, deliberately

A Chronicle is **in** a chunk, not at a point inside it. Everything within the chunk is "within reach" and
costs no travel — gathering, building, working at the hearth. That is why `FORAGE_GROUND`, `GATHER_*` and
the assembly acts charge their own duration and no distance: they are things done *here*, inside the
kilometre.

This is the answer to #1042's seventh requirement. Local work is already distinct from a tile crossing,
and the distinction is positional, not a special case: a tile crossing is the only act that reads
`terrain_going` at all.

## One cost model for one journey

Before this change the two ways of asking disagreed about the identical step:

```
                 `move west`        `travel to camp` (1 chunk)
grassland        30 min (card)      15 min (terrain_going)     <- twice as dear
wetland          30 min (card)      36 min (terrain_going)     <- cheaper than wading is
```

MOVE took a flat 30 minutes from `activity_impact` regardless of what it crossed; TRAVEL had read
`terrain_going` since V335. So a player who navigated by compass paid double over meadow and was
undercharged for a fen, and no explanation existed for either.

`goingOfTheStep` now reads the going of **the ground being entered** — the same table, the same row — so
equivalent journeys cost the same however they were asked for. Where a step leaves the map or no bearing
was stated, the card's figure still stands; there is no ground to read.

## What is deliberately not changed here

- **Labour energy.** MOVE and TRAVEL both charge 6 base points scaled by carried mass. #1042 asks for
  travel-specific labour to be separated from baseline metabolism and for segmentation exploits to be
  checked; that is a physiology question shared with #987 and is not settled by the duration fix.
- **Riding.** It keeps its existing share of walking time, so hard country stays hard for a rider.
- **Multi-tile labour accounting.** #1042 flags that one multi-tile TRAVEL may pay a single action charge
  where equivalent separate MOVE steps each pay one. That is a real question and it is about labour, not
  duration — it belongs with the item above.

## Why this is recorded rather than only commented

Because the scale is the thing future cycles will argue about. A number in a migration can be changed by
anyone who thinks it looks wrong; a stated convention with the arithmetic behind it can only be changed by
someone who takes the arithmetic on. If a later cycle wants a different tile size, the obligation is to
make all ten rows plausible again.
