package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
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

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1038 — DROP THREE AND THREE GO DOWN.
 *
 * <p>Chronicle 57 carried eleven fish bones, said {@code Drop 3 fish bones}, was told <i>"You set the Fish
 * Bone down and leave it where it lies"</i>, and the stocktake afterwards read ten.
 *
 * <p>{@code rowsNamedIn} already returns EVERY row sharing the chosen name — it has to, because one thing can
 * be worn in two places — and {@code dropByName} took {@code findFirst()} and threw the rest away. A player
 * who states a number and is silently given one has been overruled without being told. #989 and #992 were the
 * same defect in gathering and in feeding a fire; this is its third face. Skips without Docker.
 */
@SpringBootTest
class DropWhatYouSaidIntegrationTest {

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

    /**
     * Clear the pack AND THE GROUND, because this class drops things onto the ground on purpose and the suite
     * shares one world. Clearing only what is carried left each test counting the bones its predecessors had
     * left lying there — the last test here read eight on the floor and wanted three. A test must own the
     * thing it measures.
     */
    private void emptyTheHands(UUID chronicle) {
        UUID here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=?, destroyed_cause='TEST_TEARDOWN', current_owner_id=NULL " +
            "WHERE current_owner_id=? AND object_type='ITEM'", here, chronicle);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=current_location_id, destroyed_cause='TEST_TEARDOWN', current_location_id=NULL " +
            "WHERE current_location_id=? AND object_type='ITEM'", here);
    }

    private void give(UUID chronicle, String itemKey, String displayName, int many) {
        for (int i = 0; i < many; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)",
                id, displayName, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,quality_grade) VALUES (?,?,'SOUND')", id, itemKey);
        }
    }

    private int carried(UUID chronicle, String itemKey) {
        return jdbc.queryForObject(
            "SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key=?",
            Integer.class, chronicle, itemKey);
    }

    /** THE REPORT, in its own numbers: eleven carried, three asked for, eight left. */
    @Test
    void dropThreeOfElevenLeavesEight() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "fish_bone", "Fish Bone", 11);
        assertEquals(11, carried(chronicle, "fish_bone"), "eleven to start, as the stocktake showed");

        ChronicleActionService.ActionResult dropped = actions.resolve("Drop 3 fish bones");
        assertEquals("DROP", dropped.intent());
        assertEquals("SUCCEEDED", dropped.outcome());
        assertEquals(8, carried(chronicle, "fish_bone"), () -> "three went down: " + dropped.perception());
        assertTrue(dropped.perception().contains("3"), () -> "and the sentence says three: " + dropped.perception());
    }

    /** One is still one, and still reads as the singular it always did. */
    @Test
    void droppingOneIsUnchanged() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "fish_bone", "Fish Bone", 4);

        ChronicleActionService.ActionResult one = actions.resolve("drop the fish bone");
        assertEquals("SUCCEEDED", one.outcome());
        assertEquals(3, carried(chronicle, "fish_bone"));
        assertTrue(one.perception().contains("set the Fish Bone down"), () -> one.perception());
    }

    /**
     * ASKING FOR MORE THAN YOU CARRY IS ANSWERED BY THE SHORTFALL, not by a refusal and not by a silent
     * partial — the number in the sentence must be the number on the ground.
     */
    @Test
    void askingForMoreThanYouHaveSaysSo() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "fish_bone", "Fish Bone", 2);

        ChronicleActionService.ActionResult most = actions.resolve("drop 5 fish bones");
        assertEquals("SUCCEEDED", most.outcome());
        assertEquals(0, carried(chronicle, "fish_bone"), "both of them went down");
        assertTrue(most.perception().contains("2"), () -> "two is what was set down: " + most.perception());
        assertTrue(most.perception().contains("meant to leave 5"), () -> "and the gap is named: " + most.perception());
    }

    /** A number written out is a number too, which is how #1008 and #989 settled the same question. */
    @Test
    void aNumberWrittenOutCountsAsWell() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "fish_bone", "Fish Bone", 6);

        actions.resolve("drop two fish bones");
        assertEquals(4, carried(chronicle, "fish_bone"));
    }

    /** And the dropped ones really are on the ground, not merely gone from the pack. */
    @Test
    void whatWasDroppedIsLyingHere()  {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "fish_bone", "Fish Bone", 5);
        UUID here = jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);

        actions.resolve("drop 3 fish bones");
        Integer onTheGround = jdbc.queryForObject(
            "SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            " WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key='fish_bone'",
            Integer.class, here);
        assertEquals(3, onTheGround, "three bones lying where they were left");
        assertEquals(2, carried(chronicle, "fish_bone"));
    }
}
