package com.devosphere.draugr.persistence;

import com.devosphere.draugr.action.ChronicleActionService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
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

/**
 * #993 — THE SOUND KERNELS.
 *
 * <p>The sentence from the report, submitted after a successful shelling step:
 *
 * <blockquote>Remove the shell fragments and eat the sound kernels.</blockquote>
 *
 * <p>It was recorded as UNEQUIP / FAILED — <i>"You are not wearing or holding anything by that name"</i> —
 * because "remove the" went to UNEQUIP without asking whether the thing named was worn gear at all.
 *
 * <p>TWO FIXES ALREADY LANDED FOR IT, and this holds them together on the live stack:
 * <ul>
 *   <li>#995 settled which clause governs by POSITION, and the "and" family word (#986) stopped every
 *       compound sentence in the game falling through to one obscure water filter;</li>
 *   <li>#1032 taught the food reader PLURALS, which is what "kernel<b>s</b>" needed — before that,
 *       {@code namesIt} matched only the singular spelling of "Hazelnut kernel".</li>
 * </ul>
 *
 * <p>So this is a regression test rather than a new fix: both halves of the reported sentence are asserted
 * end to end, against the real catalogue, so neither can quietly come undone. Skips without Docker.
 */
@SpringBootTest
class TheSoundKernelsIntegrationTest {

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
    @Autowired PhysicalItemService items;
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

    private void give(UUID chronicle, String itemKey, String displayName, int many) {
        for (int i = 0; i < many; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)",
                id, displayName, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,quality_grade) VALUES (?,?,'SOUND')", id, itemKey);
        }
    }

    private void emptyTheHands(UUID chronicle) {
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=now(), " +
            "destroyed_location_id=(SELECT current_location_id FROM world_object WHERE id=?), " +
            "destroyed_cause='TEST_TEARDOWN', current_owner_id=NULL " +
            "WHERE current_owner_id=? AND object_type='ITEM'", chronicle, chronicle);
    }

    private int carried(UUID chronicle, String itemKey) {
        return jdbc.queryForObject(
            "SELECT count(*) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key=?",
            Integer.class, chronicle, itemKey);
    }

    /**
     * THE READER FINDS THE KERNELS, which is what #1032's plural rung bought. "Hazelnut kernel" is singular
     * in the catalogue and the player said "kernels"; before plurals were read, this found nothing.
     */
    @Test
    void theSoundKernelsAreFoundInThePack() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "hazelnut_kernel", "Hazelnut kernel", 5);
        // A turtle shell in the pack as well, because "shell fragments" in the sentence is the near-miss
        // that was blamed for this: it is MATERIAL, so the food reader never sees it, and must not.
        give(chronicle, "turtle_shell", "Turtle Shell", 1);

        assertEquals("hazelnut_kernel",
            items.namedFoodInReach(chronicle, "remove the shell fragments and eat the sound kernels"),
            "the kernels are what was named, and the shell is not food");
    }

    /** THE SENTENCE FROM THE REPORT, end to end: it eats, and it eats a kernel. */
    @Test
    void theSentenceFromTheReportEatsAKernel() {
        UUID chronicle = awaken();
        emptyTheHands(chronicle);
        give(chronicle, "hazelnut_kernel", "Hazelnut kernel", 5);
        give(chronicle, "turtle_shell", "Turtle Shell", 1);

        ChronicleActionService.ActionResult ate = actions.resolve("Remove the shell fragments and eat the sound kernels.");
        assertEquals("EAT", ate.intent(), () -> "not an UNEQUIP: " + ate.perception());
        assertEquals("SUCCEEDED", ate.outcome(), () -> ate.perception());
        assertEquals(4, carried(chronicle, "hazelnut_kernel"), () -> "one kernel eaten: " + ate.perception());
        assertEquals(1, carried(chronicle, "turtle_shell"), "and the shell left alone");
    }

    /**
     * AND TAKING OFF REAL GEAR IS STILL TAKING IT OFF. The fix for "remove the" must not cost the Chronicle
     * the ability to undress, which is the half a routing change like this is likeliest to break.
     */
    @Test
    void realGearStillComesOff() {
        UUID chronicle = awaken();
        assertEquals("UNEQUIP", actions.resolve("remove my boots").intent());
        assertEquals("UNEQUIP", actions.resolve("take off my tunic").intent());
    }
}
