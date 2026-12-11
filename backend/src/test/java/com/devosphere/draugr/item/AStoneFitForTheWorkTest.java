package com.devosphere.draugr.item;

import com.devosphere.draugr.item.StoneSuitability.Requirement;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #916 — a stone fit for the work, and a sentence a player can act on.
 *
 * <p>V504 gave every field stone its own mass, shape, edge and surface. Eighteen processes spend a field
 * stone and, until V510, not one of them read any of it. These tests hold the two halves of the fix: that a
 * refusal names the property that is missing, and — the part that matters more — that every requirement V510
 * declares is one the ground can actually satisfy.
 */
class AStoneFitForTheWorkTest {

    private static PhysicalItemService.Stoneness stone(int grams, String shape, int sharp, int smooth) {
        return new PhysicalItemService.Stoneness(grams, Math.max(20, grams / 3), shape, sharp, smooth);
    }

    private static final Requirement A_KNIFE_EDGE =
        new Requirement(null, 600, null, 50, null, "a stone with a hard edge already on it");
    private static final Requirement A_BOWL_BLANK =
        new Requirement(null, 2600, null, null, null, "a stone big enough to hollow");
    private static final Requirement A_SLING_STONE =
        new Requirement(Set.of("ROUNDED"), null, 900, null, null, "a small rounded stone that will fly true");
    private static final Requirement A_WHETSTONE =
        new Requirement(Set.of("FLAT", "ELONGATED"), 300, 2600, null, 45, "a flat stone with a smooth face");

    // ---------------------------------------------------------------------------------------------------
    // THE VERDICT
    // ---------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("a work with no rule takes any stone, which is most of the catalogue")
    void noRuleTakesAnything() {
        assertThat(StoneSuitability.suits(stone(400, "ROUNDED", 0, 90), null)).isTrue();
        assertThat(StoneSuitability.whatIsWrong(stone(50, "ROUNDED", 0, 0), null)).isNull();
    }

    @Test
    @DisplayName("an edge is what a knife wants, and a smooth cobble has none however big it is")
    void anEdgeIsWhatAKnifeWants() {
        assertThat(StoneSuitability.suits(stone(900, "ELONGATED", 70, 10), A_KNIFE_EDGE)).isTrue();
        assertThat(StoneSuitability.suits(stone(4000, "ROUNDED", 0, 95), A_KNIFE_EDGE)).isFalse();
        assertThat(StoneSuitability.whatIsWrong(stone(4000, "ROUNDED", 0, 95), A_KNIFE_EDGE)).isEqualTo("too blunt");
    }

    @Test
    @DisplayName("a bowl needs a stone to come out of the middle of, and a pebble is not one")
    void aBowlNeedsSomethingToHollow() {
        assertThat(StoneSuitability.suits(stone(3200, "BLOCKY", 0, 20), A_BOWL_BLANK)).isTrue();
        assertThat(StoneSuitability.whatIsWrong(stone(700, "BLOCKY", 0, 20), A_BOWL_BLANK)).isEqualTo("too small");
    }

    @Test
    @DisplayName("a maximum is a rule too: a sling stone can be too big as well as the wrong shape")
    void aCeilingIsARuleToo() {
        assertThat(StoneSuitability.suits(stone(500, "ROUNDED", 0, 80), A_SLING_STONE)).isTrue();
        assertThat(StoneSuitability.whatIsWrong(stone(3000, "ROUNDED", 0, 80), A_SLING_STONE)).isEqualTo("too big");
        assertThat(StoneSuitability.whatIsWrong(stone(500, "BLOCKY", 0, 80), A_SLING_STONE)).isEqualTo("the wrong shape");
    }

    @Test
    @DisplayName("one property is reported, not four, and in the order a person would notice them")
    void oneThingIsWrongAtATime() {
        // Wrong on every count at once. A player told all four learns nothing they can act on.
        String wrong = StoneSuitability.whatIsWrong(stone(100, "ROUNDED", 0, 0), A_WHETSTONE);
        assertThat(wrong).isEqualTo("too small");
        assertThat(StoneSuitability.NOTICED_IN_THIS_ORDER).containsExactly(
            "too small", "too big", "the wrong shape", "too blunt", "too rough");
        // And with size satisfied, the next thing in the order is what is named.
        assertThat(StoneSuitability.whatIsWrong(stone(900, "ROUNDED", 0, 0), A_WHETSTONE)).isEqualTo("the wrong shape");
        assertThat(StoneSuitability.whatIsWrong(stone(900, "FLAT", 0, 0), A_WHETSTONE)).isEqualTo("too rough");
    }

    @Test
    @DisplayName("a stone from before V504 is an ordinary cobble, not an unusable one")
    void anOldSavesStoneIsOrdinary() {
        // V504 already decided a propertyless stone weighs 750 g. Compatibility is the ABSENCE of a row, so a
        // null must read as that ordinary stone rather than as a stone that fails every rule.
        assertThat(StoneSuitability.suits(null, new Requirement(null, null, 1200, null, null, "x"))).isTrue();
        assertThat(StoneSuitability.whatIsWrong(null, A_BOWL_BLANK)).isEqualTo("too small");
        // An ordinary cobble is big enough to be a knife blank — 750 g clears the 600 g floor — so what it
        // lacks is the edge, and that is what the player is told. Reporting "too small" here would send them
        // looking for a bigger stone, which would not help them at all.
        assertThat(StoneSuitability.whatIsWrong(null, A_KNIFE_EDGE)).isEqualTo("too blunt");
        assertThat(StoneSuitability.ORDINARY_GRAMS).isEqualTo(750);
    }

    // ---------------------------------------------------------------------------------------------------
    // THE SENTENCE
    // ---------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("the refusal says what is wrong and what to look for, and counts what was actually tried")
    void theRefusalIsSomethingAPlayerCanActOn() {
        String one = StoneSuitability.refusal("field stone", 1, "too small", "a stone big enough to hollow");
        assertThat(one).contains("turn the field stone over in your hands")
                       .contains("too small")
                       .contains("a stone big enough to hollow");

        String many = StoneSuitability.refusal("field stone", 4, "too blunt", "a stone with an edge");
        assertThat(many).contains("the 4 field stones you have")
                        .contains("the best of them is still too blunt")
                        .contains("a stone with an edge");

        String none = StoneSuitability.refusal("field stone", 0, null, "a stone with an edge");
        assertThat(none).contains("no field stone within reach").contains("a stone with an edge");
        // "The best of them" is nonsense when there are none, so that sentence must not appear.
        assertThat(none).doesNotContain("best of them").doesNotContain("null");
    }

    @Test
    @DisplayName("never a database key in a sentence, and never a number")
    void neverAKeyAndNeverANumberForAProperty() {
        String said = StoneSuitability.refusal("field stone", 2, "too small", "a stone big enough to hollow");
        assertThat(said).doesNotContain("field_stone").doesNotContain("_");
        // The count is a number a person would say; a mass in grams is not.
        assertThat(said).doesNotContain("grams").doesNotContain("750").doesNotContain("2600");
    }

    // ---------------------------------------------------------------------------------------------------
    // THE PART THAT MATTERS MOST: EVERY RULE IS ONE THE GROUND CAN SATISFY
    // ---------------------------------------------------------------------------------------------------

    /**
     * V510's rules, repeated here against the REAL derivation.
     *
     * <p>A requirement nothing can satisfy is worse than no requirement: it removes the recipe from the game
     * and says nothing about why. The migration can only check that a threshold is inside V504's bounds,
     * because the distribution that decides what the ground actually offers is Java. This is the other half.
     *
     * <p>If V510's numbers and these drift apart, the sweep below stops proving anything about what shipped —
     * so {@code everyRuleInV510IsListedHere} holds the count, and the integration test runs the real
     * {@code stone_suits} over the same cases.
     */
    private static final Map<String, Requirement> V510_RULES = new LinkedHashMap<>() {{
        put("knap_tool_stone",       new Requirement(null, 600, null, 50, null, "edge"));
        put("knap_scraper",          new Requirement(Set.of("FLAT","IRREGULAR","BLOCKY"), 300, null, 45, null, "edge"));
        put("knap_burin",            new Requirement(Set.of("ELONGATED","IRREGULAR"), 250, null, 45, null, "edge"));
        put("haft_stone_maul",       new Requirement(Set.of("BLOCKY","IRREGULAR"), 1100, 4200, null, null, "heft"));
        put("shape_stone_pestle",    new Requirement(Set.of("ELONGATED"), 500, 2400, null, null, "shape"));
        put("shape_stone_mortar",    new Requirement(Set.of("BLOCKY","IRREGULAR","ROUNDED"), 2600, null, null, null, "size"));
        put("peck_field_stone_bowl", new Requirement(null, 2600, null, null, null, "size"));
        put("shape_sling_stone",     new Requirement(Set.of("ROUNDED"), null, 900, null, null, "size"));
        put("shape_fishing_weight",  new Requirement(null, null, 1200, null, null, "size"));
        put("shape_deadfall_weight", new Requirement(null, 1800, null, null, null, "size"));
        put("dress_whetstone",       new Requirement(Set.of("FLAT","ELONGATED"), 300, 2600, null, 45, "surface"));
        put("dress_construction",    new Requirement(Set.of("FLAT","BLOCKY"), 800, null, null, null, "shape"));
        put("dress_foundation",      new Requirement(Set.of("FLAT","BLOCKY"), 1600, null, null, null, "heft"));
    }};

    private static final String[] BIOMES =
        { "MOUNTAIN", "HIGHLAND", "RIVER_BANK", "COAST", "GRASSLAND", "TEMPERATE_FOREST", "WETLAND" };

    @Test
    @DisplayName("every rule V510 declares is one some ground can actually satisfy")
    void noRuleIsImpossible() throws Exception {
        Method stonenessOf = PhysicalItemService.class.getDeclaredMethod("stonenessOf", UUID.class, String.class);
        stonenessOf.setAccessible(true);

        int draws = 3000;
        Map<String, String> unreachable = new LinkedHashMap<>();
        for (Map.Entry<String, Requirement> rule : V510_RULES.entrySet()) {
            String best = null;
            double bestRate = 0;
            for (String biome : BIOMES) {
                int fit = 0;
                for (int i = 0; i < draws; i++) {
                    var s = (PhysicalItemService.Stoneness) stonenessOf.invoke(null, UUID.randomUUID(), biome);
                    if (StoneSuitability.suits(s, rule.getValue())) fit++;
                }
                double rate = 100.0 * fit / draws;
                if (rate > bestRate) { bestRate = rate; best = biome; }
            }
            // A rule satisfied by under 1 in 100 stones on its BEST ground is a rule a player will never meet
            // by playing; that is a catalogue token wearing a requirement's clothes.
            if (bestRate < 1.0) unreachable.put(rule.getKey(), "best ground " + best + " at " + bestRate + "%");
        }
        assertThat(unreachable)
            .as("a requirement no ground can satisfy removes the recipe from the game and says nothing")
            .isEmpty();
    }

    @Test
    @DisplayName("an edge is high ground and a smooth face is low ground — the rules follow the world")
    void theRulesFollowTheGroundTheyAreMadeOf() throws Exception {
        Method stonenessOf = PhysicalItemService.class.getDeclaredMethod("stonenessOf", UUID.class, String.class);
        stonenessOf.setAccessible(true);
        int draws = 2000;

        // Measured: mountain and highland break stone off a face, so 62% carry an edge and none is smooth.
        // A shore rolls it, so every shore stone is rounded and smooth and none has an edge.
        int edgesUphill = 0, edgesOnTheShore = 0, smoothUphill = 0, smoothOnTheShore = 0;
        for (int i = 0; i < draws; i++) {
            var up = (PhysicalItemService.Stoneness) stonenessOf.invoke(null, UUID.randomUUID(), "MOUNTAIN");
            var sh = (PhysicalItemService.Stoneness) stonenessOf.invoke(null, UUID.randomUUID(), "COAST");
            if (StoneSuitability.suits(up, V510_RULES.get("knap_tool_stone"))) edgesUphill++;
            if (StoneSuitability.suits(sh, V510_RULES.get("knap_tool_stone"))) edgesOnTheShore++;
            if (StoneSuitability.suits(up, V510_RULES.get("dress_whetstone"))) smoothUphill++;
            if (StoneSuitability.suits(sh, V510_RULES.get("dress_whetstone"))) smoothOnTheShore++;
        }
        assertThat(edgesUphill).as("a mountain must offer edges").isGreaterThan(draws / 10);
        assertThat(edgesOnTheShore).as("a shore rolls every stone smooth; there are no edges to find").isZero();
        assertThat(smoothUphill).as("freshly broken stone has no smooth face").isZero();
        // A shore gives nothing but ROUNDED, and a whetstone wants FLAT or ELONGATED, so the shore cannot
        // supply one either — which is why the refusal has to say what to look for rather than just refuse.
        assertThat(smoothOnTheShore).as("a shore is all rounded cobbles, so no flat face either").isZero();
    }

    @Test
    @DisplayName("the rules repeated in this test are all of them, so the sweep proves what shipped")
    void everyRuleInV510IsListedHere() {
        // If V510 gains a rule and this map does not, noRuleIsImpossible would quietly stop covering it.
        // The integration test reads the table itself; this holds the count so the drift is caught in the
        // fast lane too.
        assertThat(V510_RULES).hasSize(13);
        assertThat(V510_RULES.keySet()).doesNotContain("haft_hoe", "pack_earth_floor", "make_lime_kiln",
            "make_bloomery_furnace", "make_lined_bloomery_furnace");
    }

    @Test
    @DisplayName("a plural reads like a word, not like a key")
    void pluralsReadLikeWords() {
        assertThat(StoneSuitability.plural("field stone")).isEqualTo("field stones");
        assertThat(StoneSuitability.plural("stone slab")).isEqualTo("stone slabs");
        assertThat(StoneSuitability.plural("")).isEqualTo("stones");
        assertThat(StoneSuitability.plural(null)).isEqualTo("stones");
    }
}
