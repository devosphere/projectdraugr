package com.devosphere.draugr.persistence;

import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.ecology.WildlifeEncounterService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WHAT THE SNARE HELD IS SAID, AND THE BUTCHERING THAT FOLLOWS IS ANSWERED (#1155).
 *
 * <p>Chronicle 60: a snare holding a wolverine, "Empty the snare", and the reply named only lifting the animal out.
 * Its meat and pelt had gone into the pack already, so "butcher the wolverine" and "Butcher the carcass" each spent
 * ten minutes being told the ground had been searched. Held here, against the real service: emptying names every
 * thing that went into the pack, and a butchering afterwards says where the animal went. A toxic catch gives no
 * meat, as harvesting one already refused to. Skips without Docker.
 */
@SpringBootTest
class WhatTheSnareHeldIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired WildlifeEncounterService wildlife;
    @Autowired JdbcTemplate jdbc;

    private static final Instant NOON = Instant.parse("2031-06-10T12:00:00Z");

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        return s.id();
    }

    private UUID where(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /** A snare of mine standing here and holding {@code species}; the ground cleared of other sets and carcasses. */
    private void aSnareHolding(UUID chronicle, String species) {
        UUID chunk = where(chronicle);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL " +
            "WHERE current_location_id=? AND object_type IN ('TRAP','CARCASS')", chunk);
        jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL WHERE chunk_id=? AND NOT sprung", chunk);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP','SNARE',?)", id, chunk);
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_at,sprung,set_by,holding_species,held_since) " +
            "VALUES (?,?,'SNARE',?,FALSE,?,?,?)", id, chunk, Timestamp.from(NOON.minusSeconds(5 * 3600L)), chronicle,
            species, Timestamp.from(NOON.minusSeconds(3 * 3600L)));
    }

    /** What the Chronicle carries, by display name, lower-cased. */
    private Map<String, Integer> pack(UUID chronicle) {
        Map<String, Integer> m = new HashMap<>();
        jdbc.query("SELECT lower(d.display_name), count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
                "JOIN item_definition d ON d.item_key=i.item_key WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' " +
                "GROUP BY 1", rs -> { m.put(rs.getString(1), rs.getInt(2)); }, chronicle);
        return m;
    }

    private Map<String, Integer> gained(Map<String, Integer> before, Map<String, Integer> after) {
        Map<String, Integer> g = new HashMap<>();
        after.forEach((k, v) -> { int d = v - before.getOrDefault(k, 0); if (d > 0) g.put(k, d); });
        return g;
    }

    @Test
    void emptyingTheSnareSaysItWasDressedAndNamesWhatWentIntoThePack() {
        UUID me = awaken();
        UUID chunk = where(me);
        aSnareHolding(me, "wolverine");
        Map<String, Integer> before = pack(me);

        WildlifeEncounterService.EncounterResult r = wildlife.emptyTrap(me, chunk, NOON);
        assertEquals("SUCCEEDED", r.outcome(), r.narration());
        Map<String, Integer> got = gained(before, pack(me));
        assertEquals(1, got.getOrDefault("raw game meat", 0), () -> "the meat came away: " + got);
        assertTrue(r.narration().contains("dress it out"), () -> "the stage is said: " + r.narration());
        for (String thing : got.keySet())
            assertTrue(r.narration().contains(thing), () -> "everything that went into the pack is named, and '" + thing
                + "' was not: " + r.narration());
        assertTrue(r.narration().contains("no carcass left to butcher"), r.narration());

        // The player's next move, live. It is answered, not searched for.
        WildlifeEncounterService.HarvestResult butcher = wildlife.harvest(me, chunk, UUID.randomUUID(), NOON.plusSeconds(600));
        assertEquals("FAILED", butcher.outcome());
        assertFalse(butcher.narration().contains("search the ground"), butcher.narration());
        assertTrue(butcher.narration().contains("wolverine you took from your snare was dressed"), butcher.narration());
    }

    @Test
    void aToxicCatchGivesNoMeat() {
        UUID me = awaken();
        UUID chunk = where(me);
        aSnareHolding(me, "common_toad");
        Map<String, Integer> before = pack(me);

        WildlifeEncounterService.EncounterResult r = wildlife.emptyTrap(me, chunk, NOON);
        assertEquals("SUCCEEDED", r.outcome(), r.narration());
        Map<String, Integer> got = gained(before, pack(me));
        assertEquals(0, got.getOrDefault("raw game meat", 0), () -> "a toad's flesh is poison, not food: " + got);
        assertTrue(r.narration().contains("toxic"), r.narration());
    }

    @Test
    void withNoTrapAndNoCarcassTheButcheringSaysThereIsNothingToButcher() {
        UUID me = awaken();
        UUID chunk = where(me);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL " +
            "WHERE current_location_id=? AND object_type='CARCASS'", chunk);
        jdbc.update("UPDATE placed_trap SET checked_at = checked_at - INTERVAL '30 days' WHERE chunk_id=? AND set_by=?", chunk, me);
        WildlifeEncounterService.HarvestResult r = wildlife.harvest(me, chunk, UUID.randomUUID(), NOON);
        assertEquals("FAILED", r.outcome());
        assertEquals("There is no carcass here to butcher.", r.narration());
    }
}
