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
 * A well-sown stand comes up fuller (#1133 slice 5, V535), through the real resolver: sow with only the sower's
 * FARMING proficiency changed, then reap promptly as a novice, so the only difference at the harvest is the hand
 * that put the seed in. Skips without Docker.
 */
@SpringBootTest
class AWellSownStandIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    static final Instant MORNING = Instant.parse("2031-06-10T09:00:00Z");

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;

    UUID me, here;
    String biomeBefore;

    @BeforeEach
    void aChronicleOnOpenGround() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        biomeBefore = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, here);
        jdbc.update("UPDATE world_chunk SET biome='GRASSLAND' WHERE id=?", here);
    }

    @AfterEach
    void putTheGroundBack() {
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id=? AND harvested=false", here);
        if (biomeBefore != null) jdbc.update("UPDATE world_chunk SET biome=? WHERE id=?", biomeBefore, here);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
    }

    @Test
    void aPractisedSowerRaisesAFullerStandFromTheSameSeedAndGround() {
        int rounds = 8, novice = 0, expert = 0;
        for (int i = 0; i < rounds; i++) {
            novice += sownAndReaped(0.0);
            expert += sownAndReaped(0.9);
        }
        assertTrue(expert > novice, "a well-sown stand comes up fuller: novice " + novice + ", expert " + expert);
        assertTrue(expert <= novice + rounds, "but by no more than the profile allows (0.20 of a stand of four): "
            + expert + " vs " + novice);
    }

    @Test
    void theSowersShareIsKeptOnTheStandAndOnTheRecord() {
        ChronicleActionService.ActionResult sown = sow(0.9);
        double share = jdbc.queryForObject("SELECT established_share FROM crop_stand WHERE chunk_id=? AND harvested=false", Double.class, here);
        assertTrue(share > 0 && share <= 0.20 + 1e-6, "the sower's hand, within the profile: " + share);
        assertEquals(share, jdbc.queryForObject("SELECT effective FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Double.class, sown.actionId()), 1e-4, "the receipt keeps four places");
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id=? AND harvested=false", here);
        sow(0.0);
        assertEquals(0.0, jdbc.queryForObject("SELECT established_share FROM crop_stand WHERE chunk_id=? AND harvested=false", Double.class, here), 1e-9,
            "a novice's stand comes up as the ground and season make it");
    }

    // ---------------------------------------------------------------------------------------------------------

    private int sownAndReaped(double sowerProficiency) {
        sow(sowerProficiency);
        // Ripe now, reaped in time, by hands that keep nothing a late stand would lose: only the sowing differs.
        jdbc.update("UPDATE crop_stand SET sown_at=?::timestamptz - make_interval(days => maturity_days + 1) WHERE chunk_id=? AND harvested=false",
            Timestamp.from(MORNING), here);
        body(0.0);
        ChronicleActionService.ActionResult reaped = actions.resolve("harvest the crop");
        assertEquals("SUCCEEDED", reaped.outcome(), reaped.perception());
        return heads();
    }

    private ChronicleActionService.ActionResult sow(double proficiency) {
        body(proficiency);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', current_owner_id=NULL WHERE current_owner_id=? "
            + "AND id IN (SELECT object_id FROM item_instance WHERE item_key IN ('wild_grain','wild_grain_head'))", me);
        jdbc.update("DELETE FROM crop_stand WHERE chunk_id=? AND harvested=false", here);
        jdbc.update("DELETE FROM field_soil WHERE chunk_id=?", here);
        jdbc.update("DELETE FROM tilled_ground WHERE chunk_id=?", here);
        UUID seed = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id, object_type, display_name, current_owner_id) VALUES (?, 'ITEM', 'Wild grain', ?)", seed, me);
        jdbc.update("INSERT INTO item_instance (object_id, item_key, condition_state) VALUES (?, 'wild_grain', 'SOUND')", seed);
        ChronicleActionService.ActionResult r = actions.resolve("sow the grain");
        assertEquals("SOW", r.intent(), r.perception());
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        return r;
    }

    private void body(double farming) {
        // The test owns the hour, the body and the skill.
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(MORNING));
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=? WHERE chronicle_id=?", Timestamp.from(MORNING), me);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        if (farming > 0)
            jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?, 'FARMING', ?)", me, (float) farming);
    }

    private int heads() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id "
            + "WHERE w.current_owner_id=? AND w.lifecycle_state<>'DESTROYED' AND i.item_key='wild_grain_head'", Integer.class, me);
    }
}
