package com.devosphere.draugr.ecology;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What walked into a trap (#1026), held to account without a trap (#1051).
 *
 * <p>These are the proportions {@code ACrayfishTrapIsSetNotRebuiltIntegrationTest} used to assert by setting a
 * trap sixty times, advancing a clock, reading a row back and dividing. <b>That test failed 2.08% of CI runs
 * by construction</b> — a crayfish trap at that water admits nine species and names one, so the true share is
 * {@code 0.5 + 0.5/9 = 55.5%}, and the bar was 40% over a mean of 42 catches. One run in forty-eight falls
 * under it with nothing wrong anywhere, and one of them went red on a PR whose change cannot reach this code.
 *
 * <p>#1051's rule is to extract the arithmetic and assert the closed form, never to cut the sample. So the
 * sample here is <b>four hundred thousand draws</b>, which is ten thousand times the old one and runs in
 * milliseconds, and the thing asserted is {@link TrapDraw#quarryShare} — a formula, not an experiment.
 */
class TrapDrawTest {

    /** Enough draws that a 0.5% band is far outside sampling noise, and still a few milliseconds. */
    private static final int DRAWS = 400_000;

    /** Twelve hours unbaited, which is the standing case and what the integration fixture uses. */
    private static final int CHANCE_AT_TWELVE_HOURS = WildlifeEncounterService.chanceOfACatch(12, 0);

    /** The nine species a crayfish trap's throat admits at a wetland, as the catalogue orders them. */
    private static final List<String> ADMITTED = List.of(
        "chub", "common_perch", "crayfish", "dace", "freshwater_eel", "lamprey", "minnow",
        "mire_leech_cluster", "river_trout");
    private static final List<String> NAMES_CRAYFISH = List.of("crayfish");

    private static List<String> trapIds(int many) {
        List<String> ids = new ArrayList<>(many);
        java.util.Random fixed = new java.util.Random(20261210L);
        for (int i = 0; i < many; i++) ids.add(new UUID(fixed.nextLong(), fixed.nextLong()).toString());
        return ids;
    }

    /**
     * THE CLOSED FORM IS THE TRUTH, AND THE DRAW AGREES WITH IT.
     *
     * <p>This is the assertion the sixty-round database loop was reaching for, made exactly: the measured
     * share over four hundred thousand draws must sit within half a point of the formula. A band that tight is
     * impossible to satisfy by luck and impossible to fail by luck, which is the difference between this and
     * what it replaces.
     */
    @Test void theQuarrysShareIsTheClosedFormAndNotAnExperiment() {
        assertEquals(0.5 + 0.5 / 9.0, TrapDraw.quarryShare(1, 9), 1e-12, "one quarry among nine admitted");
        int caught = 0, quarry = 0;
        for (String id : trapIds(DRAWS)) {
            if (!TrapDraw.hasCaught(id, 12, CHANCE_AT_TWELVE_HOURS)) continue;
            caught++;
            if ("crayfish".equals(TrapDraw.caught(NAMES_CRAYFISH, ADMITTED, id, 12))) quarry++;
        }
        assertTrue(caught > DRAWS / 2, "the sample must be big enough to mean something: " + caught);
        double measured = quarry / (double) caught;
        assertEquals(TrapDraw.quarryShare(1, ADMITTED.size()), measured, 0.005,
            "the draw must match its own closed form, measured " + measured);
    }

    /** And the formula is a formula: it says what it says for every shape of water. */
    @Test void theShareRisesWithTheQuarryAndFallsWithTheWater() {
        assertEquals(1.0, TrapDraw.quarryShare(9, 9), 1e-12, "when every admitted species is quarry");
        assertEquals(0.75, TrapDraw.quarryShare(1, 2), 1e-12);
        assertEquals(0.5, TrapDraw.quarryShare(1, Integer.MAX_VALUE), 1e-6, "the coin alone, in a vast water");
        assertEquals(0.0, TrapDraw.quarryShare(0, 9), 1e-12, "a trap that names nothing has no quarry share");
        assertEquals(0.0, TrapDraw.quarryShare(1, 0), 1e-12, "and no water admits nothing");
        for (int prey = 1; prey <= 50; prey++) {
            double last = 0;
            for (int q = 1; q <= prey; q++) {
                double now = TrapDraw.quarryShare(q, prey);
                assertTrue(now > last, "more quarry is never a smaller share: " + q + "/" + prey);
                assertTrue(now >= 0.5 && now <= 1.0, "bounded: " + now);
                last = now;
            }
        }
    }

    /**
     * THE COIN IS FAIR, which is the thing most worth measuring and the first thing suspected when the old
     * test went red. Bit twelve of the seed, over four hundred thousand real trap ids.
     */
    @Test void halfOfWhatAMadeTrapTakesIsItsQuarry() {
        int quarry = 0;
        for (String id : trapIds(DRAWS)) if (TrapDraw.takesItsQuarry(id, 12)) quarry++;
        assertEquals(0.5, quarry / (double) DRAWS, 0.005, "the quarry coin must be fair");
    }

    /**
     * AND IT IS INDEPENDENT OF THE CATCH GATE, which takes the LOW bits of the same hash while the coin takes
     * bit twelve. Two slices of one number could easily have been correlated — that was the second hypothesis
     * when the old test failed, and this is what ruled it out. Conditioning on a catch must not move the coin.
     */
    @Test void theCatchGateDoesNotLeanOnTheQuarryCoin() {
        int caught = 0, quarryGivenCaught = 0;
        for (String id : trapIds(DRAWS)) {
            if (!TrapDraw.hasCaught(id, 12, CHANCE_AT_TWELVE_HOURS)) continue;
            caught++;
            if (TrapDraw.takesItsQuarry(id, 12)) quarryGivenCaught++;
        }
        assertEquals(0.5, quarryGivenCaught / (double) caught, 0.005,
            "the coin conditioned on a catch must still be a coin");
    }

    /** The bycatch is drawn evenly over what the throat admits — no species is quietly favoured or starved. */
    @Test void theBycatchIsEvenOverWhatTheThroatAdmits() {
        int[] times = new int[ADMITTED.size()];
        int bycatch = 0;
        for (String id : trapIds(DRAWS)) {
            if (TrapDraw.takesItsQuarry(id, 12)) continue;
            times[ADMITTED.indexOf(TrapDraw.caught(NAMES_CRAYFISH, ADMITTED, id, 12))]++;
            bycatch++;
        }
        double expected = bycatch / (double) ADMITTED.size();
        for (int i = 0; i < times.length; i++)
            assertEquals(1.0, times[i] / expected, 0.03,
                ADMITTED.get(i) + " came up " + times[i] + " times against " + Math.round(expected));
    }

    /**
     * THE CATCH RATE IS THE TRAP'S HOURS, not the number of looks. The gate must honour
     * {@code chanceOfACatch} as a real percentage, or an aged trap is no better than a fresh one.
     */
    @Test void theGateHonoursTheChanceItIsGiven() {
        for (int chance : new int[]{0, 15, 33, 50, 70, 85, 100}) {
            int caught = 0;
            for (String id : trapIds(100_000)) if (TrapDraw.hasCaught(id, 12, chance)) caught++;
            assertEquals(chance / 100.0, caught / 100_000.0, 0.006, "chance " + chance);
        }
    }

    /**
     * LOOKING TWICE IS NOT TWO CHANCES (#1026's own requirement: "lazy resolution on access is acceptable if
     * equivalent to elapsed-time simulation and cannot be exploited by repeatedly checking").
     *
     * <p>The original keyed on the action's hash, so every look was an independent roll at a chance that
     * climbs to seventy per cent — a Chronicle could stand over an aged snare and check it ten times. Keyed on
     * the trap and the hour, ten looks in one hour see one trap holding one animal.
     */
    @Test void twoLooksInOneHourSeeTheSameTrap() {
        for (String id : trapIds(2000)) {
            boolean first = TrapDraw.hasCaught(id, 12, CHANCE_AT_TWELVE_HOURS);
            String what = TrapDraw.caught(NAMES_CRAYFISH, ADMITTED, id, 12);
            for (int look = 0; look < 10; look++) {
                assertEquals(first, TrapDraw.hasCaught(id, 12, CHANCE_AT_TWELVE_HOURS), "looking again is not a new roll");
                assertEquals(what, TrapDraw.caught(NAMES_CRAYFISH, ADMITTED, id, 12), "nor a new animal");
            }
        }
    }

    /** An hour later IS a new draw, because the trap has stood an hour longer. */
    @Test void anHourLaterIsANewDraw() {
        int moved = 0;
        for (String id : trapIds(2000))
            if (!java.util.Objects.equals(TrapDraw.caught(NAMES_CRAYFISH, ADMITTED, id, 12),
                                          TrapDraw.caught(NAMES_CRAYFISH, ADMITTED, id, 13))) moved++;
        assertTrue(moved > 2000 / 3, "the hour must really be part of the key, moved " + moved + " of 2000");
    }

    /**
     * A TRAP THAT NAMES NOTHING FISHES THE WHOLE WATER, exactly as it did before #908 gave named traps a
     * quarry — a fish trap, a basket fish trap, a funnel woven on the spot.
     */
    @Test void aTrapThatNamesNoSpeciesTakesWhateverTheThroatAdmits() {
        int[] times = new int[ADMITTED.size()];
        for (String id : trapIds(DRAWS)) {
            String got = TrapDraw.caught(List.of(), ADMITTED, id, 12);
            assertNotNull(got);
            times[ADMITTED.indexOf(got)]++;
        }
        double expected = DRAWS / (double) ADMITTED.size();
        for (int i = 0; i < times.length; i++)
            assertEquals(1.0, times[i] / expected, 0.03, ADMITTED.get(i) + " came up " + times[i]);
        // ...and a null quarry is the same as none, so a caller need not build an empty list to say so.
        for (String id : trapIds(500))
            assertEquals(TrapDraw.caught(List.of(), ADMITTED, id, 12), TrapDraw.caught(null, ADMITTED, id, 12));
    }

    /** No water that admits nothing is a crash: the caller refuses that case above, and this cannot make one. */
    @Test void nothingIsCaughtInAWaterThatAdmitsNothing() {
        assertNull(TrapDraw.caught(NAMES_CRAYFISH, List.of(), "a-trap", 12));
        assertNull(TrapDraw.caught(NAMES_CRAYFISH, null, "a-trap", 12));
    }

    /** Every answer is one of the things that could have been caught, for every shape of input. */
    @Test void whatIsCaughtIsAlwaysSomethingThatCouldHaveBeen() {
        for (int quarryCount = 0; quarryCount <= ADMITTED.size(); quarryCount++) {
            List<String> quarry = ADMITTED.subList(0, quarryCount);
            for (String id : trapIds(3000))
                for (long hours = 1; hours <= 4; hours++) {
                    String got = TrapDraw.caught(quarry, ADMITTED, id, hours);
                    assertTrue(ADMITTED.contains(got), got + " is not in this water");
                    if (!quarry.isEmpty() && TrapDraw.takesItsQuarry(id, hours))
                        assertTrue(quarry.contains(got), "a quarry draw must give a quarry: " + got);
                }
        }
        assertFalse(TrapDraw.hasCaught("a-trap", 12, 0), "a chance of nothing catches nothing");
    }
}
