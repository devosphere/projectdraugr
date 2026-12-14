package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.ecology.WildlifeEncounterService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.skill.SkillPerformanceService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A practised angler (#1134 slice 2, V537): the same water, method, gear and bait, with only FISHING proficiency
 * changed. Through the real resolver, and over a fixed set of casts so the comparison is not luck. Skips without
 * Docker.
 */
@SpringBootTest
class APractisedAnglerIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    static final Instant MORNING = Instant.parse("2031-06-10T09:00:00Z");

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired WildlifeEncounterService wildlife;
    @Autowired PhysicalItemService items;
    @Autowired SkillPerformanceService performance;
    @Autowired JdbcTemplate jdbc;

    UUID me, water;

    @BeforeEach
    void anAnglerAtTheWater() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        water = jdbc.queryForObject("SELECT id FROM world_chunk WHERE biome='WETLAND' ORDER BY grid_y, grid_x LIMIT 1", UUID.class);
        jdbc.update("UPDATE world_object SET current_location_id=? WHERE id=?", water, me);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", me);
    }

    @AfterEach
    void putTheWaterBack() {
        jdbc.update("DELETE FROM fish_stock WHERE chunk_id=?", water);
    }

    @Test
    void aPractisedAnglerFishesAtBetterOddsWithTheSameMethodAndTheFailureIsLoggedToo() {
        ChronicleActionService.ActionResult novice = asA(0.0, "fish in the shallows");
        assertEquals("FISH", novice.intent(), novice.perception());
        ChronicleActionService.ActionResult expert = asA(0.9, "fish in the shallows");

        int noviceChance = chanceOf(novice), expertChance = chanceOf(expert);
        assertEquals("BARE_HAND", methodOf(novice));
        assertEquals("BARE_HAND", methodOf(expert), "the skill does not change the method used");
        assertTrue(expertChance > noviceChance, "better placement, the same hands: " + noviceChance + " -> " + expertChance);
        assertTrue(expertChance <= noviceChance + Math.ceil(0.25 * (100 - noviceChance)), "within the profile: " + expertChance);
        assertEquals(expertChance / 100.0, jdbc.queryForObject(
            "SELECT effective FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'", Double.class, expert.actionId()), 1e-4,
            "the receipt is the chance actually fished at, whether or not anything took");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Integer.class, novice.actionId()), "a novice's odds are the method's own");
    }

    @Test
    void theGearDecidesTheMethodAndTheSkillWorksItNeverToCertainty() {
        items.createCarriedItem(me, "fish_trap", "Fish trap", MORNING, "TEST_SEED");
        ChronicleActionService.ActionResult novice = asA(0.0, "fish in the shallows");
        ChronicleActionService.ActionResult expert = asA(0.9, "fish in the shallows");
        assertEquals("TRAP", methodOf(novice));
        assertEquals("TRAP", methodOf(expert));
        assertTrue(chanceOf(expert) > chanceOf(novice), "a trap set well: " + chanceOf(novice) + " -> " + chanceOf(expert));
        assertTrue(chanceOf(expert) <= 90, "never certain: " + chanceOf(expert));
    }

    @Test
    void overTheSameCastsThePractisedHandLandsMore() {
        Random rnd = new Random(1134);
        List<UUID> casts = new ArrayList<>();
        for (int i = 0; i < 150; i++) casts.add(new UUID(rnd.nextLong(), rnd.nextLong()));
        int novice = landed(casts, 0.0), expert = landed(casts, 0.9);
        assertTrue(expert > novice, "the same casts, a practised hand: novice " + novice + ", expert " + expert);
        assertTrue(expert < casts.size(), "and never every one");
    }

    // ---------------------------------------------------------------------------------------------------------

    private int landed(List<UUID> casts, double proficiency) {
        reset(proficiency);
        SkillPerformanceService.Effect angler = performance.wiredFor(me, "FISHING", SkillPerformanceService.Metric.SUCCESS).orElse(null);
        int caught = 0;
        for (UUID cast : casts) {
            jdbc.update("DELETE FROM fish_stock WHERE chunk_id=?", water);
            // The same operator the resolver hands in: the curve on the method's own odds, capped at 90.
            if ("SUCCEEDED".equals(wildlife.fish(me, water, cast, MORNING, "I fish in the shallows here.",
                    c -> angler == null ? c : Math.min(Math.max(c, 90), (int) Math.round(100 * angler.success(c / 100.0)))).outcome()))
                caught++;
        }
        return caught;
    }

    private ChronicleActionService.ActionResult asA(double proficiency, String sentence) {
        reset(proficiency);
        jdbc.update("DELETE FROM fish_stock WHERE chunk_id=?", water);
        return actions.resolve(sentence);
    }

    private void reset(double proficiency) {
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(MORNING));
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=? WHERE chronicle_id=?", Timestamp.from(MORNING), me);
        if (proficiency > 0)
            jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?, 'FISHING', ?)", me, (float) proficiency);
    }

    private int chanceOf(ChronicleActionService.ActionResult r) {
        return jdbc.queryForObject("SELECT resolved_chance FROM fishing_attempt WHERE action_id=?", Integer.class, r.actionId());
    }

    private String methodOf(ChronicleActionService.ActionResult r) {
        return jdbc.queryForObject("SELECT resolved_method FROM fishing_attempt WHERE action_id=?", String.class, r.actionId());
    }
}
