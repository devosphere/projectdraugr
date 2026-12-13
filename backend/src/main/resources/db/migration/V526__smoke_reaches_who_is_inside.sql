-- #1172 — the hut's smoke is breathed by the body under its roof, not by everyone on the tile.
--
-- Chronicle 60 rested "outdoors beside the fire for 1 hour in the fresh air" beside a debris hut with an unvented
-- fire on the same tile. The physiology tick asked only whether an enclosing shelter and a burning fire shared the
-- tile, charged the hut's smoke for the hour, and any illness pressure stops mending: the fever climbed.
--
-- under_roof: where the coming span is spent, set by each act before the clock runs (the same way the sleep window
-- is declared, #1050). TRUE by default, which is how every body was treated until now, so nothing changes for a
-- Chronicle until it acts. breathed_smoke: what the tick found for the last span with time in it, for the narration.

ALTER TABLE chronicle_physiology ADD COLUMN IF NOT EXISTS under_roof BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE chronicle_physiology ADD COLUMN IF NOT EXISTS breathed_smoke BOOLEAN NOT NULL DEFAULT FALSE;
