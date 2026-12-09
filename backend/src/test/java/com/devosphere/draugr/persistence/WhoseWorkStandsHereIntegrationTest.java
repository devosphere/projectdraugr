package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.audit.PersistentStateAuditor;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1013 — WHOSE WORK STANDS HERE.
 *
 * <p>Chronicle 57 walked out of its grassland spawn, arrived in the highland, said "look around", and was told:
 * <i>"Your own work stands here: a stone-walled fire pit and a debris hut."</i> It had built nothing. The camp
 * was a dead predecessor's, found in place, with that predecessor's bearing block and fire bow still lying on
 * the ground beside it. The same sentence greeted it at two more inherited camps.
 *
 * <p>The world persisting past a death is the design and the player confirmed they want it. Being congratulated
 * on a stranger's hut is not persistence; it is the game asserting something it never checked. The builder was
 * recoverable the whole time — {@code construction_project.created_from_action_id} leads to the action and the
 * action to the Chronicle who took it — and not one reader of that table asked for it.
 *
 * <p>Three readers made the claim: the look-around's {@code standingHere}, the camp stocktake, and the marker
 * sentence, which counted {@code location_marker} by chunk although the table has carried
 * {@code created_by_chronicle_id} as NOT NULL since it existed.
 *
 * <p>THE LINE THIS DRAWS. Prose about ownership must ask who; mechanics about findability must not. A post cut
 * by a predecessor stands in the ground and guides the current Chronicle home exactly as well as its own, so
 * the four readers that ask "can I get back to this place" still ignore the builder, deliberately. Only the
 * sentences that say <i>yours</i> were wrong. Skips without Docker.
 */
@SpringBootTest
class WhoseWorkStandsHereIntegrationTest {

    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @BeforeAll
    static void startDatabase() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required for this integration test");
        System.setProperty("java.awt.headless", "true");
        postgres.start();
    }

    @AfterAll
    static void stopDatabase() { if (postgres.isRunning()) postgres.stop(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    /**
     * June midday, pinned and put back.
     *
     * <p>{@code last_structural_update} defaults to the WALL clock while decay measures against the SIMULATED
     * one, so an unstamped fixture arrives years old and is worn to nothing before it is looked at. Everything
     * raised here is stamped from {@code simulation_clock} for that reason, and the pin keeps the stamp and the
     * reading in the same season.
     */
    private java.sql.Timestamp clockWas;

    @org.junit.jupiter.api.BeforeEach
    void pinTheClock() {
        clockWas = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", java.sql.Timestamp.class);
        jdbc.update("UPDATE simulation_clock SET simulated_at = TIMESTAMPTZ '2031-06-10T12:00:00Z' WHERE id=1");
    }

    @org.junit.jupiter.api.AfterEach
    void unpinTheClock() {
        if (clockWas != null) jdbc.update("UPDATE simulation_clock SET simulated_at=? WHERE id=1", clockWas);
    }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired PersistentStateAuditor auditor;
    @Autowired com.devosphere.draugr.item.PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private UUID where(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /** The ground this class works on must start bare, or a neighbour's fixture answers its questions. */
    private void clearGround(UUID chronicle) {
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', " +
            "current_location_id=NULL, current_owner_id=NULL " +
            "WHERE current_location_id=? AND object_type='CONSTRUCTION'", where(chronicle));
        jdbc.update("DELETE FROM location_marker WHERE chunk_id=?", where(chronicle));
    }

    /**
     * A PREDECESSOR: a Chronicle that lived here and is gone. All the provenance trail needs is an id with a
     * {@code chronicle} row behind it.
     *
     * <p>NOT {@code chronicles.awaken()}. That method rejoins the Chronicle already living rather than making a
     * second one — correctly, since two living Chronicles is an Auditor violation — so asking it for a
     * predecessor hands back the very body under test, and the next line would mark the subject of the test
     * dead. The fixture builds the row instead.
     *
     * <p>Three constraints shape how: {@code chronicle.id} is a foreign key onto {@code world_object}, so the
     * predecessor needs a body; {@code life_state='DEAD'} is only legal with a {@code died_at}; and an ACTIVE
     * object must have a location or an owner, which a dead body has neither of. So the body goes in DESTROYED,
     * recording where and why it ended, which is this project's oldest rule about objects and is what keeps the
     * ~300 integration tests that assert {@code auditor.consistent()} from failing in files nobody touched.
     */
    private UUID aPredecessor(UUID at) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,lifecycle_state,destroyed_at,destroyed_location_id,destroyed_cause) " +
            "VALUES (?,'CHRONICLE','A Chronicle that came before','DESTROYED',now(),?,'TEST_PREDECESSOR')", id, where(at));
        jdbc.update("INSERT INTO chronicle (id,world_id,sequence_number,life_state,arrived_at,died_at) " +
            "SELECT ?, (SELECT world_id FROM world_genesis), (SELECT COALESCE(MAX(sequence_number),0)+1 FROM chronicle), " +
            "       'DEAD', simulated_at, simulated_at FROM simulation_clock WHERE id=1", id);
        return id;
    }

    /** An action by this Chronicle, which is what a structure's provenance actually points at. */
    private UUID actionBy(UUID chronicle, String text) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO chronicle_action (id,chronicle_id,submitted_at,resolved_at,action_text,intent_type,outcome,duration_minutes) " +
            "SELECT ?,?,simulated_at,simulated_at,?,'BUILD_SHELTER','SUCCEEDED',60 FROM simulation_clock WHERE id=1",
            id, chronicle, text);
        return id;
    }

    /** Raise a structure on {@code at}'s ground, built by {@code builder}, stamped from the simulated clock. */
    private void raiseFor(UUID builder, UUID at, String kind, String name, String state, int progress, int integrity) {
        UUID id = UUID.randomUUID();
        UUID action = actionBy(builder, "raise a " + kind.toLowerCase(Locale.ROOT));
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION',?,?)", id, name, where(at));
        if ("COMPLETED".equals(state))
            jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,integrity_percent,completed_at,last_structural_update,created_from_action_id,built_by) " +
                "SELECT ?,?,?,?,?,simulated_at,simulated_at,?,? FROM simulation_clock WHERE id=1", id, kind, state, progress, integrity, action, builder);
        else
            jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,integrity_percent,last_structural_update,created_from_action_id,built_by) " +
                "SELECT ?,?,?,?,?,simulated_at,?,? FROM simulation_clock WHERE id=1", id, kind, state, progress, integrity, action, builder);
    }

    private void markerBy(UUID builder, UUID at) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'MARKER','Cairn',?)", id, where(at));
        jdbc.update("INSERT INTO location_marker (object_id,chunk_id,marker_kind,description,created_by_chronicle_id,created_at) " +
            "SELECT ?,?,'CAIRN','A heap of stones',?,simulated_at FROM simulation_clock WHERE id=1", id, where(at), builder);
    }

    /**
     * THE SENTENCE FROM THE REPORT. A camp raised by a predecessor, discovered by the Chronicle that is alive.
     */
    @Test
    void anInheritedCampIsNotCreditedToTheChronicleThatFoundIt() {
        UUID chronicle = awaken();
        clearGround(chronicle);
        UUID dead = aPredecessor(chronicle);

        raiseFor(dead, chronicle, "DEBRIS_HUT", "Debris hut", "COMPLETED", 100, 100);
        raiseFor(dead, chronicle, "STONE_FIRE_PIT", "Stone-walled fire pit", "COMPLETED", 100, 100);

        ChronicleActionService.ActionResult found = actions.resolve("look around");
        assertEquals("SUCCEEDED", found.outcome());
        assertFalse(found.perception().contains("Your own work stands here"),
            () -> "it built none of this: " + found.perception());
        assertTrue(found.perception().contains("left by an earlier Chronicle"),
            () -> "and the sentence says so plainly: " + found.perception());

        String said = found.perception().toLowerCase(Locale.ROOT);
        assertTrue(said.contains("debris hut"), () -> "the structures persist and are still named: " + found.perception());
        assertTrue(said.contains("stone-walled fire pit"), () -> "both of them: " + found.perception());

        assertTrue(auditor.inspect().consistent(), () -> "the world stays consistent: " + auditor.inspect().violations());
    }

    /** Its own work is still its own, which is the half a fix like this is most likely to break. */
    @Test
    void itsOwnWorkIsStillItsOwn() {
        UUID chronicle = awaken();
        clearGround(chronicle);

        raiseFor(chronicle, chronicle, "DEBRIS_HUT", "Debris hut", "COMPLETED", 100, 100);

        ChronicleActionService.ActionResult mine = actions.resolve("look around");
        assertEquals("SUCCEEDED", mine.outcome());
        assertTrue(mine.perception().contains("Your own work stands here"),
            () -> "it raised this one: " + mine.perception());
        assertFalse(mine.perception().contains("left by an earlier Chronicle"),
            () -> "so nothing disowns it: " + mine.perception());
    }

    /**
     * THE MIXED CAMP, which the ticket asks for by name: the Chronicle built beside what it inherited. Both
     * halves must be named, and each attributed to the hand that raised it.
     */
    @Test
    void aMixedCampAttributesEachHalfToTheHandThatRaisedIt() {
        UUID chronicle = awaken();
        clearGround(chronicle);
        UUID dead = aPredecessor(chronicle);

        raiseFor(dead, chronicle, "DEBRIS_HUT", "Debris hut", "COMPLETED", 100, 100);
        raiseFor(chronicle, chronicle, "FISHING_WEIR", "Fishing weir", "COMPLETED", 100, 100);

        ChronicleActionService.ActionResult both = actions.resolve("look around");
        assertEquals("SUCCEEDED", both.outcome());
        String said = both.perception();
        assertTrue(said.contains("Your own work stands here"), () -> "the weir is its own: " + said);
        assertTrue(said.contains("fishing weir"), () -> "and named: " + said);
        assertTrue(said.contains("left by an earlier Chronicle"), () -> "the hut is not: " + said);
        assertTrue(said.contains("debris hut"), () -> "and it is named too: " + said);

        // EACH OBJECT NAMED WITH ITS OWN PROVENANCE, which is what the reopened ticket asked for: the weir
        // is claimed in one sentence and the hut disowned in another, rather than one blanket statement over
        // the whole set. Asserted as two sentences and not by index, because the predecessor sentence now
        // leads with the thing itself — "A debris hut was left by an earlier Chronicle."
        assertTrue(said.contains("Your own work stands here: a fishing weir"),
            () -> "the weir is named as the Chronicle's own: " + said);
        assertTrue(said.contains("A debris hut was left by an earlier Chronicle"),
            () -> "and the hut as a predecessor's, by name: " + said);
    }

    /**
     * USING AN INHERITED STRUCTURE DOES NOT MAKE YOU ITS BUILDER. The ticket is explicit: repairing, using or
     * claiming a hut does not retroactively make the current Chronicle the hand that raised it.
     */
    @Test
    void repairingWhatYouFoundDoesNotMakeYouItsBuilder() {
        UUID chronicle = awaken();
        clearGround(chronicle);
        UUID dead = aPredecessor(chronicle);

        raiseFor(dead, chronicle, "DEBRIS_HUT", "Debris hut", "COMPLETED", 100, 60);
        // A repair raises integrity; it does not move created_from_action_id, and must not.
        jdbc.update("UPDATE construction_project SET integrity_percent=100 WHERE object_id IN (" +
            "SELECT id FROM world_object WHERE current_location_id=? AND object_type='CONSTRUCTION')", where(chronicle));

        ChronicleActionService.ActionResult after = actions.resolve("look around");
        assertFalse(after.perception().contains("Your own work stands here"),
            () -> "mended, and still not its work: " + after.perception());
        assertTrue(after.perception().contains("left by an earlier Chronicle"), () -> after.perception());
    }

    /** The stocktake asked the same question and made the same claim, so it is held to the same answer. */
    @Test
    void theStocktakeCountsInheritedWorkWithoutClaimingIt() {
        UUID chronicle = awaken();
        clearGround(chronicle);
        UUID dead = aPredecessor(chronicle);

        raiseFor(dead, chronicle, "LATRINE", "Camp latrine", "COMPLETED", 100, 100);
        raiseFor(dead, chronicle, "LOG_CABIN", "Log cabin", "IN_PROGRESS", 40, 100);

        ChronicleActionService.ActionResult stock = actions.resolve("take stock of the camp");
        assertEquals("SUCCEEDED", stock.outcome());
        String said = stock.perception();
        // THE WORST OF THE OLD SENTENCES. On ground carrying a latrine and a half-built cabin, the stocktake
        // said "nothing begun. Whatever you make of this place, none of it is made yet."
        assertFalse(said.contains("none of it is made yet"),
            () -> "a stocktake that can see two structures must not report bare ground: " + said);
        assertFalse(said.contains("what you have raised here"), () -> "it raised neither: " + said);
        // AND IT SAYS THE SAME THING THE LOOK-AROUND SAYS (#1013, third pass). This used to read "none of it
        // your doing", which was two groups where the look-around had three — so one camp was narrated two
        // different ways depending on which act you took on it, and the stocktake's version asserted somebody
        // else's work of structures with no recorded maker at all. Both now ask WhoseWork.
        assertTrue(said.contains("Left by an earlier Chronicle"), () -> "the latrine is accounted for: " + said);
        assertTrue(said.toLowerCase(Locale.ROOT).contains("camp latrine"), () -> "by name: " + said);
        assertTrue(said.contains("part-built by someone who came before you"), () -> "and so is the cabin: " + said);
        assertTrue(said.toLowerCase(Locale.ROOT).contains("log cabin (40"), () -> "with how far along it is: " + said);
    }

    /**
     * A MARKER IS TWO QUESTIONS. Whether it confirms you have been here before — which only your own does — and
     * whether it will guide you back, which anyone's will. The prose was answering the first with the second.
     */
    @Test
    void aMarkerSomeoneElseCutDoesNotProveYouHaveBeenHere() {
        UUID chronicle = awaken();
        clearGround(chronicle);
        UUID dead = aPredecessor(chronicle);

        markerBy(dead, chronicle);
        ChronicleActionService.ActionResult theirs = actions.resolve("look around");
        assertFalse(theirs.perception().contains("A marker you left"),
            () -> "it cut no marker here: " + theirs.perception());
        assertTrue(theirs.perception().contains("did not cut"),
            () -> "and the sentence says whose it is not: " + theirs.perception());

        jdbc.update("DELETE FROM location_marker WHERE chunk_id=?", where(chronicle));
        markerBy(chronicle, chronicle);
        ChronicleActionService.ActionResult own = actions.resolve("look around");
        assertTrue(own.perception().contains("A marker you left"),
            () -> "its own marker still reads as its own: " + own.perception());

        assertTrue(auditor.inspect().consistent(), () -> "and the world stays consistent: " + auditor.inspect().violations());
    }

    // =============================================================================================
    // THE REST OF THE TICKET (#1013, third pass)
    //
    // What #1044 left open, in the ticket's own words: "the acceptance asks for maker provenance on
    // crafted items too, wherever narration attributes makers", and narrating ruins separately from
    // what still stands. And one thing #1044 introduced: standingHere grew a third group and
    // campStocktake did not, so the same camp read two ways.
    // =============================================================================================

    /** A thing in the hand, made by whoever the fixture says, and what the look-over makes of it. */
    private UUID anObjectMadeBy(UUID maker, UUID holder, String itemKey, String name, String origin) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)",
            id, name, holder);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state,quality_grade,made_by) " +
            "VALUES (?,?,'SOUND','SOUND',?)", id, itemKey, maker);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type) " +
            "SELECT ?,simulated_at,? FROM simulation_clock WHERE id=1", id, origin);
        return id;
    }

    /**
     * CLEAR ONE KIND OF THING OUT OF THE PACK, and nothing else.
     *
     * <p>My first version of this destroyed every item the Chronicle owned, which left four
     * {@code equipment_attachment} rows pointing at inactive objects — an Auditor violation that then failed
     * five tests in this class including one I had not touched. The shared world is shared: a fixture that
     * breaks it answers its neighbours' questions as well as its own.
     *
     * <p>So the attachment and containment rows go first, and only the one item key is taken, and it ends the
     * way every object in this game ends — destroyed, recording where and why.
     */
    private void nothingOfThisKindInThePack(UUID chronicle, String itemKey) {
        jdbc.update("DELETE FROM equipment_attachment WHERE item_id IN " +
            " (SELECT i.object_id FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "   WHERE i.item_key=? AND w.current_owner_id=?)", itemKey, chronicle);
        jdbc.update("DELETE FROM item_containment WHERE item_id IN " +
            " (SELECT i.object_id FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "   WHERE i.item_key=? AND w.current_owner_id=?)", itemKey, chronicle);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            " destroyed_location_id=(SELECT current_location_id FROM world_object WHERE id=?), " +
            " destroyed_cause='TEST_TEARDOWN', current_owner_id=NULL, current_location_id=NULL " +
            " WHERE id IN (SELECT i.object_id FROM item_instance i JOIN world_object w2 ON w2.id=i.object_id " +
            "               WHERE i.item_key=? AND w2.current_owner_id=? AND w2.lifecycle_state='ACTIVE')",
            chronicle, itemKey, chronicle);
    }

    private String lookOver(String what) {
        ChronicleActionService.ActionResult r = actions.resolve("examine the " + what);
        assertEquals("SUCCEEDED", r.outcome(), () -> "the look-over must find it: " + r.perception());
        return r.perception();
    }

    /**
     * THE OTHER HALF OF THE TICKET: a thing in your hand knows whose hands made it.
     *
     * <p>Nothing recorded it, so a knife a predecessor knapped read exactly like one knapped this morning and
     * <i>"it was crafted by hand"</i> was the most the game could say about either. Four truths, and the old
     * prose could tell none of them apart.
     */
    @Test
    void aThingInYourHandSaysWhoseHandsMadeIt() {
        UUID chronicle = awaken();
        UUID dead = aPredecessor(chronicle);
        nothingOfThisKindInThePack(chronicle, "stone_knife");

        anObjectMadeBy(chronicle, chronicle, "stone_knife", "Stone knife", "CRAFTED");
        String mine = lookOver("stone knife");
        assertTrue(mine.contains("This is your own work"), () -> "it knapped this one: " + mine);

        // CARRYING IT IS NOT HAVING MADE IT, which the ticket names as a thing to keep apart. The predecessor
        // made this and the current Chronicle holds it — current_owner_id is theirs and made_by is not.
        nothingOfThisKindInThePack(chronicle, "stone_knife");
        anObjectMadeBy(dead, chronicle, "stone_knife", "Stone knife", "CRAFTED");
        String theirs = lookOver("stone knife");
        assertFalse(theirs.contains("your own work"), () -> "it knapped nothing: " + theirs);
        assertTrue(theirs.contains("Someone was here before you"), () -> "and the sentence says so: " + theirs);

        // AN UNRECORDED MAKER CLAIMS NOTHING EITHER WAY, which is the rule the ticket writes out in full.
        nothingOfThisKindInThePack(chronicle, "stone_knife");
        anObjectMadeBy(null, chronicle, "stone_knife", "Stone knife", "CRAFTED");
        String nobodyKnows = lookOver("stone knife");
        assertFalse(nobodyKnows.contains("your own work"), () -> nobodyKnows);
        assertFalse(nobodyKnows.contains("Someone was here before you"),
            () -> "and must not be asserted to be a predecessor's for want of a record: " + nobodyKnows);
        assertTrue(nobodyKnows.contains("nothing about it to say who"), () -> nobodyKnows);

        // AND THE PRODUCTION PATH RECORDS IT, which the three cases above take on trust because they set
        // made_by themselves. This is the line that was actually missing: createCarriedItem has had the
        // maker as its first argument all along and was throwing it away.
        nothingOfThisKindInThePack(chronicle, "fiber_cordage");
        UUID crafted = items.createCarriedItem(chronicle, "fiber_cordage", "Fiber cordage",
            jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1",
                java.sql.Timestamp.class).toInstant(), "CRAFTED");
        assertEquals(chronicle, jdbc.queryForObject(
            "SELECT made_by FROM item_instance WHERE object_id=?", UUID.class, crafted),
            "a thing the game itself made must record the hands that made it");

        // And a thing the game GATHERED must not, however plainly the gatherer is known.
        nothingOfThisKindInThePack(chronicle, "pine_resin");
        UUID found = items.createCarriedItem(chronicle, "pine_resin", "Pine resin",
            jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1",
                java.sql.Timestamp.class).toInstant(), "FORAGED_FROM_GROUND");
        assertNull(jdbc.queryForObject("SELECT made_by FROM item_instance WHERE object_id=?", UUID.class, found),
            "picking a thing up is not making it, and the column must not be used as 'who acquired it'");

        assertTrue(auditor.inspect().consistent(), () -> auditor.inspect().violations().toString());
    }

    /**
     * AND NOBODY MADE A BERRY. The distinction that makes the three sentences above safe: a thing taken out
     * of the world has no maker, so it gets no sentence about one. Attributing a hillside stone to the person
     * who bent down for it would be the original bug in a new place.
     */
    @Test
    void somethingTakenFromTheWorldIsGivenNoMakerAtAll() {
        UUID chronicle = awaken();
        nothingOfThisKindInThePack(chronicle, "field_stone");

        UUID stone = anObjectMadeBy(null, chronicle, "field_stone", "Field stone", "FORAGED_FROM_GROUND");
        assertNotNull(stone);
        String said = lookOver("field stone");
        assertFalse(said.contains("your own work"), () -> "nobody made it: " + said);
        assertFalse(said.contains("Someone was here before you"), () -> said);
        assertFalse(said.contains("nothing about it to say who"),
            () -> "there is no maker to be unknown about, so the sentence must not be said at all: " + said);

        // AND THE HISTORY READER FINALLY KNOWS THE ORIGIN. Twenty-one origins are written and three were
        // read, so a foraged stone was told "its beginning is not written plainly on it" about a beginning
        // written down exactly.
        String history = actions.resolve("investigate the field stone").perception();
        assertTrue(history.toLowerCase(Locale.ROOT).contains("gathered, not made"),
            () -> "the record says where it came from, so the prose can: " + history);
        assertFalse(history.contains("not written plainly"), () -> history);

        assertTrue(auditor.inspect().consistent(), () -> auditor.inspect().violations().toString());
    }

    /**
     * ONE CAMP, ONE STORY. {@code standingHere} sorted into three groups and {@code campStocktake} into two,
     * so a camp with structures of unknown provenance read "with nothing to say who raised them" when looked
     * at and "none of it your doing" when walked round — and the second of those asserts somebody else's
     * work, which the ticket forbids in as many words.
     */
    @Test
    void theLookAroundAndTheStocktakeTellTheSameStoryAboutOneCamp() {
        UUID chronicle = awaken();
        clearGround(chronicle);
        UUID dead = aPredecessor(chronicle);

        raiseFor(chronicle, chronicle, "SMOKE_VENT", "Roof smoke-vent", "COMPLETED", 100, 100);
        raiseFor(dead, chronicle, "LATRINE", "Camp latrine", "COMPLETED", 100, 100);
        // The commonest case in the live world: standing, sound, and no record of who raised it.
        raiseFor(dead, chronicle, "GROUND_BED", "Bedding pallet", "COMPLETED", 100, 100);
        jdbc.update("UPDATE construction_project SET built_by=NULL, created_from_action_id=NULL " +
            "WHERE project_kind='GROUND_BED' AND object_id IN " +
            " (SELECT id FROM world_object WHERE current_location_id=?)", where(chronicle));

        String looked = actions.resolve("look around").perception();
        String walked = actions.resolve("take stock of the camp").perception();

        for (String said : new String[]{looked, walked}) {
            String low = said.toLowerCase(Locale.ROOT);
            assertTrue(low.contains("roof smoke-vent"), () -> "its own vent is named: " + said);
            assertTrue(low.contains("camp latrine"), () -> "the predecessor's latrine is named: " + said);
            assertTrue(low.contains("bedding pallet"), () -> "and the unattributed pallet: " + said);
            assertTrue(said.contains("Left by an earlier Chronicle") || said.contains("left by an earlier Chronicle"),
                () -> "the predecessor's work is said to be a predecessor's: " + said);
            assertTrue(said.contains("nothing to say who raised"),
                () -> "and the unattributed work claims nothing either way, in BOTH readings -- which is the "
                    + "whole of this test: " + said);
        }
        assertTrue(auditor.inspect().consistent(), () -> auditor.inspect().violations().toString());
    }

    /**
     * RUINS ARE NARRATED, AND NEVER OFFERED AS SHELTER (#1013: "exclude destroyed predecessors from lists of
     * active usable structures; narrate ruins separately if visible").
     *
     * <p>The first half was already right — every standing list requires an ACTIVE object above zero
     * integrity. The second was simply missing: two structures have collapsed on the live world's wetland camp
     * and a Chronicle walking that ground was told nothing about either, so a camp that had been lived in and
     * lost read exactly like open country.
     */
    @Test
    void aCollapsedStructureIsNarratedAsARuinAndNotAsShelter() {
        UUID chronicle = awaken();
        clearGround(chronicle);
        UUID dead = aPredecessor(chronicle);

        raiseFor(dead, chronicle, "DEBRIS_HUT", "Debris hut", "COMPLETED", 100, 100);
        jdbc.update("UPDATE construction_project SET integrity_percent=0 WHERE project_kind='DEBRIS_HUT' " +
            " AND object_id IN (SELECT id FROM world_object WHERE current_location_id=?)", where(chronicle));

        String looked = actions.resolve("look around").perception();
        assertFalse(looked.toLowerCase(Locale.ROOT).contains("debris hut"),
            () -> "a hut that has come down does not stand here and must not be listed as standing: " + looked);

        String walked = actions.resolve("take stock of the camp").perception();
        assertTrue(walked.toLowerCase(Locale.ROOT).contains("debris hut"),
            () -> "but going round the camp is where a person finds the wreck of one: " + walked);
        assertTrue(walked.contains("ruin"), () -> "and it is called what it is: " + walked);
        assertFalse(walked.contains("Left by an earlier Chronicle: a debris hut"),
            () -> "a ruin is not part of what a predecessor left standing: " + walked);

        assertTrue(auditor.inspect().consistent(), () -> auditor.inspect().violations().toString());
    }
}
