package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.ai.AiProperties;
import com.devosphere.draugr.ai.IntentReader;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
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
import org.springframework.test.util.AopTestUtils;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE READER KEEPS THE PRODUCT (#1125), through resolve, with a scripted reader in place of a model.
 *
 * <p>Chronicle 60 played with the AI interpreter on. Five requests the catalogue has VERIFIED recipes for were handed to
 * the reader before the recipe matcher was asked, and it named handlers that make other things: a fibre blanket went to
 * CRAFT_GARMENT (and asked for hides for a coat), a bark cup to CRAFT_BASKET (eight weaving lengths), a fire poker to
 * CRAFT_FIRE_TOOL. Earthworms went to COOK_MEAT. No model is called here: the reader is one whose model always says
 * what the live receipt recorded, so what is held is the GAME's handling of that answer, not the model's. Whether a
 * real model now gets these right is what only an AI-enabled run can say.
 */
@SpringBootTest
class TheReaderKeepsTheProductIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.devosphere.draugr.item.PhysicalItemService items;

    private UUID me;
    private Object readerWas;

    @BeforeEach
    void awake() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary s = chronicles.awaken();
        assertNotNull(s, "awakening must produce a living Chronicle");
        me = s.id();
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update=(SELECT simulated_at FROM simulation_clock WHERE id=1), " +
            "hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, energy_level=100 WHERE chronicle_id=?", me);
    }

    @AfterEach
    void putTheReaderBack() throws Exception {
        if (readerWas != null) readerField().set(AopTestUtils.getUltimateTargetObject(actions), readerWas);
    }

    private Field readerField() throws Exception {
        Field f = ChronicleActionService.class.getDeclaredField("reader");
        f.setAccessible(true);
        return f;
    }

    /** A reader whose model always says {@code reply}, writing its receipts to the real table. */
    private void theReaderSays(String reply) throws Exception {
        AiProperties p = new AiProperties();
        p.setEnabled(true);
        p.setApiKey("test-key-not-a-real-secret");
        Object target = AopTestUtils.getUltimateTargetObject(actions);
        if (readerWas == null) readerWas = readerField().get(target);
        readerField().set(target, new IntentReader((m, s, u) -> Optional.of(reply), p, jdbc));
    }

    private void give(String itemKey, int count) {
        String name = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, itemKey);
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, name, me);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, itemKey);
        }
    }

    private int carried(String itemKey) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, itemKey, me);
    }

    private int receipts(String said) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ai_procedure_receipt WHERE chronicle_id=? AND action_text=?", Integer.class, me, said);
    }

    @Test
    void aRecipeThatAnswersTheWordsIsAskedBeforeTheReader() throws Exception {
        // The three live readings, verbatim from the receipts: each named a handler for another product.
        Object[][] live = {
            {"craft a fibre blanket", "CRAFT_GARMENT confidence=62", "plant_fiber", 4, "fibre_blanket"},
            {"fold a bark cup", "CRAFT_BASKET confidence=72", "bark_sheet", 1, "folded_bark_cup"},
            {"Craft a fire poker", "CRAFT_FIRE_TOOL confidence=72", "dry_branch", 1, "fire_poker"},
        };
        for (Object[] c : live) {
            String said = (String) c[0];
            theReaderSays((String) c[1]);
            give((String) c[2], (Integer) c[3]);
            int had = carried((String) c[4]);
            ChronicleActionService.ActionResult r = actions.resolve(said);
            assertEquals("PROCESS_MATERIAL", r.intent(), () -> "\"" + said + "\" is its recipe's: " + r.perception());
            assertEquals("SUCCEEDED", r.outcome(), () -> "\"" + said + "\": " + r.perception());
            assertEquals(had + 1, carried((String) c[4]), () -> "\"" + said + "\" makes the thing it named: " + r.perception());
            assertEquals(0, receipts(said), () -> "\"" + said + "\": the catalogue understood it, so the reader was never asked");
        }
    }

    @Test
    void aReadingThatMakesSomethingElseIsRefusedAndSaysSo() throws Exception {
        // The owner's sentence was about earthworms; #1125 slice 2 (V529) gave the fire a row for them, so a river
        // snail -- still nothing the fire's table cooks -- stands in for the reading that names another product.
        String said = "roast the river snails over the fire";
        theReaderSays("COOK_MEAT confidence=95");
        give("river_snail", 3);
        ChronicleActionService.ActionResult r = actions.resolve(said);
        assertNotEquals("COOK_MEAT", r.intent(), () -> "a river snail is nothing the fire's table cooks: " + r.perception());
        assertEquals(3, carried("river_snail"), "and nothing of what was named is spent by another product's handler");
        Map<String, Object> receipt = jdbc.queryForMap(
            "SELECT candidate_key, verdict, reason_code FROM ai_procedure_receipt WHERE chronicle_id=? AND action_text=?", me, said);
        assertEquals("COOK_MEAT", receipt.get("candidate_key"), "the receipt keeps what was proposed");
        assertEquals("REJECTED", receipt.get("verdict"));
        assertEquals("MAKES_SOMETHING_ELSE", receipt.get("reason_code"));
    }

    @Test
    void aReadingThatFitsTheWordsIsStillTaken() throws Exception {
        String said = "roast the venison haunch slowly beside the embers";
        // Measured: the classic rules leave this sentence UNKNOWN, so it is the reader that names the act here.
        theReaderSays("COOK_MEAT confidence=90");
        ChronicleActionService.ActionResult r = actions.resolve(said);
        assertEquals("COOK_MEAT", r.intent(), r::perception);
    }

    @Test
    void withTheReaderOffTheSameRecipesStillAnswer() {
        give("plant_fiber", 8);
        int had = carried("fibre_blanket");
        for (String said : new String[]{"craft a fiber blanket", "Knot plant fibre into a coarse blanket for warmth"}) {
            ChronicleActionService.ActionResult r = actions.resolve(said);
            assertEquals("PROCESS_MATERIAL", r.intent(), () -> "\"" + said + "\": " + r.perception());
            assertEquals("SUCCEEDED", r.outcome(), () -> "\"" + said + "\": " + r.perception());
        }
        assertEquals(had + 2, carried("fibre_blanket"), "two blankets, British and American, and a knotted one");
        give("dry_branch", 1);
        ChronicleActionService.ActionResult poker = actions.resolve("make a poker for the fire");
        assertEquals("PROCESS_MATERIAL", poker.intent(), () -> "a poker for the fire is not a fire: " + poker.perception());
    }

    @Test
    void aHandlerAskedForSomethingElseSaysWhatItMakes() {
        java.time.Instant now = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", java.sql.Timestamp.class).toInstant();
        give("animal_hide", 2); give("plant_fiber", 2); give("stone_knife", 1);
        String[] cape = items.craftGarment(me, "craft a bark shoulder cape", now);
        assertEquals("FAILED", cape[0], cape[1]);
        assertTrue(cape[1].contains("none of those"), () -> "a cape is not defaulted to a coat: " + cape[1]);
        assertEquals(2, carried("animal_hide"), "and no hide is cut for a coat nobody asked for");
        String[] coat = items.craftGarment(me, "sew a coat", now);
        assertEquals("SUCCEEDED", coat[0], () -> "a coat is still a coat: " + coat[1]);
        String[] poker = items.craftFireTool(me, "craft a fire poker", now);
        assertEquals("FAILED", poker[0]);
        assertTrue(poker[1].contains("fire bow") && poker[1].contains("none of those"), () -> "it says what it makes: " + poker[1]);
    }
}
