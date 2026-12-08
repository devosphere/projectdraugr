package com.devosphere.draugr.item;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #916 — EVERY FIELD STONE WAS THE SAME STONE.
 *
 * <p>One item definition, 750 g and 300 mL, and every stone a Chronicle ever picked up was a copy of it. A
 * player could not look for a bigger one to hollow into a bowl, could not tell a flat seating stone from a
 * blocky hammer head, and could not find an edge to knap. The ground offered one stone, forever.
 *
 * <p>This holds the derivation to account without a database, which is where the claims actually live: the
 * ranges V504's CHECKs insist on, the density that makes a stone a stone, the long tail that puts a bowl
 * blank within reach, and — the one that matters most — that a stone is the SAME stone every time anyone
 * asks. Looking at a stone twice must not change it, which is the rule the traps already follow for what
 * walked into them.
 */
class NoTwoStonesAreAlikeTest {

    private static PhysicalItemService.Stoneness of(UUID id, String biome) {
        return PhysicalItemService.stonenessOf(id, biome);
    }

    /** THE RULE THAT MATTERS MOST: a stone is what it is, however often it is looked at. */
    @Test void aStoneIsTheSameStoneEveryTimeItIsAsked() {
        for (int i = 0; i < 200; i++) {
            UUID id = UUID.randomUUID();
            assertEquals(of(id, "GRASSLAND"), of(id, "GRASSLAND"),
                "the same stone asked twice must come back the same stone");
        }
    }

    /** And V504's CHECKs are satisfied by construction, not by luck — including the density one. */
    @Test void everyStoneTheGroundCanMakeSatisfiesWhatTheTableInsistsOn() {
        for (String biome : new String[]{ "GRASSLAND", "MOUNTAIN", "HIGHLAND", "RIVER_BANK", "COAST",
                                          "TEMPERATE_FOREST", "WETLAND" }) {
            for (int i = 0; i < 500; i++) {
                var s = of(UUID.randomUUID(), biome);
                assertTrue(s.grams() >= 50 && s.grams() <= 60000, () -> "mass out of range: " + s.grams());
                assertTrue(s.volume() >= 20 && s.volume() <= 24000, () -> "volume out of range: " + s.volume());
                assertTrue(s.sharpness() >= 0 && s.sharpness() <= 100, () -> "sharpness: " + s.sharpness());
                assertTrue(s.smoothness() >= 0 && s.smoothness() <= 100, () -> "smoothness: " + s.smoothness());
                double density = (double) s.grams() / s.volume();
                assertTrue(density >= 1.5 && density <= 4.0,
                    () -> "a stone denser than granite or lighter than pumice is a data error, not a big "
                        + "stone: " + density + " g/mL in " + biome);
                assertTrue(Set.of(PhysicalItemService.STONE_SHAPES).contains(s.shape()),
                    () -> "unknown shape " + s.shape());
            }
        }
    }

    /**
     * THE POINT OF THE WHOLE TICKET: the ground has to offer something worth going to look for. A tail that
     * never pays out is the same as no tail, and a player told to find a bowl blank would never find one.
     */
    @Test void theGroundOffersStonesWorthHollowing() {
        int blanks = 0, ordinary = 0;
        for (int i = 0; i < 2000; i++) {
            int g = of(UUID.randomUUID(), "GRASSLAND").grams();
            if (g >= PhysicalItemService.WORTH_HOLLOWING_GRAMS) blanks++;
            if (g < 1100) ordinary++;
        }
        final int b = blanks, o = ordinary;
        assertTrue(b > 150 && b < 500,
            () -> "roughly one stone in seven should be worth hollowing; got " + b + " of 2000");
        assertTrue(o > 800,
            () -> "and most stones must still be ordinary, or 'a big one' means nothing: " + o);
    }

    /** A stone picked out of a river is not a stone broken off a crag, and the two must not read alike. */
    @Test void theGroundDecidesWhatKindOfStoneItIs() {
        int rolledSharp = 0, brokenSharp = 0, rolledSmooth = 0, brokenSmooth = 0, rounded = 0;
        for (int i = 0; i < 400; i++) {
            var river = of(UUID.randomUUID(), "RIVER_BANK");
            var crag  = of(UUID.randomUUID(), "MOUNTAIN");
            rolledSharp += river.sharpness();  brokenSharp += crag.sharpness();
            rolledSmooth += river.smoothness(); brokenSmooth += crag.smoothness();
            if ("ROUNDED".equals(river.shape())) rounded++;
        }
        final int rs = rolledSharp, bs = brokenSharp, rm = rolledSmooth, bm = brokenSmooth;
        assertTrue(bs > rs * 3,
            () -> "a crag breaks its stone off with an edge on it; a river does not. crag " + bs
                + " against river " + rs);
        assertTrue(rm > bm * 2,
            () -> "and the river wears it smooth: river " + rm + " against crag " + bm);
        assertEquals(400, rounded, "water rolls a stone round — every one of them");
    }

    /** All five shapes must actually occur, or the vocabulary is wider than the world. */
    @Test void everyShapeTheTableAllowsIsAShapeTheGroundMakes() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) seen.add(of(UUID.randomUUID(), "GRASSLAND").shape());
        assertEquals(Set.of(PhysicalItemService.STONE_SHAPES), seen,
            "a shape the CHECK allows but the ground never makes is a shape that does not exist");
    }
}
