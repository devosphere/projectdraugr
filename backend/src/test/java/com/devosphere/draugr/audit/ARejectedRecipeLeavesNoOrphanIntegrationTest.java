package com.devosphere.draugr.audit;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1123 — A REJECTED RECIPE MUST NOT LEAVE AN ITEM THAT STOPS THE GAME STARTING.
 *
 * <p>A player could not launch: "Persistent State Auditor found inconsistencies: 1 item definition(s) have
 * no way to be obtained." The row was an item authored at runtime whose only recipe had since been
 * REJECTED. V498 had spared it, because its retirement rule asked whether any process output the item —
 * and a rejected process does, while producing nothing. The Auditor asks a different question, so the
 * migration's own guard passed on a database that would not boot.
 *
 * <p>These tests build that state deliberately rather than waiting for it, because the database that
 * showed it is one player's save and the next one will have a different key in it.
 */
@SpringBootTest
class ARejectedRecipeLeavesNoOrphanIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired JdbcTemplate jdbc;
    @Autowired PersistentStateAuditor auditor;
    @Autowired ChronicleService chronicles;

    /** A body to attribute the authored rows to. awaken() returns the living one when there is one. */
    private UUID aChronicle() { return chronicles.awaken().id(); }

    /** The exact shape of the reported defect: an authored item, no source, and a producer that was rejected. */
    private String anOrphanLeftByARejectedRecipe(String name) {
        UUID chronicle = aChronicle();
        String item = name + "_item";
        jdbc.update("INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, " +
            "unit_volume_ml, stackable, equippable, discovered_by_chronicle_id) " +
            "VALUES (?, ?, 'MATERIAL', 100, 50, FALSE, FALSE, ?)", item, name, chronicle);
        jdbc.update("INSERT INTO material_process (process_key, display_name, output_item_key, output_min, " +
            "output_max, duration_minutes, domain_key, category_key, keywords, narration, review_state, discovered_by_chronicle_id) " +
            "VALUES (?, ?, ?, 1, 1, 30, (SELECT domain_key FROM domain_registry LIMIT 1), 'PROCESS', " +
            "?, 'A fixture, never narrated to anyone.', 'REJECTED', ?)", name + "_recipe", name, item, "zzfixture" + name, chronicle);
        return item;
    }

    /**
     * Asks the Auditor's question about ONE key. These five tests share a database, so a global count
     * measures the other four as much as this one -- a test has to own what it measures.
     */
    private boolean theAuditorWouldRefuse(String item) {
        return jdbc.queryForObject(
            "SELECT count(*) FROM item_definition d WHERE d.item_key = ? " +
            "AND NOT EXISTS (SELECT 1 FROM item_source s WHERE s.item_key=d.item_key) " +
            "AND NOT EXISTS (SELECT 1 FROM item_unreachable_known k WHERE k.item_key=d.item_key)",
            Integer.class, item) == 1;
    }

    @Test
    @DisplayName("an item whose only recipe was rejected is explained, not left to stop the game")
    void theOrphanIsExplained() {
        String item = anOrphanLeftByARejectedRecipe("orphan_from_a_rejected_recipe");
        assertTrue(theAuditorWouldRefuse(item), "the defect must exist before the repair is worth anything");
        assertFalse(auditor.inspect().consistent(), "and the Auditor must be the thing that refuses it");

        jdbc.queryForObject("SELECT explain_unreachable_authored_items()", Integer.class);

        assertFalse(theAuditorWouldRefuse(item), "the Auditor's own question now answers clean for it");
        String reason = jdbc.queryForObject(
            "SELECT reason FROM item_unreachable_known WHERE item_key=?", String.class, item);
        assertTrue(reason.contains("orphan_from_a_rejected_recipe_recipe"),
            "the reason must name the recipe that was rejected, or it explains nothing: " + reason);
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_source WHERE item_key=?", Integer.class, item),
            "and it must NOT be silenced with a source row claiming a way in that nobody can walk");
    }

    @Test
    @DisplayName("a source naming a rejected recipe is withdrawn, because it promises a path nobody can walk")
    void aFalseSourceIsWithdrawn() {
        String item = anOrphanLeftByARejectedRecipe("promised_by_a_rejected_recipe");
        jdbc.update("INSERT INTO item_source (item_key, source_kind, detail) VALUES (?, 'TECHNIQUE', ?)",
            item, "promised_by_a_rejected_recipe_recipe");
        // This is the worse shape of the same bug: the Auditor is SATISFIED by that row and says nothing,
        // while the catalogue offers the player a recipe that can never match.
        assertFalse(theAuditorWouldRefuse(item), "the false source hides it from the Auditor, which is the point");

        jdbc.queryForObject("SELECT explain_unreachable_authored_items()", Integer.class);

        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_source WHERE item_key=?", Integer.class, item), "the claim is withdrawn");
        assertEquals(1, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_unreachable_known WHERE item_key=?", Integer.class, item),
            "and the truth is recorded in its place");
        assertFalse(theAuditorWouldRefuse(item));
    }

    @Test
    @DisplayName("a live recipe is left alone, and so is the item it makes")
    void aWorkingRecipeIsUntouched() {
        // The repair must not mistake a VERIFIED producer for a rejected one, or it would quietly mark
        // perfectly obtainable items as impossible.
        UUID chronicle = aChronicle();
        jdbc.update("INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, " +
            "unit_volume_ml, stackable, equippable, discovered_by_chronicle_id) " +
            "VALUES ('still_makeable_item', 'Still makeable', 'MATERIAL', 10, 10, FALSE, FALSE, ?)", chronicle);
        jdbc.update("INSERT INTO material_process (process_key, display_name, output_item_key, output_min, " +
            "output_max, duration_minutes, domain_key, category_key, keywords, narration, review_state, discovered_by_chronicle_id) " +
            "VALUES ('still_makeable_recipe', 'Still makeable', 'still_makeable_item', 1, 1, 30, " +
            "(SELECT domain_key FROM domain_registry LIMIT 1), 'PROCESS', 'zzfixturemakeable', " +
            "'A fixture, never narrated to anyone.', 'VERIFIED', ?)", chronicle);

        jdbc.queryForObject("SELECT explain_unreachable_authored_items()", Integer.class);

        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_unreachable_known WHERE item_key='still_makeable_item'", Integer.class),
            "an item with a working recipe is obtainable and must not be written off");
    }

    @Test
    @DisplayName("running it twice changes nothing the second time")
    void theRepairIsIdempotent() {
        String item = anOrphanLeftByARejectedRecipe("twice_over");
        int first = jdbc.queryForObject("SELECT explain_unreachable_authored_items()", Integer.class);
        assertTrue(first >= 1, "it must have had something to do, or the second pass proves nothing");
        assertFalse(theAuditorWouldRefuse(item));
        assertEquals(0, (int) jdbc.queryForObject("SELECT explain_unreachable_authored_items()", Integer.class),
            "it runs on every launch of every database, so a second pass must be a no-op");
    }

    @Test
    @DisplayName("the Auditor names the item, because a count is not a lead")
    void theDiagnosticNamesTheRow() {
        // The reported modal said only "1 item definition(s) have no way to be obtained." It took a
        // database session to find out which.
        String item = anOrphanLeftByARejectedRecipe("name_me_in_the_message");
        String complaint = auditor.inspect().violations().stream()
            .filter(v -> v.contains("no way to be obtained")).findFirst().orElse("");
        assertTrue(complaint.contains(item),
            "the violation must name the offending key: " + complaint);
    }
}
