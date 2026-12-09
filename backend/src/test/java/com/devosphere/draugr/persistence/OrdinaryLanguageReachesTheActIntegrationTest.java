package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.ai.AiProperties;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ordinary language reaches an act the game owns (#988) — through the real stack.
 *
 * <p>THE REPORT'S OWN STEP. Chronicle 57 submitted "Look around carefully for nearby water, food plants, loose
 * stones, fallen wood, and a sheltered place to camp. Check what clothing and belongings I have." The second
 * sentence is recorded in the trace as {@code UNKNOWN}/{@code FAILED}, answered with a crafting miss: "You work
 * at it for a while, but nothing here answers to the attempt." The game has had a gear stocktake since long
 * before that run, and {@code check my belongings} — one synonym over — reached it perfectly.
 *
 * <p>WHAT THIS HOLDS. Two separate things, deliberately, because #988 is two defects wearing one coat:
 *
 * <ol>
 *   <li><b>The act is reachable with AI off.</b> The garment word now reaches the stocktake deterministically,
 *       which is the only thing that makes the game whole for a player who never turns a model on. Asserted
 *       end to end, so it is the shipped prose and not the classifier in isolation.</li>
 *   <li><b>The reader is inert with AI off.</b> Not one receipt row appears for a miss, because the reader is
 *       never consulted. That is what makes a receipt row MEAN something: #988's complaint is that Chronicle 53
 *       had AI narration and zero {@code ai_procedure_receipt} rows, and nothing could tell a game that
 *       interpreted the words from a game that keyword-matched them and then described the result beautifully.</li>
 * </ol>
 *
 * <p>And V511 itself, which is one CHECK constraint and therefore only real if a wrong code is refused.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class OrdinaryLanguageReachesTheActIntegrationTest {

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

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChronicleActionService actions;
    @Autowired AiProperties ai;
    @Autowired JdbcTemplate jdbc;

    /**
     * A living and SOUND body. Every phrase below resolves a real action and a real action ticks the body, so a
     * half-dead inheritance from the shared world dies partway through a loop and the resolves after it throw
     * "No living Chronicle exists". This test is about WORDS; the body must not be able to decide the answer.
     */
    private void aLivingChronicle() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        assertNotNull(chronicles.active() != null ? chronicles.active() : chronicles.awaken(),
            "a living Chronicle is needed");
        jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = "
            + " (SELECT simulated_at FROM simulation_clock WHERE id=1), "
            + " hours_without_food=0, hours_without_water=0, sleep_debt_hours=0, energy_level=100, "
            + " energy_reserves=80, starvation_severity=0, starvation_carry=0, nutrition=80, "
            + " core_temperature_c=37.0, wetness_level=0, illness_severity=0, injury_severity=0, "
            + " blood_loss_ml=0 WHERE chronicle_id IN (SELECT id FROM chronicle WHERE life_state='LIVING')");
    }

    private ChronicleActionService.ActionResult resolve(String text) {
        aLivingChronicle();
        var r = actions.resolve(text, UUID.randomUUID());
        assertNotNull(r, () -> "the composer must answer: " + text);
        return r;
    }

    /** #988's reported step, end to end: the act, the outcome, and prose that is not the crafting miss. */
    @Test
    void theReportedStepReachesTheStocktake() {
        var r = resolve("Check what clothing and belongings I have");
        assertEquals("TAKE_STOCK_OF_GEAR", r.intent(),
            "recorded in #988's trace as UNKNOWN/FAILED against a running stack");
        assertEquals("SUCCEEDED", r.outcome(), "a stocktake of what you are wearing always has an answer");
        assertNotNull(r.perception());
        assertFalse(r.perception().contains("nothing here answers to the attempt"),
            "the crafting miss is what the trace recorded; it must not be the answer any more");
    }

    /**
     * The frame, through the real stack rather than the reflective harness — the garment word in the phrasings
     * a person actually reaches for, each one measured as UNKNOWN before this fix.
     */
    @Test
    void theGarmentWordReachesItInEveryPhrasing() {
        for (String said : new String[]{"check my clothing", "check my clothes", "what clothes do i have",
                                        "check my possessions", "check what i am carrying", "look over my kit"})
            assertEquals("TAKE_STOCK_OF_GEAR", resolve(said).intent(), said);
    }

    /**
     * AND THE ACTS THAT DO SOMETHING TO THE CLOTH ARE UNTOUCHED. A frame that widened a reading is only safe if
     * what it did NOT take is asserted too — this is the half that would catch it reaching too far.
     */
    @Test
    void workingOnYourClothesIsStillWorkingOnThem() {
        assertEquals("WASH", resolve("wash my clothes").intent());
        assertEquals("DRY_BODY", resolve("dry my clothing").intent());
        assertEquals("REPAIR_ITEM", resolve("mend my clothes").intent());
        assertEquals("EQUIP", resolve("wear my cloak").intent());
        assertEquals("UNEQUIP", resolve("take off my shoes").intent());
    }

    /**
     * THE READER IS NEVER CONSULTED WITH AI OFF, and a receipt row is how you would know if it were.
     *
     * <p>This is the assertion that makes the whole feature safe to ship: the deterministic game is unchanged,
     * and the record says so. It is also the reason a receipt is written for a REFUSAL as well as for a
     * reading — without that, an empty table would be ambiguous between "never asked" and "asked and declined".
     */
    @Test
    void withAiOffNothingIsInterpretedAndNothingIsRecorded() {
        Assumptions.assumeFalse(ai.isInterpreterActive(),
            "this asserts the AI-off contract; with a live key the reader is supposed to answer");
        long before = jdbc.queryForObject("SELECT count(*) FROM ai_procedure_receipt", Long.class);
        // A request the keyword table cannot place and no material process answers — the exact seam the reader
        // sits in. With AI off it must fall through to the ordinary miss, having consulted nothing.
        var r = resolve("quorple the flimthwack against the grebbins");
        assertNotNull(r.intent());
        assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM ai_procedure_receipt", Long.class),
            "with AI off a miss must leave no receipt: the reader was not asked");
    }

    /** V511 is one CHECK constraint, so it is only real if the codes it does not name are refused. */
    @Test
    void theReceiptAcceptsTheReadersVerdictsAndNothingElse() {
        aLivingChronicle();
        UUID me = jdbc.queryForObject("SELECT id FROM chronicle WHERE life_state='LIVING' LIMIT 1", UUID.class);
        for (String[] row : new String[][]{{"TAKE_STOCK_OF_GEAR", "ACCEPTED", "FILLED_A_VOID"},
                                           {"NONE", "REJECTED", "NO_READING"},
                                           // and the composed-plan codes V359/V372 wrote are still accepted
                                           {"twist_cordage", "ACCEPTED", "RAN"},
                                           {"tan_hide", "REJECTED", "CITED_WHAT_IS_NOT_THERE"}})
            insertReceipt(me, row[0], row[1], row[2]);

        assertThrows(DataIntegrityViolationException.class,
            () -> insertReceipt(me, "TAKE_STOCK_OF_GEAR", "ACCEPTED", "SEEMED_RIGHT"),
            "a reason code the migration does not name must be refused, or the CHECK is decoration");

        // Still a record and not a draft (V359's trigger).
        assertThrows(Exception.class, () -> jdbc.update(
            "UPDATE ai_procedure_receipt SET reason_code='NO_READING' WHERE reason_code='FILLED_A_VOID'"),
            "a receipt is append-only");
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM ai_procedure_receipt WHERE reason_code IN "
            + "('FILLED_A_VOID','NO_READING')", Long.class) >= 2, "both reader codes were written");
    }

    private void insertReceipt(UUID chronicle, String candidate, String verdict, String reason) {
        jdbc.update("INSERT INTO ai_procedure_receipt (chronicle_id, action_text, candidate_key, step_index, "
            + "verdict, reason_code, confidence, cited_context, occurred_at) "
            + "VALUES (?,?,?,1,?,?,70,'{}', now())", chronicle, "#988 constraint check", candidate, verdict, reason);
    }
}
