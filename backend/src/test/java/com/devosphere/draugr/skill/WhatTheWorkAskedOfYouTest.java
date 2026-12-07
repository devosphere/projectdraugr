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
}
