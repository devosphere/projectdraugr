package com.devosphere.draugr.action;

import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.construction.FireService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A PROMISE MADE IN ONE BRANCH'S PROSE AND KEPT IN NONE (#1127).
 *
 * <p>COLLECT_WATER has told players for some time that snow "has to be melted first, over a fire and in
 * something that can take the flame", and its comment names BOIL_WATER as the act that would do it "instead
 * of quietly duplicating" it. BOIL_WATER had never heard of snow. It converts raw water already carried, or
 * draws from a source in reach, and otherwise answers "You have no water to boil and no source and vessel to
 * draw and boil it from".
 *
 * <p>Live, Chronicle 60, in winter after failing to find fresh water on several nearby forest tiles:
 * {@code Melt clean snow beside the fire for drinking water} was recorded DRINK / FAILED and answered "there
 * is no water here fit to drink — no stream, no spring, only dry ground that gives nothing back". Two defects
 * in one sentence: the purpose clause chose the act, and the act it chose could not have done the work anyway.
 *
 * <p>These hold both halves. The classification half is in {@link IntentClassificationRegressionTest}, which
 * needs no database; what is here is what the world does about it, including the refusals — the reporter was
 * explicit that an honest refusal for absent snow is an acceptable answer, and at 6.2°C under a clear sky it
 * is the CORRECT one. What was never acceptable was being told about streams.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class MeltingSnowIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired FireService fire;
    @Autowired SimulationTickService ticks;
    @Autowired PersistentStateAuditor auditor;
    @Autowired JdbcTemplate jdbc;

    /**
     * GROUND, NOT WEATHER, because the weather will not hold still.
     *
     * <p>The first cut of this test wrote a front of its own into {@code world_weather} before each sentence.
     * It read back 9°C every time, identically, whether the front it had just written said -4 or -25: resolving
     * an action advances the simulation, the simulation rolls the front, and the roll had the last word. A
     * fixture that cannot be observed to have taken effect is not a fixture.
     *
     * <p>Height does hold still. Latitude was the second cut and it was not enough — this world's map is short
     * enough that its whole north-to-south spread is about two degrees, and the far north of the forest belt
     * read 6.9°C. {@link com.devosphere.draugr.simulation.BiomeClimate} cools ground by the real lapse rate
     * against real relief, so the top of the map is some seventeen degrees below the lowland under the same
     * front. That is where snow lies, and melting it for water is what you do up there.
     *
     * <p>Each of those three cuts was caught by the fixture asserting its own premise rather than assuming it.
     */
    /** The warm lowland forest, for the case where there is no snow to melt. */
    private UUID lowlandForest() {
        return jdbc.queryForObject("SELECT id FROM world_chunk WHERE biome='TEMPERATE_FOREST' " +
            "ORDER BY grid_y DESC, grid_x DESC LIMIT 1", UUID.class);
    }

    /**
     * The warmest of the world's low ground, for the case where there is no snow to melt. The far-north forest
     * this used to take could sit at +1 to +3C in a December run, where a snow front still falls as snow; the
     * warmest low chunk gives the no-snow case the best chance of a sky that is not snowing.
     */
    private UUID warmestLowGround() {
        UUID best = null; double warmest = Double.NEGATIVE_INFINITY;
        for (UUID c : jdbc.queryForList("SELECT id FROM world_chunk WHERE biome NOT IN ('CAVE_INTERIOR') " +
                "ORDER BY COALESCE(elevation,0) ASC, grid_x, grid_y LIMIT 60", UUID.class)) {
            double t = degreesAt(c);
            if (t > warmest) { warmest = t; best = c; }
        }
        return best == null ? lowlandForest() : best;
    }

    /** The highest ground the world has, where the lapse rate puts the air below freezing. */
    private UUID frozenHeights() {
        return jdbc.queryForObject("SELECT id FROM world_chunk ORDER BY COALESCE(elevation,0) DESC, " +
            "grid_x DESC LIMIT 1", UUID.class);
    }

    private void stand(UUID chronicle, UUID chunk) {
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", chunk, chronicle);
    }

    private double degreesAt(UUID chunk) {
        return com.devosphere.draugr.simulation.LocalWeatherService.at(jdbc, chunk).temperatureC();
    }

    /**
     * Every one of these in the world, rather than every one in the Chronicle's hands.
     *
     * <p>Water goes IN THE VESSEL (#918), so a filled measure is owned by the waterskin and not by the body
     * carrying it — the first cut of this counter asked for {@code current_owner_id = chronicle} and read zero
     * through a successful melt. This test owns its database and awakens one Chronicle, so counting the world
     * is counting the pack, without having to walk the containment chain to prove it.
     */
    private int inTheWorld(String key) {
        Integer n = jdbc.queryForObject(
            "SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "WHERE i.item_key=? AND w.lifecycle_state='ACTIVE'", Integer.class, key);
        return n == null ? 0 : n;
    }


    /**
     * TENDING THE FIRE, and asserting that it is still burning afterwards.
     *
     * <p>Each melt is twenty-five minutes on the clock -- what MELT_SNOW's own activity_impact card says it
     * takes -- so six cases is two and a half hours, and six dry branches do not last that long. The first
     * run of this test lit one fire for the whole sequence and case 4 was told "no fire to melt it over",
     * which was the world being right and the fixture being lazy. A fire burns fuel; a test that wants one
     * burning for hours has to feed it, and has to check that it did.
     */
    private void keepTheFireIn(UUID chronicle, UUID chunk) {
        Instant now = ticks.current().simulatedAt();
        for (int i = 0; i < 8; i++) items.createCarriedItem(chronicle, "dry_branch", "Dry branch", now, "TEST_SEED");
        fire.feed(chronicle, chunk, now, 8);
        assertTrue(fire.fuelMinutesHere(chunk) > 25,
            "this test's own premise: a fire with fuel enough for the next melt, not an hour-old bed of ash");
    }

    @Test
    void snowBecomesWaterOverAFire() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID chronicle = summary.id();

        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, " +
            "direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", chronicle);

        // Lowland forest, and the roof of the world. Neither is the chunk BankedFireIntegrationTest stands
        // on: one shared world means a test that borrows another's hearth measures the other test.
        UUID warmGround = warmestLowGround();
        UUID chunk = frozenHeights();
        assertTrue(degreesAt(warmGround) > 0.0,
            () -> "the warmest low ground must be above freezing for the no-snow case to mean anything: "
                + degreesAt(warmGround) + "C");
        assertTrue(degreesAt(chunk) <= 0.0,
            () -> "the high ground must be below freezing for snow to lie on it: " + degreesAt(chunk) + "C");

        // ── 1. NO SNOW. The reporter's own conditions: a clear sky, well above freezing. The refusal has to be
        // about snow. Being told about streams and springs is the defect, not the refusal.
        stand(chronicle, warmGround);
        ChronicleActionService.ActionResult bare = actions.resolve("melt clean snow beside the fire for drinking water");
        assertEquals("FAILED", bare.outcome(), bare::perception);
        // NAMING THE ABSENCE, not merely the subject. The first cut of this asserted only that the word "snow"
        // appeared, and a break-test that made snow lie everywhere still passed it: with snow always present
        // the next refusal in the chain is "There is snow enough here to melt, and no fire to melt it over",
        // which contains "snow" and says the opposite of what this case is about. An assertion that cannot
        // tell the two apart is not holding the rule it was written for.
        // WHAT THE SKY WAS WHEN THE ACT READ IT (found in CI on #1177, in December). Snow keeps falling as snow
        // up to +4C (BiomeClimate: "snow melts to rain when warm" only at >= 4.0), and the front rolls during
        // every action, so ground that read +2C before the sentence could be under a snow front when MELT_SNOW
        // asked. The act then answered "There is snow enough here to melt, and no fire to melt it over", which
        // was the world being right. So the expected refusal is decided by the sky the act itself saw: read
        // AFTER the action, nothing having ticked since. Both branches still assert the exact refusal, so the
        // break-test above, which makes snow lie everywhere, still fails this case whenever the sky is clear.
        com.devosphere.draugr.simulation.BiomeClimate.Local skyAsRead =
            com.devosphere.draugr.simulation.LocalWeatherService.at(jdbc, warmGround);
        boolean snowWasLying = "SNOW".equals(skyAsRead.kind()) || skyAsRead.temperatureC() <= 0.0;
        if (!snowWasLying)
            assertTrue(bare.perception().contains("no snow lying here"),
                () -> "a refusal must name what is actually missing: " + bare.perception());
        else
            assertTrue(bare.perception().contains("snow enough here to melt"),
                () -> "snow was falling here when the act looked (" + skyAsRead.kind() + ", "
                    + skyAsRead.temperatureC() + "C), so the refusal is about the fire: " + bare.perception());
        assertTrue(!bare.perception().contains("no stream, no spring"),
            () -> "this is the sentence the player was given, and it is about the wrong thing entirely: " + bare.perception());

        // ── 2. SNOW, NO FIRE. Snow is there to melt and there is nothing to melt it over.
        stand(chronicle, chunk);
        ChronicleActionService.ActionResult cold = actions.resolve("melt snow for drinking water");
        assertEquals("FAILED", cold.outcome(), cold::perception);
        assertTrue(cold.perception().toLowerCase().contains("fire"),
            () -> "name the heat that is missing: " + cold.perception());

        // A hearth of our own, raised and lit before the weather matters, because both are resolved acts that
        // move the clock. Lit through FireService so this test owns the flame rather than rolling for it.
        Instant now = ticks.current().simulatedAt();
        for (int i = 0; i < 6; i++) items.createCarriedItem(chronicle, "field_stone", "Field stone", now, "TEST_SEED");
        ChronicleActionService.ActionResult pit = actions.resolve("build a fire pit");
        assertEquals("SUCCEEDED", pit.outcome(), pit::perception);
        now = ticks.current().simulatedAt();
        items.createCarriedItem(chronicle, "hearth_board", "Hearth board", now, "TEST_SEED");
        items.createCarriedItem(chronicle, "fire_spindle", "Fire spindle", now, "TEST_SEED");
        items.createCarriedItem(chronicle, "fire_bow", "Fire bow", now, "TEST_SEED");
        items.createCarriedItem(chronicle, "fire_socket", "Bearing block", now, "TEST_SEED");
        items.createCarriedItem(chronicle, "tinder_nest", "Tinder nest", now, "TEST_SEED");
        for (int i = 0; i < 12; i++) items.createCarriedItem(chronicle, "dry_branch", "Dry branch", now, "TEST_SEED");
        assertEquals(FireService.LightResult.LIT, fire.light(chronicle, chunk, now, true, "bow_drill"));

        // ── 3. SNOW AND FIRE, NOTHING TO MELT IT IN.
        ChronicleActionService.ActionResult handless = actions.resolve("melt snow for drinking water");
        assertEquals("FAILED", handless.outcome(), handless::perception);
        assertTrue(handless.perception().toLowerCase().contains("melt it in")
                || handless.perception().toLowerCase().contains("nothing to"),
            () -> "name the vessel that is missing: " + handless.perception());

        keepTheFireIn(chronicle, chunk);

        // ── 4. BESIDE THE FIRE, in a skin that cannot go on it. It melts, and melted snow is RAW water: the
        // treatment state has to survive the act, which is what the reporter asked for in so many words.
        items.createCarriedItem(chronicle, "waterskin", "Waterskin", ticks.current().simulatedAt(), "TEST_SEED");
        int rawBefore = inTheWorld("raw_water");
        ChronicleActionService.ActionResult beside = actions.resolve("melt clean snow beside the fire for drinking water");
        assertEquals("SUCCEEDED", beside.outcome(), beside::perception);
        assertTrue(inTheWorld("raw_water") > rawBefore,
            () -> "melting snow beside a fire must leave raw water behind: " + beside.perception());
        assertTrue(beside.perception().toLowerCase().contains("raw"),
            () -> "and must say that it is raw, rather than quietly promoting it: " + beside.perception());

        keepTheFireIn(chronicle, chunk);

        // ── 5. ON THE FLAME, in something that can take it: it melts and carries on to a boil, so what comes
        // off it is the same clean water BOIL_WATER makes.
        items.createCarriedItem(chronicle, "clay_pot", "Clay pot", ticks.current().simulatedAt(), "TEST_SEED");
        int cleanBefore = inTheWorld("clean_water");
        ChronicleActionService.ActionResult boiled = actions.resolve("melt snow in the clay pot for drinking water");
        assertEquals("SUCCEEDED", boiled.outcome(), boiled::perception);
        assertTrue(inTheWorld("clean_water") > cleanBefore,
            () -> "a pot on the flame boils what it melts: " + boiled.perception());

        // ── 6. AND A REAL DRINKING REQUEST IS STILL DRINKING. The purpose clause lost its hold on the act; it
        // must not have taken the act's own words with it.
        ChronicleActionService.ActionResult drink = actions.resolve("drink from my waterskin");
        assertTrue(!"MELT_SNOW".equals(drink.intent()),
            () -> "drinking is still drinking: " + drink.intent() + " / " + drink.perception());

        PersistentStateAuditor.AuditReport report = auditor.inspect();
        assertTrue(report.consistent(), () -> "melting snow must leave a consistent world: " + report.violations());
    }
}
