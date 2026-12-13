package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.simulation.SimulationTickService;
import com.devosphere.draugr.skill.SkillProgressionService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE WEAPON YOU NAMED IS THE WEAPON YOU FIGHT WITH (#1128).
 *
 * <p>Chronicle 60 carried a Primitive spear with a Stone knife in the right hand, and was told nothing when
 * {@code Hunt a weasel with my stone spear} and {@code Hunt an opossum with my stone spear} were both fought
 * with the knife and both credited KNIFE_COMBAT. The encounter counts EQUIPPED hand weapons only, so the fight
 * genuinely was the knife's. The fault was that nothing read the named weapon, and that the naming reader could
 * not have matched "stone spear" to a Primitive spear even if something had.
 *
 * <p>Every case the ticket lists is held here, through {@code resolve()} with the reporter's own sentences:
 * the explicit request with the knife in hand, the implicit choice, a weapon they do not have, the spear
 * already in hand, and both of its names.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class TheWeaponYouNamedIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PhysicalItemService items;
    @Autowired SkillProgressionService skills;
    @Autowired SimulationTickService ticks;
    @Autowired JdbcTemplate jdbc;

    private Timestamp clockWas;

    @BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        // Midday in June, so a diurnal quarry is abroad and the test is not about the hour.
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
    }

    /** The Chronicle this test awakened, whose life it ends on the way out. */
    private UUID hunter;

    /**
     * EACH TEST OWNS ITS HUNTER. {@code awaken()} returns the Chronicle already living if there is one, so without
     * this every method shared one body and the spears and knives each one created piled up in a single pack.
     * The first local run failed exactly so: the hunt took up the spear an earlier method had made, and the
     * assertion about this method's spear read an empty hand. The life is ended the way the game ends one
     * (as ALongLifeBesideAPeopleIntegrationTest does): nothing stays worn, and what was carried is laid down.
     */
    @AfterEach
    void endTheLifeAndPutTheClockBack() {
        if (hunter != null) {
            UUID ground = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, hunter);
            jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", hunter);
            jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? " +
                "WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", ground, hunter);
            jdbc.update("UPDATE chronicle SET life_state='DEAD', died_at=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
                "death_cause='Test: a life ended' WHERE id=? AND life_state='LIVING'", hunter);
            hunter = null;
        }
        if (clockWas != null) jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
    }

    /** A rested Chronicle on ground of its own with a herd of a plain herbivore that is out at midday. */
    private String[] aHunterOnGroundWithQuarry() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        UUID me = summary.id();
        hunter = me;
        assertEquals(0, (int) jdbc.queryForObject("SELECT COUNT(*) FROM world_object WHERE current_owner_id=? " +
            "AND id IN (SELECT object_id FROM item_instance WHERE item_key IN ('primitive_spear','stone_knife'))", Integer.class, me),
            "a fresh hunter carries no spear or knife this test did not give them");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, injury_severity=0, illness_severity=0, " +
            "blood_loss_ml=0, energy_level=100 WHERE chronicle_id=?", me);
        jdbc.update("UPDATE chronicle_carry_capacity SET sustained_mass_grams=100000000, " +
            "direct_bulk_ml=100000000, maximum_single_lift_grams=100000000 WHERE chronicle_id=?", me);

        String quarry = jdbc.query(
            "SELECT species_key FROM wildlife_species WHERE ecological_role='HERBIVORE' AND kingdom_class <> 'MONSTRUM' " +
            "  AND movement_class <> 'AQUATIC' AND wildlife_abroad(species_key) ORDER BY species_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null);
        Assumptions.assumeTrue(quarry != null, "this catalogue needs a plain herbivore abroad at midday");
        UUID chunk = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, me);
        UUID world = jdbc.queryForObject("SELECT world_id FROM world_chunk WHERE id=?", UUID.class, chunk);
        Timestamp now = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", Timestamp.class);
        UUID site = UUID.randomUUID(), pop = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id,lifecycle_state) " +
            "VALUES (?,'ECOLOGY_SITE',?,?,'ACTIVE')", site, quarry.replace('_', ' ') + " ground", chunk);
        jdbc.update("INSERT INTO ecology_site (id,world_id,chunk_id,site_category,site_kind,baseline_abundance) " +
            "VALUES (?,?,?,'WILDLIFE',?,400)", site, world, chunk, quarry.replace('_', ' ') + " ground");
        jdbc.update("INSERT INTO wildlife_population (id,site_id,species_key,ecological_role,activity_cycle," +
            "population_count,carrying_capacity,behavior_state,last_simulated_at) " +
            "SELECT ?,?,?,ws.ecological_role,ws.activity_cycle,12,24,'FORAGING',? FROM wildlife_species ws " +
            "WHERE ws.species_key=?", pop, site, quarry, now, quarry);
        String spoken = quarry.replace('_', ' ');
        int cut = spoken.lastIndexOf(' ');
        return new String[]{me.toString(), cut > 0 ? spoken.substring(cut + 1) : spoken};
    }

    private UUID carried(UUID chronicle, String key, String name) {
        return items.createCarriedItem(chronicle, key, name, ticks.current().simulatedAt(), "TEST_SEED");
    }

    /** Where in the hands a thing is, or null when it is not in a hand. */
    private String heldAt(UUID item) {
        return jdbc.query("SELECT body_position FROM equipment_attachment WHERE item_id=? " +
                "AND body_position IN ('HAND_LEFT','HAND_RIGHT')", rs -> rs.next() ? rs.getString(1) : null, item);
    }

    private String practisedOn(UUID action) {
        return jdbc.query("SELECT skill_key FROM chronicle_skill_practice_event WHERE action_id=?",
            rs -> rs.next() ? rs.getString(1) : null, action);
    }

    /** The reporter's case: knife in the right hand, spear in the pack, spear named by what it is made of. */
    @Test
    void namingTheCarriedSpearPutsItInTheHandsAndTheFightIsTheSpears() {
        String[] ground = aHunterOnGroundWithQuarry();
        UUID me = UUID.fromString(ground[0]);
        UUID knife = carried(me, "stone_knife", "Stone knife");
        UUID spear = carried(me, "primitive_spear", "Primitive spear");
        items.equip(knife, "HAND_RIGHT", "ATTACHED");
        assertEquals("KNIFE_COMBAT", skills.weaponInHand(me), "the starting state of Chronicle 60");

        ChronicleActionService.ActionResult hunt = actions.resolve("Hunt a " + ground[1] + " with my stone spear");

        assertEquals("CONFRONT_WILDLIFE", hunt.intent(), hunt::perception);
        assertEquals("HAND_RIGHT", heldAt(spear), "the named spear is in the hand the fight reads: " + hunt.perception());
        assertNull(heldAt(knife), "and the knife is not: a two-handed spear leaves no hand for it");
        assertEquals("SPEAR_COMBAT", skills.weaponInHand(me), "so the practice reader names the spear");
        assertTrue(hunt.perception().startsWith("You put away the Stone knife and take up the Primitive spear in both hands."),
            "the player is told the weapon changed hands, in the act that changed it: " + hunt.perception());
        String practised = practisedOn(hunt.actionId());
        if ("SUCCEEDED".equals(hunt.outcome()))
            assertEquals("SPEAR_COMBAT", practised, "a hunt fought with the spear trains the spear");
        else
            assertNull(practised, "a failed hunt trains nothing, and above all not the knife: " + hunt.perception());
        assertFalse("KNIFE_COMBAT".equals(practised), "the defect itself: " + hunt.perception());
    }

    /** No weapon named: the hand decides, exactly as before. The spear stays in the pack. */
    @Test
    void anUnnamedWeaponLeavesTheHandsAsTheyWere() {
        String[] ground = aHunterOnGroundWithQuarry();
        UUID me = UUID.fromString(ground[0]);
        UUID knife = carried(me, "stone_knife", "Stone knife");
        UUID spear = carried(me, "primitive_spear", "Primitive spear");
        items.equip(knife, "HAND_RIGHT", "ATTACHED");

        ChronicleActionService.ActionResult hunt = actions.resolve("Hunt a " + ground[1]);

        assertEquals("CONFRONT_WILDLIFE", hunt.intent(), hunt::perception);
        assertEquals("HAND_RIGHT", heldAt(knife), "nothing was asked of the hands, so nothing changed in them");
        assertNull(heldAt(spear));
        assertFalse(hunt.perception().startsWith("You put away") || hunt.perception().startsWith("You take up"),
            hunt.perception());
        if ("SUCCEEDED".equals(hunt.outcome()))
            assertEquals("KNIFE_COMBAT", practisedOn(hunt.actionId()), "the knife fought, and the knife learned");
    }

    /**
     * A weapon they do not have: refused before the hunt's time is spent, nothing substituted, and told what is
     * in the pack. "bronze spear" must not reach the Primitive spear: the stone name is the truth of that spear,
     * not a licence for any material.
     */
    @Test
    void aWeaponTheyHaveNotGotIsRefusedAndCostsAMomentNotAHunt() {
        String[] ground = aHunterOnGroundWithQuarry();
        UUID me = UUID.fromString(ground[0]);
        UUID knife = carried(me, "stone_knife", "Stone knife");
        UUID spear = carried(me, "primitive_spear", "Primitive spear");
        items.equip(knife, "HAND_RIGHT", "ATTACHED");

        ChronicleActionService.ActionResult hunt = actions.resolve("Hunt a " + ground[1] + " with my bronze spear");

        assertEquals("FAILED", hunt.outcome(), hunt::perception);
        assertEquals("You feel through your pack for a bronze spear, and there is no such thing."
            + " The only spear you carry is a Primitive spear.", hunt.perception());
        assertEquals(1, hunt.durationMinutes(), "a refusal costs a moment of searching the pack, not the hunt");
        assertEquals("HAND_RIGHT", heldAt(knife), "nothing substituted, nothing taken up");
        assertNull(heldAt(spear));
        assertNull(practisedOn(hunt.actionId()), "a hunt never fought teaches nothing");
        // No encounter happened at all. Asked of the encounter's own per-action record rather than of the herd's
        // size: every action runs the world's tick, and the first local run saw the herds on this ground move by
        // five head in the refusal's one minute for reasons that had nothing to do with it.
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT COUNT(*) FROM chronicle_wildlife_event WHERE source_action_id=?", Integer.class, hunt.actionId()),
            "and no animal was closed with");
    }

    /** The positive control from the ticket: spear already in hand, named by its catalogue name. Nothing to say. */
    @Test
    void theSpearAlreadyInHandIsSimplyUsed() {
        String[] ground = aHunterOnGroundWithQuarry();
        UUID me = UUID.fromString(ground[0]);
        UUID spear = carried(me, "primitive_spear", "Primitive spear");
        items.equip(spear, "HAND_RIGHT", "ATTACHED");

        ChronicleActionService.ActionResult hunt = actions.resolve("hunt the " + ground[1] + " with the primitive spear");

        assertEquals("CONFRONT_WILDLIFE", hunt.intent(), hunt::perception);
        assertEquals("HAND_RIGHT", heldAt(spear));
        assertFalse(hunt.perception().startsWith("You put away") || hunt.perception().startsWith("You take up")
            || hunt.perception().startsWith("You keep"), "nothing in the hands changed: " + hunt.perception());
        if ("SUCCEEDED".equals(hunt.outcome()))
            assertEquals("SPEAR_COMBAT", practisedOn(hunt.actionId()));
    }

    /**
     * Both names, and the reader every other act uses. "equip my stone spear" went through the same reader and
     * was refused the same way; V520's names reach it through alsoCalledFor.
     */
    @Test
    void theStoneSpearIsTheSameSpearToEveryActThatNamesIt() {
        String[] ground = aHunterOnGroundWithQuarry();
        UUID me = UUID.fromString(ground[0]);
        UUID spear = carried(me, "primitive_spear", "Primitive spear");

        assertTrue(items.alsoCalledFor(List.of("primitive_spear")).getOrDefault("primitive_spear", List.of())
            .contains("stone spear"), "V520 records what the spear's point is made of");

        ChronicleActionService.ActionResult took = actions.resolve("equip my stone spear");
        assertEquals("SUCCEEDED", took.outcome(), took::perception);
        assertEquals("HAND_RIGHT", heldAt(spear), took.perception());
    }
}
