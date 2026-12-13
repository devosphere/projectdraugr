package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A practised eye finds more of what is there, and nothing that is not (#1133 slice 2, V532). Through the real
 * resolver and the persisted pack and ground: the same body, ground, stock, hour and sentence, with only
 * proficiency changed. Skips without Docker.
 */
@SpringBootTest
class APractisedEyeFindsMoreIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    static final Timestamp MORNING = Timestamp.from(Instant.parse("2031-06-10T09:00:00Z"));

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    UUID me, here;
    String biomeBefore;

    @BeforeEach
    void aChronicleInAWood() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        biomeBefore = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, here);
        jdbc.update("UPDATE world_chunk SET biome='TEMPERATE_FOREST' WHERE id=?", here);
    }

    @AfterEach
    void putTheGroundBack() {
        if (biomeBefore != null) jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", biomeBefore, here);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
    }

    @Test
    void aPractisedForagerBringsBackMoreFromTheSameGround() {
        int rounds = 16;
        int novice = 0, expert = 0;
        for (int i = 0; i < rounds; i++) novice += gathered(0.0, "gather some dry branches", 50);
        for (int i = 0; i < rounds; i++) expert += gathered(0.9, "gather some dry branches", 50);
        assertTrue(expert > novice, "practice finds more of what the ground holds: novice " + novice + ", expert " + expert);
        // Bounded: at mastery a quarter of an ordinary find of two -- never more than one extra branch a gathering.
        assertTrue(expert <= novice + rounds, "but never more than the profile allows: " + expert + " vs " + novice);
    }

    @Test
    void skillNeverFindsWhatTheGroundDoesNotHold() {
        assertEquals(2, gathered(0.9, "gather some dry branches", 2), "two on the ground, two found");
        assertEquals(0, stock(), "and the ground is bare: the extra was sought, not made");
        assertEquals(0, gathered(0.9, "gather some dry branches", 0), "a bare ground gives nothing, however keen the eye");
    }

    @Test
    void anAmountThePlayerStatedIsTheAmountTaken() {
        for (int i = 0; i < 6; i++)
            assertEquals(2, gathered(0.9, "gather 2 dry branches", 50), "two asked for is two, whatever the eye finds");
    }

    @Test
    void theFindIsOnTheRecordAndANoviceLeavesNone() {
        ChronicleActionService.ActionResult expert = gather(0.9, "gather some dry branches", 50);
        double expected = jdbc.queryForObject("SELECT effective FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Double.class, expert.actionId());
        assertTrue(expected > 0 && expected <= 0.25 * 2 + 1e-9, "the extra sought, within the profile: " + expected);
        ChronicleActionService.ActionResult novice = gather(0.0, "gather some dry branches", 50);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Integer.class, novice.actionId()));
    }

    // ---------------------------------------------------------------------------------------------------------

    private int gathered(double proficiency, String sentence, int onTheGround) {
        ChronicleActionService.ActionResult r = gather(proficiency, sentence, onTheGround);
        assertEquals("GATHER_BRANCHES", r.intent(), r.perception());
        return carried();
    }

    private ChronicleActionService.ActionResult gather(double proficiency, String sentence, int onTheGround) {
        // The test owns everything but proficiency: the hour, the body, the pack and the stock on the ground.
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", MORNING);
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=? WHERE chronicle_id=?", MORNING, me);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', current_owner_id=NULL WHERE current_owner_id=? "
            + "AND id IN (SELECT object_id FROM item_instance WHERE item_key='dry_branch')", me);
        jdbc.update("DELETE FROM world_chunk_resource WHERE chunk_id=? AND resource_key='dry_branch'", here);
        jdbc.update("INSERT INTO world_chunk_resource (chunk_id, resource_key, available_units, capacity_units, last_regenerated_at) "
            + "VALUES (?, 'dry_branch', ?, 60, ?)", here, onTheGround, MORNING);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        if (proficiency > 0)
            jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?, 'FORAGING', ?)",
                me, (float) proficiency);
        return actions.resolve(sentence);
    }

    private int carried() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
            + "WHERE w.current_owner_id=? AND w.lifecycle_state<>'DESTROYED' AND i.item_key='dry_branch'", Integer.class, me);
    }

    private int stock() {
        return jdbc.queryForObject("SELECT available_units FROM world_chunk_resource WHERE chunk_id=? AND resource_key='dry_branch'",
            Integer.class, here);
    }
}
