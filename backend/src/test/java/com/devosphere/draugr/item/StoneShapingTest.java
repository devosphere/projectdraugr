package com.devosphere.draugr.item;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Working a stone to a purpose (#916, V512) — the arithmetic, held to account with no database and no world.
 *
 * <p>The operations below mirror V512's five rows. <b>It is a copy, and copies drift</b>, which is why
 * {@code AStoneWorkedToPurposeIntegrationTest.theTableSaysWhatThisTestAssumes} reads the live table and fails
 * if a single field has moved. The same arrangement {@code RoutingFixture} uses, and for the same reason: the
 * interesting properties here need thousands of stones put through them, which is a thing to do in
 * microseconds against the real derivation rather than in a container.
 */
public class StoneShapingTest {

    // ---- V512's five rows, mirrored. Held in step by the integration test named above. --------------------
    private static final List<String> HAMMER =
        List.of("river_hammerstone", "granite_cobble", "basalt_cobble", "quartzite_cobble", "stone_hammer",
                "antler_flaker", "field_stone");
    /** No antler flaker: a flaker presses a flake off an edge, it does not batter a cobble square. */
    private static final List<String> BATTER =
        List.of("river_hammerstone", "granite_cobble", "basalt_cobble", "quartzite_cobble", "stone_hammer",
                "field_stone");
    private static final List<String> ABRASIVE =
        List.of("sandstone_piece", "quern_stone", "stone_griddle", "river_hammerstone", "field_stone");

    static final StoneShaping.Op EDGE = new StoneShaping.Op("work_an_edge", "Work an edge onto a stone",
        "put an edge on,work an edge,work the stone to an edge,edge the stone,sharpen the stone,sharpen the cobble",
        null, 28, -18, 9, 250, 59, HAMMER, "another stone to strike with", 25, "stone_flake", "n");
    static final StoneShaping.Op POINT = new StoneShaping.Op("work_a_point", "Work a stone down to a point",
        "work a point on,work the stone to a point,bring the stone to a point,point the stone,work a point",
        "ELONGATED", 22, -14, 14, 220, 59, HAMMER, "another stone to strike with", 35, "stone_flake", "n");
    static final StoneShaping.Op PECK = new StoneShaping.Op("peck_it_blocky", "Peck a stone down to a block",
        "peck the stone,peck the cobble,peck it blocky,peck the stone blocky,peck it down",
        "BLOCKY", -12, 8, 7, 600, null, BATTER, "another stone to batter it with", 40, null, "n");
    static final StoneShaping.Op FLAT = new StoneShaping.Op("flatten_a_face", "Grind a stone to a flat face",
        "flatten the stone,flatten the cobble,flatten it,work the stone flat,rub the stone flat",
        "FLAT", -14, 20, 12, 400, null, ABRASIVE, "a coarse stone to grind against", 45, null, "n");
    static final StoneShaping.Op SMOOTH = new StoneShaping.Op("smooth_it_down", "Rub a stone smooth",
        "smooth the stone,smooth the cobble,polish the stone,polish the cobble,rub the stone smooth,"
        + "smooth off the stone,smooth it off",
        null, -20, 26, 3, 150, null, ABRASIVE, "a coarse stone and a little grit", 30, null, "n");

    /** Public so the integration test can hold the live table against this mirror and fail on any drift. */
    public static final List<StoneShaping.Op> ALL = List.of(EDGE, POINT, PECK, FLAT, SMOOTH);

    /** The grounds that give loose stone, which is every biome but the open sea. */
    private static final String[] GROUNDS =
        {"MOUNTAIN", "HIGHLAND", "RIVER_BANK", "COAST", "GRASSLAND", "TEMPERATE_FOREST", "WETLAND"};

    private static PhysicalItemService.Stoneness aStoneFrom(String ground, int draw) {
        return PhysicalItemService.stonenessOf(new UUID(draw * 0x9E3779B97F4A7C15L, draw ^ 0x5851F42D4C957F2DL), ground);
    }

    /**
     * NO OPERATION MAY PRODUCE A STONE THE DATABASE WOULD REFUSE.
     *
     * <p>V504 bounds a stone at 50–60,000 g and 20–24,000 mL, and its {@code stone_density_is_stone} CHECK
     * holds mass over bulk to 1.5–4.0. A row that removed too much, or clamped a grade wrongly, would throw
     * inside a Chronicle's action — so this puts every operation through every stone the ground can make.
     */
    @Test void everyOperationLeavesAStoneTheWorldWouldStillAccept() {
        int worked = 0;
        for (String ground : GROUNDS)
            for (int draw = 0; draw < 2000; draw++) {
                PhysicalItemService.Stoneness before = aStoneFrom(ground, draw);
                for (StoneShaping.Op op : ALL) {
                    PhysicalItemService.Stoneness now = StoneShaping.after(before, op);
                    assertTrue(now.grams() >= 50 && now.grams() <= 60000,
                        () -> op.key() + " left " + now.grams() + " g from " + before.grams());
                    assertTrue(now.volume() >= 20 && now.volume() <= 24000,
                        () -> op.key() + " left " + now.volume() + " mL");
                    double density = now.grams() / (double) now.volume();
                    assertTrue(density >= 1.5 && density <= 4.0,
                        () -> op.key() + " left a density of " + density + ", which is not stone");
                    assertTrue(now.sharpness() >= 0 && now.sharpness() <= 100, "sharpness is a grade");
                    assertTrue(now.smoothness() >= 0 && now.smoothness() <= 100, "smoothness is a grade");
                    worked++;
                }
            }
        assertEquals(GROUNDS.length * 2000 * ALL.size(), worked, "the sweep actually ran");
    }

    /**
     * THE EDGE GATE IS A FACT ABOUT WATER, not a number that felt right.
     *
     * <p>V504's own derivation gives a rolled stone a smoothness of 60–99 and a broken one 0–29. So a gate of
     * 59 must refuse <b>every</b> river or shore stone and admit <b>every</b> mountain or highland one — and
     * this measures that through the real derivation rather than restating the constant. V510 concluded "a
     * player on a beach cannot knap a knife from the beach"; this is what keeps that true after shaping exists,
     * which would otherwise be the obvious way to undo it.
     */
    @Test void aWaterRolledStoneWillNotTakeAnEdge() {
        for (String rolled : new String[]{"RIVER_BANK", "COAST"})
            for (int draw = 0; draw < 2000; draw++) {
                PhysicalItemService.Stoneness stone = aStoneFrom(rolled, draw);
                for (StoneShaping.Op op : List.of(EDGE, POINT)) {
                    String why = StoneShaping.whyItCannotBeWorked(stone, op);
                    assertNotNull(why, () -> rolled + " stone (smoothness " + stone.smoothness() + ") took " + op.key());
                    assertTrue(why.contains("too smooth to strike"), why);
                }
            }
        // And a broken stone always takes one, unless it is simply too small — which is the other refusal.
        for (String broken : new String[]{"MOUNTAIN", "HIGHLAND"})
            for (int draw = 0; draw < 2000; draw++) {
                PhysicalItemService.Stoneness stone = aStoneFrom(broken, draw);
                String why = StoneShaping.whyItCannotBeWorked(stone, EDGE);
                if (why != null) assertFalse(why.contains("too smooth"),
                    () -> broken + " stone refused for polish it cannot have: smoothness " + stone.smoothness());
            }
    }

    /**
     * THE TICKET'S OWN ACCEPTANCE TEST: "Verify that an initially unsuitable blank can become eligible after a
     * supported shaping action."
     *
     * <p>Held against {@link StoneSuitability}'s real rule for {@code knap_tool_stone} as V510 wrote it —
     * 600 g and an edge of 50 — so this cannot pass by agreeing with a copy of itself.
     */
    @Test void anUnpromisingBlankBecomesEligibleOnceItIsWorked() {
        StoneSuitability.Requirement wantsAnEdge =
            new StoneSuitability.Requirement(null, 600, null, 50, null, "a stone with an edge on it");
        PhysicalItemService.Stoneness blunt =
            new PhysicalItemService.Stoneness(1200, 480, "IRREGULAR", 30, 25);

        assertFalse(StoneSuitability.suits(blunt, wantsAnEdge), "a blunt stone must not pass the edge rule");
        assertEquals("too blunt", StoneSuitability.whatIsWrong(blunt, wantsAnEdge), "and must be refused for that");

        assertNull(StoneShaping.whyItCannotBeWorked(blunt, EDGE), "but it CAN be worked");
        PhysicalItemService.Stoneness worked = StoneShaping.after(blunt, EDGE);
        assertEquals(58, worked.sharpness(), "30 + 28");
        assertTrue(StoneSuitability.suits(worked, wantsAnEdge),
            "the stone the recipes read is now the stone the recipe wants");
        assertTrue(worked.grams() >= 600, "and there is still enough of it: " + worked.grams() + " g");
        assertEquals(1, StoneShaping.flakesFrom(blunt, EDGE), "108 g came off, which is one whole 90 g flake");
    }

    /** And the work does not go on forever: a stone worked down far enough is refused before it is ruined. */
    @Test void aStoneWorkedTooFarIsRefusedBeforeItIsLost() {
        PhysicalItemService.Stoneness stone = new PhysicalItemService.Stoneness(1200, 480, "IRREGULAR", 10, 20);
        int strokes = 0;
        while (StoneShaping.whyItCannotBeWorked(stone, EDGE) == null) {
            stone = StoneShaping.after(stone, EDGE);
            if (++strokes > 200) break;
        }
        assertTrue(strokes > 3 && strokes < 50, "a stone takes several workings and not unlimited: " + strokes);
        assertTrue(stone.grams() >= EDGE.minMassAfter() * (100 - EDGE.massRemovedPct()) / 100,
            "it is refused with stone still in hand, not after it has gone");
        assertTrue(StoneShaping.whyItCannotBeWorked(stone, EDGE).contains("too little of it left"),
            StoneShaping.whyItCannotBeWorked(stone, EDGE));
        // The refusal is judged on what the stone WOULD become, so nothing is spent to learn it: the stone
        // still in hand is above the floor, and one more working would have taken it under.
        assertTrue(stone.grams() >= EDGE.minMassAfter(), stone.grams() + " g is still above the floor");
        assertTrue(StoneShaping.after(stone, EDGE).grams() < EDGE.minMassAfter(), "and one more would not be");
    }

    /** Pecking and abrading make dust, and dust is not a thing a Chronicle carries. */
    @Test void onlyEdgeWorkThrowsFlakes() {
        PhysicalItemService.Stoneness big = new PhysicalItemService.Stoneness(4000, 1600, "BLOCKY", 20, 20);
        assertTrue(StoneShaping.flakesFrom(big, EDGE) > 0, "knapping throws flakes");
        assertTrue(StoneShaping.flakesFrom(big, POINT) > 0, "pointing throws flakes");
        for (StoneShaping.Op dusty : List.of(PECK, FLAT, SMOOTH)) {
            assertNull(dusty.yieldsItem(), dusty.key() + " makes dust");
            assertEquals(0, StoneShaping.flakesFrom(big, dusty), dusty.key());
        }
    }

    /**
     * WHOLE-WORD, which is this project's standing defect in one line: {@code classify()} matches with raw
     * {@code contains}, and "cape" inside "escape" is the example its own comments use. The process keyword
     * matcher space-pads instead, and so does this.
     */
    @Test void aPhraseInsideAnotherWordIsNotThePhrase() {
        assertTrue(StoneShaping.saidAs("flatten the stone", "flatten the stone"));
        assertTrue(StoneShaping.saidAs("I will flatten the stone now", "flatten the stone"), "inside a sentence");
        assertTrue(StoneShaping.saidAs("Flatten The Stone.", "flatten the stone"), "case and punctuation");
        assertFalse(StoneShaping.saidAs("unflattenable stones", "flatten"), "not inside another word");
        assertFalse(StoneShaping.saidAs("escape the wolf", "cape"), "the standing example");
        assertFalse(StoneShaping.saidAs("", "flatten"));
        assertFalse(StoneShaping.saidAs(null, "flatten"));
        assertFalse(StoneShaping.saidAs("flatten", null));
        assertFalse(StoneShaping.saidAs("flatten", "  "));
    }

    /**
     * AND IT MUST BE A STONE. The second half of the gate, and the half that keeps these operations out of
     * everybody else's work — the bare verbs belong to eighteen catalogue processes.
     */
    @Test void itMustBeAStoneTheyAreTalkingAbout() {
        for (String yes : new String[]{"put an edge on the stone", "flatten the cobble", "smooth the rock",
                                       "sharpen the stones", "peck the pebble"})
            assertTrue(StoneShaping.namesAStone(yes), yes);
        for (String no : new String[]{"sharpen the knife", "flatten the dough", "smooth the hide",
                                      "put an edge on the axe", "polish the bowl", "cornerstone of the wall"})
            assertFalse(StoneShaping.namesAStone(no), no);
    }

    /** The keyword list is the table's own string, split and trimmed and with nothing empty in it. */
    @Test void theKeywordsAreReadExactlyAsTheTableHoldsThem() {
        assertEquals(List.of("a", "b", "c"),
            new StoneShaping.Op("k", "d", " a , b ,, c ", null, 1, 0, 1, 50, null, List.of("x"), "y", 5, null, "n")
                .keywordList());
        assertEquals(List.of(),
            new StoneShaping.Op("k", "d", null, null, 1, 0, 1, 50, null, List.of("x"), "y", 5, null, "n")
                .keywordList());
        for (StoneShaping.Op op : ALL)
            assertFalse(op.keywordList().isEmpty(), op.key() + " must answer to something");
    }

    /** What the player is told afterwards is about the stone in their hand, and carries no figures. */
    @Test void theStoneIsDescribedAndNeverMeasured() {
        String keen = StoneShaping.asItIsNow(new PhysicalItemService.Stoneness(1000, 400, "ELONGATED", 80, 10));
        assertTrue(keen.contains("long in the hand"), keen);
        assertTrue(keen.contains("would not run a thumb along"), keen);
        String flat = StoneShaping.asItIsNow(new PhysicalItemService.Stoneness(1000, 400, "FLAT", 5, 85));
        assertTrue(flat.contains("flat slab"), flat);
        assertTrue(flat.contains("blunt all round"), flat);
        assertTrue(flat.contains("smooth enough to slide a palm over"), flat);
        for (String shape : PhysicalItemService.STONE_SHAPES)
            for (int grade = 0; grade <= 100; grade += 5) {
                String said = StoneShaping.asItIsNow(
                    new PhysicalItemService.Stoneness(1000, 400, shape, grade, 100 - grade));
                assertFalse(said.matches(".*\\d.*"), "no figures in it: " + said);
                assertFalse(said.contains("awkward-shaped") && !"IRREGULAR".equals(shape),
                    shape + " fell through to the default: " + said);
            }
    }

    /** A null stone is nobody's refusal, so the caller never has to guard it. */
    @Test void nothingIsSaidAboutAStoneThatIsNotThere() {
        assertNull(StoneShaping.whyItCannotBeWorked(null, EDGE));
    }
}
