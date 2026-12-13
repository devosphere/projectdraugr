package com.devosphere.draugr.construction;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.devosphere.draugr.item.PhysicalItemService;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

@Service
public class ConstructionService {
    private final JdbcTemplate jdbc; private final PhysicalItemService items;
    public ConstructionService(JdbcTemplate jdbc, PhysicalItemService items) { this.jdbc = jdbc; this.items=items; }

    @Transactional public boolean startLeanTo(UUID chronicle, UUID location, UUID action, Instant at) { Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='LEAN_TO' AND cp.state IN ('PLANNED','IN_PROGRESS')",Integer.class,location); if(count!=null&&count>0)return false; UUID id=UUID.randomUUID(); jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Lean-to frame',?)",id,location); jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,created_from_action_id,built_by) VALUES (?,'LEAN_TO','PLANNED',0,?,?)",id,action,chronicle); return true; }
    @Transactional public boolean abandonLeanTo(UUID location, Instant at) { UUID id=jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='LEAN_TO' AND cp.state IN ('PLANNED','IN_PROGRESS') ORDER BY w.created_at LIMIT 1 FOR UPDATE",rs->rs.next()?rs.getObject(1,UUID.class):null,location); if(id==null)return false; jdbc.update("UPDATE construction_project SET state='ABANDONED' WHERE object_id=?",id); Timestamp ts=Timestamp.from(at); jdbc.update("UPDATE world_object SET display_name='Abandoned lean-to frame',updated_at=? WHERE id=?",ts,id); jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTION_ABANDONED','{}'::jsonb)",id,ts); return true; }
    @Transactional public boolean resumeLeanTo(UUID location, Instant at) { UUID id=jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='LEAN_TO' AND cp.state='ABANDONED' ORDER BY w.created_at LIMIT 1 FOR UPDATE",rs->rs.next()?rs.getObject(1,UUID.class):null,location); if(id==null)return false; jdbc.update("UPDATE construction_project SET state='IN_PROGRESS' WHERE object_id=?",id); Timestamp ts=Timestamp.from(at); jdbc.update("UPDATE world_object SET display_name='Lean-to frame',updated_at=? WHERE id=?",ts,id); jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTION_RESUMED','{}'::jsonb)",id,ts); return true; }
    @Transactional public boolean workLeanTo(UUID chronicle, UUID location, Instant at) { UUID id=jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='LEAN_TO' AND cp.state IN ('PLANNED','IN_PROGRESS') ORDER BY w.created_at LIMIT 1 FOR UPDATE",rs->rs.next()?rs.getObject(1,UUID.class):null,location); if(id==null || !items.hasAtLeast(chronicle,"dry_branch",1) || !items.hasAtLeast(chronicle,"plant_fiber",1))return false; if(!items.consumeOne(chronicle,"dry_branch",at) || !items.consumeOne(chronicle,"plant_fiber",at)) throw new IllegalStateException("Reachable construction materials changed during the action."); Integer prior=jdbc.queryForObject("SELECT progress_percent FROM construction_project WHERE object_id=?",Integer.class,id); int progress=Math.min(100,(prior==null?0:prior)+25); jdbc.update("UPDATE construction_project SET state=?,progress_percent=?,completed_at=? WHERE object_id=?",progress==100?"COMPLETED":"IN_PROGRESS",progress,progress==100?Timestamp.from(at):null,id); jdbc.update("UPDATE world_object SET display_name=? WHERE id=?",progress==100?"Lean-to":"Lean-to frame",id); return true; }
    /**
     * Does a FINISHED lean-to stand here (#870)?
     *
     * <p>{@code workLeanTo} works out whether its course was the last one — it sets the project COMPLETED and
     * renames the object from "Lean-to frame" to "Lean-to" — and then returns a bare true, the same true it
     * returns for the first course of four. So the fourth bind was reported as "you bind the shelter frame a
     * little further into place", and the atmosphere beside it went on calling a finished shelter a half-built
     * frame while the player was already able to get under it.
     *
     * <p>A separate question rather than a wider return type, because the work and the state of the thing are
     * two questions and only one caller has ever wanted the second.
     */
    @Transactional(readOnly = true) public boolean finishedLeanToHere(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='LEAN_TO' AND cp.state='COMPLETED' " +
            "AND w.lifecycle_state='ACTIVE')",
            Boolean.class, location));
    }

    /**
     * Is there an unfinished lean-to frame standing here (#37)?
     *
     * <p>{@code workLeanTo} returns false for three unrelated reasons — no frame, no branches, no fibre — and the
     * caller used to report all three as "the unfinished frame remains as it was", which is untrue of all of them
     * and nonsense when there is no frame at all. This lets the caller tell the first case from the other two.
     */
    @Transactional(readOnly = true) public boolean unfinishedLeanToHere(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='LEAN_TO' AND cp.state IN ('PLANNED','IN_PROGRESS'))",
            Boolean.class, location));
    }

    @Transactional public boolean repairLeanTo(UUID chronicle, UUID location, Instant at) { UUID id=jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='LEAN_TO' AND cp.state='COMPLETED' AND cp.integrity_percent<100 LIMIT 1 FOR UPDATE",rs->rs.next()?rs.getObject(1,UUID.class):null,location); if(id==null||!items.hasAtLeast(chronicle,"dry_branch",1)||!items.hasAtLeast(chronicle,"plant_fiber",1))return false; if(!items.consumeOne(chronicle,"dry_branch",at)||!items.consumeOne(chronicle,"plant_fiber",at))throw new IllegalStateException("Reachable repair materials changed during the action."); Timestamp ts=Timestamp.from(at); jdbc.update("UPDATE construction_project SET integrity_percent=LEAST(100,integrity_percent+25),last_structural_update=? WHERE object_id=?",ts,id); jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTION_REPAIRED','{}'::jsonb)",id,ts); return true; }
    @Transactional public void advanceTo(Instant now) {
        Timestamp occurredAt = Timestamp.from(now);
        jdbc.update("UPDATE construction_project cp SET integrity_percent=GREATEST(0,cp.integrity_percent-FLOOR(EXTRACT(EPOCH FROM (? - cp.last_structural_update))/86400)::int*4),last_structural_update=? FROM world_object w JOIN world_chunk c ON c.id=w.current_location_id CROSS JOIN LATERAL local_sky(c.id) ww WHERE cp.object_id=w.id AND cp.project_kind='LEAN_TO' AND cp.state='COMPLETED' AND ww.weather_kind='STORM' AND EXTRACT(EPOCH FROM (? - cp.last_structural_update))>=86400",occurredAt,occurredAt,occurredAt);
        List<UUID> collapsed = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE cp.project_kind='LEAN_TO' AND cp.state='COMPLETED' AND cp.integrity_percent=0 AND w.lifecycle_state='ACTIVE' FOR UPDATE", (rs, row) -> rs.getObject(1, UUID.class));
        for (UUID objectId : collapsed) {
            jdbc.update("UPDATE construction_project SET state='DESTROYED' WHERE object_id=?", objectId);
            jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED',destroyed_at=?,destroyed_location_id=current_location_id,destroyed_cause='CONSTRUCTION_COLLAPSED',current_location_id=NULL,updated_at=? WHERE id=?", occurredAt, occurredAt, objectId);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTION_COLLAPSED',jsonb_build_object('cause','storm_decay'))", objectId, occurredAt);
        }

        // General weathering (#215/#220) — every decaying FIELD structure (fences, lookouts, fuel racks,
        // latrines, alarms — not shelters, which have their own upkeep above, nor workstations) loses integrity
        // slowly over time, faster in foul weather. Left unmended it eventually collapses; the build actions each
        // mend one back to whole, so the decays flag and those repair paths finally read against something real.
        // Whole days only, so frequent ticks do not reset the clock and lose the wear.
        jdbc.update("UPDATE construction_project cp SET " +
            "integrity_percent = GREATEST(0, cp.integrity_percent - FLOOR(EXTRACT(EPOCH FROM (?::timestamptz - cp.last_structural_update))/86400)::int * " +
            "(CASE ww.weather_kind WHEN 'STORM' THEN 3 WHEN 'RAIN' THEN 2 WHEN 'SNOW' THEN 2 ELSE 1 END)), last_structural_update = ? " +
            "FROM world_object w JOIN world_chunk c ON c.id=w.current_location_id CROSS JOIN LATERAL local_sky(c.id) ww " +
            "WHERE cp.object_id=w.id AND cp.state='COMPLETED' " +
            "AND EXISTS (SELECT 1 FROM construction_kind ck WHERE ck.project_kind=cp.project_kind AND ck.decays AND NOT ck.is_shelter AND NOT ck.is_workstation) " +
            "AND EXTRACT(EPOCH FROM (?::timestamptz - cp.last_structural_update)) >= 86400", occurredAt, occurredAt, occurredAt);

        // Shelter upkeep (#77/#220). Seventeen shelter kinds declare `decays`, and this pass excluded every one of
        // them — only the LEAN_TO wore, and only in a storm. So a bark cabin, a hide tent, a pit house or a reed
        // hut, once raised, stood forever: weatherproof, unmaintained, and permanent. REPAIR_STRUCTURE was already
        // implemented and read against nothing for any of them.
        //
        // A built shelter is a far more substantial thing than a fence or a fuel rack, so it wears more slowly and
        // only to WEATHER: fair days cost it nothing, wet ones take a little, and a storm takes more. Roughly a
        // hundred wet days to bring a whole one down untended, against a single mending putting 25 back. The
        // LEAN_TO keeps its own faster storm rule above and is left out here rather than wearing twice over.
        jdbc.update("UPDATE construction_project cp SET " +
            "integrity_percent = GREATEST(0, cp.integrity_percent - FLOOR(EXTRACT(EPOCH FROM (?::timestamptz - cp.last_structural_update))/86400)::int * " +
            "(CASE ww.weather_kind WHEN 'STORM' THEN 2 WHEN 'RAIN' THEN 1 WHEN 'SNOW' THEN 1 ELSE 0 END)), last_structural_update = ? " +
            "FROM world_object w JOIN world_chunk c ON c.id=w.current_location_id CROSS JOIN LATERAL local_sky(c.id) ww " +
            "WHERE cp.object_id=w.id AND cp.state='COMPLETED' AND cp.project_kind <> 'LEAN_TO' " +
            "AND EXISTS (SELECT 1 FROM construction_kind ck WHERE ck.project_kind=cp.project_kind AND ck.decays AND ck.is_shelter) " +
            "AND EXTRACT(EPOCH FROM (?::timestamptz - cp.last_structural_update)) >= 86400", occurredAt, occurredAt, occurredAt);

        List<UUID> weathered = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE ck.decays AND NOT ck.is_workstation AND cp.state='COMPLETED' AND cp.integrity_percent=0 AND w.lifecycle_state='ACTIVE' FOR UPDATE",
            (rs, row) -> rs.getObject(1, UUID.class));
        for (UUID objectId : weathered) {
            jdbc.update("UPDATE construction_project SET state='DESTROYED' WHERE object_id=?", objectId);
            jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED',destroyed_at=?,destroyed_location_id=current_location_id,destroyed_cause='CONSTRUCTION_COLLAPSED',current_location_id=NULL,updated_at=? WHERE id=?", occurredAt, occurredAt, objectId);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTION_COLLAPSED',jsonb_build_object('cause','weathering'))", objectId, occurredAt);
        }
    }

    /** Stones a ring takes. Public so the refusal can say the number rather than guess at it (#37). */
    public static final int FIRE_PIT_STONES = 4;

    /**
     * Below this, a structure is <b>coming apart</b> — and the game already says so out loud (#108).
     *
     * <p>The camp stocktake has long called anything under 35 "coming apart" and anything under 70
     * "weathered", and {@code ChronicleActionService} tells a Chronicle as much when they look round what they
     * have raised. Nothing else read the number: a pen rotted to 1 percent sheltered a herd from a night raid
     * exactly as well as a new one, and a fence at 1 percent turned a wolf aside exactly as far. <b>The world
     * said the thing was falling down while it went on working perfectly.</b>
     *
     * <p>Public and shared, because the alternative is the number written twice — the shape that made 45
     * garments unwearable when a catalogue and a CHECK constraint each kept their own list.
     */
    public static final int COMING_APART_BELOW = 35;

    /**
     * SQL for "this structure is standing well enough to still do its job" (#108), for one project alias.
     *
     * <p>The condition read, rather than merely the existence read. Nearly every affordance in the game asked
     * {@code state='COMPLETED' AND integrity_percent > 0}, which is the same question as "was it ever
     * finished": a trough with the bottom gone out of it watered stock exactly as well as a new one, a manure
     * pit at one percent took every scrap of muck, and a quarantine pen in ruins kept a sick beast apart from
     * the herd. One home for the question, so the line the stocktake already draws is the line husbandry
     * reads, and a keeper told that a thing is coming apart finds that it is.
     */
    public static String stillSound(String projectAlias) {
        return projectAlias + ".state='COMPLETED' AND " + projectAlias + ".integrity_percent >= " + COMING_APART_BELOW;
    }

    /** Returns false for an unsuccessful physical attempt without disclosing hidden prerequisites to narration. */
    @Transactional
    public boolean buildFirePit(UUID chronicleId, UUID locationId, UUID actionId, Instant occurredAt) {
        List<UUID> stones = jdbc.query("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') SELECT r.id FROM reachable r JOIN item_instance i ON i.object_id=r.id WHERE i.item_key='field_stone' ORDER BY r.id FOR UPDATE", (rs, row) -> rs.getObject(1, UUID.class), chronicleId);
        if (stones.size() < FIRE_PIT_STONES) return false;
        UUID projectId = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Stone fire pit',?)", projectId, locationId);
        Timestamp occurred = Timestamp.from(occurredAt);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,created_from_action_id,completed_at,built_by) VALUES (?,'STONE_FIRE_PIT','COMPLETED',100,?,?,?)", projectId, actionId, occurred, chronicleId);
        for (UUID stone : stones.subList(0, FIRE_PIT_STONES)) items.retire(stone, occurredAt, "CONSUMED_FOR_CONSTRUCTION", "field_stone");
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','STONE_FIRE_PIT'))", projectId, occurred);
        return true;
    }

    /** Line stock a trip-line can be strung from, best/strongest first (#126/#127 camp alarm). */
    private static final String[] ALARM_LINE = {"withy_rope", "fiber_cordage", "plant_fiber"};
    /** Anything that clatters a warning when the line is knocked — hung to sound off an approach. */
    /**
     * What can be hung on the trip-line to sound it. The warning rattle comes first because it is the only one of
     * these actually made for the job — the catalogue calls it "a rattle strung to warn of approach" — and it was
     * missing from this list entirely, so a Chronicle could cut one and then be told they had nothing to hang.
     * The rest are the improvisations you use when you have not made one.
     */
    private static final String[][] ALARM_CLATTER = {{"warning_rattle", "a strung rattle"}, {"animal_bone", "knocking bones"}, {"deer_antler", "antler"}, {"dry_branch", "hung branches"}};

    /**
     * String a perimeter trip-line alarm here (#126/#127): a length of line strung low across the approaches
     * with anything that clatters — bone, antler, dry branches — hung from it, so nothing crosses into the camp
     * unheard. It is a real, persistent CAMP_ALARM construction; while it stands, {@link
     * com.devosphere.draugr.ecology.WildlifeEncounterService#passiveEncounter} robs a stalking predator of its
     * surprise (the ambush chance drops), turning a fatal ambush into a warning the Chronicle can act on. It
     * grants no protection of its own — it buys warning time, nothing more. Fails grounded with no line or no
     * clatter to hand; re-strings an existing alarm here rather than stacking a second.
     */
    @Transactional
    public String[] buildCampAlarm(UUID chronicle, UUID location, Instant at) {
        // Re-hanging an alarm that already stands here needs only fresh clatter — the line is already strung —
        // so resolve that case before demanding a new length of line the refresh would never consume.
        String clatter = null, clabel = null; for (String[] c : ALARM_CLATTER) if (items.hasAtLeast(chronicle, c[0], 1)) { clatter = c[0]; clabel = c[1]; break; }
        if (clatter == null) return new String[]{"FAILED", "You have nothing to hang on the line that would sound a warning — a rattle made for it, or bone, antler, or dry branches to knock together."};
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='CAMP_ALARM' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        Timestamp ts = Timestamp.from(at);
        if (existing != null) {
            if (!items.consumeOne(chronicle, clatter, at)) throw new IllegalStateException("Reachable alarm material changed during the action.");
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'ALARM_RESTRUNG',jsonb_build_object('clatter',?))", existing, ts, clatter);
            return new String[]{"SUCCEEDED", "You re-string the trip-line and re-hang the " + clabel + ", and it stands taut across the approach again."};
        }
        String line = null; for (String l : ALARM_LINE) if (items.hasAtLeast(chronicle, l, 1)) { line = l; break; }
        if (line == null) return new String[]{"FAILED", "You have no line to string a trip-line with; nothing you carry will stretch taut between two stakes."};
        if (!items.consumeOne(chronicle, line, at)) throw new IllegalStateException("Reachable line changed during the action.");
        items.consumeOne(chronicle, clatter, at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Perimeter trip-line alarm',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'CAMP_ALARM','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','CAMP_ALARM','line',?,'clatter',?))", id, ts, line, clatter);
        return new String[]{"SUCCEEDED", "You string a line low across the approaches and hang " + clabel + " from it, so nothing crosses into the camp without knocking a warning."};
    }

    /** Withies for a woven wattle wall, strongest first — cut and woven between stakes with a blade (#127). */
    private static final String[] WATTLE_WITHY = {"hazel_rod", "willow_branch"};
    /** Lashing to bind a piled brush fence together (#127). */
    private static final String[] BRUSH_BIND = {"withy_rope", "fiber_cordage", "plant_fiber"};

    /**
     * Raise (or mend) a perimeter fence here (#127, EPIC #123): a physical barrier between the camp and a
     * predator's rush — the barrier layer the defence catalogue lacked alongside the alarm (warning) and the
     * escape (flight). A woven WATTLE_FENCE — withies cut and woven between stakes, needing a blade — stands
     * stronger than a piled BRUSH_FENCE of dead branches lashed together, and {@link
     * com.devosphere.draugr.ecology.WildlifeEncounterService#passiveEncounter} reads the stronger wall as the
     * greater deterrent. It is no fortress: it buys time and turns many a rush aside, nothing more. Fails
     * grounded with no barrier stock to hand; mends an existing fence here rather than stacking a second.
     */
    @Transactional
    public String[] buildFence(UUID chronicle, UUID location, String text, Instant at) {
        String v = text.toLowerCase(java.util.Locale.ROOT);
        boolean forceBrush = v.contains("brush");
        boolean forceWattle = v.contains("wattle");
        Timestamp ts = Timestamp.from(at);
        // Mend a fence that already stands here before raising a second — a top-up of its own stock.
        java.util.Map<String,Object> existing = jdbc.query(
            "SELECT cp.object_id AS id, cp.project_kind AS kind FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind IN ('BRUSH_FENCE','WATTLE_FENCE') AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject("id", UUID.class), "kind", rs.getString("kind")) : null, location);
        if (existing != null) {
            String kind = (String) existing.get("kind");
            if ("WATTLE_FENCE".equals(kind)) {
                String w = null; for (String x : WATTLE_WITHY) if (items.hasAtLeast(chronicle, x, 2)) { w = x; break; }
                if (w == null) return new String[]{"FAILED", "The wattle has gaps you cannot close — you have no withies to hand to mend it."};
                items.consumeOne(chronicle, w, at); items.consumeOne(chronicle, w, at);
            } else {
                if (!items.hasAtLeast(chronicle, "dry_branch", 2)) return new String[]{"FAILED", "The brush wall has thinned, and you have no branches to hand to pack it out again."};
                items.consumeOne(chronicle, "dry_branch", at); items.consumeOne(chronicle, "dry_branch", at);
            }
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing.get("id"));
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'FENCE_MENDED',jsonb_build_object('projectKind',?))", existing.get("id"), ts, kind);
            return new String[]{"SUCCEEDED", "You work along the line of the fence, packing out the gaps until it stands whole across the approach again."};
        }
        // Raise a new fence: a woven wattle if there are withies and a blade to cut them, else a piled brush wall.
        String withy = null; for (String x : WATTLE_WITHY) if (items.hasAtLeast(chronicle, x, 4)) { withy = x; break; }
        boolean canWattle = !forceBrush && withy != null && items.hasCuttingTool(chronicle);
        if (canWattle) {
            for (int i = 0; i < 4; i++) items.consumeOne(chronicle, withy, at);
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Wattle perimeter fence',?)", id, location);
            jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'WATTLE_FENCE','COMPLETED',100,?,?)", id, ts, chronicle);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','WATTLE_FENCE','withy',?))", id, ts, withy);
            return new String[]{"SUCCEEDED", "You drive a line of stakes and weave the withies between them into a taut wattle wall — a barrier a rushing animal must break before it reaches you."};
        }
        if (forceWattle) return new String[]{"FAILED", "A wattle wall wants cut withies — hazel or willow rods — and a blade to work them, and you are short of one or the other."};
        if (items.hasAtLeast(chronicle, "dry_branch", 4)) {
            String bind = null; for (String b : BRUSH_BIND) if (items.hasAtLeast(chronicle, b, 1)) { bind = b; break; }
            if (bind == null) return new String[]{"FAILED", "You have branches enough, but nothing to lash them with, and they will not hold together on their own."};
            for (int i = 0; i < 4; i++) items.consumeOne(chronicle, "dry_branch", at);
            items.consumeOne(chronicle, bind, at);
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Brush perimeter fence',?)", id, location);
            jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'BRUSH_FENCE','COMPLETED',100,?,?)", id, ts, chronicle);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','BRUSH_FENCE','bind',?))", id, ts, bind);
            return new String[]{"SUCCEEDED", "You pile dead branches into a low barrier and lash them fast — a rough brush fence a rushing animal must break through, not simply cross."};
        }
        return new String[]{"FAILED", "You have nothing to raise a fence from — piled brushwood to lash, or withies and a blade to weave a wattle wall."};
    }

    /**
     * Raise an animal pen (#100/#108): a ring of posts and lashed rails to keep tamed stock. A field structure like a
     * fence — one to a place. While it stands, a beast whose keeper is here recovers its draft-fatigue each turn even
     * as the keeper works (PhysicalItemService.restPennedDraftBeasts), so the pen keeps the draft team fresh.
     */
    @Transactional
    public String[] buildPen(UUID chronicle, UUID location, String text, Instant at) {
        Timestamp ts = Timestamp.from(at);
        // THIS REFUSAL IS NOW THE GENERAL RULE (#77/V432). It used to count ANIMAL_PEN rows alone, and was the
        // only footprint rule in the game. construction_kind.takes_the_whole_ground now carries it for seven
        // kinds — the pen, the bull yard, the goat fold, the poultry and waterfowl runs, the wallow and the
        // pool — and AssemblyService reads the same flag, so a pen cannot be ringed around a fold either.
        //
        // The wording is kept because it was already right; only what it counts has widened.
        String takingIt = jdbc.query(
            "SELECT lower(ck.display_name) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' " +
            "AND ck.takes_the_whole_ground ORDER BY w.created_at LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, location);
        if (takingIt != null) return new String[]{"FAILED", "A " + takingIt + " already takes this ground; "
            + "there is no room to ring another around it."};
        if (!items.hasAtLeast(chronicle, "dry_branch", 8))
            return new String[]{"FAILED", "A pen wants a ring of stout posts — eight sound branches at least — and you have not the wood to hand."};
        String bind = null; for (String b : BRUSH_BIND) if (items.hasAtLeast(chronicle, b, 2)) { bind = b; break; }
        if (bind == null) return new String[]{"FAILED", "You have the posts, but nothing to lash the rails with; laid across, they roll off at a touch."};
        for (int i = 0; i < 8; i++) items.consumeOne(chronicle, "dry_branch", at);
        items.consumeOne(chronicle, bind, at); items.consumeOne(chronicle, bind, at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Animal pen',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,integrity_percent,built_by) VALUES (?,'ANIMAL_PEN','COMPLETED',100,?,100,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','ANIMAL_PEN','bind',?))", id, ts, bind);
        return new String[]{"SUCCEEDED", "You set a ring of posts and lash rails between them into a stout pen — ground your tamed beasts can be kept in, resting easy behind the rails while you are about other work."};
    }

    /** Tall straight poles a lookout stand is raised on, best first (#127). */
    private static final String[] LOOKOUT_POLE = {"hazel_rod", "willow_branch"};

    /**
     * Raise (or mend) a lookout here (#127, EPIC #123): a lashed stand of poles a Chronicle climbs to lift the
     * eye above the near treeline. It is not defence and not shelter — it changes what can be SEEN: {@link
     * com.devosphere.draugr.ecology.WildlifeEncounterService#scoutBoundary} reads a completed lookout at the
     * chunk and, from its height, reports danger a full second chunk out along each way (and always in full
     * detail), so a predator two tiles off is seen while there is still room to plan around it. Wants straight
     * poles, a blade to trim them, and a lashing; mends an existing lookout here rather than raising a second.
     */
    @Transactional
    public String[] buildLookout(UUID chronicle, UUID location, Instant at) {
        Timestamp ts = Timestamp.from(at);
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='LOOKOUT' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (existing != null) {
            String pole = null; for (String p : LOOKOUT_POLE) if (items.hasAtLeast(chronicle, p, 1)) { pole = p; break; }
            if (pole == null) return new String[]{"FAILED", "The lookout has weathered loose, and you have no poles to hand to make it fast again."};
            items.consumeOne(chronicle, pole, at);
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'LOOKOUT_MENDED',jsonb_build_object('projectKind','LOOKOUT'))", existing, ts);
            return new String[]{"SUCCEEDED", "You re-lash the loosened poles until the lookout stands firm enough to climb again."};
        }
        String pole = null; for (String p : LOOKOUT_POLE) if (items.hasAtLeast(chronicle, p, 4)) { pole = p; break; }
        if (pole == null) return new String[]{"FAILED", "A lookout wants tall, straight poles to raise a stand on — hazel or willow rods — and you have too few."};
        if (!items.hasCuttingTool(chronicle)) return new String[]{"FAILED", "You have the poles, but no blade to cut and trim them to a stand that will bear your weight."};
        String bind = null; for (String b : BRUSH_BIND) if (items.hasAtLeast(chronicle, b, 1)) { bind = b; break; }
        if (bind == null) return new String[]{"FAILED", "You have poles enough, but nothing to lash them fast with, and they will not stand on their own."};
        for (int i = 0; i < 4; i++) items.consumeOne(chronicle, pole, at);
        items.consumeOne(chronicle, bind, at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Raised lookout',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'LOOKOUT','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','LOOKOUT','pole',?))", id, ts, pole);
        return new String[]{"SUCCEEDED", "You raise and lash a stand of poles into a lookout you can climb — from its height the near treeline no longer hides what moves beyond it."};
    }

    /** Roofing to keep the rain off a fuel rack, best first (#127). */
    private static final String[] RACK_COVER = {"bark_sheet", "thatch_bundle", "reed_bundle"};

    /**
     * Raise (or mend) a covered fuel rack here (#127, EPIC #123): a low stand that lifts kindling and firewood
     * off the wet ground and roofs it over, so there is dry fuel to start a fire from even when the sky is
     * against you. {@link com.devosphere.draugr.action.ChronicleActionService} reads a completed rack at the
     * chunk and eases the heavy rain/storm penalty on an ignition attempt (dry kindling still takes a spark).
     * It changes nothing in fair weather. Wants poles, a blade, a roof of bark or thatch, and a lashing; mends
     * an existing rack here rather than raising a second.
     */
    @Transactional
    public String[] buildFuelRack(UUID chronicle, UUID location, Instant at) {
        Timestamp ts = Timestamp.from(at);
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='FUEL_RACK' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (existing != null) {
            String cover = null; for (String c : RACK_COVER) if (items.hasAtLeast(chronicle, c, 1)) { cover = c; break; }
            if (cover == null) return new String[]{"FAILED", "The rack's roof has blown loose, and you have nothing to re-lay it with — bark, thatch, or reed."};
            items.consumeOne(chronicle, cover, at);
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'FUEL_RACK_MENDED',jsonb_build_object('projectKind','FUEL_RACK'))", existing, ts);
            return new String[]{"SUCCEEDED", "You re-lay the cover over the fuel rack until the store beneath it is dry and sheltered again."};
        }
        String pole = null; for (String p : LOOKOUT_POLE) if (items.hasAtLeast(chronicle, p, 3)) { pole = p; break; }
        if (pole == null) return new String[]{"FAILED", "A fuel rack wants poles to stand it on off the wet ground — hazel or willow rods — and you have too few."};
        if (!items.hasCuttingTool(chronicle)) return new String[]{"FAILED", "You have the poles, but no blade to cut and fit them into a frame that will stand."};
        String cover = null; for (String c : RACK_COVER) if (items.hasAtLeast(chronicle, c, 2)) { cover = c; break; }
        if (cover == null) return new String[]{"FAILED", "You have the frame, but nothing to roof it with; the rain would come straight through."};
        String bind = null; for (String b : BRUSH_BIND) if (items.hasAtLeast(chronicle, b, 1)) { bind = b; break; }
        if (bind == null) return new String[]{"FAILED", "You have poles and a cover, but nothing to lash them fast with; the first wind would lift the cover away."};
        for (int i = 0; i < 3; i++) items.consumeOne(chronicle, pole, at);
        for (int i = 0; i < 2; i++) items.consumeOne(chronicle, cover, at);
        items.consumeOne(chronicle, bind, at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Covered fuel rack',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'FUEL_RACK','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','FUEL_RACK','pole',?,'cover',?))", id, ts, pole, cover);
        return new String[]{"SUCCEEDED", "You raise a low rack off the wet ground and roof it over — a dry store of kindling and fuel that will take a spark when the sodden ground will not."};
    }

    /** Screen and cover material for a latrine, best first (#127). */
    private static final String[] LATRINE_SCREEN = {"reed_bundle", "thatch_bundle", "dry_grass_bundle"};

    /**
     * Dig (or freshen) a camp latrine and refuse pit here (#127/#218): a pit dug well away from where a Chronicle
     * eats and sleeps, screened for privacy, that keeps filth out of the living space. {@link
     * com.devosphere.draugr.chronicle.ChroniclePhysiologyService} reads a completed latrine at the chunk and
     * halves the passive hygiene loss while one stands there, which in turn eases the low-hygiene illness
     * pressure — a clean camp is a healthier one. Wants a digging implement and a screen of reed, thatch, or
     * grass; mends an existing latrine here rather than digging a second.
     */
    @Transactional
    public String[] buildLatrine(UUID chronicle, UUID location, Instant at) {
        Timestamp ts = Timestamp.from(at);
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='LATRINE' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (existing != null) {
            String screen = null; for (String s : LATRINE_SCREEN) if (items.hasAtLeast(chronicle, s, 1)) { screen = s; break; }
            if (screen == null) return new String[]{"FAILED", "The latrine screen has fallen in, and you have no reed, thatch, or grass to re-set it."};
            items.consumeOne(chronicle, screen, at);
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'LATRINE_MENDED',jsonb_build_object('projectKind','LATRINE'))", existing, ts);
            return new String[]{"SUCCEEDED", "You clear and re-screen the pit until it is decent and sound again."};
        }
        if (items.diggingTool(chronicle) == null)
            return new String[]{"FAILED", "A latrine wants a pit dug, and your bare hands will not break this ground deep enough."};
        String screen = null; for (String s : LATRINE_SCREEN) if (items.hasAtLeast(chronicle, s, 2)) { screen = s; break; }
        if (screen == null) return new String[]{"FAILED", "You can dig the pit, but have nothing to screen it with; it would stand open to anyone passing. "
            + items.sayTheBill(chronicle, "a camp latrine", STRUCTURE_BILLS.get("LATRINE"), null)[1]};
        for (int i = 0; i < 2; i++) items.consumeOne(chronicle, screen, at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Camp latrine',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'LATRINE','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','LATRINE','screen',?))", id, ts, screen);
        return new String[]{"SUCCEEDED", "You dig a deep pit well downwind of the camp and screen it round — a place to keep filth away from where you eat and sleep."};
    }

    /**
     * Cut (or re-daub) a roof smoke-vent in an enclosing shelter here (#219 hazard-emission mitigation; extends the
     * #198 enclosed-fire smoke model). Woodsmoke from an unvented fire in an enclosed shelter fouls the air and
     * pushes a Chronicle toward illness; a hole cut through the roof lets it rise and leave. {@link
     * com.devosphere.draugr.chronicle.ChroniclePhysiologyService} reads a completed SMOKE_VENT at the chunk as
     * venting the smoke — the terminal payoff for the build. A smoke-hole only means anything cut into a roof, so it
     * requires an enclosing shelter already standing; a blade to cut the opening; and clay to daub the rim so sparks
     * do not catch the thatch. It weathers and, unmended, fails like the other field structures (#220).
     */
    @Transactional
    public String[] buildSmokeVent(UUID chronicle, UUID location, Instant at) {
        Timestamp ts = Timestamp.from(at);
        boolean enclosed = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND " + com.devosphere.draugr.construction.Shelters.ENCLOSING + " " +
            "AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, location));
        if (!enclosed) return new String[]{"FAILED", "A smoke-vent is a hole cut through a roof, and there is no shelter standing here to cut one in — raise an enclosing shelter first."};
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='SMOKE_VENT' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (existing != null) {
            if (!items.hasAtLeast(chronicle, "clay_lump", 1)) return new String[]{"FAILED", "The vent's daubed rim has crumbled and needs re-lining, but you have no clay to daub it with."};
            items.consumeOne(chronicle, "clay_lump", at);
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'SMOKE_VENT_MENDED',jsonb_build_object('projectKind','SMOKE_VENT'))", existing, ts);
            return new String[]{"SUCCEEDED", "You re-daub the vent's rim with fresh clay until it draws clean and sound again."};
        }
        if (!items.hasCuttingTool(chronicle)) return new String[]{"FAILED", "Cutting a smoke-hole through the roof wants a blade, and you have none to open one with."};
        if (!items.hasAtLeast(chronicle, "clay_lump", 1)) return new String[]{"FAILED", "You can cut the hole, but have nothing to daub its rim with, and bare thatch round a smoke hole takes the first spark."};
        items.consumeOne(chronicle, "clay_lump", at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Roof smoke-vent',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'SMOKE_VENT','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','SMOKE_VENT'))", id, ts);
        return new String[]{"SUCCEEDED", "You cut a hole through the roof over the hearth and daub its rim with clay. The smoke finds it and rises out, and the air beneath clears."};
    }

    /** Wall infill for a tool shed, best first — the same withies a wattle fence is woven from. */
    private static final String[] SHED_WALL = {"hazel_rod", "willow_branch"};

    // ---- WHAT EACH CAMP STRUCTURE TAKES (#1152). Each builder above checks its bill in its own code; these are
    // the same lines, built from the same constant lists, so a question about a latrine is answered from what
    // digging one actually wants. Kept beside the constants they read: a change to a builder's counts must be
    // made here too, because nothing but this comment ties the two together.
    private static PhysicalItemService.Need ofAny(int n, String... keys) { return PhysicalItemService.Need.of(n, keys); }
    private static final PhysicalItemService.Need BLADE = PhysicalItemService.Need.tool("CUTTING");
    private static String[] firstOf(String[][] pairs) { String[] k = new String[pairs.length]; for (int i = 0; i < pairs.length; i++) k[i] = pairs[i][0]; return k; }

    /** {kind, how it is said, the words that name it}. Tested longest-first in the order listed. */
    static final String[][] STRUCTURE_NAMES = {
        {"TOOL_SHED", "a tool shed", "tool shed|toolshed|tool-shed|tool store|tool hut|storage shed|store shed|storage hut"},
        {"STORAGE_AREA", "a raised store", "storage area|store area|storage pen|storehouse|store house|resource store|supply store|storage platform"},
        {"FUEL_RACK", "a fuel rack", "fuel rack|wood rack|firewood rack|log rack|kindling rack|woodshed|wood shelter"},
        {"SMOKE_VENT", "a smoke-vent", "smoke vent|smoke hole|smokehole|smoke-hole|smoke-vent|roof vent"},
        {"LATRINE", "a camp latrine", "latrine|privy|cesspit|cess pit|refuse pit|waste pit|rubbish pit|toilet pit"},
        {"LOOKOUT", "a lookout", "lookout|look-out|watch post|watchtower|watch tower|watch platform|watch stand"},
        {"CAMP_ALARM", "a camp alarm", "camp alarm|alarm line|trip line|trip-line|tripwire|trip wire|warning line|noise line"},
        {"PEN", "a stock pen", "pen|pens|paddock|corral|animal enclosure|livestock enclosure"},
        {"FENCE", "a perimeter fence", "fence|fences|palisade|stockade"}};

    static final java.util.Map<String, List<List<PhysicalItemService.Need>>> STRUCTURE_BILLS = java.util.Map.of(
        "CAMP_ALARM", List.of(List.of(ofAny(1, ALARM_LINE), ofAny(1, firstOf(ALARM_CLATTER)))),
        // Wattle first, as buildFence tries it; a piled brush wall when there are no withies or no blade.
        "FENCE", List.of(List.of(ofAny(4, WATTLE_WITHY), BLADE), List.of(ofAny(4, "dry_branch"), ofAny(1, BRUSH_BIND))),
        "PEN", List.of(List.of(ofAny(8, "dry_branch"), ofAny(2, BRUSH_BIND))),
        "LOOKOUT", List.of(List.of(ofAny(4, LOOKOUT_POLE), BLADE, ofAny(1, BRUSH_BIND))),
        "FUEL_RACK", List.of(List.of(ofAny(3, LOOKOUT_POLE), BLADE, ofAny(2, RACK_COVER), ofAny(1, BRUSH_BIND))),
        "LATRINE", List.of(List.of(PhysicalItemService.Need.tool("DIG"), ofAny(2, LATRINE_SCREEN))),
        "SMOKE_VENT", List.of(List.of(BLADE, ofAny(1, "clay_lump"))),
        "TOOL_SHED", List.of(List.of(ofAny(4, LOOKOUT_POLE), BLADE, ofAny(4, SHED_WALL), ofAny(2, RACK_COVER), ofAny(2, BRUSH_BIND))),
        "STORAGE_AREA", List.of(List.of(ofAny(4, LOOKOUT_POLE), BLADE, ofAny(2, RACK_COVER), ofAny(2, BRUSH_BIND))));

    /** The kind of camp structure a sentence names, as whole words, or null. */
    public static String structureNamedIn(String text) {
        String v = " " + (text == null ? "" : text.toLowerCase(java.util.Locale.ROOT)).replaceAll("[^a-z-]+", " ").trim() + " ";
        for (String[] s : STRUCTURE_NAMES)
            for (String name : s[2].split("\\|"))
                if (v.contains(" " + name + " ")) return s[0];
        return null;
    }

    /**
     * WHAT A CAMP STRUCTURE TAKES, asked rather than built (#1152). Live: `What materials do I need for a latrine
     * screen?` dug at a latrine for forty minutes and answered only that there was nothing to screen it with,
     * naming neither the choices nor the count. Null when the sentence names no structure of these.
     */
    @Transactional(readOnly = true)
    public String[] whatItTakes(UUID chronicle, UUID location, String text) {
        String kind = structureNamedIn(text);
        if (kind == null) return null;
        String name = null;
        for (String[] s : STRUCTURE_NAMES) if (s[0].equals(kind)) name = s[1];
        String also = null;
        if (kind.equals("SMOKE_VENT")) {
            boolean enclosed = location != null && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
                "WHERE w.current_location_id=? AND " + Shelters.ENCLOSING + " " +
                "AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, location));
            also = "It is cut through the roof of an enclosing shelter, " + (enclosed ? "and one stands here." : "and none stands here yet.");
        }
        return items.sayTheBill(chronicle, name, STRUCTURE_BILLS.get(kind), also);
    }

    /**
     * Raise (or re-roof) a camp tool shed here (#207 heritage TOOL_SHED, "reduces preparation time and loss"): a
     * standing frame walled in wattle and roofed over, where tools and made stock are kept to hand and out of the
     * weather instead of being fetched and hunted for at the start of every job. {@link
     * com.devosphere.draugr.action.ChronicleActionService} reads a completed tool shed at the chunk and shortens
     * the setting-up of fabrication and repair while one stands — the terminal payoff for the build. A substantial
     * structure: a pole frame, wattle walls, a roof cover, and cordage to lash it, plus a blade to fit the frame;
     * re-lays the roof on an existing shed here rather than raising a second. It weathers and, unmended, collapses
     * like the other field structures (#220).
     */
    @Transactional
    public String[] buildToolShed(UUID chronicle, UUID location, Instant at) {
        Timestamp ts = Timestamp.from(at);
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='TOOL_SHED' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (existing != null) {
            String cover = null; for (String c : RACK_COVER) if (items.hasAtLeast(chronicle, c, 1)) { cover = c; break; }
            if (cover == null) return new String[]{"FAILED", "The shed's roof has weathered through, and you have nothing to re-lay it with — bark, thatch, or reed."};
            items.consumeOne(chronicle, cover, at);
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'TOOL_SHED_MENDED',jsonb_build_object('projectKind','TOOL_SHED'))", existing, ts);
            return new String[]{"SUCCEEDED", "You re-lay the roof and firm the walls until the tool shed is dry and sound again."};
        }
        String pole = null; for (String p : LOOKOUT_POLE) if (items.hasAtLeast(chronicle, p, 4)) { pole = p; break; }
        if (pole == null) return new String[]{"FAILED", "A tool shed wants stout poles for its frame — hazel or willow rods — and you have too few."};
        if (!items.hasCuttingTool(chronicle)) return new String[]{"FAILED", "You have the poles, but no blade to cut and fit them into a frame that will stand."};
        String wall = null; for (String w : SHED_WALL) if (items.hasAtLeast(chronicle, w, 4)) { wall = w; break; }
        if (wall == null) return new String[]{"FAILED", "You have the frame, but nothing to wall it in with; the wind goes straight through it."};
        String cover = null; for (String c : RACK_COVER) if (items.hasAtLeast(chronicle, c, 2)) { cover = c; break; }
        if (cover == null) return new String[]{"FAILED", "You have the frame and walls, but nothing to roof it with; it would keep off nothing that falls."};
        String bind = null; for (String b : BRUSH_BIND) if (items.hasAtLeast(chronicle, b, 2)) { bind = b; break; }
        if (bind == null) return new String[]{"FAILED", "You have frame, walls, and roof, but nothing to lash it all fast with; it would not stand the first hard wind."};
        for (int i = 0; i < 4; i++) items.consumeOne(chronicle, pole, at);
        for (int i = 0; i < 4; i++) items.consumeOne(chronicle, wall, at);
        for (int i = 0; i < 2; i++) items.consumeOne(chronicle, cover, at);
        for (int i = 0; i < 2; i++) items.consumeOne(chronicle, bind, at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Tool shed',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'TOOL_SHED','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','TOOL_SHED','pole',?,'wall',?,'cover',?))", id, ts, pole, wall, cover);
        return new String[]{"SUCCEEDED", "You raise a stout little shed of frame, wattle, and roof — a dry place to keep your tools and made stock to hand, so no job begins with hunting for them."};
    }

    /**
     * Raise (or re-roof) a camp resource store here (#207 heritage STORAGE_AREA, "logistics"): a raised, covered
     * stockpile pen where a Chronicle sets down what they bring in instead of carrying it on the body. {@link
     * com.devosphere.draugr.ecology.WildlifeEncounterService} reads a completed store at the chunk and ends the
     * fresh-kill predator draw while a Chronicle stands there — a home camp with a proper larder is somewhere a
     * kill can be brought back to without turning the ground into an ambush. Wants a pole frame, a roof cover, and
     * cordage, plus a blade to fit the frame; re-lays the roof on an existing store here rather than raising a
     * second. Weathers and collapses unmended like the other field structures (#220).
     */
    @Transactional
    public String[] buildStorageArea(UUID chronicle, UUID location, Instant at) {
        Timestamp ts = Timestamp.from(at);
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='STORAGE_AREA' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (existing != null) {
            String cover = null; for (String c : RACK_COVER) if (items.hasAtLeast(chronicle, c, 1)) { cover = c; break; }
            if (cover == null) return new String[]{"FAILED", "The store's cover has weathered through, and you have nothing to re-lay it with — bark, thatch, or reed."};
            items.consumeOne(chronicle, cover, at);
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'STORAGE_AREA_MENDED',jsonb_build_object('projectKind','STORAGE_AREA'))", existing, ts);
            return new String[]{"SUCCEEDED", "You re-lay the cover over the store until what it holds is dry and sheltered again."};
        }
        String pole = null; for (String p : LOOKOUT_POLE) if (items.hasAtLeast(chronicle, p, 4)) { pole = p; break; }
        if (pole == null) return new String[]{"FAILED", "A store wants stout poles to raise it off the wet ground — hazel or willow rods — and you have too few."};
        if (!items.hasCuttingTool(chronicle)) return new String[]{"FAILED", "You have the poles, but no blade to cut and fit them into a frame that will stand."};
        String cover = null; for (String c : RACK_COVER) if (items.hasAtLeast(chronicle, c, 2)) { cover = c; break; }
        if (cover == null) return new String[]{"FAILED", "You have the frame, but nothing to roof it with; whatever you stored beneath it would take the weather."};
        String bind = null; for (String b : BRUSH_BIND) if (items.hasAtLeast(chronicle, b, 2)) { bind = b; break; }
        if (bind == null) return new String[]{"FAILED", "You have poles and a cover, but nothing to lash them fast with; the first wind would lift the cover away."};
        for (int i = 0; i < 4; i++) items.consumeOne(chronicle, pole, at);
        for (int i = 0; i < 2; i++) items.consumeOne(chronicle, cover, at);
        for (int i = 0; i < 2; i++) items.consumeOne(chronicle, bind, at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Resource store',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'STORAGE_AREA','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','STORAGE_AREA','pole',?,'cover',?))", id, ts, pole, cover);
        return new String[]{"SUCCEEDED", "You raise a covered store off the wet ground — a place to set down what you bring in, so a fresh kill goes to the larder instead of riding on your back through the woods."};
    }

    /** Bedding material a bed can be laid from, best first — all reachable first-era plant stock (#71 make_bed). */
    private static final String[][] BEDDING = {{"straw_bundle","straw"},{"reed_bundle","reed"},{"thatch_bundle","thatch"},{"plant_fiber","plant fibre"},{"reed_mat","reed matting"},{"cattail_stalk","cattail"},{"water_lily_pad","dry lily pads"},{"dry_grass_bundle","dry grass"},{"big_leaf","leaves"},{"moss_bundle","moss"}};

    /**
     * Lay (or freshen) a bedding pallet here (#71 make_bed): a persistent GROUND_BED construction gathered from
     * carried plant stock. It is not shelter — it does not stop weather — but a body off the cold, wet ground
     * sleeps less broken, and the exposure model reads the bed from its completed form, not from having tried.
     * Fails grounded with no bedding stuff to hand; refreshes an existing bed here rather than stacking a second.
     */
    @Transactional
    public String[] makeBed(UUID chronicle, UUID location, Instant at) { return makeBed(chronicle, location, at, null); }

    /**
     * Make or freshen the bed, laying over it any hides or pelts the sentence names (#1169). Chronicle 60 asked to
     * "line my sleeping place" with its fox pelts and an animal hide, "keeping the fur between my body and the cold
     * ground". A hide is not plant stock, and is not used up by being lain on: it is taken out of the pack and laid on
     * the bed, where it stays and can be taken up again. A bed of hides alone is a bed. Nothing named and not carried
     * is pretended.
     */
    @Transactional
    public String[] makeBed(UUID chronicle, UUID location, Instant at, String text) {
        java.util.List<java.util.Map<String, Object>> hides = hidesNamedIn(chronicle, text);
        String used = null, label = null;
        for (String[] b : BEDDING) if (items.hasAtLeast(chronicle, b[0], 1)) { used = b[0]; label = b[1]; break; }
        if (used == null && !hides.isEmpty()) return aBedOfHides(chronicle, location, at, hides);
        if (used == null) return new String[]{"FAILED", "You cast about for something soft and dry to lie on, but you have nothing to make a bed of — no grass, reed, straw, or fibre to hand."};
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='GROUND_BED' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (!items.consumeOne(chronicle, used, at)) throw new IllegalStateException("Reachable bedding material changed during the action.");
        Timestamp ts = Timestamp.from(at);
        if (existing != null) {
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'BEDDING_REFRESHED',jsonb_build_object('material',?))", existing, ts, used);
            return new String[]{"SUCCEEDED", "You work fresh " + label + " into the bedding, and the bed lies dry and springing again."
                + laidOver(location, at, hides)};
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Bedding pallet',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'GROUND_BED','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','GROUND_BED','material',?))", id, ts, used);
        return new String[]{"SUCCEEDED", "You gather " + label + " into a thick, dry pallet and lay it out — a place to sleep up off the bare cold ground."
            + laidOver(location, at, hides)};
    }

    /** The hides and pelts the sentence names that the Chronicle carries, every one of each kind named (#1169). */
    private java.util.List<java.util.Map<String, Object>> hidesNamedIn(UUID chronicle, String text) {
        if (text == null) return java.util.List.of();
        String v = text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String, Object>> carried = jdbc.queryForList(
            "SELECT w.id, ii.item_key, d.display_name FROM item_instance ii JOIN world_object w ON w.id=ii.object_id " +
            "  JOIN item_definition d ON d.item_key=ii.item_key " +
            " WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND ii.item_key ~ '(pelt|hide)$' ORDER BY ii.item_key, w.id", chronicle);
        // The one naming reader (howWellNamed): a kind said in full ("fox pelts", "animal hide") is taken before the
        // family word ("the hides"), so naming two kinds does not sweep up a third; the family word alone means all.
        java.util.List<java.util.Map<String, Object>> named = new java.util.ArrayList<>(), family = new java.util.ArrayList<>();
        for (java.util.Map<String, Object> h : carried) {
            int how = PhysicalItemService.howWellNamed(v, (String) h.get("display_name"), (String) h.get("item_key"));
            if (how >= 2) named.add(h); else if (how == 1) family.add(h);
        }
        if (!named.isEmpty()) return named;
        if (!family.isEmpty()) return family;
        return v.matches("(?s).*\\b(?:furs|skins)\\b.*") ? carried : named;
    }

    /** Lay each hide on the bed: out of the pack, on the ground here, still itself (#1169). Said, or "". */
    private String laidOver(UUID location, Instant at, java.util.List<java.util.Map<String, Object>> hides) {
        if (hides.isEmpty()) return "";
        java.util.Map<String, Integer> laid = new java.util.LinkedHashMap<>();
        for (java.util.Map<String, Object> h : hides)
            if (items.drop((UUID) h.get("id"), location, at))
                laid.merge(((String) h.get("display_name")).toLowerCase(java.util.Locale.ROOT), 1, Integer::sum);
        if (laid.isEmpty()) return "";
        java.util.List<String> said = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Integer> e : laid.entrySet())
            said.add(e.getValue() == 1 ? "the " + e.getKey() : "the " + e.getValue() + " " + PhysicalItemService.pluralOf(e.getKey()));
        String list = said.size() == 1 ? said.get(0) : String.join(", ", said.subList(0, said.size() - 1)) + " and " + said.get(said.size() - 1);
        return " Over it you lay " + list + ", fur and flesh side as they will lie best, so there is hide between you and the "
            + "ground. They stay with the bed, and are yours to take up again.";
    }

    /** A bed of hides alone, with no plant stock to hand (#1169): a bed all the same. */
    private String[] aBedOfHides(UUID chronicle, UUID location, Instant at, java.util.List<java.util.Map<String, Object>> hides) {
        Timestamp ts = Timestamp.from(at);
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='GROUND_BED' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        if (existing == null) {
            existing = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Bedding pallet',?)", existing, location);
            jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'GROUND_BED','COMPLETED',100,?,?)", existing, ts, chronicle);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','GROUND_BED','material','hides'))", existing, ts);
            return new String[]{"SUCCEEDED", "You have no grass or reed to hand, so the hides are the bed." + laidOver(location, at, hides)};
        }
        return new String[]{"SUCCEEDED", "The bed is already laid here." + laidOver(location, at, hides)};
    }

    /** Brush/reed/grass a windbreak can be raised from by hand — all bare-hand stock (#195). */
    private static final String[][] WINDBREAK_STOCK = {{"dry_branch","brush"},{"reed_bundle","reed"},{"dry_grass_bundle","grass"},{"thatch_bundle","thatch"},{"straw_bundle","straw"}};

    /**
     * Raise a windbreak here (#195, bare-hand handwork): a low screen of brush, reed, or grass leant and woven
     * against the wind — no tool, no blade. It is not shelter: it turns no rain and has no roof, but out of the
     * wind a fire warms better and rest eases the body more (see ChroniclePhysiologyService.windbreakAt). Fails
     * grounded with not enough of any one brush stock to hand; refreshes an existing windbreak rather than
     * stacking a second.
     */
    @Transactional
    public String[] placeWindbreak(UUID chronicle, UUID location, Instant at) {
        String used = null, label = null;
        for (String[] b : WINDBREAK_STOCK) if (items.hasAtLeast(chronicle, b[0], 3)) { used = b[0]; label = b[1]; break; }
        if (used == null) return new String[]{"FAILED", "You cast about for enough brush or reed to raise a windbreak, but you have not got enough of any one thing to hand."};
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='WINDBREAK' AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location);
        for (int i = 0; i < 3; i++) if (!items.consumeOne(chronicle, used, at)) throw new IllegalStateException("Reachable windbreak material changed during the action.");
        Timestamp ts = Timestamp.from(at);
        if (existing != null) {
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'WINDBREAK_REFRESHED',jsonb_build_object('material',?))", existing, ts, used);
            return new String[]{"SUCCEEDED", "You work fresh " + label + " into the windbreak, and it stands close against the wind again."};
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION','Windbreak',?)", id, location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,'WINDBREAK','COMPLETED',100,?,?)", id, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind','WINDBREAK','material',?))", id, ts, used);
        return new String[]{"SUCCEEDED", "You lean and weave " + label + " into a low screen against the wind — no roof and no wall, but it breaks the worst of the cold off you."};
    }

    /** Bare-hand stock for each partial cover (#195) — all no-blade, no-tool. {itemKey, spokenLabel}. */
    private static final java.util.Map<String, String[][]> COVER_STOCK = java.util.Map.of(
        "SUNSHADE",    new String[][]{{"big_leaf","leaves"},{"thatch_bundle","thatch"},{"dry_grass_bundle","grass"}},
        "RAIN_COVER",  new String[][]{{"bark_sheet","bark"},{"big_leaf","broad leaves"},{"thatch_bundle","thatch"}},
        "GROUNDSHEET", new String[][]{{"bark_sheet","bark"},{"big_leaf","broad leaves"},{"dry_grass_bundle","grass"}},
        "STONE_RING",  new String[][]{{"granite_cobble","cobbles"},{"basalt_cobble","cobbles"}},
        // A perimeter trip-line hung with anything that clatters (#126): strung from cordage, or a fence of dry brush.
        "CAMP_ALARM",  new String[][]{{"fiber_cordage","cordage"},{"dry_branch","dry brush"},{"reed_bundle","reed"}});
    private static final java.util.Map<String, Integer> COVER_QTY = java.util.Map.of(
        "SUNSHADE", 3, "RAIN_COVER", 3, "GROUNDSHEET", 3, "STONE_RING", 4, "CAMP_ALARM", 3);
    private static final java.util.Map<String, String> COVER_NAME = java.util.Map.of(
        "SUNSHADE", "Sunshade", "RAIN_COVER", "Rain cover", "GROUNDSHEET", "Groundsheet", "STONE_RING", "Stone ring", "CAMP_ALARM", "Camp alarm");

    /**
     * Place a bare-hand partial cover here (#195): a leaf sunshade against the sun, a leant rain cover that sheds
     * the worst of a shower, a bark/grass groundsheet off the cold damp ground, or a ring of gathered stones round
     * a fire. No blade, no tool. None of these is secure shelter — a sunshade turns no rain, a rain cover has no
     * walls, a groundsheet turns no weather, a stone ring is not a roof — so each gives only graded, partial relief
     * (see ChroniclePhysiologyService). Fails grounded without enough of any one bare-hand stock to hand; refreshes
     * an existing cover of the same kind rather than stacking a second.
     */
    @Transactional
    public String[] placeCover(UUID chronicle, UUID location, Instant at, String kind) {
        String[][] stock = COVER_STOCK.get(kind);
        if (stock == null) return new String[]{"FAILED", "You are not sure what cover you mean to place."};
        int need = COVER_QTY.get(kind);
        String used = null, label = null;
        for (String[] b : stock) if (items.hasAtLeast(chronicle, b[0], need)) { used = b[0]; label = b[1]; break; }
        if (used == null) return new String[]{"FAILED", "You cast about for enough to raise a " + COVER_NAME.get(kind).toLowerCase() + ", but you have not got enough of any one thing to hand."};
        UUID existing = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind=? AND cp.state='COMPLETED' AND w.lifecycle_state='ACTIVE' LIMIT 1 FOR UPDATE", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location, kind);
        for (int i = 0; i < need; i++) if (!items.consumeOne(chronicle, used, at)) throw new IllegalStateException("Reachable cover material changed during the action.");
        Timestamp ts = Timestamp.from(at);
        String prose = switch (kind) {
            case "SUNSHADE"    -> "You lean and lash " + label + " into a low sunshade overhead — no walls, but it throws a patch of shade off the worst of the sun.";
            case "RAIN_COVER"  -> "You prop " + label + " into a leant cover pitched to shed water — it turns the worst of a shower, though it is no roof and no wall.";
            case "GROUNDSHEET" -> "You spread " + label + " into a groundsheet to lie on — off the cold, wet earth, though it turns no weather above you.";
            case "STONE_RING"  -> "You set " + label + " in a ring where a fire will sit — it holds the embers and throws their heat back, no more.";
            case "CAMP_ALARM"  -> "You string " + label + " across the approaches and hang it with anything that clatters — it will not stop a beast, but nothing crosses it in the dark without warning you first.";
            default            -> "You place the cover.";
        };
        if (existing != null) {
            jdbc.update("UPDATE construction_project SET integrity_percent=100,last_structural_update=? WHERE object_id=?", ts, existing);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'COVER_REFRESHED',jsonb_build_object('projectKind',?,'material',?))", existing, ts, kind, used);
            return new String[]{"SUCCEEDED", "You work fresh " + label + " into the " + COVER_NAME.get(kind).toLowerCase() + ", and it stands as it should again."};
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CONSTRUCTION',?,?)", id, COVER_NAME.get(kind), location);
        jdbc.update("INSERT INTO construction_project (object_id,project_kind,state,progress_percent,completed_at,built_by) VALUES (?,?,'COMPLETED',100,?,?)", id, kind, ts, chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTED',jsonb_build_object('projectKind',?,'material',?))", id, ts, kind, used);
        return new String[]{"SUCCEEDED", prose};
    }

    /**
     * Tend the camp here (#71 maintain_camp): go over what stands, setting decayed constructions a little back
     * toward true and ordering the site around them. Grounded — with nothing built here there is no camp to tend.
     * Its benefit is the real integrity it restores; the small easing of mind is applied by the caller.
     */
    @Transactional
    public String[] maintainCamp(UUID chronicle, UUID location, Instant at) { return maintainCamp(chronicle, location, at, null); }

    /**
     * The same work, told in the words it was asked for (#106).
     *
     * <p>Mucking out a pen IS this: it carries off {@code chunk_refuse}, which is the very thing V299's stock
     * sickness offers "clean ground" as a way out of. So "muck out the pen" routes here rather than to a second
     * implementation that would drift from this one — but it should not be answered <i>"you tidy the camp"</i>,
     * which is a true thing said about the wrong subject. The mechanism is shared; the sentence is not.
     */
    @Transactional
    public String[] maintainCamp(UUID chronicle, UUID location, Instant at, String actionText) {
        List<UUID> here = jdbc.query("SELECT cp.object_id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND cp.state='COMPLETED' FOR UPDATE", (rs, r) -> rs.getObject(1, UUID.class), location);
        Timestamp ts = Timestamp.from(at);
        // Tidying a camp carries off the filth of living there (#218): clearing refuse is part of the work — the
        // active counter-play beside a latrine's passive disposal — and a good tidy is worth doing even at a bare
        // site that has grown foul. Cleared by hand here; drained slowly (and faster with a latrine) in the tick.
        int refuseBefore = jdbc.queryForObject("SELECT COALESCE((SELECT refuse_level FROM chunk_refuse WHERE chunk_id=?),0)", Integer.class, location);
        int cleared = 0;
        if (refuseBefore > 0) {
            jdbc.update("UPDATE chunk_refuse SET refuse_level=GREATEST(0,refuse_level-25),last_updated_at=? WHERE chunk_id=?", ts, location);
            cleared = Math.min(25, refuseBefore);
        }
        String said = actionText == null ? "" : actionText.toLowerCase(java.util.Locale.ROOT);
        boolean muckingOut = said.contains("muck") || said.contains("dung") || said.contains("manure")
            || said.contains("shovel out") || said.contains("the pen") || said.contains("the coop")
            || said.contains("the stable") || said.contains("the byre") || said.contains("the stall")
            || said.contains("the fold");
        if (here.isEmpty() && cleared == 0) return new String[]{"FAILED", muckingOut
            ? "You go to muck out, and find nothing fouled here that wants carrying off."
            : "You look around to set a camp in order, but there is nothing built here to tend and nothing to clear away."};
        int tended = 0;
        for (UUID id : here) {
            Integer integ = jdbc.queryForObject("SELECT integrity_percent FROM construction_project WHERE object_id=?", Integer.class, id);
            if (integ != null && integ < 100) {
                jdbc.update("UPDATE construction_project SET integrity_percent=LEAST(100,integrity_percent+10),last_structural_update=? WHERE object_id=?", ts, id);
                jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CAMP_MAINTAINED','{}'::jsonb)", id, ts);
                tended++;
            }
        }
        String tail = here.isEmpty()
            ? "There is nothing built here to tend, but the ground is the better for the clearing."
            : (tended == 0
                ? "Everything here already stands sound; you set what little is astray back in its place."
                : "You go over what stands here, working " + tended + " thing" + (tended == 1 ? "" : "s") + " back toward true and ordering the camp around them.");
        if (muckingOut) {
            // Led by the clearing, because that is what was asked for and what the sickness model reads.
            String out = cleared > 0
                ? "You muck out — scraping up the fouled bedding and the dung and carrying the lot well clear of "
                  + "where anything stands. The ground underfoot is sweeter for it, and sound ground is one of the "
                  + "two things that take a sickness out of a herd."
                : "There is nothing fouled here to carry off.";
            return new String[]{"SUCCEEDED", out + (tended > 0
                ? " While you are about it you set " + tended + " thing" + (tended == 1 ? "" : "s") + " here back toward true."
                : "")};
        }
        String filth = cleared > 0 ? " You carry off the refuse that had gathered, and the living space is cleaner for it." : "";
        return new String[]{"SUCCEEDED", "You tidy the camp — stowing what is loose, righting what has shifted. " + tail + filth};
    }

    /**
     * Repair / maintain a reachable standing structure here (#70 repair_structure / maintain_structure): the named
     * one, else the only one. Works on any completed construction — not just the lean-to — restoring integrity
     * from kind-appropriate material actually carried. Grounded throughout: nothing built here, nothing damaged, or
     * no fit material to hand each fails without disclosing the recipe. Distinct from item repair (#69) and REFINE.
     */
    @Transactional
    public String[] repairStructure(UUID chronicle, UUID location, String text, Instant at) {
        String lower = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> projects = jdbc.queryForList(
            "SELECT cp.object_id, w.display_name, cp.project_kind, cp.integrity_percent FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND cp.state='COMPLETED' ORDER BY length(w.display_name) DESC", location);
        if (projects.isEmpty()) return new String[]{"FAILED", "You look for something built here to set right, but the ground is bare."};
        java.util.Map<String,Object> proj = projects.stream()
            .filter(p -> com.devosphere.draugr.narration.Words.word(lower, ((String)p.get("display_name")).toLowerCase(java.util.Locale.ROOT))
                || com.devosphere.draugr.narration.Words.names(lower, ((String)p.get("project_kind")).toLowerCase(java.util.Locale.ROOT)))
            .findFirst().orElse(projects.size() == 1 ? projects.get(0) : null);
        if (proj == null) return new String[]{"FAILED", "There is more than one thing standing here — name the one to work on."};
        UUID id = (UUID) proj.get("object_id");
        String name = ((String) proj.get("display_name")).toLowerCase(java.util.Locale.ROOT);
        String kind = (String) proj.get("project_kind");
        Integer integ = (Integer) proj.get("integrity_percent");
        if (integ != null && integ >= 100) return new String[]{"SUCCEEDED", "You look the " + name + " over, but it already stands sound — there is nothing here that needs setting right."};
        // YOU MEND A THING WITH WHAT IT IS MADE OF. This was a switch over eight kinds with a `default` of rope,
        // fiber, branch and sapling — so a stone-faced riverbank step or a stone-lined lime pit could not be
        // mended with stone, and demanded cordage instead. A hundred construction kinds can have their own bill
        // of materials read straight off their assembly stages, so that is what is asked for first; the old
        // switch stays behind it for the handful of kinds the Java intents build, which have no assembly row.
        java.util.List<String> mats = new java.util.ArrayList<>(billOfMaterials(kind).keySet());
        for (String fallback : switch (kind) {
            case "CLAY_LINED_HEARTH", "RAINWATER_CATCHMENT", "SETTLING_BASIN", "SAND_FILTER_BED", "SPRING_HEAD_PROTECTION" -> new String[]{"clay_lump"};
            case "SPLIT_RAIL_FENCE" -> new String[]{"straight_sapling", "dry_branch"};
            case "WATTLE_AND_DAUB_HUT", "EARTH_SHELTERED_HUT" -> new String[]{"clay_lump", "straw_bundle", "withy_rope"};
            default -> new String[]{"withy_rope", "plant_fiber", "dry_branch", "straight_sapling"};
        }) if (!mats.contains(fallback)) mats.add(fallback);
        String used = null;
        for (String m : mats) if (items.hasAtLeast(chronicle, m, 1)) { used = m; break; }
        if (used == null) return new String[]{"FAILED", "You set your hands to the " + name + ", but you have nothing fit to mend it with to hand."};
        if (!items.consumeOne(chronicle, used, at)) throw new IllegalStateException("Reachable repair material changed during the action.");
        Timestamp ts = Timestamp.from(at);
        jdbc.update("UPDATE construction_project SET integrity_percent=LEAST(100,integrity_percent+25),last_structural_update=? WHERE object_id=?", ts, id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CONSTRUCTION_REPAIRED',jsonb_build_object('material',?))", id, ts, used);
        return new String[]{"SUCCEEDED", "You work over the " + name + ", setting what has weathered and worked loose back toward true. It stands the sounder for it."};
    }

    private static final java.util.regex.Pattern A_BARE_TAKING_APART = java.util.regex.Pattern.compile(
        "^\\s*(please\\s+)?(dismantle|take apart|pull down|tear down|salvage|reclaim)(\\s+(it|this|that|everything|what is here|what's here)(\\s+(apart|down))?)?\\s*[.!]*\\s*$"
        + "|^\\s*(please\\s+)?(take|pull|tear)\\s+(it|this|that)\\s+(apart|down)\\s*[.!]*\\s*$");

    /**
     * Whether a request to take something apart names nothing in particular (#1173): "dismantle it", "tear it down",
     * "take this apart". Only then may the one structure standing here be taken without being named. Pure.
     */
    static boolean namesNoOtherThing(String lower) {
        return lower != null && A_BARE_TAKING_APART.matcher(lower).find();
    }

    /**
     * Dismantle / salvage a reachable construction here (#70): the named one, else the only one. It keeps its
     * UUID and full history (marked DESTROYED with cause DISMANTLED, never deleted) and yields only a FRACTION
     * of its materials — some is always lost in the taking-apart, and only what physically comes out is recovered.
     */
    @Transactional
    public String[] dismantle(UUID chronicle, UUID location, String text, Instant at) {
        String lower = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> projects = jdbc.queryForList(
            "SELECT cp.object_id, w.display_name, cp.project_kind FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND cp.state<>'DESTROYED' ORDER BY length(w.display_name) DESC", location);
        if (projects.isEmpty()) return new String[]{"FAILED", "There is nothing built here to take apart."};
        java.util.Map<String,Object> proj = projects.stream()
            .filter(p -> com.devosphere.draugr.narration.Words.word(lower, ((String)p.get("display_name")).toLowerCase(java.util.Locale.ROOT))
                || com.devosphere.draugr.narration.Words.names(lower, ((String)p.get("project_kind")).toLowerCase(java.util.Locale.ROOT)))
            .findFirst().orElse(projects.size() == 1 && namesNoOtherThing(lower) ? projects.get(0) : null);
        // A TAKING-APART IS NOT UNDONE (#1173). The lone structure here was taken whatever the words named, so any
        // sentence that reached this act cost the only shelter there was. It is taken unnamed only when the words
        // name nothing else to take apart ("dismantle it", "tear it down"); otherwise the player is asked.
        if (proj == null) return new String[]{"FAILED", projects.size() == 1
            ? "Nothing built here goes by that name. If you mean the " + ((String) projects.get(0).get("display_name")).toLowerCase(java.util.Locale.ROOT) + ", name it to take it apart."
            : "There is more than one thing built here — name the one to take apart."};
        UUID id = (UUID) proj.get("object_id"); String name = ((String) proj.get("display_name")).toLowerCase(java.util.Locale.ROOT); String kind = (String) proj.get("project_kind");
        // WHAT COMES OUT IS WHAT WENT IN, LESS WHAT BREAKS. This was two hard-coded kinds and a `default` of one
        // dry branch, so taking apart a stone-lined lime burning pit built from ten field stones handed back a
        // branch that had never been in it — matter from nothing in one direction and ten stones destroyed in the
        // other, which is precisely what the Auditor's conservation rule exists to forbid. A hundred kinds carry
        // their own bill of materials on their assembly stages, so salvage is read from that: HALF of each
        // material, rounded down, because some is always lost in the taking-apart. A better process means better
        // recovery, never more matter.
        java.util.List<String[]> salvage = salvageFromOwnBill(kind);
        if (salvage.isEmpty()) salvage = switch (kind) {
            case "LEAN_TO" -> java.util.List.<String[]>of(new String[]{"dry_branch","Dry branch"}, new String[]{"dry_branch","Dry branch"}, new String[]{"plant_fiber","Plant fiber bundle"});
            case "STONE_FIRE_PIT" -> java.util.List.<String[]>of(new String[]{"field_stone","Field stone"}, new String[]{"field_stone","Field stone"}, new String[]{"field_stone","Field stone"});
            default -> java.util.List.<String[]>of(new String[]{"dry_branch","Dry branch"});
        };
        // WHAT CANNOT BE CARRIED IS SET DOWN, NOT LOST. This skipped every piece the load had no room for, so a
        // Chronicle with a full pack took a structure apart and the timber simply ceased to exist — the narration
        // even said so ("nothing worth keeping — your load is full"). A craft never fails that way (#19): what does
        // not fit lies at your feet. Salvage now does the same, on the ground where the structure stood.
        int recovered = 0, setDown = 0;
        for (String[] s : salvage) {
            if (items.createCraftedItem(chronicle, location, UUID.randomUUID(), s[0], s[1], at, "SALVAGED", com.devosphere.draugr.quality.QualityGrade.SOUND)) recovered++;
            else setDown++;
        }
        Timestamp ts = Timestamp.from(at);
        jdbc.update("UPDATE construction_project SET state='DESTROYED' WHERE object_id=?", id);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=?, destroyed_location_id=?, destroyed_cause='DISMANTLED', current_location_id=NULL WHERE id=?", ts, location, id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'DISMANTLED',jsonb_build_object('recovered',?,'setDown',?))", id, ts, recovered, setDown);
        int all = recovered + setDown;
        String got = all + " usable piece" + (all == 1 ? "" : "s") + " of material";
        String end = setDown == 0 ? " Where it stood is bare ground again."
                   : setDown == all ? " Your load is full, so they lie where it stood."
                   : " " + setDown + " will not fit in your load, so they lie where it stood.";
        return new String[]{"SUCCEEDED", "You take the " + name + " apart piece by piece, recovering " + got + "." + end};
    }

    /**
     * What a construction kind is actually made of, read off its own assembly stages — material key to total
     * quantity, most of it first. Empty for the handful of kinds the Java BUILD_ intents raise, which have no
     * assembly row and keep their hard-coded lists.
     *
     * <p>A hundred of the catalogue's construction kinds can answer this question, and until now nothing asked
     * it: both repair and salvage went through a {@code switch} that named eight kinds and two kinds
     * respectively. The data was there the whole time.
     */
    private java.util.LinkedHashMap<String, Integer> billOfMaterials(String kind) {
        java.util.LinkedHashMap<String, Integer> bill = new java.util.LinkedHashMap<>();
        if (kind == null) return bill;
        for (java.util.Map<String, Object> row : jdbc.queryForList(
                "SELECT r.item_key, SUM(r.quantity)::int AS q FROM assembly_definition d " +
                "JOIN assembly_stage s ON s.assembly_key=d.assembly_key " +
                "JOIN assembly_stage_requirement r ON r.stage_key=s.stage_key " +
                "WHERE d.construction_kind=? GROUP BY r.item_key ORDER BY q DESC, r.item_key", kind)) {
            bill.put((String) row.get("item_key"), ((Number) row.get("q")).intValue());
        }
        return bill;
    }

    /**
     * Half of each material a structure was built from, rounded down, as {key, display name} pairs ready to
     * create. Rounding down means a stage that took one of something gives none of it back, which is the honest
     * outcome for a single lashing or a single plank; but a dismantling that recovered nothing at all would read
     * as a bug rather than as attrition, so the largest single material always yields one.
     */
    private java.util.List<String[]> salvageFromOwnBill(String kind) {
        java.util.LinkedHashMap<String, Integer> bill = billOfMaterials(kind);
        java.util.List<String[]> out = new java.util.ArrayList<>();
        if (bill.isEmpty()) return out;
        for (java.util.Map.Entry<String, Integer> e : bill.entrySet()) {
            for (int i = 0; i < e.getValue() / 2; i++) out.add(new String[]{e.getKey(), displayNameOf(e.getKey())});
        }
        if (out.isEmpty()) {
            String biggest = bill.keySet().iterator().next();
            out.add(new String[]{biggest, displayNameOf(biggest)});
        }
        return out;
    }

    /** Every name the catalogue gives a thing that can stand on the ground. Read once and held. */
    private volatile java.util.Set<String> structureNames;

    /**
     * Does this sentence name something built that stands here? (#77)
     *
     * <p>REPAIR_STRUCTURE was gated on a literal list of twenty-eight nouns — hut, wall, roof, fence, gate,
     * hearth, bridge and so on — while the catalogue holds <b>115 construction kinds</b>. So {@code mend the
     * fence} worked and {@code repair the drainage ditch} reached <em>nothing at all</em>, while {@code repair
     * the ditch} fell through to item repair and failed looking for a ditch in the pack. The same was true of a
     * culvert, a stile, a lime kiln, a loom frame, a weir, a cairn — anything the hard-coded list had not been
     * told about, which was most of what a Chronicle can build.
     *
     * <p>This is the generic-word defect in a new place, and it gets the established fix: <b>ask the data.</b>
     * The names come from each structure's own {@code subjects} — the curated short forms the catalogue already
     * vets, so "ditch" and "drain" work as well as "drainage ditch" — plus every kind's display name. 212 names
     * in all, of which exactly two also name an item ("smoke hood", "lime kiln"), and for both of those a repair
     * verb means the standing thing anyway.
     *
     * <p>Matched whole-word, because this project's richest seam is a family word reaching through a longer one.
     * The <b>longest</b> match is returned rather than a bare yes, and the caller needs it: {@code
     * wheel_repair_stand} carries the word
     * <b>"repair"</b> inside its own name, so {@code build a wheel repair stand} satisfied the repair gate and
     * came back REPAIR_STRUCTURE — a request to build answered by a request to mend, caused by the very fix that
     * made the gate read the catalogue. Taking the matched name out of the sentence and asking whether a repair
     * verb is still there settles it: for a build there is nothing left but "build a".
     */
    public String longestStructureNameIn(String lower) {
        if (lower == null || lower.isBlank()) return null;
        java.util.Set<String> names = structureNames;
        if (names == null) {
            // SINGLE WORDS THAT ALSO NAME A MATERIAL ARE LEFT OUT, and this was not caution — the first version
            // of this method took `I repair the stone hammer.` away from item repair, because `boundary_stone`
            // answers to the bare word "stone" and `Words.word` found it inside "stone hammer". The replay
            // caught it against a test the suite has asserted for a year. THE FIX IS AS LIABLE TO THE DEFECT AS
            // THE BUG.
            //
            // Only the one-word names are dropped (stone, water, clay, reed, daub, frame, screen, fold, shaft,
            // hearth, wattle…), because a multi-word name is specific enough that no gear sentence contains it.
            // It costs nothing: the common single words are in the literal list above this call anyway, so
            // `fix the roof` and `mend the wall` are untouched — while ditch, culvert, stile, drain, gatehouse
            // and path are not material words and survive.
            names = new java.util.LinkedHashSet<>(jdbc.queryForList(
                "WITH named AS (" +
                "  SELECT DISTINCT lower(trim(s)) w FROM assembly_definition d, unnest(string_to_array(d.subjects,',')) s " +
                "   WHERE d.construction_kind IS NOT NULL AND trim(s) <> '' " +
                "  UNION SELECT DISTINCT lower(display_name) FROM construction_kind), " +
                "material AS (SELECT DISTINCT lower(w) w FROM item_definition, unnest(string_to_array(display_name,' ')) w) " +
                "SELECT w FROM named " +
                " WHERE position(' ' in w) > 0 OR NOT EXISTS (SELECT 1 FROM material m WHERE m.w = named.w)", String.class));
            structureNames = names;
        }
        String best = null;
        for (String n : names) {
            if (com.devosphere.draugr.narration.Words.word(lower, n) && (best == null || n.length() > best.length())) best = n;
        }
        return best;
    }

    /** The catalogue's own name for an item, so a salvaged piece is not called by its key. */
    private String displayNameOf(String itemKey) {
        java.util.List<String> names = jdbc.queryForList(
            "SELECT display_name FROM item_definition WHERE item_key=?", String.class, itemKey);
        return names.isEmpty() ? itemKey : names.get(0);
    }
}
