package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.ecology.TrapDraw;
import com.devosphere.draugr.ecology.WildlifeEncounterService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A well-placed set (#1134 slice 3, V538), through the real resolver and the real check: the trapper's HUNTING
 * is kept on the set when it goes in, and the check reads it from there. Skips without Docker.
 */
@SpringBootTest
class AWellPlacedSetIntegrationTest {

    @BeforeAll static void startDatabase() { DraugrDatabase.start(); }
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry r) { DraugrDatabase.register(r); }

    static final Instant MORNING = Instant.parse("2031-06-10T09:00:00Z");
    static final long HOURS = 6;
    static final double PLACED = 0.25;

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired WildlifeEncounterService wildlife;
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    UUID me, here;

    @BeforeEach
    void aTrapperOnTheGround() {
        if (worldGenesis.current() == null) { worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault()); ecology.seed(); }
        me = chronicles.awaken().id();
        here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        clearTheGround();
    }

    @Test
    void theTrappersHandIsKeptOnTheSetAndOnTheRecord() {
        ChronicleActionService.ActionResult novice = setAs(0.0);
        assertEquals(0.0, placementOfTheSetHere(), 1e-9, "a novice's set is placed as the run allows");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Integer.class, novice.actionId()));

        clearTheGround();
        ChronicleActionService.ActionResult expert = setAs(0.9);
        double placed = placementOfTheSetHere();
        assertTrue(placed > 0 && placed <= 0.25 + 1e-6, "the setter's share, within the profile: " + placed);
        assertEquals(placed, jdbc.queryForObject("SELECT effective FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Double.class, expert.actionId()), 1e-4);
    }

    @Test
    void theCheckReadsTheSettersHandNotTheLookers() {
        int standing = WildlifeEncounterService.chanceOfACatch(HOURS, 0);
        int placed = WildlifeEncounterService.placedWell(standing, PLACED, false);
        // A set the draw leaves empty at the standing chance but takes at the well-placed one: the only
        // difference between the two looks below is what is written on the set.
        UUID same = null;
        for (int i = 0; same == null && i < 10_000; i++) {
            UUID id = UUID.nameUUIDFromBytes(("placed-" + i).getBytes());
            if (!TrapDraw.hasCaught(id.toString(), HOURS, standing) && TrapDraw.hasCaught(id.toString(), HOURS, placed)) same = id;
        }
        assertNotNull(same, "the draw has such a set");
        UUID other = null;
        for (int i = 0; other == null && i < 10_000; i++) {
            UUID id = UUID.nameUUIDFromBytes(("plain-" + i).getBytes());
            if (!TrapDraw.hasCaught(id.toString(), HOURS, standing) && TrapDraw.hasCaught(id.toString(), HOURS, placed)) other = id;
        }

        aSet(same, PLACED);
        practise(0.0); // whoever looks is a novice: it is the setter's hand that counts
        wildlife.checkTrap(me, here, UUID.randomUUID(), MORNING);
        assertNotNull(holding(same), "a well-placed set has taken what a poorly placed one would have missed");

        clearTheGround();
        aSet(other, 0.0);
        practise(0.9); // and a master looking at a novice's set does not improve it
        wildlife.checkTrap(me, here, UUID.randomUUID(), MORNING);
        assertNull(holding(other), "the same draw on a novice's set stays empty, whoever looks");
    }

    @Test
    void aSnareAcrossARunTakesAtBetterOddsInPractisedHands() {
        ChronicleActionService.ActionResult r = snareAs(0.9);
        assertEquals("SNARE", r.intent(), r.perception());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Integer.class, r.actionId()), "the snarer's hand is on the record: " + r.perception());
        double baseline = jdbc.queryForObject("SELECT baseline FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Double.class, r.actionId());
        double effective = jdbc.queryForObject("SELECT effective FROM skill_performance_receipt WHERE action_id=? AND metric='SUCCESS'",
            Double.class, r.actionId());
        assertEquals(0.45, baseline, 1e-9, "a snare takes 45 in a hundred");
        assertTrue(effective > baseline && effective <= 0.85, "a practised snarer's, never certain: " + effective);
    }

    // ---------------------------------------------------------------------------------------------------------

    private ChronicleActionService.ActionResult setAs(double proficiency) {
        practise(proficiency);
        give("plant_fiber", 2);
        ChronicleActionService.ActionResult r = actions.resolve("set a snare");
        assertEquals("SET_TRAP", r.intent(), r.perception());
        assertEquals("SUCCEEDED", r.outcome(), r.perception());
        return r;
    }

    private ChronicleActionService.ActionResult snareAs(double proficiency) {
        practise(proficiency);
        give("plant_fiber", 2);
        return actions.resolve("snare a rabbit");
    }

    private void practise(double proficiency) {
        jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", Timestamp.from(MORNING));
        jdbc.update("UPDATE chronicle_physiology SET energy_level=100, last_metabolic_update=? WHERE chronicle_id=?", Timestamp.from(MORNING), me);
        jdbc.update("DELETE FROM chronicle_skill_practice WHERE chronicle_id=?", me);
        jdbc.update("DELETE FROM chronicle_capability_adaptation WHERE chronicle_id=?", me);
        jdbc.update("INSERT INTO chronicle_capability_adaptation (chronicle_id) VALUES (?)", me);
        if (proficiency > 0)
            jdbc.update("INSERT INTO chronicle_skill_practice (chronicle_id, skill_key, proficiency) VALUES (?, 'HUNTING', ?)", me, (float) proficiency);
    }

    private void give(String key, int n) {
        for (int i = 0; i < n; i++) items.createCarriedItem(me, key, key, MORNING, "TEST_SEED");
    }

    private void aSet(UUID id, double placement) {
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','Snare',?)", id, here);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by,placement_share) VALUES (?,?,'SNARE',?,FALSE,?,?)",
            id, here, Timestamp.from(MORNING.minusSeconds(HOURS * 3600L)), me, placement);
    }

    private void clearTheGround() {
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), destroyed_location_id=current_location_id, "
            + "destroyed_cause='TEST_TEARDOWN', current_location_id=NULL WHERE current_location_id=? AND object_type='TRAP'", here);
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", here);
    }

    private double placementOfTheSetHere() {
        return jdbc.queryForObject("SELECT placement_share FROM placed_trap WHERE chunk_id=? AND NOT sprung ORDER BY set_at DESC LIMIT 1",
            Double.class, here);
    }

    private String holding(UUID trap) {
        return jdbc.queryForObject("SELECT holding_species FROM placed_trap WHERE object_id=?", String.class, trap);
    }
}
