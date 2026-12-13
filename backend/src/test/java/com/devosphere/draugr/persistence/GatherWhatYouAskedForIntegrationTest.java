package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Gather what you asked for (#37).
 *
 * <p>Act nine: {@code gather dry grass} came back with <b>six beech mast</b>. Three faults compounded, and each of
 * them was a hand-written list standing in for the catalogue:
 *
 * <ul>
 *   <li>the classifier's forage rule carried thirty nouns and <b>grass was not among them</b>;</li>
 *   <li>the targeting matched the plant's key ({@code meadow_grass}) and its first drop
 *       ({@code dry_grass_bundle}) against the raw words, so neither "grass" nor "dry grass" matched;</li>
 *   <li>and the yield took {@code drops.get(0)} — the alphabetically first — so meadow grass's four distinct
 *       drops (dry grass, green grass, straw, thatch) were one drop with three spare names.</li>
 * </ul>
 *
 * <p>With nothing matched, the request fell through to "best available food", which is how asking for grass
 * produced nuts. The world knows 102 plants and 126 distinct drops; the question is now asked of the world.
 *
 * <p>Both directions are asserted, because widening a match is how you steal somebody else's words. Skips
 * without Docker.
 */
@SpringBootTest
class GatherWhatYouAskedForIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        setDown(summary.id());
        return summary.id();
    }

    /**
     * Every test here gathers into the one shared Chronicle and none puts it down, so once the plantain and hazel
     * tests joined the class the keeper reached the grass test already full — "you cannot carry any more of what
     * you find here" — in CI. Each test starts with empty hands; what is worn stays worn.
     */
    private void setDown(UUID chronicle) {
        jdbc.update("UPDATE world_object w SET current_owner_id=NULL, "
          + " current_location_id=(SELECT k.current_location_id FROM world_object k WHERE k.id=?) "
          + "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' "
          + " AND EXISTS (SELECT 1 FROM item_instance i WHERE i.object_id=w.id) "
          + " AND NOT EXISTS (SELECT 1 FROM equipment_attachment e WHERE e.item_id=w.id)", chronicle, chronicle);
    }

    private UUID where(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    private void plant(UUID chronicle, String floraKey, int quantity) {
        UUID chunk = where(chronicle);
        jdbc.update("DELETE FROM chunk_flora WHERE chunk_id=? AND flora_key=?", chunk, floraKey);
        jdbc.update("INSERT INTO chunk_flora (chunk_id, flora_key, quantity, capacity) VALUES (?,?,?,?)", chunk, floraKey, quantity, quantity);
    }

    private void clearGrowth(UUID chronicle) {
        jdbc.update("DELETE FROM chunk_flora WHERE chunk_id=?", where(chronicle));
        jdbc.update("UPDATE world_chunk SET biome='MOUNTAIN' WHERE id=?", where(chronicle)); // little grows here
    }

    private int owned(UUID chronicle, String key) {
        Integer n = jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, key, chronicle);
        return n == null ? 0 : n;
    }

    @Test
    void askingForGrassGivesGrassAndEachOfItsDropsIsItsOwn() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE world_chunk SET biome='GRASSLAND' WHERE id=?", where(chronicle));
        plant(chronicle, "meadow_grass", 40);

        // The four drops the catalogue distinguishes, asserted from the catalogue rather than assumed.
        assertEquals(4, (int) jdbc.queryForObject("SELECT COUNT(*) FROM flora_drop WHERE flora_key='meadow_grass'", Integer.class),
            "meadow grass yields four different things, which is the whole point of naming one");

        int grassBefore = owned(chronicle, "dry_grass_bundle");
        ChronicleActionService.ActionResult grass = actions.resolve("gather dry grass");
        assertEquals("GATHER_PLANT", grass.intent(), () -> "the plainest word for it must reach foraging: " + grass.perception());
        assertEquals("SUCCEEDED", grass.outcome(), () -> "and find it where it grows: " + grass.perception());
        assertTrue(owned(chronicle, "dry_grass_bundle") > grassBefore,
            () -> "asking for dry grass gives dry grass, not whatever food sorts first: " + grass.perception());

        // The NAMED drop, not the alphabetically first. dry_grass_bundle sorts before straw_bundle, so a straw
        // request that came back with dry grass would pass every other line in this test.
        int strawBefore = owned(chronicle, "straw_bundle");
        ChronicleActionService.ActionResult straw = actions.resolve("gather straw");
        assertEquals("SUCCEEDED", straw.outcome(), () -> "straw is one of the four: " + straw.perception());
        assertTrue(owned(chronicle, "straw_bundle") > strawBefore,
            () -> "and asking for straw gives straw: " + straw.perception());

        // The plain family word, with no qualifier at all.
        assertEquals("GATHER_PLANT", actions.resolve("gather some grass").intent(),
            "the family word reaches the family — this was UNKNOWN, because 'grass' was on no list");
    }

    @Test
    void namingSomethingThatGrowsElsewhereIsToldSoRatherThanAnsweredWithSomethingElse() {
        UUID chronicle = awaken();
        clearGrowth(chronicle);

        ChronicleActionService.ActionResult absent = actions.resolve("gather dry grass");
        assertEquals("FAILED", absent.outcome(), () -> "no grass here: " + absent.perception());
        assertTrue(absent.perception().contains("none grows within reach"),
            () -> "and it says that, rather than handing over a different plant: " + absent.perception());
    }

    @Test
    void mastIsGatheredUnderTheTreeThatDropsItAndNeverByAGenericForage() {
        UUID chronicle = awaken();
        // Acorns are an AUTUMN drop and the shared clock is seeded from the real now(): from December to August the
        // oak honestly carries no mast, and this test went red on the calendar. Pin mid-October noon.
        jdbc.update("UPDATE simulation_clock SET simulated_at=?",
            java.sql.Timestamp.from(java.time.Instant.parse("2026-10-15T12:00:00Z")));
        jdbc.update("UPDATE world_chunk SET biome='TEMPERATE_FOREST' WHERE id=?", where(chronicle));
        plant(chronicle, "oak", 5);

        int before = owned(chronicle, "acorn");
        ChronicleActionService.ActionResult acorns = actions.resolve("gather acorns");
        assertEquals("SUCCEEDED", acorns.outcome(), () -> "an oak stands here: " + acorns.perception());
        assertTrue(owned(chronicle, "acorn") > before,
            () -> "and acorns come from it — this answered with an arrowhead tuber: " + acorns.perception());

        // A tree is never what a generic forage turns up: felling and coppicing are their own acts, and
        // "forage for plants" must not come back with mast.
        ChronicleActionService.ActionResult generic = actions.resolve("forage for plants");
        assertNotEquals("FAILED", generic.outcome(), () -> "a forest yields something: " + generic.perception());
        assertTrue(!generic.perception().contains("acorn"),
            () -> "but not the oak's mast, which has to be asked for: " + generic.perception());

        assertTrue(auditor.inspect().consistent(), () -> "the world must stay Auditor-consistent: " + auditor.inspect().violations());
    }

    @Test
    void wideningTheForageRuleTakesNobodyElsesWords() {
        UUID chronicle = awaken();
        jdbc.update("UPDATE world_chunk SET biome='TEMPERATE_FOREST' WHERE id=?", where(chronicle));

        // Each of these is already somebody's. The forage rule now asks the catalogue what grows, which is
        // exactly the kind of widening that quietly swallows a neighbour.
        assertEquals("GATHER_BRANCHES", actions.resolve("gather firewood").intent(), "firewood is branches");
        assertEquals("GATHER_STONE", actions.resolve("gather stones").intent(), "stones are stones");
        assertEquals("GATHER_CLAY", actions.resolve("dig up some clay").intent(), "clay is clay");
        assertEquals("HARVEST_CROP", actions.resolve("harvest the grain").intent(), "grain is the crop");
        assertEquals("STRIP_BARK", actions.resolve("gather bark").intent(), "bark comes off a standing tree");
        assertEquals("STRIP_BARK", actions.resolve("gather willow bark").intent(), "even when the willow is named");
        assertEquals("FELL_TREE", actions.resolve("fell a tree").intent(), "felling is felling");
        assertEquals("EAT", actions.resolve("eat the blackberries").intent(), "eating is not gathering");
    }

    /**
     * The name in front of the kind word (#37, V445's measurement).
     *
     * <p>The gather vocabulary indexes whole names and HEAD nouns, and where the head noun is a kind word —
     * plantain HERB, chickweed PLANT, elder SHRUB — the kind word was all that was indexed, so the name itself
     * reached nothing. Found while measuring the new flora reading, which had just listed six plantain on the
     * ground the Chronicle stood on:
     *
     * <pre>
     *   pick the plantain  ->  "You gather 5 chickweed from the chickweed plant growing here."
     * </pre>
     *
     * <p>Asked for one plant and given another, in the same even voice as a true answer, with the plant asked
     * for standing right there. Both halves asserted: the named plant is taken, and the other patch is left
     * alone.
     */
    @Test
    void theNameInFrontOfTheKindWord() {
        UUID chronicle = awaken();
        clearGrowth(chronicle);
        plant(chronicle, "plantain_herb", 6);
        plant(chronicle, "chickweed_plant", 4);
        int plantainBefore = owned(chronicle, "plantain_leaf");
        int chickweedBefore = owned(chronicle, "chickweed");

        var r = actions.resolve("pick the plantain", UUID.randomUUID());
        assertEquals("SUCCEEDED", r.outcome(), () -> "the plantain is right here: " + r.perception());
        assertTrue(owned(chronicle, "plantain_leaf") > plantainBefore,
            () -> "the plant NAMED must be the plant taken: " + r.perception());
        assertEquals(chickweedBefore, owned(chronicle, "chickweed"),
            () -> "and the other patch must be left alone: " + r.perception());
        assertTrue(r.perception().toLowerCase(java.util.Locale.ROOT).contains("plantain"),
            () -> "the answer must say what was picked: " + r.perception());

        // AND THE PLURAL A PERSON SAYS, which is not always an s: the catalogue holds a plantain LEAF.
        plant(chronicle, "plantain_herb", 6);
        int again = owned(chronicle, "plantain_leaf");
        var leaves = actions.resolve("gather plantain leaves", UUID.randomUUID());
        assertEquals("SUCCEEDED", leaves.outcome(), () -> leaves.perception());
        assertTrue(owned(chronicle, "plantain_leaf") > again,
            () -> "\"leaves\" is the plural of leaf: " + leaves.perception());
    }

    /**
     * A plant gives you what it is known for (#37).
     *
     * <p>A hazel yields hazelnuts, hazel rods, loose bark, shed BIRCH bark, leaf litter and dry twig, and the
     * drop was chosen by {@code ORDER BY item_key LIMIT 1} wherever the sentence named no particular yield —
     * so {@code pick the hazel} came back "you gather 2 shed birch bark from the hazel growing here". Birch
     * bark, off a hazel, because birch_bark_shed sorts before hazelnut.
     *
     * <p>Held to the catalogue rather than to a sentence: whatever the hazel's drops are, the one taken must
     * carry the plant's own name.
     */
    @Test
    void aPlantGivesYouWhatItIsKnownFor() {
        UUID chronicle = awaken();
        clearGrowth(chronicle);
        plant(chronicle, "hazel", 4);

        var r = actions.resolve("pick the hazel", UUID.randomUUID());
        assertEquals("SUCCEEDED", r.outcome(), () -> "a hazel stands here: " + r.perception());
        String said = r.perception().toLowerCase(java.util.Locale.ROOT);
        assertTrue(said.contains("hazel"),
            () -> "what comes off a hazel must be the hazel's own: " + r.perception());
        assertFalse(said.contains("birch"),
            () -> "and never the birch bark that happens to sort first: " + r.perception());
    }

    /**
     * A HAZEL IS NOT A BIRCH (#1153). Chronicle 60, winter, on Alpine Headwater: `gather hazelnuts` answered
     * "there is no hazelnut on it at this season. What it carries now is shed birch bark". The seasonal refusal is
     * right; the bark was not. V116 listed shed birch bark among the hazel's drops, and the refusal named whichever
     * drop sorted first. The bark is the birch's now (V521), and the refusal names what the hazel does carry, in
     * the order it would be gathered.
     */
    @Test
    void aWinterHazelOffersItsOwnAndShedBirchBarkComesOffABirch() {
        java.sql.Timestamp clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", java.sql.Timestamp.class);
        UUID chronicle = awaken();
        try {
            jdbc.update("UPDATE simulation_clock SET simulated_at=?",
                java.sql.Timestamp.from(java.time.Instant.parse("2026-01-15T12:00:00Z")));
            clearGrowth(chronicle);
            jdbc.update("UPDATE world_chunk SET biome='HIGHLAND' WHERE id=?", where(chronicle));
            plant(chronicle, "hazel", 4);

            ChronicleActionService.ActionResult nuts = actions.resolve("gather hazelnuts");
            String said = nuts.perception().toLowerCase(java.util.Locale.ROOT);
            assertEquals("FAILED", nuts.outcome(), () -> "no hazelnut in winter: " + nuts.perception());
            assertTrue(said.contains("no hazelnut on it at this season"), () -> "the season is the reason: " + nuts.perception());
            assertFalse(said.contains("birch"), () -> "a hazel carries no birch bark: " + nuts.perception());
            assertTrue(said.contains("what it carries now is hazel rod"),
                () -> "and what it does carry is named, its own first: " + nuts.perception());

            plant(chronicle, "birch", 3);
            int bark = owned(chronicle, "birch_bark_shed");
            ChronicleActionService.ActionResult shed = actions.resolve("gather shed birch bark");
            assertEquals("SUCCEEDED", shed.outcome(), () -> "a birch stands here: " + shed.perception());
            assertTrue(owned(chronicle, "birch_bark_shed") > bark, () -> "the bark comes off the birch: " + shed.perception());
        } finally {
            // This test moved the clock back to January, and putting it forward again would make the shared
            // Chronicle live through the gap: the next test met it dead of thirst. So this Chronicle's life ends
            // here, as the tests that own one end it, and the next awaken() gets a fresh one.
            jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", chronicle);
            jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? "
                + "WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", where(chronicle), chronicle);
            jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=(SELECT simulated_at FROM simulation_clock WHERE id=1), "
                + "death_cause='Test: a life ended' WHERE id=? AND life_state='LIVING'", chronicle);
            jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
        }
    }
}
