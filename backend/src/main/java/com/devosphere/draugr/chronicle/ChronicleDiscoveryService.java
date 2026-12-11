package com.devosphere.draugr.chronicle;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

@Service
public class ChronicleDiscoveryService {
    private final JdbcTemplate jdbc;
    public ChronicleDiscoveryService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public void record(UUID chronicleId, String discoveryKey, UUID actionId, Instant occurredAt) {
        jdbc.update("INSERT INTO chronicle_discovery (chronicle_id,discovery_key,acquired_at,source_action_id) VALUES (?,?,?,?) ON CONFLICT (chronicle_id,discovery_key) DO NOTHING", chronicleId, discoveryKey, Timestamp.from(occurredAt), actionId);
    }

    @Transactional(readOnly = true)
    public DiscoveryContext activeContext() {
        UUID chronicle = jdbc.query("SELECT id FROM chronicle WHERE life_state='LIVING'", rs -> rs.next() ? rs.getObject(1, UUID.class) : null);
        if (chronicle == null) return new DiscoveryContext(List.of(), List.of());
        // THE CATALOGUE'S OWN WORD FOR EACH DISCOVERY, resolved here rather than in the pane (#1129). One pass
        // with both joins, so a Chronicle holding forty techniques costs one query and not forty.
        List<Discovery> discoveries = jdbc.query(
            "SELECT d.discovery_key, a.display_name, p.display_name, a.review_state, p.review_state " +
            "  FROM chronicle_discovery d " +
            "  LEFT JOIN assembly_definition a ON 'ASSEMBLY:' || a.assembly_key = d.discovery_key " +
            "  LEFT JOIN material_process    p ON 'PROCESS:'  || p.process_key  = d.discovery_key " +
            " WHERE d.chronicle_id=? ORDER BY d.acquired_at",
            (rs, row) -> asTheChronicleKnowsIt(rs.getString(1), rs.getString(2), rs.getString(3),
                                               rs.getString(4) == null ? rs.getString(5) : rs.getString(4)),
            chronicle);
        List<ConstructionRecord> projects = jdbc.query("SELECT cp.object_id,w.display_name,cp.project_kind,cp.state,cp.progress_percent FROM construction_project cp JOIN world_object w ON w.id=cp.object_id JOIN world_object c ON c.current_location_id=w.current_location_id WHERE c.id=? AND w.lifecycle_state='ACTIVE' ORDER BY w.created_at", (rs,row) -> new ConstructionRecord(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5)), chronicle);
        return new DiscoveryContext(List.copyOf(discoveries), List.copyOf(projects));
    }
    public record DiscoveryContext(List<Discovery> discoveries,List<ConstructionRecord> constructions) { }

    /**
     * ONE DISCOVERY AS THE CHRONICLE KNOWS IT: the catalogue's name, what kind of knowing it is, and the line
     * beneath it. The key is kept because storage and React both need a stable identity, but it is no longer
     * the thing a player is shown.
     */
    public record Discovery(String key, String name, String kind, String note) { }

    /** What a discovery is: a thing you can raise, a technique you can run, or a plain practice. */
    private static final String ASSEMBLY = "ASSEMBLY", PROCESS = "PROCESS", PRACTICE = "PRACTICE";

    /**
     * READABLE WITHOUT THE CATALOGUE, for the keys the catalogue has no row for.
     *
     * <p>Two discoveries predate the catalogue entirely -- STONE_FIRE_PIT and WOVEN_BASKET were recorded as
     * bare strings by {@code ChronicleActionService} before assemblies and processes existed -- and the pane
     * carried a literal exception for each, which is why everything recorded AFTER them arrived on screen as
     * {@code ASSEMBLY:debris_hut}. The general rule gives those two the same words their exceptions did
     * ("Stone fire pit", "Woven basket") and keeps giving an answer for the next one, which is the point.
     *
     * <p>Pure and static, so the no-database lane can hold it to its word.
     */
    public static String readableDiscoveryName(String discoveryKey) {
        if (discoveryKey == null || discoveryKey.isBlank()) return "Something learned";
        int prefix = discoveryKey.indexOf(':');
        String bare = (prefix >= 0 ? discoveryKey.substring(prefix + 1) : discoveryKey)
                        .replace('_', ' ').replace('-', ' ').trim()
                        .toLowerCase(java.util.Locale.ROOT);
        if (bare.isEmpty()) return "Something learned";
        return Character.toUpperCase(bare.charAt(0)) + bare.substring(1);
    }

    /**
     * The three questions a pane asks of one stored key, answered once, here.
     *
     * <p>A technique the catalogue has since RETIRED or REJECTED is still something the Chronicle learned and
     * still belongs on the sheet -- but saying "established through practice" about work that can no longer
     * be done would be the panel lying twice over. It says so instead.
     */
    static Discovery asTheChronicleKnowsIt(String key, String assemblyName, String processName, String reviewState) {
        String kind = key.startsWith("ASSEMBLY:") ? ASSEMBLY : key.startsWith("PROCESS:") ? PROCESS : PRACTICE;
        String catalogued = assemblyName != null ? assemblyName : processName;
        String name = catalogued != null ? catalogued : readableDiscoveryName(key);
        String note;
        if ("REJECTED".equals(reviewState) || "RETIRED".equals(reviewState)) {
            note = "Learned, but no longer practised";
        } else if (catalogued == null && kind != PRACTICE) {
            // A prefixed key with no catalogue row behind it: the technique was removed from the world after
            // this Chronicle learned it. Name it honestly rather than showing a key or dropping the row.
            note = "Learned, but no longer in the catalogue";
        } else {
            note = "Established through practice";
        }
        return new Discovery(key, name, kind, note);
    }
    public record ConstructionRecord(UUID id,String displayName,String projectKind,String state,int progressPercent) { }
}
