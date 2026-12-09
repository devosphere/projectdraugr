package com.devosphere.draugr.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How fast this body crosses this ground (#1042, requirements 3 and 6) — the arithmetic, with no world.
 *
 * <p>V335's going per biome is the ground's figure. These hold the part the clock never read: the pack on the
 * back and what is left in the legs.
 */
class TravelPaceTest {

    /** V335's own table, which is what these minutes have to stay sane against. */
    private static final int[] GOING = {15, 18, 22, 24, 26, 26, 34, 36, 40, 60};

    /**
     * THE DEFECT, STATED AS A TEST: an empty-handed walk and a full pack took the identical minute.
     *
     * <p>{@code applyLabor} has charged up to twice the energy for a full load since #77. The clock charged
     * nothing. Over wetland at 36 minutes a kilometre that was a forty-kilo wade arriving at the same moment
     * as a stroll — and paying double for it.
     */
    @Test void aFullPackIsSlowerThanAnEmptyOne() {
        for (int going : GOING) {
            int empty = TravelPace.minutesFor(going, 0.0, 100);
            int full = TravelPace.minutesFor(going, 1.0, 100);
            assertEquals(going, empty, "an unladen, rested body walks exactly what the ground says");
            assertTrue(full > empty, going + " minutes: a full pack must cost more than none");
            assertEquals((int) Math.round(going * 1.40), full, going + " minutes at the carry limit");
        }
    }

    /** And it is proportional, not a cliff: half a pack is half the penalty. */
    @Test void theLoadTellsInProportionToItself() {
        assertEquals(36, TravelPace.minutesFor(36, 0.0, 100));
        assertEquals(40, TravelPace.minutesFor(36, 0.25, 100), "a quarter laden: +9%");
        assertEquals(43, TravelPace.minutesFor(36, 0.5, 100), "half laden: +20%");
        assertEquals(47, TravelPace.minutesFor(36, 0.75, 100));
        assertEquals(50, TravelPace.minutesFor(36, 1.0, 100), "at the limit: +40%");
        int last = 0;
        for (int pct = 0; pct <= 100; pct++) {
            int now = TravelPace.minutesFor(36, pct / 100.0, 100);
            assertTrue(now >= last, "the penalty never falls as the load rises: " + pct + "%");
            last = now;
        }
    }

    /**
     * THE THRESHOLD IS THE BODY HUD'S OWN. 30 is where {@code ChroniclePhysiologyService.energy} stops saying
     * "Fatigued" and starts saying "Exhausted" — a line the player is already reading, not a new one.
     */
    @Test void aSpentBodyWalksSlowerAndTheLineIsTheOneTheHudDraws() {
        assertEquals(30, TravelPace.SPENT_BELOW, "the HUD's Exhausted line, not a number of this class's own");
        for (int rested = 30; rested <= 100; rested++)
            assertEquals(36, TravelPace.minutesFor(36, 0, rested),
                "a body above the Exhausted line walks what the ground says: energy " + rested);
        // BUT NOT A CLIFF AT IT. One energy point must not cost a Chronicle a tenth of their day, so the ramp
        // is continuous: at 29 the body has only just crossed the line and is about one per cent slower, which
        // rounds away over a single wetland kilometre. It bites by the time the HUD says Collapsing, and it is
        // monotonic the whole way down, which is the property that matters -- the first cut of this test
        // asserted a measurable slowdown at 29 and was claiming more than the design does.
        assertEquals(36, TravelPace.minutesFor(36, 0, 29), "no cliff: one point below the line is ~1%");
        assertTrue(TravelPace.slowdown(0, 29) > 1.0, "it is still strictly slower, just not by a whole minute");
        assertTrue(TravelPace.minutesFor(36, 0, 9) > 36, "by Collapsing it costs real minutes");
        assertTrue(TravelPace.minutesFor(240, 0, 29) > 240, "and over a four-hour journey even 29 shows");
        double previous = 1.0;
        for (int left = 30; left >= 0; left--) {
            double now = TravelPace.slowdown(0, left);
            assertTrue(now >= previous, "the slowdown never eases as the body fails: energy " + left);
            previous = now;
        }
        assertEquals((int) Math.round(36 * 1.35), TravelPace.minutesFor(36, 0, 0), "nothing left at all");
        // Negative or absurd readings are treated as nothing left rather than throwing or wrapping.
        assertEquals(TravelPace.minutesFor(36, 0, 0), TravelPace.minutesFor(36, 0, -50));
    }

    /** The two compound, because a spent body under a pack is worse off than the sum of the two. */
    @Test void beingSpentAndBeingLadenCompound() {
        double both = TravelPace.slowdown(1.0, 0);
        assertEquals(1.40 * 1.35, both, 1e-9);
        assertTrue(both > TravelPace.slowdown(1.0, 100) + TravelPace.slowdown(0, 0) - 1.0,
            "multiplied, not added");
        // ...and bounded, so no body can ever make a kilometre take more than about twice the ground's figure.
        for (int going : GOING)
            assertTrue(TravelPace.minutesFor(going, 1.0, 0) < going * 2,
                going + " minutes must not double on the worst body there can be");
    }

    /**
     * LADENNESS IS ONE DEFINITION NOW, and this is the one it is.
     *
     * <p>{@code ChroniclePhysiologyService.loadFraction} calls this rather than dividing the two numbers a
     * second time, so the figure that refuses a load, the figure that costs a body to carry one and the figure
     * that slows its walk cannot drift apart.
     */
    @Test void ladennessIsBoundedAndSafeOnAMissingCapacity() {
        assertEquals(0.5, TravelPace.ladenness(15000, 30000), 1e-9);
        assertEquals(1.0, TravelPace.ladenness(45000, 30000), 1e-9, "over the limit is still fully laden");
        assertEquals(0.0, TravelPace.ladenness(0, 30000), 1e-9);
        // A missing capacity row must not silently slow every journey in the game, exactly as it must not
        // silently double every cost.
        assertEquals(0.0, TravelPace.ladenness(40000, 0), 1e-9, "no capacity recorded is unladen, not infinite");
        assertEquals(0.0, TravelPace.ladenness(40000, -1), 1e-9);
        assertEquals(0.0, TravelPace.ladenness(-500, 30000), 1e-9, "and a negative mass is not negative speed");
    }

    /** A going of nothing is left alone: there is no ground to be slow over. */
    @Test void nothingIsMadeOutOfNoGoing() {
        assertEquals(0, TravelPace.minutesFor(0, 1.0, 0));
        assertEquals(-5, TravelPace.minutesFor(-5, 1.0, 0), "and a nonsense going is handed straight back");
    }

    /**
     * WHAT THE PLAYER IS TOLD, and only when there is something to tell. Walking is not a failure, so an
     * unladen rested step says nothing at all about its pace.
     */
    @Test void nothingIsSaidWhenNothingSlowedYou() {
        assertNull(TravelPace.whatSlowedYou(0, 100));
        assertNull(TravelPace.whatSlowedYou(0.49, 100), "under half a pack is not worth a sentence");
        assertNull(TravelPace.whatSlowedYou(0.2, 30), "nor is being merely fatigued");
    }

    @Test void theLoadAndTheLegsAreNamedSeparatelyAndTogether() {
        String laden = TravelPace.whatSlowedYou(0.6, 100);
        assertNotNull(laden);
        assertTrue(laden.contains("carrying"), laden);
        String crushed = TravelPace.whatSlowedYou(0.9, 100);
        assertNotNull(crushed);
        assertTrue(crushed.contains("pack was the whole journey"), crushed);
        String spent = TravelPace.whatSlowedYou(0, 20);
        assertNotNull(spent);
        assertTrue(spent.contains("too tired"), spent);
        String done = TravelPace.whatSlowedYou(0, 5);
        assertNotNull(done);
        assertTrue(done.contains("nothing left to walk on"), done);
        String neither = TravelPace.whatSlowedYou(0.8, 10);
        assertNotNull(neither);
        assertTrue(neither.contains("both reasons"), neither);
        // Prose, never figures — the narration rule this project holds everywhere.
        for (double load = 0; load <= 1.0; load += 0.05)
            for (int left = 0; left <= 100; left += 5) {
                String said = TravelPace.whatSlowedYou(load, left);
                if (said != null) assertFalse(said.matches(".*\\d.*"), said);
            }
    }

    /**
     * ONE TILE IS ONE KILOMETRE, and this is the one place a player hears it said. Every distance in words,
     * none of them a bare figure past a few, and nothing that reads like a spreadsheet.
     */
    @Test void theDistanceIsSaidInWords() {
        assertEquals("no distance at all", TravelPace.farInWords(0));
        assertEquals("a kilometre", TravelPace.farInWords(1));
        assertEquals("a couple of kilometres", TravelPace.farInWords(2));
        assertEquals("nine kilometres", TravelPace.farInWords(9));
        assertEquals("a dozen kilometres and more", TravelPace.farInWords(14));
        assertEquals("the better part of a day's walk", TravelPace.farInWords(20));
        assertEquals("a journey of days", TravelPace.farInWords(400));
        assertEquals("no distance at all", TravelPace.farInWords(-3), "a nonsense distance is not a crash");
        for (int tiles = 0; tiles <= 500; tiles++) {
            String said = TravelPace.farInWords(tiles);
            assertNotNull(said, "tiles=" + tiles);
            assertFalse(said.isBlank(), "tiles=" + tiles);
            assertFalse(said.matches(".*\\b\\d+\\b.*"), "no bare figures: " + said);
        }
    }

    /** And so is the span, which must rise with the minutes and never read as a figure either. */
    @Test void theTimeIsSaidInWordsAndNeverGoesBackwards() {
        assertEquals("a few minutes", TravelPace.longInWords(5));
        assertEquals("half an hour", TravelPace.longInWords(30));
        assertEquals("an hour", TravelPace.longInWords(60));
        assertEquals("three hours", TravelPace.longInWords(180));
        assertEquals("the better part of a day", TravelPace.longInWords(480));
        assertEquals("days on the road", TravelPace.longInWords(5000));
        assertEquals("a few minutes", TravelPace.longInWords(-9));
        String last = null;
        java.util.List<String> order = new java.util.ArrayList<>();
        for (int m = 0; m <= 2000; m++) {
            String said = TravelPace.longInWords(m);
            assertFalse(said.matches(".*\\b\\d+\\b.*"), "no bare figures: " + said);
            if (!said.equals(last)) {
                assertFalse(order.contains(said), "the span went back to '" + said + "' at " + m + " minutes");
                order.add(said);
                last = said;
            }
        }
        assertTrue(order.size() >= 10, "the scale has real steps in it: " + order.size());
    }

    /**
     * A JOURNEY'S FIGURES MUST AGREE WITH ITS TILES. Thirteen biome-crossings of grassland is a different
     * sentence from thirteen of mountain, and both must still be describable.
     */
    @Test void everyGroundAndDistanceGivesASayableJourney() {
        for (int going : GOING)
            for (int tiles = 1; tiles <= 30; tiles++)
                for (double load : new double[]{0, 0.5, 1.0})
                    for (int left : new int[]{100, 20, 0}) {
                        int minutes = TravelPace.minutesFor(going * tiles, load, left);
                        assertTrue(minutes >= going * tiles, "never faster than the ground");
                        assertNotNull(TravelPace.longInWords(minutes));
                        assertNotNull(TravelPace.farInWords(tiles));
                    }
    }
}
