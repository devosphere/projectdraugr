package com.devosphere.draugr.skill;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #954 item 3 — HEAVY HAMMERING MUST CREDIT MORE STRENGTH THAN FINE FINISHING DOES.
 *
 * <p>V472 layered 38 skills over the seven aptitudes and split each practice gain among an aptitude's
 * CATALOGUED weights. Those weights are per-SKILL, so they are identical every time a skill is practised:
 * FORGING divided its credit the same way whether the act was sledging a billet flat or chasing a line into
 * finished bronze. The skill is the same; the demand on the body is not.
 *
 * <p>The per-act half of the question is read from what the catalogue already said twice over —
 * {@code material_process.tool_class} (STRIKING and AXE are the back, CUTTING is the hand) and, failing
 * that, {@code activity_impact.capability_domain}.
 *
 * <p><b>The pot never widens.</b> That is the property worth testing hardest: #954 asks for no recursive
 * gain loops, and a weighting that could inflate what one act is worth would be one. The tilt moves how the
 * credit is divided and never how much there is.
 *
 * <p>Pure arithmetic; no database.
 */
class WhatTheWorkAskedOfYouTest {

    /** FORGING, weighted as a skill of this kind is: mostly the back, partly the hand, a little judgement. */
    private static Map<String, Double> forging() {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put("STRENGTH_ENDURANCE", 0.5);
        w.put("DEXTERITY", 0.3);
        w.put("REASONING", 0.2);
        return w;
    }

    private static Map<String, String> faculties() {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("STRENGTH_ENDURANCE", "LOAD");
        d.put("DEXTERITY", "FINE_MOTOR");
        d.put("REASONING", "INSIGHT");
        return d;
    }

    private static double sum(Map<String, Double> shares) {
        return shares.values().stream().mapToDouble(Double::doubleValue).sum();
    }

    /** THE POT IS PRESERVED EXACTLY, whatever the act asked for. The tilt divides; it does not create. */
    @Test void theTiltDividesTheCreditAndNeverWidensIt() {
        double pot = 0.04;
        for (String exercised : new String[]{ null, "LOAD", "FINE_MOTOR", "INSIGHT", "ATTENTION", "AIM" }) {
            Map<String, Double> shares =
                SkillProgressionService.tiltedShares(forging(), faculties(), exercised, pot);
            assertEquals(pot, sum(shares), 1e-12,
                () -> "the supporting aptitudes must get exactly the same total between them, "
                    + "whatever the work asked for -- here " + exercised);
        }
    }

    /** THE HEADLINE: the same skill, two kinds of work, two different credits. */
    @Test void hammeringCreditsStrengthAndCarvingCreditsTheHand() {
        double pot = 0.04;
        Map<String, Double> hammering = SkillProgressionService.tiltedShares(forging(), faculties(), "LOAD", pot);
        Map<String, Double> finishing = SkillProgressionService.tiltedShares(forging(), faculties(), "FINE_MOTOR", pot);

        assertTrue(hammering.get("STRENGTH_ENDURANCE") > finishing.get("STRENGTH_ENDURANCE"),
            () -> "sledging a billet flat must build the back more than chasing a line does: "
                + hammering.get("STRENGTH_ENDURANCE") + " against " + finishing.get("STRENGTH_ENDURANCE"));
        assertTrue(finishing.get("DEXTERITY") > hammering.get("DEXTERITY"),
            () -> "and the fine work must build the hand more: "
                + finishing.get("DEXTERITY") + " against " + hammering.get("DEXTERITY"));
        // Neither kind of work stops teaching the others anything: a tilt is not a switch.
        for (String aptitude : faculties().keySet()) {
            assertTrue(hammering.get(aptitude) > 0, () -> aptitude + " must still gain from heavy work");
            assertTrue(finishing.get(aptitude) > 0, () -> aptitude + " must still gain from fine work");
        }
    }

    /** With nothing said about the act, the catalogued split stands exactly as V472 wrote it. */
    @Test void withNothingSaidTheCataloguedSplitIsUntouched() {
        double pot = 0.04;
        Map<String, Double> plain = SkillProgressionService.tiltedShares(forging(), faculties(), null, pot);
        assertEquals(pot * 0.5, plain.get("STRENGTH_ENDURANCE"), 1e-12);
        assertEquals(pot * 0.3, plain.get("DEXTERITY"), 1e-12);
        assertEquals(pot * 0.2, plain.get("REASONING"), 1e-12);
    }

    /**
     * A SKILL SUPPORTED BY ONE APTITUDE ALONE IS UNCHANGED, which it must be: there is nothing to tilt
     * between, and a lone aptitude that lost most of its credit for doing exactly the work it is for would
     * be the fix making things worse.
     */
    @Test void oneAptitudeAloneTakesTheWholePotEitherWay() {
        Map<String, Double> hauling = new LinkedHashMap<>();
        hauling.put("STRENGTH_ENDURANCE", 1.0);
        double pot = 0.04;
        assertEquals(pot, SkillProgressionService.tiltedShares(hauling, faculties(), "LOAD", pot)
            .get("STRENGTH_ENDURANCE"), 1e-12, "the work it is for");
        assertEquals(pot, SkillProgressionService.tiltedShares(hauling, faculties(), "FINE_MOTOR", pot)
            .get("STRENGTH_ENDURANCE"), 1e-12, "and work it is not: there is nowhere else for the credit to go");
    }

    /** An act that exercises a faculty this skill does not draw on at all leaves the split alone. */
    @Test void aFacultyTheSkillDoesNotDrawOnTiltsNothingTowardItself() {
        double pot = 0.04;
        Map<String, Double> unrelated = SkillProgressionService.tiltedShares(forging(), faculties(), "LOCOMOTION", pot);
        assertEquals(pot, sum(unrelated), 1e-12, "the pot is still the pot");
        // Every weight was lowered by the same fraction, so renormalising restores the catalogued ratios.
        assertEquals(pot * 0.5, unrelated.get("STRENGTH_ENDURANCE"), 1e-12,
            "lowering everything by the same fraction and renormalising is the catalogued split again");
    }

    // =================================================================================================
    // #954 item 2 — FIVE WAYS TO TAKE A FISH (V513)
    // =================================================================================================

    /** FISHING as V513 leaves it: perception first, then aim, the hands and what is known, and a tenth of haul. */
    private static Map<String, Double> fishing() {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put("PERCEPTION", 0.32);
        w.put("AIM", 0.22);
        w.put("DEXTERITY", 0.18);
        w.put("KNOWLEDGE", 0.18);
        w.put("STRENGTH_ENDURANCE", 0.10);
        return w;
    }

    private static Map<String, String> fishingFaculties() {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("PERCEPTION", "ATTENTION");
        d.put("AIM", "AIM");
        d.put("DEXTERITY", "FINE_MOTOR");
        d.put("KNOWLEDGE", "KNOWLEDGE");
        d.put("STRENGTH_ENDURANCE", "LOAD");
        return d;
    }

    /** V513's five rows, mirrored. theTableSaysWhatThisTestAssumes holds the mirror to the migration. */
    private static final Map<String, String> DEMAND_OF_METHOD = new LinkedHashMap<>(Map.of(
        "SPEAR", "AIM", "LINE", "ATTENTION", "TRAP", "KNOWLEDGE", "NET", "LOAD", "BARE_HAND", "FINE_MOTOR"));
    private static final Map<String, String> APTITUDE_OF_METHOD = new LinkedHashMap<>(Map.of(
        "SPEAR", "AIM", "LINE", "PERCEPTION", "TRAP", "KNOWLEDGE", "NET", "STRENGTH_ENDURANCE",
        "BARE_HAND", "DEXTERITY"));

    private static String largestShareIn(Map<String, Double> shares) {
        return shares.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
    }

    /**
     * THE HEADLINE FOR ITEM 2: five ways of taking a fish, five different faculties credited.
     *
     * <p>This is the ticket's own verification — "that distinct fishing methods use the appropriate skills"
     * — asserted as arithmetic. Before V513 every one of these five rows was identical, because
     * {@code activity_impact} maps the whole FISH intent to one skill with one catalogued mix and nothing
     * read {@code fishing_attempt.resolved_method}, which the world has recorded since #1014.
     */
    @Test void eachWayOfTakingAFishCreditsADifferentFaculty() {
        java.util.Set<String> winners = new java.util.LinkedHashSet<>();
        for (Map.Entry<String, String> method : DEMAND_OF_METHOD.entrySet()) {
            Map<String, Double> shares = SkillProgressionService.tiltedShares(
                fishing(), fishingFaculties(), method.getValue(), 0.04);
            String expected = APTITUDE_OF_METHOD.get(method.getKey());
            assertEquals(expected, largestShareIn(shares),
                () -> "fishing by " + method.getKey() + " must credit " + expected + " most, got " + shares);
            winners.add(largestShareIn(shares));
        }
        assertEquals(5, winners.size(),
            () -> "five methods must not collapse onto fewer faculties: " + winners);
    }

    /**
     * AND NETTING IS THE CASE THAT PROVES THE TWO HALVES OF V513 ARE ONE CHANGE.
     *
     * <p>Hauling a seine is the one fishing method whose work is mostly its weight, so NET asks for LOAD.
     * But FISHING declared no STRENGTH_ENDURANCE at all before V513, and
     * {@link #aFacultyTheSkillDoesNotDrawOnTiltsNothingTowardItself} is the measured reason that a NET row
     * on its own would have been pure decoration: the tilt lowers every other weight by the same fraction
     * and renormalises straight back to the catalogued split. Silently. No error, no warning, no effect.
     *
     * <p>Which is why the migration widens the support mix as well as declaring the demand, and why a
     * guard in V513 refuses any method whose domain no supporting aptitude of FISHING can feel.
     */
    @Test void nettingCreditsTheHaulOnlyBecauseFishingCanFeelOne() {
        Map<String, Double> withStrength = SkillProgressionService.tiltedShares(
            fishing(), fishingFaculties(), "LOAD", 0.04);
        assertEquals("STRENGTH_ENDURANCE", largestShareIn(withStrength));

        // The same net haul against the pre-V513 mix, which had no STRENGTH_ENDURANCE in it.
        Map<String, Double> before = fishing();
        before.remove("STRENGTH_ENDURANCE");
        Map<String, Double> hauled = SkillProgressionService.tiltedShares(before, fishingFaculties(), "LOAD", 0.04);
        Map<String, Double> untilted = SkillProgressionService.tiltedShares(before, fishingFaculties(), null, 0.04);
        for (String aptitude : before.keySet())
            assertEquals(untilted.get(aptitude), hauled.get(aptitude), 1e-12,
                () -> "without a strength aptitude to tilt toward, a NET row changes nothing at all -- "
                    + aptitude + " is identical, which is why V513 is two changes and not one");
    }

    /** The pot is preserved for the fishing mix too, for every method. No method is worth more practice. */
    @Test void noWayOfFishingIsWorthMorePracticeThanAnother() {
        double pot = 0.04;
        for (String demand : DEMAND_OF_METHOD.values())
            assertEquals(pot, sum(SkillProgressionService.tiltedShares(
                    fishing(), fishingFaculties(), demand, pot)), 1e-12,
                () -> "the method decides how the credit is divided, never how much there is: " + demand);
        // And the method-blind case is still exactly the catalogued split, which is what an act that
        // resolved no method at all (TARGET_ABSENT) falls back to.
        Map<String, Double> blind = SkillProgressionService.tiltedShares(fishing(), fishingFaculties(), null, pot);
        assertEquals("PERCEPTION", largestShareIn(blind),
            "with no method resolved, fishing is what the catalogue says it is");
    }

    /**
     * THE MIRROR ABOVE IS HELD TO THE MIGRATION, so these figures cannot drift away from the rows that
     * actually ship. Read out of V513 and V472 rather than restated, because a test that asserts its own
     * assumptions is not evidence about the game.
     */
    @Test void theTableSaysWhatThisTestAssumes() throws Exception {
        String v513 = java.nio.file.Files.readString(java.nio.file.Path.of(
            "src/main/resources/db/migration/V513__the_method_decides_what_the_fishing_asked_of_you.sql"));
        for (Map.Entry<String, String> e : DEMAND_OF_METHOD.entrySet())
            assertTrue(v513.contains("('" + e.getKey() + "','" + e.getValue() + "'"),
                () -> "V513 must declare " + e.getKey() + " -> " + e.getValue());
        for (Map.Entry<String, Double> e : fishing().entrySet()) {
            String figure = String.format("%.2f", e.getValue());
            assertTrue(v513.contains("weight = " + figure + " WHERE skill_key = 'FISHING' AND aptitude_key = '" + e.getKey() + "'")
                    || v513.contains("('FISHING', '" + e.getKey() + "', " + figure + ")"),
                () -> "V513 must set FISHING/" + e.getKey() + " to " + figure);
        }
        assertEquals(1.0, sum(fishing()), 1e-9, "and the mirror must be shares of one, as the suite requires");
    }
}
