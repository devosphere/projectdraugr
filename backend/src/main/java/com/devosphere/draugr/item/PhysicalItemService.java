package com.devosphere.draugr.item;

import com.devosphere.draugr.ecology.ResourceEcologyService;
import com.devosphere.draugr.routing.ProcessMatcher;
import com.devosphere.draugr.quality.QualityGrade;
import static com.devosphere.draugr.construction.ConstructionService.stillSound;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PhysicalItemService {
    private final JdbcTemplate jdbc; private final ResourceEcologyService resources;
    private final ProcessMatcher matcher;
    public PhysicalItemService(JdbcTemplate jdbc, ResourceEcologyService resources, ProcessMatcher matcher) {
        this.jdbc = jdbc; this.resources = resources; this.matcher = matcher;
    }

    @Transactional(readOnly = true)
    public List<ItemView> carried() {
        UUID chronicle = activeChronicle();
        return jdbc.query("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') SELECT w.id, w.display_name, i.item_key, w.current_owner_id, ic.container_id FROM reachable r JOIN world_object w ON w.id=r.id JOIN item_instance i ON i.object_id=w.id LEFT JOIN item_containment ic ON ic.item_id=w.id ORDER BY w.display_name", (rs,row) -> new ItemView(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getObject(4,UUID.class),rs.getObject(5,UUID.class)), chronicle);
    }
    @Transactional(readOnly = true)
    public ItemState state() {
        UUID chronicle=activeChronicle();
        List<ItemView> carried=carried();
        List<EquippedView> equipped=jdbc.query("SELECT w.id,w.display_name,i.item_key,e.body_position,e.layer FROM equipment_attachment e JOIN world_object w ON w.id=e.item_id JOIN item_instance i ON i.object_id=w.id WHERE e.chronicle_id=? ORDER BY e.body_position,e.layer",(rs,row)->new EquippedView(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5)),chronicle);
        return new ItemState(chronicle,carried,equipped,loadState(chronicle),containers(chronicle));
    }
    @Transactional
    public int gatherPlantFiber(UUID chronicle, UUID location, Instant occurredAt) { return gatherPlantFiber(chronicle, location, occurredAt, 0); }
    /** {@code extra} is the effort/skill yield bonus (#68): a careful, practised gather wins more where the source holds it. */
    @Transactional
    public int gatherPlantFiber(UUID chronicle, UUID location, Instant occurredAt, int extra) { return gatherPlantFiber(chronicle, location, occurredAt, extra, 0); }
    /**
     * @param asked how many the player SAID, or 0 when they did not say (#989). A stated amount is the target
     *        AND the ceiling (#1056); it never conjures stock that is not on the ground, nor room in a full pack.
     */
    @Transactional
    public int gatherPlantFiber(UUID chronicle, UUID location, Instant occurredAt, int extra, int asked) {
        String biome=jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?",String.class,location);
        if ("OCEAN".equals(biome) || "MOUNTAIN".equals(biome)) return 0; // No suitable fiber here; resolves as a graceful empty-handed attempt.
        int desired=Math.min(wanted(("WETLAND".equals(biome)?3:2)+extra, asked), capacityHeadroomUnits(chronicle,"plant_fiber"));
        if(desired<=0) return 0; // The Chronicle cannot carry any more; a graceful empty-handed attempt.
        int count=resources.take(location,"plant_fiber",desired,occurredAt);
        for(int i=0;i<count;i++){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Plant fiber bundle',?)",id,chronicle);jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'plant_fiber','SOUND')",id);jdbc.update("INSERT INTO object_transition (object_id,transition_type,payload) VALUES (?,'GATHERED',jsonb_build_object('biome',?))",id,biome);}
        assertCarryCapacity(chronicle);
        return count;
    }
    /**
     * HOW MANY THE HANDS REACH FOR (#1056). With nothing said, what this ground usually gives a gatherer of
     * this skill. With a number said, that number, whether it is above or below the usual. This used to be
     * {@code max(usual, asked)}, so "gather one loose field stone" carried off two: it spent the ground's
     * stock and loaded the back with a stone nobody wanted. Skill and tools make the work quicker and surer.
     * They do not make a careful person take more than they meant to.
     */
    static int wanted(int usual, int asked) {
        return asked > 0 ? asked : usual;
    }
    @Transactional
    public int gatherFieldStones(UUID chronicle, UUID location, Instant occurredAt) { return gatherFieldStones(chronicle, location, occurredAt, 0); }
    @Transactional
    public int gatherFieldStones(UUID chronicle, UUID location, Instant occurredAt, int extra) { return gatherFieldStones(chronicle, location, occurredAt, extra, 0); }
    /**
     * @param asked how many the player SAID, or 0 when they did not say (#989). A stated amount is the target
     *        AND the ceiling (#1056); it never conjures stock that is not on the ground, nor room in a full pack.
     */
    @Transactional
    public int gatherFieldStones(UUID chronicle, UUID location, Instant occurredAt, int extra, int asked) {
        String biome=jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?",String.class,location);
        if ("OCEAN".equals(biome)) return 0; // No loose stone here; resolves as a graceful empty-handed attempt.
        int desired=Math.min(wanted(("MOUNTAIN".equals(biome) || "HIGHLAND".equals(biome) ? 3 : 2)+extra, asked), capacityHeadroomUnits(chronicle,"field_stone"));
        if(desired<=0) return 0; // The Chronicle cannot carry any more; a graceful empty-handed attempt.
        int count=resources.take(location,"field_stone",desired,occurredAt);
        for(int i=0;i<count;i++){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Field stone',?)",id,chronicle);jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'field_stone','SOUND')",id);
            // NO TWO STONES ARE ALIKE (#916). The ground gives what the ground has: mostly ordinary cobbles,
            // now and then something big enough to be worth hollowing, now and then a broken piece with an
            // edge on it. Written down per stone, so a player can go looking for one.
            giveItStoneness(id, biome);
            jdbc.update("INSERT INTO object_transition (object_id,transition_type,payload) VALUES (?,'GATHERED',jsonb_build_object('biome',?))",id,biome);}
        assertCarryCapacity(chronicle);
        return count;
    }

    /** The shapes a loose stone comes in, and the order is the order {@link #stoneShapeFor} draws from. */
    static final String[] STONE_SHAPES = { "ROUNDED", "ELONGATED", "FLAT", "BLOCKY", "IRREGULAR" };

    /**
     * WHAT THIS PARTICULAR STONE IS (#916), drawn from the stone itself and never re-rolled.
     *
     * <p>Keyed on the object's own id, so a stone is the same stone every time anything asks — the same
     * rule the traps follow for what walked into them. Looking at a stone twice must not change it.
     *
     * <p>Ground decides the mix. A mountain or a highland breaks its stone off a face, so it comes away
     * angular and sharp-edged; a river bank rolls it smooth and round. Everywhere else is a field, and a
     * field is mostly ordinary with the occasional good find.
     */
    void giveItStoneness(UUID stone, String biome) {
        Stoneness s = stonenessOf(stone, biome);
        jdbc.update("INSERT INTO stone_properties (object_id,mass_grams,volume_ml,shape,sharpness,smoothness) " +
                    "VALUES (?,?,?,?,?,?) ON CONFLICT (object_id) DO NOTHING",
            stone, s.grams(), s.volume(), s.shape(), s.sharpness(), s.smoothness());
    }

    /** One stone, as the ground made it. */
    public record Stoneness(int grams, int volume, String shape, int sharpness, int smoothness) { }

    /** A stone this big is worth hollowing out, which is what #917's bowl wants. */
    public static final int WORTH_HOLLOWING_GRAMS = 2600;

    /**
     * The derivation, pure — so the ranges can be held to account without a world, and so the density the
     * V504 CHECK insists on is provable rather than hoped for.
     */
    static Stoneness stonenessOf(UUID stone, String biome) {
        int seed = stone.hashCode();
        boolean broken = "MOUNTAIN".equals(biome) || "HIGHLAND".equals(biome);
        boolean rolled = "RIVER_BANK".equals(biome) || "COAST".equals(biome);

        // Mass: mostly ordinary, with a long tail. Roughly one stone in seven is a blank worth hollowing,
        // which is what a player goes looking for and what #917's bowl needs.
        int band = Math.floorMod(seed >>> 3, 100);
        int grams = band < 55 ? 400 + Math.floorMod(seed >>> 9, 700)        // an ordinary cobble
                  : band < 85 ? 1100 + Math.floorMod(seed >>> 11, 1400)     // a good two-handed stone
                              : WORTH_HOLLOWING_GRAMS + Math.floorMod(seed >>> 13, 2200);
        // Stone is stone: about 2.5 g to the millilitre, which is what V504's density CHECK holds it to.
        int volume = Math.max(20, (int) Math.round(grams / 2.5));

        String shape = rolled ? "ROUNDED" : STONE_SHAPES[Math.floorMod(seed >>> 17, STONE_SHAPES.length)];
        // A freshly broken stone has an edge and a raw surface; a water-rolled one has neither.
        int sharpness  = rolled ? Math.floorMod(seed >>> 19, 12)
                       : broken ? 35 + Math.floorMod(seed >>> 19, 55)
                                : Math.floorMod(seed >>> 19, 45);
        int smoothness = rolled ? 60 + Math.floorMod(seed >>> 23, 40)
                       : broken ? Math.floorMod(seed >>> 23, 30)
                                : 20 + Math.floorMod(seed >>> 23, 50);
        return new Stoneness(grams, volume, shape, sharpness, smoothness);
    }
    @Transactional
    public int gatherWildBerries(UUID chronicle, UUID location, Instant occurredAt) { return gatherWildBerries(chronicle, location, occurredAt, 0); }
    @Transactional
    public int gatherWildBerries(UUID chronicle, UUID location, Instant occurredAt, int extra) {
        String biome=jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?",String.class,location);
        if ("MOUNTAIN".equals(biome) || "OCEAN".equals(biome)) return 0; // No edible growth here; resolves as a graceful empty-handed attempt.
        int desired=Math.min(("WETLAND".equals(biome)?3:2)+extra, capacityHeadroomUnits(chronicle,"wild_berries"));
        if(desired<=0) return 0; // The Chronicle cannot carry any more; a graceful empty-handed attempt.
        int count=resources.take(location,"wild_berries",desired,occurredAt);
        for(int i=0;i<count;i++){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Wild berries',?)",id,chronicle);jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'wild_berries','SOUND')",id);jdbc.update("INSERT INTO object_transition (object_id,transition_type,payload) VALUES (?,'GATHERED',jsonb_build_object('biome',?))",id,biome);} assertCarryCapacity(chronicle); return count;
    }
    @Transactional
    /**
     * Was a full pack the thing that stopped them (#989)? Asked after a short gather, so the sentence can
     * name the real limit instead of reporting a number and leaving the player to guess at the reason.
     */
    public boolean packIsFullOf(UUID chronicle, String itemKey) {
        return capacityHeadroomUnits(chronicle, itemKey) <= 0;
    }

    public int gatherDryBranches(UUID chronicle, UUID location, Instant occurredAt) { return gatherDryBranches(chronicle, location, occurredAt, 0); }
    @Transactional
    public int gatherDryBranches(UUID chronicle, UUID location, Instant occurredAt, int extra) { return gatherDryBranches(chronicle, location, occurredAt, extra, 0); }
    /**
     * @param asked how many the player SAID, or 0 when they did not say (#989). A stated amount is the target
     *        AND the ceiling (#1056); it never conjures stock that is not on the ground, nor room in a full pack.
     */
    @Transactional
    public int gatherDryBranches(UUID chronicle, UUID location, Instant occurredAt, int extra, int asked) {
        String biome=jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?",String.class,location);
        if ("OCEAN".equals(biome)) return 0; // No branches here; resolves as a graceful empty-handed attempt.
        int desired=Math.min(wanted(("MOUNTAIN".equals(biome)?1:2)+extra, asked), capacityHeadroomUnits(chronicle,"dry_branch"));
        if(desired<=0) return 0; // The Chronicle cannot carry any more; a graceful empty-handed attempt.
        int count=resources.take(location,"dry_branch",desired,occurredAt);
        for(int i=0;i<count;i++){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Dry branch',?)",id,chronicle);jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'dry_branch','SOUND')",id);jdbc.update("INSERT INTO object_transition (object_id,transition_type,payload) VALUES (?,'GATHERED','{}'::jsonb)",id);} assertCarryCapacity(chronicle); return count;
    }

    /**
     * A GROUND SEARCH THAT NAMES FOOD (#1058). Not a list of foods — a list of ways to say "something to
     * eat", which is a far smaller and more stable set than the catalogue it would otherwise have to track.
     */
    private static final java.util.regex.Pattern SOMETHING_TO_EAT_ON_THE_GROUND = java.util.regex.Pattern.compile(
        "\\b(?:edible|eatable|food|foodstuff|something to eat|anything to eat|nourishment|forage|"
      + "nuts?|mast|acorns?|tubers?|roots? to eat|edible roots?|berries|berry|greens|fungi|mushrooms?)\\b");

    /**
     * ...unless the sentence names what it wants off the ground outright. `gather bark and any nuts` is a
     * bark request with a word about food in it, and the keyword chain below is the right answer to it: the
     * food branch is for a search whose OBJECT is food, not for any sentence that mentions some.
     */
    private static final java.util.regex.Pattern NAMES_ITS_OWN_SCAVENGE = java.util.regex.Pattern.compile(
        "\\b(?:leaf litter|litter|fallen leaves|tinder|bark|feather|fur|hair|reed|driftwood|deadwood|"
      + "firewood|dry wood|windfall|branch|twig|kindling|antler|bone)\\b");

    /**
     * Search the ground and natural debris for small ambient survival materials (#133): the forest-floor scavenge
     * that #192 made gatherable. The action text names what is looked for (twigs, tinder/leaf litter, loose bark,
     * shed feather/fur, driftwood, reeds); with no hint it yields the biome's default litter. A low, opportunistic
     * yield — this is combing the ground, not harvesting a stand. Reeds want a wet margin; OCEAN has no ground.
     *
     * <p>A search whose OBJECT is food goes to {@code gatherPlant} instead, and comes back empty-handed and
     * honest where there is nothing in season (#1058) — the biome default below is fuel, and fuel is not an
     * answer to a request for something to eat.
     */
    @Transactional
    public String[] forageGround(UUID chronicle, UUID location, String text, Instant at) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        if (biome == null || "OCEAN".equals(biome)) return new String[]{"FAILED", "There is no ground to comb here — only open water."};
        String v = text.toLowerCase(java.util.Locale.ROOT);

        // A SEARCH FOR SOMETHING TO EAT IS NOT SATISFIED BY FIREWOOD (#1058).
        //
        // The keyword chain below names litter, bark, feathers, fur, reeds, wood, twigs, antler and bone, and
        // then DEFAULTS by biome — forest to dry twig. So
        // `search the forest floor for edible roots, fallen sound nuts, and food that remains available in
        // winter` matched none of them, fell to the default, and answered "You comb the ground and gather up
        // dry twig — 3 to hand", SUCCEEDED. The Chronicle was weak and urgently needed nutrition; it was
        // handed kindling and told the search had worked.
        //
        // What a food-constrained search wants is the edible forage this ground carries in this season, which
        // is gatherPlant's whole subject — so the question goes there rather than being answered twice. And
        // when there is nothing, it SAYS there is nothing, naming the season: an honest empty-handed winter
        // is a true answer and a bundle of twigs is not. gatherPlant prefers a FOOD drop and skips anything
        // poisonous, which is also the ticket's "do not collect the excluded fungi".
        if (SOMETHING_TO_EAT_ON_THE_GROUND.matcher(v).find() && !NAMES_ITS_OWN_SCAVENGE.matcher(v).find()) {
            // The edible thing this ground actually carries NOW, named so that gatherPlant takes that and not
            // whatever the plant it picks happens to yield first. A stand recorded here comes before the
            // biome's general growth, and a plant whose only food is out of season does not qualify at all —
            // which is the difference between "there is nothing to eat" and gatherPlant's own "nothing here
            // is ready to take", a sentence about a plant the Chronicle never asked for.
            String edible = jdbc.query(
                "SELECT i.display_name FROM flora_definition fd " +
                "  JOIN flora_drop d ON d.flora_key = fd.flora_key " +
                "  JOIN item_definition i ON i.item_key = d.item_key " +
                " WHERE i.category = 'FOOD' AND NOT fd.is_poisonous " +
                "   AND (d.season IS NULL OR d.season = ?) " +
                "   AND (EXISTS (SELECT 1 FROM chunk_flora cf WHERE cf.chunk_id = ? " +
                "                 AND cf.flora_key = fd.flora_key AND cf.quantity > 0) " +
                "        OR fd.biome_affinity ILIKE ?) " +
                " ORDER BY EXISTS (SELECT 1 FROM chunk_flora cf WHERE cf.chunk_id = ? " +
                "                   AND cf.flora_key = fd.flora_key AND cf.quantity > 0) DESC, i.display_name " +
                " LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null,
                seasonOf(at), location, "%" + biome + "%", location);
            if (edible == null)
                return new String[]{"FAILED", "You go over the ground for anything that can be eaten, turning "
                    + "the litter and the leaf mould, and there is nothing on it in " + seasonOf(at).toLowerCase()
                    + " — no root worth digging, no sound nut, nothing still holding. This ground has fuel on "
                    + "it and no food."};
            String[] gathered = gatherPlant(chronicle, location, text + " " + edible.toLowerCase(), at);
            if ("SUCCEEDED".equals(gathered[0])) return gathered;
            // It was there to be found and the gathering still came to nothing — say that about FOOD, rather
            // than passing out a sentence about a plant the Chronicle did not name.
            return new String[]{"FAILED", "You go over the ground for something to eat and come up with "
                + "nothing you would put in your mouth."};
        }

        String key, name;
        if (v.contains("leaf litter") || v.contains("litter") || v.contains("fallen leaves") || v.contains("tinder")) { key = "fallen_leaf_litter"; name = "Fallen leaf litter"; }
        else if (v.contains("bark")) { key = "loose_bark_strip"; name = "Loose bark strip"; }
        else if (v.contains("feather")) { key = "shed_feather"; name = "Shed feather"; }
        else if (v.contains("fur") || v.contains("hair")) { key = "shed_fur_tuft"; name = "Shed fur tuft"; }
        else if (v.contains("reed")) { key = "straight_reed"; name = "Straight reed"; }
        else if (v.contains("driftwood") || v.contains("deadwood") || v.contains("firewood") || v.contains("dry wood") || v.contains("windfall") || v.contains("branch")) { key = "dry_branch"; name = "Dry branch"; }
        else if (v.contains("twig") || v.contains("kindling")) { key = "dry_twig"; name = "Dry twig"; }
        // Scavenged animal remains (#133): a gnawed bone or a shed antler off the ground — bone/antler for tools
        // WITHOUT a kill, the whole point of the story. Uncommon, so a single piece per search.
        else if (v.contains("antler")) { key = "deer_antler"; name = "Deer antler"; }
        else if (v.contains("bone")) { key = "animal_bone"; name = "Animal bone"; }
        else { key = switch (biome) { case "WETLAND" -> "straight_reed"; case "GRASSLAND" -> "dry_grass_bundle"; default -> "dry_twig"; };
               name = switch (key) { case "straight_reed" -> "Straight reed"; case "dry_grass_bundle" -> "Dry grass bundle"; default -> "Dry twig"; }; }
        if ("straight_reed".equals(key) && !"WETLAND".equals(biome)) return new String[]{"FAILED", "You cast about for reeds, but there is no wet margin here where they grow."};
        // Bone and antler are found singly and rarely; litter comes by the armful.
        boolean scarce = "deer_antler".equals(key) || "animal_bone".equals(key);
        int base = scarce ? 1 : 2 + ("TEMPERATE_FOREST".equals(biome) || "WETLAND".equals(biome) ? 1 : 0);
        // A rake or a hoe drags loose ground litter — leaves, grass, twigs, reeds — up by the armful (#257):
        // both were craftable but read by nothing, so raking the ground gathered no more than bare hands. It is
        // no help finding a bone or antler, which are scavenged singly however you comb the ground.
        int rake = (!scarce && (hasAtLeast(chronicle, "wooden_rake", 1) || hasAtLeast(chronicle, "wooden_hoe", 1))) ? 2 : 0;
        int desired = Math.min(base + rake, capacityHeadroomUnits(chronicle, key));
        if (desired <= 0) return new String[]{"FAILED", "Your hands and packs are full; there is no room to carry more."};
        for (int i = 0; i < desired; i++) createCarriedItem(chronicle, key, name, at, "FORAGED_FROM_GROUND");
        assertCarryCapacity(chronicle);
        return new String[]{"SUCCEEDED", "You comb the ground and gather up " + name.toLowerCase() + " — " + desired + " to hand."};
    }
    /**
     * The ONE reachability model (DR-0022 Layer 1): everything the Chronicle can physically reach from where
     * it stands — carried, nested in a carried container, loose on the ground here, AND inside any container or
     * storage sited at its location (a bin, a shelf, a tool rack). Roots at carried ∪ location-sited, then
     * descends {@code item_containment} from both, so the contents of an on-site store are in reach without
     * being owned. Bind order is always {@code (chronicle, location)}. Every input-sourcing, tool, and grade
     * check routes through this so no code path can disagree about what is "in reach" — unlike the historical
     * carried-only CTEs, which left materials in a bin and tools on a rack unreachable (the stone-shelf gap).
     * The inventory/HUD view (carried load, capacity) deliberately stays carried-only elsewhere.
     */
    static final String REACHABLE_CTE =
        "WITH RECURSIVE reachable(id) AS (" +
        "SELECT id FROM world_object WHERE lifecycle_state='ACTIVE' AND (current_owner_id=? OR (current_owner_id IS NULL AND current_location_id=?)) " +
        "UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') ";

    /** How many of an item the Chronicle can reach from {@code location} (carried + ground + on-site storage). */
    private int reachCount(UUID chronicle, UUID location, String itemKey) {
        Integer c = jdbc.queryForObject(REACHABLE_CTE +
            "SELECT COUNT(*) FROM reachable r JOIN item_instance i ON i.object_id=r.id WHERE i.item_key=?",
            Integer.class, chronicle, location, itemKey);
        return c == null ? 0 : c;
    }

    /** Consume one reachable such item — what is carried first, then the nearest in reach — or false if none. */
    /**
     * The order a kind is spent in: <b>the poorest first</b>, then what is in hand before what is in a store,
     * then by id so it is never a coin toss.
     *
     * <p>This used to be carried-first and then id — an arbitrary instance — while {@link #worstGradeAmong},
     * which caps what the work can come out as, read the <b>worst</b> reachable one. The two disagreed, and a
     * Chronicle carrying a fine fibre and a poor one paid for it twice: the cap was taken from the poor fibre and
     * the fine one was what got consumed. They lost the good stock <em>and</em> got the poor result, and the poor
     * stock was still sitting there afterwards.
     *
     * <p>Spending the poorest first makes the two agree by construction — the thing whose grade decided the
     * outcome is the thing that was used up — and it is what a person does anyway: work off the rough stock, keep
     * the good for when it matters. It reads the same for food and fuel, where eating or burning the worst first
     * is the ordinary thrift.
     */
    static final String POOREST_FIRST =
        "ORDER BY CASE i.quality_grade WHEN 'DEFECTIVE' THEN 0 WHEN 'POOR' THEN 1 WHEN 'SOUND' THEN 2 ELSE 3 END, " +
        "CASE WHEN w.current_owner_id=? THEN 0 ELSE 1 END, r.id ";

    private boolean consumeFromReach(UUID chronicle, UUID location, String itemKey, Instant occurredAt) {
        return consumeFromReach(chronicle, location, itemKey, occurredAt, null);
    }

    /**
     * SPEND ONE, AND SPEND A FIT ONE WHEN THE WORK CARES WHICH (#916).
     *
     * <p>{@code processKey} is the work this is being spent on, or null when nothing in particular. When the
     * work has a stone rule, {@code stone_suits} leads the ordering — so a Chronicle holding one good stone
     * and three ordinary ones spends the good one on the knife rather than watching an ordinary one go into
     * it. The gate above refuses the work unless a fit stone is in reach; without this the gate would pass on
     * the strength of a stone the spend then declined to take, which is exactly how {@code worstGradeAmong}
     * and the consume order came to disagree and cost a player their good fibre twice over.
     *
     * <p>Among equally fit stones the existing policy is unchanged: the poorest grade first, what is carried
     * before what is in a store, then by id so it is never a coin toss.
     */
    private boolean consumeFromReach(UUID chronicle, UUID location, String itemKey, Instant occurredAt,
                                     String processKey) {
        UUID item = processKey == null
            ? jdbc.query(REACHABLE_CTE +
                "SELECT r.id FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN world_object w ON w.id=r.id " +
                "WHERE i.item_key=? " + POOREST_FIRST + "FOR UPDATE OF i LIMIT 1",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, chronicle, location, itemKey, chronicle)
            : jdbc.query(REACHABLE_CTE +
                "SELECT r.id FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN world_object w ON w.id=r.id " +
                "WHERE i.item_key=? ORDER BY stone_suits(r.id, ?) DESC, " +
                "CASE i.quality_grade WHEN 'DEFECTIVE' THEN 0 WHEN 'POOR' THEN 1 WHEN 'SOUND' THEN 2 ELSE 3 END, " +
                "CASE WHEN w.current_owner_id=? THEN 0 ELSE 1 END, r.id FOR UPDATE OF i LIMIT 1",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
                chronicle, location, itemKey, processKey, chronicle);
        if (item == null) return false;
        retire(item, occurredAt, "CONSUMED", itemKey);
        return true;
    }

    @Transactional
    public boolean consumeOne(UUID chronicle, String itemKey, Instant occurredAt) {
        return consumeFromReach(chronicle, chronicleLocation(chronicle), itemKey, occurredAt);
    }

    /** The workmanship grade of the reachable item {@code consumeOne} would take next (same carried-first order),
     *  or SOUND if none — so a caller can let a food's grade scale its effect before consuming it (#271). */
    @Transactional(readOnly = true)
    public QualityGrade gradeOfNextConsumed(UUID chronicle, String itemKey) {
        UUID location = chronicleLocation(chronicle);
        // The same order consumeFromReach spends in, or this describes an object other than the one taken.
        String g = jdbc.query(REACHABLE_CTE +
            "SELECT i.quality_grade FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN world_object w ON w.id=r.id " +
            "WHERE i.item_key=? " + POOREST_FIRST + "LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, location, itemKey, chronicle);
        return QualityGrade.of(g);
    }

    /**
     * The item_key of a reachable, edible item (category FOOD) the action text names — by the
     * item's own key or its display name — or null. This is what lets "eat the oyster mushroom"
     * find the mushroom the chronicle actually foraged, rather than the EAT handler only knowing a
     * hardcoded few (GitHub #24). Meat is included, but the caller routes it through the
     * spoilage-tracked food service.
     */
    @Transactional(readOnly = true)
    public String namedFoodInReach(UUID chronicle, String lowerText) {
        if (lowerText == null) return null;
        java.util.List<String[]> foods = reachableFoods(chronicle);
        // The full name first, as the catalogue spells it or as its key reads — AND IN THE PLURAL (#1004).
        //
        // Every rung of this ladder matched the singular only, while the REFUSAL path beside it understood
        // plurals perfectly: `eat the ripe bramble berries` found no food here, and then
        // foodTheSentenceAsksFor saw the standalone word "berries" (the head noun of Wild berries) and
        // answered "there is none within reach" about six blackberries in the pack. A family word has two
        // sides and only one of them had learned to count.
        //
        // `eat blackberries` is the same defect with a luckier ending: no standalone "berries" in that
        // sentence, so the refusal did not fire either, and the generic fallback ate a blackberry BY CHANCE.
        // It looked like it worked. It was not naming anything.
        String exact = foods.stream()
            .filter(f -> saysTheName(lowerText, f[0].replace("_", " ")) || saysTheName(lowerText, f[1].toLowerCase(java.util.Locale.ROOT)))
            .map(f -> f[0]).findFirst().orElse(null);
        if (exact != null) return exact;
        // ...THEN THE HEAD NOUN, which is the word a hungry person actually says (#37). Without this,
        // `eat the mushroom` with an OYSTER MUSHROOM in the pack found nothing — and once the rule above
        // started refusing a named food it could not reach, that turned a wrong answer into a wrong refusal:
        // the Chronicle was told there was no mushroom while carrying two. The fix for a family word has to be
        // made on BOTH sides, the reach and the asking, or it only moves the defect.
        String padded = " " + lowerText.replaceAll("[^a-z0-9]+", " ").trim() + " ";
        String byHead = foods.stream()
            .filter(f -> {
                String name = f[1].toLowerCase(java.util.Locale.ROOT);
                int cut = Math.max(name.lastIndexOf(' '), name.lastIndexOf('-'));
                String head = cut < 0 ? name : name.substring(cut + 1);
                // Singular or plural (#1004): "eat the mushrooms" is the same request as "eat the mushroom".
                return !head.isBlank()
                    && (padded.contains(" " + head + " ") || padded.contains(" " + pluralOf(head) + " "));
            })
            .map(f -> f[0]).findFirst().orElse(null);
        if (byHead != null) return byHead;
        // ...AND THEN THE PLANT ITSELF, because the head noun of a food is not always the KIND of it (#37).
        // `Wild onion bulb` ends in "bulb" and `Plantain Leaf` in "leaf" -- the PART, not the thing a hungry
        // person names. Of the 100 multi-word foods in this catalogue the last word is the kind for mushroom,
        // fish, berry, meat and egg, and the part for leaf, root, bulb, tuber, kernel, clove, hip and greens.
        // So `eat the onion`, with a wild onion bulb in the pack, found nothing at all.
        //
        // AND FINDING NOTHING WAS NOT A HARMLESS MISS. Measured on a booted stack: with a wild onion bulb AND a
        // death cap in the pack, `eat the onion` ATE THE DEATH CAP, left the onion where it was, and put the
        // Chronicle's illness at 12. The reach is half of this fix and the guard in eat() is the other.
        //
        // Any whole word of the name will do, except the words that say how a food was PREPARED rather than what
        // it is -- otherwise `eat the dried fish` and `eat the smoked fish` would answer to each other. Asked of
        // the foods actually in reach, which is a handful, so this is a short list and not the whole catalogue.
        String byWord = foods.stream()
            .filter(f -> namesIt(padded, f[1]))
            .map(f -> f[0]).findFirst().orElse(null);
        if (byWord != null) return byWord;
        // ...AND LAST, THE PLANT IT CAME FROM (#1004).
        //
        // The game itself said both names in one breath: "You gather 6 blackberry from the BRAMBLE BERRY
        // growing here." It knows the plant is a bramble berry and that it yields blackberries; only this
        // method did not. So `eat the ripe bramble berries`, submitted in the same breath as the gather that
        // produced them, was refused.
        //
        // Not a special case for brambles: 123 plant-to-item pairs in this catalogue have a plant whose name
        // differs from what it drops, across 102 plants. An onion plant yields a bulb, an oak yields acorns,
        // a nettle yields leaves. A player who gathered from a plant by name has every reason to eat from it
        // by the same name.
        //
        // LAST, deliberately. It is the broadest rung, so the item's own name always wins first: a sentence
        // that names the food outright is never answered about the plant instead.
        return plantNamedInReach(chronicle, padded, foods);
    }

    /**
     * The food a reachable item came from, named by its PLANT rather than by itself (#1004).
     *
     * <p>Asked only of the foods actually in reach, so this is a handful of rows and not the whole flora
     * catalogue, and the plant name is matched as whole words — singular or plural — never as a substring.
     */
    private String plantNamedInReach(UUID chronicle, String padded, java.util.List<String[]> foods) {
        if (foods.isEmpty()) return null;
        java.util.List<String> keys = foods.stream().map(f -> f[0]).toList();
        // Placeholders rather than an array bind, which is how this file asks the question everywhere else.
        String places = String.join(",", java.util.Collections.nCopies(keys.size(), "?"));
        java.util.List<String[]> plants = jdbc.query(
            "SELECT DISTINCT replace(fd.flora_key,'_',' '), fd.item_key FROM flora_drop fd " +
            " WHERE fd.item_key IN (" + places + ") ORDER BY 1",
            (rs, row) -> new String[]{rs.getString(1), rs.getString(2)},
            keys.toArray());
        for (String[] p : plants)
            if (padded.contains(" " + p[0] + " ") || padded.contains(" " + pluralOf(p[0]) + " ")) return p[1];
        return null;
    }

    /** Whether the sentence says this whole name, as written or in the plural (#1004). */
    private static boolean saysTheName(String lowerText, String name) {
        return lowerText.contains(name) || lowerText.contains(pluralOf(name));
    }

    /** Whether the sentence says any whole word of this thing's name that is part of WHAT it is. */
    private static boolean namesIt(String padded, String displayName) {
        for (String w : displayName.toLowerCase(java.util.Locale.ROOT).split("[ -]")) {
            if (w.length() < 3 || HOW_IT_WAS_PREPARED.contains(w)) continue;
            // The plural as well as the singular (#1004): "eat the nettle leaves" and "eat the blackberries"
            // name their foods exactly as plainly as the singular does.
            if (padded.contains(" " + w + " ") || padded.contains(" " + pluralOf(w) + " ")) return true;
        }
        return false;
    }
    /**
     * Words in a thing's name that say how it was treated, not what it is — and the joining words that say
     * nothing at all.
     *
     * <p>⚠ "and" IS WHY THIS LIST HAD TO GROW (#993). {@link #namesIt} splits a display name on spaces AND
     * HYPHENS, so "Bark-and-charcoal water filter" yielded the word {@code and} — three letters, so it
     * cleared the length guard — and every sentence in the game containing the word "and" therefore named
     * that filter. Measured live:
     *
     * <pre>
     *   eat the bread and the cheese                    -> "You go looking for bark-and-charcoal water filter"
     *   Remove the shell fragments and eat the kernels  -> the same
     * </pre>
     *
     * <p>Which is to say every compound request in the game was answered by one obscure item. A joining word
     * is not part of WHAT a thing is, and the hyphen is what made it look like one.
     */
    private static final java.util.Set<String> HOW_IT_WAS_PREPARED = java.util.Set.of(
        "dried", "salted", "smoked", "cooked", "raw", "fresh", "boiled", "roasted", "wild", "whole", "the",
        "and", "with", "for", "from", "its", "his", "her", "their", "that", "this");

    /**
     * The thing in reach that answers to a word the sentence says, by its display name, or null (#37).
     *
     * <p>Asked when a sentence names something that is not food, so that refusing can say which of the two true
     * things is the case: you have no such thing at all, or you have it and it is not food. {@code eat the
     * nettle} is the case in point -- nettle fibre is in the pack and is rope, not dinner.
     */
    @Transactional(readOnly = true)
    public String aReachableThingTheSentenceNames(UUID chronicle, String lowerText) {
        if (lowerText == null || lowerText.isBlank()) return null;
        String padded = " " + lowerText.replaceAll("[^a-z0-9]+", " ").trim() + " ";
        return jdbc.query(REACHABLE_CTE +
            "SELECT DISTINCT d.display_name FROM reachable r JOIN item_instance i ON i.object_id=r.id "
            + "JOIN item_definition d ON d.item_key=i.item_key ORDER BY d.display_name",
            (rs, row) -> rs.getString(1), chronicle, chronicleLocation(chronicle))
            .stream().filter(n -> namesIt(padded, n)).findFirst().orElse(null);
    }

    /**
     * A thing this world has a name for at all, whether or not any exists near the Chronicle (#37).
     *
     * <p>The last question before a sentence is allowed to mean "eat whatever is to hand". A bare {@code eat}
     * names nothing and should take what there is; {@code eat the axe} names something, and answering it by
     * eating a mushroom is the defect this closes rather than a liberty worth keeping.
     */
    @Transactional(readOnly = true)
    public String[] aCataloguedThingTheSentenceNames(String lowerText) {
        if (lowerText == null || lowerText.isBlank()) return null;
        String padded = " " + lowerText.replaceAll("[^a-z0-9]+", " ").trim() + " ";
        // THE CATEGORY COMES BACK WITH THE NAME, because the refusal has to be true about it. My first cut
        // returned the name alone and the caller said of every one of them that it "would not have been a meal
        // in any case" -- which is false of a wild onion bulb, a FOOD whose head noun is "bulb" and which
        // therefore reaches this question rather than the food one above it. A near-miss dressed as an answer,
        // in a fix written to stop exactly that, and caught by reading the sentence it produced.
        // AND THE WHOLE NAME OUTRANKS A WORD OF IT, which foodTheSentenceAsksFor learned first and wrote down:
        // returning the catalogue's longest match names "a thing the Chronicle never mentioned, which is its own
        // small lie". Measured here before this line existed: `eat the stone hand axe` answered "you go looking
        // for MEDIUM CONSTRUCTION STONE", because that is the longest name holding a word the sentence says.
        return jdbc.query("SELECT display_name, category FROM item_definition "
            + " WHERE position(lower(display_name) in ?) > 0 ORDER BY length(display_name) DESC",
            (rs, row) -> new String[]{rs.getString(1), rs.getString(2)}, lowerText)
            .stream().findFirst().orElseGet(() ->
                jdbc.query("SELECT display_name, category FROM item_definition ORDER BY length(display_name) DESC",
                    (rs, row) -> new String[]{rs.getString(1), rs.getString(2)})
                    .stream().filter(n -> namesIt(padded, n[0])).findFirst().orElse(null));
    }

    /**
     * Whether a food is the yield of a plant this catalogue calls poisonous (#37).
     *
     * <p>Asked of `flora_definition.is_poisonous` through `flora_drop`, because {@code item_definition} has no
     * poison column at all -- which is the whole reason a death cap is simply a FOOD to anything reading the
     * item catalogue alone. Two plants in this world are poisonous and both yield a FOOD: the death cap and the
     * fly agaric.
     */
    private static final String THE_YIELD_OF_A_POISONOUS_PLANT =
        "EXISTS (SELECT 1 FROM flora_drop fdp JOIN flora_definition fd ON fd.flora_key=fdp.flora_key "
        + "WHERE fdp.item_key = i.item_key AND fd.is_poisonous)";

    /**
     * WATER IS NOT A MEAL (#962). The fallback below takes the first FOOD in reach by item key, and the
     * water a Chronicle carries is category FOOD -- so {@code clean_water} and {@code filtered_water} both
     * sort ahead of {@code cooked_game_meat}, and a bare {@code eat} with a full skin and a roast haunch in
     * the pack ATE THE WATER and reported a meal. It cost the player nothing before, because every food
     * nourished the same flat amount; now that the catalogue says what a food is worth, the same sentence
     * would fill a fifth of a stomach with nought kilocalories and reset the hours since eating.
     *
     * <p>Read from the declared worth rather than from a list of water keys, so a drink added later is
     * covered by having its nourishment written down -- which V482 requires of every food anyway.
     * {@code eat the boiled water} still does exactly what it says: naming a thing is the player's choice.
     */
    private static final String NOTHING_IN_IT_TO_EAT =
        "EXISTS (SELECT 1 FROM food_nourishment fn WHERE fn.item_key = i.item_key AND fn.kcal_per_100g = 0)";

    /**
     * Whatever is to hand to eat, and NOT a thing the catalogue knows will poison you (#37).
     *
     * <p>This is the fallback a bare {@code eat} reaches, and it took the first row of `reachableFoods` ordered
     * by item key. Measured on a booted stack: with nothing but death caps in the pack, {@code eat} ate one --
     * and `death_cap` sorts near the front, so it also won that race against ordinary food.
     *
     * <p>A bare {@code eat} means "eat what I have", and a person who has foraged a death cap and a handful of
     * mushrooms does not eat the death cap by accident. Naming it is still allowed and still eats it: that goes
     * through {@link #namedFoodInReach} above, which is deliberately untouched, because refusing a sentence the
     * player wrote on purpose would be a different kind of lie.
     */
    @Transactional(readOnly = true)

    /**
     * A DRINK THE SENTENCE NAMES AND THE CHRONICLE IS CARRYING, or null (#962).
     *
     * <p>Measured on a booted stack: a Chronicle holding a hot herbal infusion, told to {@code drink the
     * herbal infusion}, was answered "there is no water here fit to drink — no stream, no spring, only dry
     * ground". The drink action only ever looked for WATER, so every other drinkable in the catalogue --
     * the infusion, goat milk, maple sap -- could be reached by {@code eat} and by nothing else. The player
     * had brewed the thing and then been told it did not exist.
     *
     * <p>Read from the food's DECLARED FORM rather than a list of keys — and no longer from how wet it is
     * (#1059). This asked {@code water_percent >= 80 AND kcal_per_100g > 0}, which takes in a bilberry at
     * 85% and fermented vegetables at 90%, so `drink the bilberry` was a request for a beverage. eatProse
     * asked the same question twenty lines of SQL away at a threshold of 85, and the two could not agree;
     * V496 made form a column so there is one answer to it.
     *
     * <p>Still deliberately NOT matching the plain waters (nought kilocalories), which have their own path
     * and their own prose about boiling, filtering and the risk of a careless gulp.
     */
    public String aNamedDrinkInReach(UUID chronicle, String lowerText) {
        String named = namedFoodInReach(chronicle, lowerText);
        if (named == null) return null;
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM food_nourishment WHERE item_key = ? "
            + "  AND physical_form = 'LIQUID' AND kcal_per_100g > 0)", Boolean.class, named)) ? named : null;
    }

    public String anyFoodInReach(UUID chronicle) {
        return jdbc.query(REACHABLE_CTE
            + "SELECT i.item_key FROM reachable r JOIN item_instance i ON i.object_id=r.id "
            + "JOIN item_definition d ON d.item_key=i.item_key "
            + "WHERE d.category='FOOD' AND NOT " + THE_YIELD_OF_A_POISONOUS_PLANT + " "
            + "  AND NOT " + NOTHING_IN_IT_TO_EAT + " "
            + "ORDER BY i.item_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, chronicleLocation(chronicle));
    }

    /**
     * The poison that is the only thing left to eat, by its display name, or null (#37).
     *
     * <p>So that a bare {@code eat} with nothing else in reach can say what it found instead of either eating it
     * or reporting "no food here" -- which would be false, and would leave a starving player to discover the
     * difference the hard way. Whether to eat it then is theirs to decide, by naming it.
     */
    @Transactional(readOnly = true)
    public String aPoisonousFoodInReach(UUID chronicle) {
        return jdbc.query(REACHABLE_CTE
            + "SELECT d.display_name FROM reachable r JOIN item_instance i ON i.object_id=r.id "
            + "JOIN item_definition d ON d.item_key=i.item_key "
            + "WHERE d.category='FOOD' AND " + THE_YIELD_OF_A_POISONOUS_PLANT + " "
            + "ORDER BY d.display_name LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, chronicleLocation(chronicle));
    }

    /**
     * The name of a food the sentence ASKS FOR, whether or not it is in reach (#37).
     *
     * <p>{@link #namedFoodInReach} returns null for two different situations — the player named nothing, and the
     * player named something they do not have — and the eating rule could not tell them apart. So
     * {@code eat the fish} with no fish in the pack fell through to "any food" and answered <em>"The mushroom is
     * earthy and dense on the tongue, and you chew it down slowly."</em> The Chronicle asked for a fish and the
     * world fed them a mushroom, and said so plainly. Measured, with {@code eat the trout} doing the same.
     *
     * <p>That is the worst shape of defect this project has: not a missing answer but a confident wrong one, in
     * the same even voice as every true line. A bare {@code eat} should still take whatever is to hand — that is
     * the right behaviour and why the fallback exists — but a sentence that NAMES a food has to be answered about
     * that food.
     *
     * <p>Asked of the whole FOOD catalogue rather than of a list in the caller, so every food added after this
     * is covered; and the longest display name wins, so "dried fish" is preferred over "fish".
     *
     * <p><b>It matches the HEAD NOUN as well as the full name</b>, and that is not a nicety: the catalogue holds
     * no food called "fish". It holds <em>raw fish, cooked fish, dried fish, gutted fish, salted fish, smoked
     * fish</em> — so the first cut of this, matching full names only, returned null for {@code eat the fish} and
     * the mushroom was still eaten. The word a hungry person says is the family word, which is the same lesson
     * the hat, the cuirass and the bow each taught in the catalogue's other half.
     *
     * <p>The head noun is held to a WHOLE WORD on both sides — space-padded, the way the process matcher does
     * it — so "eat the fish" finds it and a sentence that merely contains the letters does not.
     *
     * @return the display name as the catalogue spells it, or null if the sentence names no food at all
     */
    @Transactional(readOnly = true)
    public String foodTheSentenceAsksFor(String lowerText) {
        if (lowerText == null || lowerText.isBlank()) return null;
        String padded = " " + lowerText.replaceAll("[^a-z0-9]+", " ").trim() + " ";
        // IT RETURNS WHAT THE PLAYER SAID, not the catalogue's longest match on it. The first cut returned the
        // display name and so answered "eat the fish" with "You go looking for SALTED FISH" — naming a thing the
        // Chronicle never mentioned, which is its own small lie. If the match was on the head noun, the head
        // noun is what comes back.
        return jdbc.query(
            "SELECT CASE WHEN position(lower(d.display_name) in ?) > 0 THEN d.display_name "
            + "            WHEN position(replace(d.item_key,'_',' ') in ?) > 0 THEN replace(d.item_key,'_',' ') "
            + "            ELSE lower(regexp_replace(d.display_name, '^.*[ -]', '')) END AS said "
            + "FROM item_definition d WHERE d.category='FOOD' AND ("
            + "     position(lower(d.display_name) in ?) > 0 "
            + "  OR position(replace(d.item_key,'_',' ') in ?) > 0 "
            + "  OR position(' ' || lower(regexp_replace(d.display_name, '^.*[ -]', '')) || ' ' in ?) > 0) "
            // A full-name match outranks a head-noun one, so "eat the dried fish" names the dried fish while
            // "eat the fish" names the fish.
            + "ORDER BY (position(lower(d.display_name) in ?) > 0) DESC, length(d.display_name) DESC LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null,
            lowerText, lowerText, lowerText, lowerText, padded, lowerText);
    }

    /**
     * WHAT IS ACTUALLY IN IT (#952) — the substance, not just the fact that there is one.
     *
     * <p>{@link #isPoisonousForage} answers "will this hurt me"; this answers "with what", which is the
     * question the body's own history is kept against. A death cap and a fly agaric both return true from
     * the boolean and they are not the same event: one is never learned and ruins a liver, the other is
     * survivable and genuinely does get easier.
     *
     * <p>V508's CHECK constraint keeps the two in step — a flora is poisonous if and only if it names a
     * toxin — so this returning null for something {@code isPoisonousForage} calls true is not a case the
     * database permits. The caller still treats null as "no known substance" rather than assuming.
     */
    @Transactional(readOnly = true)
    public String toxinOfForage(String itemKey) {
        return jdbc.query(
            "SELECT fd.toxin_key FROM flora_drop d JOIN flora_definition fd ON fd.flora_key = d.flora_key "
          + "WHERE d.item_key = ? AND fd.toxin_key IS NOT NULL LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, itemKey);
    }

    /** True if eating this item is dangerous — it drops from a flora marked poisonous (e.g. death cap, fly agaric). */
    @Transactional(readOnly = true)
    public boolean isPoisonousForage(String itemKey) {
        Boolean poisonous = jdbc.query(
            "SELECT bool_or(fd.is_poisonous) FROM flora_drop d JOIN flora_definition fd ON fd.flora_key=d.flora_key WHERE d.item_key=?",
            rs -> rs.next() ? (Boolean) rs.getObject(1) : null, itemKey);
        return Boolean.TRUE.equals(poisonous);
    }

    /**
     * What can be told about whether a thing is fit to eat, by looking at it (#37).
     *
     * <p>The poison model is finished and the player cannot reach it. {@code flora_definition.is_poisonous} marks
     * the death cap and the fly agaric, {@code wildlife_species.toxic} marks the fire salamander, the toad and the
     * great crested newt, and both are acted on: {@link #isPoisonousForage} sickens whoever eats the mushroom,
     * harvesting a toxic carcass leaves the flesh, and a toxic catch is left in the snare. The comment on the
     * eating rule states the design outright — <i>"The world applies physics, not a warning: the player had to
     * know which mushroom before they ate it."</i>
     *
     * <p>That is the right design and the game never held up its end. Measured live, <b>every</b> way of asking
     * reached nothing: {@code is this poisonous}, {@code is that plant poisonous}, {@code are these mushrooms
     * safe}, {@code is this toadstool safe}, {@code will this make me sick} — and {@code examine the death cap}
     * described the ground it stood on. Worse, five phrasings were answered by EATING it: {@code is this safe to
     * eat}, {@code can I eat this}, {@code which of these mushrooms can I eat}, {@code what can I eat here},
     * {@code is the fish safe to eat}. The Chronicle asked WHETHER, and the world took the risk on their behalf —
     * the same defect {@code judgeWater} was written to end, on the other half of what goes in a mouth.
     *
     * <p>A forager knows a death cap by looking at it, so this tells them. Read-only, and nothing here is new
     * information: it is {@code is_poisonous} and {@code toxic} said out loud, over the same growth the gathering
     * rule picks from — the recorded stands on this ground PLUS the biome's general growth, because taking the
     * stands alone would narrow what is judged to less than what can be gathered.
     *
     * <p>Spoilage is deliberately not repeated here. {@link #foodStocktake} already answers it with real spans,
     * and {@code has this gone off} already reaches it — a second voice on the same question is how two answers
     * start to disagree.
     *
     * @param named the thing the sentence asked about, lower-cased, or null to judge everything within reach
     */
    @Transactional(readOnly = true)
    public String judgeFood(UUID chronicle, UUID location, String named) {
        record Growth(String key, String display, boolean poisonous) { }
        // The SAME two-part reach the gathering rule uses: the recorded stands, then the biome's general growth.
        java.util.List<Growth> growing = jdbc.query(
            "SELECT fd.flora_key, fd.is_poisonous, "
            + "  (SELECT d2.display_name FROM flora_drop d JOIN item_definition d2 ON d2.item_key=d.item_key "
            + "    WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_name "
            + "FROM flora_definition fd WHERE fd.organism_type <> 'TREE' AND ("
            + "  EXISTS (SELECT 1 FROM chunk_flora cf WHERE cf.chunk_id=? AND cf.flora_key=fd.flora_key AND cf.quantity > 0) "
            + "  OR fd.biome_affinity ILIKE '%' || (SELECT biome FROM world_chunk WHERE id=?) || '%') "
            + "ORDER BY fd.is_poisonous DESC, fd.flora_key",
            (rs, row) -> new Growth(rs.getString(1), rs.getString(3), rs.getBoolean(2)), location, location);

        // What the sentence asked about, if it named anything: the plant's own name or what it yields, which is
        // the same pair of handles the gathering rule answers to. A player says "death cap" or "the mushroom".
        //
        // MATCHED AGAINST THE WHOLE CATALOGUE AND NOT ONLY WHAT GROWS HERE. The first cut matched the reach
        // only, so "is the death cap poisonous" asked in a wetland fell through to the general survey and read
        // "there is nothing here that would poison you" — true of the ground and no answer at all to the
        // question, from someone who may be holding one picked in the forest that morning. Whether a death cap
        // is poison is not a property of where you are standing. So the catalogue answers, and where it grows
        // is said separately.
        if (named != null && !named.isBlank()) {
            record Known(String key, String display, boolean poisonous, boolean here) { }
            java.util.List<Known> asked = jdbc.query(
                "SELECT fd.flora_key, fd.is_poisonous, "
                + "  (SELECT d2.display_name FROM flora_drop d JOIN item_definition d2 ON d2.item_key=d.item_key "
                + "    WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_name, "
                + "  (EXISTS (SELECT 1 FROM chunk_flora cf WHERE cf.chunk_id=? AND cf.flora_key=fd.flora_key AND cf.quantity > 0) "
                + "   OR fd.biome_affinity ILIKE '%' || (SELECT biome FROM world_chunk WHERE id=?) || '%') AS here "
                + "FROM flora_definition fd WHERE fd.organism_type <> 'TREE' "
                // Longest name first, so "death cap" is settled before a bare "cap" could be — the same
                // longest-wins rule the material matcher uses, and the reason V411's family words are safe.
                + "ORDER BY length(fd.flora_key) DESC",
                (rs, row) -> new Known(rs.getString(1), rs.getString(3), rs.getBoolean(2), rs.getBoolean(4)),
                location, location);
            for (Known g : asked) {
                String plant = g.key().replace('_', ' ');
                boolean match = named.contains(plant)
                    || (g.display() != null && named.contains(g.display().toLowerCase(java.util.Locale.ROOT)));
                if (!match) continue;
                String where = g.here() ? "" : " It does not grow on this ground, so whatever you have of it came from elsewhere.";
                return g.poisonous()
                    ? "The " + plant + " is poison — not a thing that disagrees with you, but a thing that kills, "
                      + "and no amount of cooking takes that out of it." + where
                    : "There is nothing wrong with " + plant + ". It is food." + where;
            }
            // A species, for the other half of the model. Asked by name, answered by name.
            String flesh = jdbc.query(
                "SELECT ws.species_key, ws.toxic FROM wildlife_species ws "
                + " WHERE position(replace(ws.species_key,'_',' ') in ?) > 0 "
                + " ORDER BY length(ws.species_key) DESC LIMIT 1",
                rs -> rs.next() ? rs.getString(1) + "|" + rs.getBoolean(2) : null, named);
            if (flesh != null) {
                String beast = flesh.substring(0, flesh.indexOf('|')).replace('_', ' ');
                return "true".equals(flesh.substring(flesh.indexOf('|') + 1))
                    ? "The flesh of a " + beast + " is not food. Whatever is in its skin stays in the meat, and "
                      + "the fire does not drive it out — there is nothing to be had off one but the hide."
                    : "A " + beast + " is good meat. Nothing in it will do you harm that cooking will not settle.";
            }
        }

        java.util.List<String> poison = growing.stream().filter(Growth::poisonous)
            .map(g -> g.key().replace('_', ' ')).toList();
        // And what is already in your hands that came off one of them — the forage is gathered and carried long
        // before it is eaten, so the dangerous moment is not always the one you are standing in.
        java.util.List<String> carried = jdbc.queryForList(REACHABLE_CTE +
            "SELECT DISTINCT d.display_name FROM reachable r JOIN item_instance i ON i.object_id=r.id "
            + "JOIN item_definition d ON d.item_key=i.item_key "
            + "WHERE EXISTS (SELECT 1 FROM flora_drop fdr JOIN flora_definition fl ON fl.flora_key=fdr.flora_key "
            + "               WHERE fdr.item_key=i.item_key AND fl.is_poisonous) ORDER BY d.display_name",
            String.class, chronicle, location);

        StringBuilder said = new StringBuilder();
        if (!carried.isEmpty())
            said.append("You are carrying ").append(joinAnd(lower(carried))).append(", and that is poison — "
                + "not a thing that disagrees with you, but a thing that kills. Put it out of the pack. ");
        if (poison.isEmpty())
            said.append(carried.isEmpty()
                ? "You go over what grows within reach. There is nothing here that would poison you."
                : "Of what grows here, nothing else is poison.");
        else
            said.append("Of what grows within reach, ").append(joinAnd(poison))
                .append(poison.size() == 1 ? " is the one to know" : " are the ones to know")
                .append(" — poison, and no amount of cooking takes it out.");

        // AND WHAT IS ACTUALLY FOOD, because "what here is edible" and "what can I eat here" ask this rule now,
        // and "nothing will poison you" is not an answer to either. Named by what it YIELDS rather than by the
        // plant, since that is the word a hungry person uses and the word the gathering rule answers to. Only
        // what drops something of category FOOD counts: a fibre plant is harmless and is not dinner.
        java.util.List<String> edible = jdbc.queryForList(
            "SELECT DISTINCT d2.display_name FROM flora_definition fd "
            + " JOIN flora_drop d ON d.flora_key=fd.flora_key JOIN item_definition d2 ON d2.item_key=d.item_key "
            + " WHERE NOT fd.is_poisonous AND fd.organism_type <> 'TREE' AND d2.category='FOOD' AND ("
            + "   EXISTS (SELECT 1 FROM chunk_flora cf WHERE cf.chunk_id=? AND cf.flora_key=fd.flora_key AND cf.quantity > 0) "
            + "   OR fd.biome_affinity ILIKE '%' || (SELECT biome FROM world_chunk WHERE id=?) || '%') "
            + " ORDER BY d2.display_name LIMIT 6", String.class, location, location);
        if (edible.isEmpty())
            said.append(" Nothing growing here yields food, whatever else it is good for.");
        else
            said.append(" What is worth eating: ").append(joinAnd(lower(edible))).append(".");
        // The limit of what looking can do, said plainly, exactly as the water judgement ends at boiling: a
        // mushroom you cannot put a name to is not made safe by nobody having named it.
        said.append(" What you cannot put a name to, you do not know — and that is not the same as it being safe.");
        return said.toString();
    }

    /**
     * What food you have and how long it will keep (#37).
     *
     * <p>Spoilage is a complete subsystem: five tiers with their own spans (raw 18h, cooked 72h, smoked 30d,
     * dried 45d, salted 60d), a clock each object keeps, and an illness for eating what has gone over. All of it
     * was invisible from inside the game. A Chronicle could carry a fortnight of salted meat and a fish that was
     * finished by evening and had no way to tell them apart — no phrasing of the question reached anything, and
     * the survey that does walk your camp counts only structures.
     *
     * <p>Read-only, and nothing here is new information: it is the world's own record said out loud, on the same
     * reach rule that decides what you can eat, so what is counted is exactly what is within your hands.
     * Soonest to spoil is named first, because that is the one the answer is really about.
     *
     * <p>Food with no preservation state is named as keeping, without a span — that is the honest reading of the
     * record, and it is also the only place in the game where an untracked food becomes visible at all.
     */
    @Transactional(readOnly = true)
    public String foodStocktake(UUID chronicle, UUID location, Instant at) {
        record Lot(String name, int count, String tier, Long hoursLeft) { }
        java.util.List<Lot> lots = jdbc.query(REACHABLE_CTE +
            "SELECT d.display_name, COUNT(*)::int, MIN(f.preparation_kind), " +
            "       MIN(EXTRACT(EPOCH FROM (f.safe_until - ?))/3600.0) " +
            "FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN item_definition d ON d.item_key=i.item_key " +
            "LEFT JOIN food_preservation_state f ON f.object_id=r.id " +
            "WHERE d.category='FOOD' GROUP BY d.display_name " +
            // Nulls last: what has no clock on it is not what you want told first.
            "ORDER BY 4 NULLS LAST, d.display_name",
            (rs, row) -> {
                double h = rs.getDouble(4);
                return new Lot(rs.getString(1).toLowerCase(java.util.Locale.ROOT), rs.getInt(2),
                               rs.getString(3), rs.wasNull() ? null : Math.round(h));
            }, chronicle, location, Timestamp.from(at));

        if (lots.isEmpty())
            return "You go through what you are carrying and what is put by here, and there is no food in any of "
                 + "it. Nothing to eat now and nothing kept against later.";

        java.util.List<String> said = new java.util.ArrayList<>();
        int gone = 0;
        for (Lot lot : lots) {
            // "6 beech mast", not "6 beech masts" — the bare count is how this game already says a quantity of an
            // item everywhere else, and half the food names are mass nouns that no -s fits.
            String head = lot.count() > 1 ? lot.count() + " " + lot.name() : lot.name();
            if (lot.hoursLeft() == null) { said.add(head + ", which keeps"); continue; }
            if (lot.hoursLeft() <= 0) { said.add(head + ", gone over and not safe"); gone++; continue; }
            said.add(head + " (" + tierWord(lot.tier()) + ") with " + spanLeft(lot.hoursLeft()) + " left in it");
        }
        StringBuilder s = new StringBuilder("You go through the food: ").append(joinAnd(said)).append(".");
        if (gone > 0) s.append(gone == 1
            ? " One of them is past eating; it will sicken you if you try."
            : " " + gone + " of them are past eating; they will sicken you if you try.");
        return s.toString();
    }

    /** The tier a food keeps on, in the word a person would use for it. */
    private static String tierWord(String kind) {
        if (kind == null) return "untreated";
        return switch (kind) {
            case "SALTED" -> "salted"; case "SMOKED" -> "smoked"; case "DRIED" -> "dried";
            case "COOKED" -> "cooked"; case "FRESH" -> "fresh"; case "RAW" -> "raw";
            default -> kind.toLowerCase(java.util.Locale.ROOT);
        };
    }

    /** How long is left, in the coarsest unit that is still honest — nobody counts a month of salt beef in hours. */
    private static String spanLeft(long hours) {
        if (hours < 24) return hours <= 1 ? "under an hour" : hours + " hours";
        long days = hours / 24;
        return days == 1 ? "a day" : days + " days";
    }

    /** Reachable FOOD-category items as [item_key, display_name] pairs. */
    private java.util.List<String[]> reachableFoods(UUID chronicle) {
        return jdbc.query(REACHABLE_CTE +
            "SELECT DISTINCT i.item_key, d.display_name FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN item_definition d ON d.item_key=i.item_key " +
            "WHERE d.category='FOOD' ORDER BY i.item_key",
            (rs, row) -> new String[]{rs.getString(1), rs.getString(2)}, chronicle, chronicleLocation(chronicle));
    }

    /**
     * True when the chronicle can reach at least {@code required} of an item — carried,
     * in a carried container, OR lying on the ground at their current location. A felled
     * log is worked where it fell; you do not have to shoulder a whole trunk to split it,
     * which is exactly the deadlock that made felling impossible for anything too heavy
     * to carry (GitHub #17).
     */
    @Transactional(readOnly = true)
    public boolean hasAtLeastHere(UUID chronicle, UUID location, String itemKey, int required) {
        return reachCount(chronicle, location, itemKey) >= required;
    }

    /** Consume one such item, taking what is carried first and then the nearest in reach (ground or on-site store). */
    @Transactional
    public boolean consumeOneHere(UUID chronicle, UUID location, String itemKey, Instant occurredAt) {
        return consumeFromReach(chronicle, location, itemKey, occurredAt);
    }

    /** As above, but spent on a named piece of work — so a work with a stone rule gets a stone that suits it (#916). */
    @Transactional
    public boolean consumeOneHere(UUID chronicle, UUID location, String itemKey, Instant occurredAt, String processKey) {
        return consumeFromReach(chronicle, location, itemKey, occurredAt, processKey);
    }

    /**
     * WHY THIS WORK CANNOT BE DONE WITH THE STONES IN REACH, or null when it can (#916).
     *
     * <p>Asked before anything is spent, so the player learns what to look for instead of discovering it by
     * ruining a stone. The verdict on whether any stone suits comes from {@code stone_suits} — the same
     * function the spend orders by, so the two cannot disagree. What this adds is the part a predicate cannot
     * say: which property the best stone they actually have falls short on.
     *
     * <p>Silent for every process with no stone rule, which is all but thirteen of them.
     */
    @Transactional(readOnly = true)
    public String whyNoStoneSuits(UUID chronicle, UUID location, String processKey) {
        java.util.List<java.util.Map<String,Object>> rule = jdbc.queryForList(
            "SELECT item_key, shapes, min_mass_grams, max_mass_grams, min_sharpness, min_smoothness, asks " +
            "  FROM process_stone_requirement WHERE process_key=?", processKey);
        if (rule.isEmpty()) return null;
        java.util.Map<String,Object> r = rule.get(0);
        String itemKey = (String) r.get("item_key");

        Integer fit = jdbc.queryForObject(REACHABLE_CTE +
            "SELECT COUNT(*) FROM reachable r JOIN item_instance i ON i.object_id=r.id " +
            " WHERE i.item_key=? AND stone_suits(r.id, ?)",
            Integer.class, chronicle, location, itemKey, processKey);
        if (fit != null && fit > 0) return null;

        // Nothing suits. Now say why, reading the best of what they have rather than an arbitrary one: the
        // stone that comes CLOSEST on the rule's own terms, so "too small" names the biggest they are carrying.
        StoneSuitability.Requirement want = new StoneSuitability.Requirement(
            shapesOf(r.get("shapes")),
            (Integer) r.get("min_mass_grams"), (Integer) r.get("max_mass_grams"),
            r.get("min_sharpness")  == null ? null : ((Number) r.get("min_sharpness")).intValue(),
            r.get("min_smoothness") == null ? null : ((Number) r.get("min_smoothness")).intValue(),
            (String) r.get("asks"));

        java.util.List<Stoneness> have = jdbc.query(REACHABLE_CTE +
            "SELECT COALESCE(sp.mass_grams,750) m, COALESCE(sp.volume_ml,300) v, COALESCE(sp.shape,'IRREGULAR') s, " +
            "       COALESCE(sp.sharpness,0) sh, COALESCE(sp.smoothness,0) sm " +
            "  FROM reachable r JOIN item_instance i ON i.object_id=r.id " +
            "  LEFT JOIN stone_properties sp ON sp.object_id=r.id WHERE i.item_key=?",
            (rs, n) -> new Stoneness(rs.getInt("m"), rs.getInt("v"), rs.getString("s"), rs.getInt("sh"), rs.getInt("sm")),
            chronicle, location, itemKey);

        String wrongWith = null;
        for (String noticed : StoneSuitability.NOTICED_IN_THIS_ORDER) {
            for (Stoneness s : have) {
                String w = StoneSuitability.whatIsWrong(s, want);
                if (noticed.equals(w)) { wrongWith = w; break; }
            }
            if (wrongWith != null) break;
        }
        if (wrongWith == null && !have.isEmpty()) wrongWith = StoneSuitability.whatIsWrong(have.get(0), want);

        return StoneSuitability.refusal(namedInTheCatalogue(itemKey), have.size(), wrongWith, want.asks());
    }


    // =========================================================================================================
    // WORKING A STONE TO A PURPOSE (#916, V512).
    //
    // V510 made eighteen processes read a stone's properties and refuse the wrong stone, naming the one thing
    // most wrong with it. This is the answer to that refusal: a Chronicle told "too blunt" can now put an edge
    // on the stone they are holding instead of walking uphill to look for another.
    //
    // ONE READER. The gate that refuses, the prose that explains and the update that writes all go through
    // StoneShaping, which is a pure static for the same reason Exertion and StoneSuitability are: three
    // readers of one question is how this project gets a stone that is heavy to the pack and light to the
    // basket. The table decides what each operation does; nothing here holds a second opinion about it.
    // =========================================================================================================

    /** One stone in reach, with its own properties — or V504's reading of a stone that has none. */
    private record StoneInReach(UUID id, Stoneness is) { }

    /**
     * Work a stone, if that is what the words asked for. Null when they did not, so the caller falls through
     * to the ordinary process matcher and nothing about the rest of the game changes.
     *
     * <p>TWO CONDITIONS TO REACH IT, and both were measured against the live catalogue before either was
     * claimed. The sentence must name a stone, and it must name one of these operations by the PROPERTY it
     * works — "put an edge on", "flatten", "smooth off". The bare verbs are all taken: {@code knap} by
     * knap_tool_stone and knap_arrowheads, {@code grind} by three grindings, {@code dress} by four dressings,
     * {@code shape} by six. So "put an edge on the stone" is a different request from "knap a tool stone"
     * rather than a theft of it, and "sharpen the knife" reaches none of it.
     */
    @Transactional
    public String[] shapeStone(UUID chronicle, UUID location, String actionText, Instant at) {
        if (!StoneShaping.namesAStone(actionText)) return null;
        StoneShaping.Op op = shapingAskedFor(actionText);
        if (op == null) return null;

        List<StoneInReach> stones = jdbc.query(REACHABLE_CTE +
            "SELECT r.id, COALESCE(sp.mass_grams,750) m, COALESCE(sp.volume_ml,300) v, " +
            "       COALESCE(sp.shape,'IRREGULAR') s, COALESCE(sp.sharpness,0) sh, COALESCE(sp.smoothness,0) sm " +
            "  FROM reachable r JOIN item_instance i ON i.object_id=r.id " +
            "  LEFT JOIN stone_properties sp ON sp.object_id=r.id " +
            " WHERE i.item_key='field_stone' ORDER BY COALESCE(sp.mass_grams,750) DESC",
            (rs, n) -> new StoneInReach((UUID) rs.getObject("id"),
                new Stoneness(rs.getInt("m"), rs.getInt("v"), rs.getString("s"), rs.getInt("sh"), rs.getInt("sm"))),
            chronicle, location);
        if (stones.isEmpty()) return new String[]{"FAILED",
            "You have no field stone in reach to work. This wants a loose stone in the hand first — the ground "
            + "gives them up readily enough in most country."};

        // HEAVIEST FIRST, because mass is what the work spends and a heavier stone survives more of it. The
        // same ordering decides the refusal, so "there would be too little left" names the BIGGEST stone they
        // have rather than an arbitrary one — V510's rule, kept here so the two refusals read alike.
        StoneInReach working = null;
        for (StoneInReach stone : stones)
            if (StoneShaping.whyItCannotBeWorked(stone.is(), op) == null) { working = stone; break; }
        if (working == null) return new String[]{"FAILED",
            "You turn the best stone you have over and give it up: " + StoneShaping.whyItCannotBeWorked(stones.get(0).is(), op) + "."};

        // THE TOOL MUST BE A DIFFERENT STONE. You cannot knap a stone with itself, and a Chronicle carrying
        // exactly one stone is told so rather than being refused for a reason they cannot see.
        final UUID blank = working.id();
        UUID tool = jdbc.query(REACHABLE_CTE +
            "SELECT r.id FROM reachable r JOIN item_instance i ON i.object_id=r.id " +
            " WHERE i.item_key = ANY(?) AND r.id <> ? LIMIT 1",
            rs -> rs.next() ? (UUID) rs.getObject(1) : null,
            chronicle, location, op.toolItems().toArray(new String[0]), blank);
        if (tool == null) return new String[]{"FAILED",
            "Your hands alone will not do this. You want " + op.toolAsks() + "."};

        Stoneness now = StoneShaping.after(working.is(), op);
        jdbc.update("INSERT INTO stone_properties (object_id,mass_grams,volume_ml,shape,sharpness,smoothness) " +
                    "VALUES (?,?,?,?,?,?) ON CONFLICT (object_id) DO UPDATE SET " +
                    "mass_grams=EXCLUDED.mass_grams, volume_ml=EXCLUDED.volume_ml, shape=EXCLUDED.shape, " +
                    "sharpness=EXCLUDED.sharpness, smoothness=EXCLUDED.smoothness",
            blank, now.grams(), now.volume(), now.shape(), now.sharpness(), now.smoothness());
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) " +
                    "VALUES (?,?,'SHAPED',jsonb_build_object('shaping',?,'shape',?,'sharpness',?,'smoothness',?))",
            blank, Timestamp.from(at), op.key(), now.shape(), now.sharpness(), now.smoothness());

        // WHAT CAME OFF. Knapping throws real flakes, which is where a flake knife comes from; pecking and
        // abrading make dust, which is not a thing a Chronicle carries, so those operations yield nothing and
        // the table says so by holding no item key at all.
        int flakes = StoneShaping.flakesFrom(working.is(), op);
        for (int i = 0; i < flakes; i++)
            createCarriedItem(chronicle, op.yieldsItem(), namedInTheCatalogue(op.yieldsItem()), at, "KNAPPED");

        String gathered = flakes == 0 ? ""
            : flakes == 1 ? " One flake worth keeping has come off it, and you pick that up."
            : " Flakes worth keeping have come off it, and you gather those up.";
        return new String[]{"SUCCEEDED", op.narration() + " " + StoneShaping.asItIsNow(now) + gathered,
                            "SHAPING:" + op.key()};
    }

    /**
     * Which operation the words asked for, by longest matching phrase — the same tie rule the process keyword
     * matcher keeps (V318), because an equal-length tie silently running the lexically-first row is a defect
     * this project has already shipped once and paid for.
     */
    private StoneShaping.Op shapingAskedFor(String actionText) {
        StoneShaping.Op best = null;
        int longest = -1;
        for (StoneShaping.Op op : everyShapingOperation())
            for (String keyword : op.keywordList())
                if (keyword.length() > longest && StoneShaping.saidAs(actionText, keyword)) {
                    best = op; longest = keyword.length();
                }
        return best;
    }

    /** The operations as the table holds them. Pure data: a new one is playable by migration alone. */
    @Transactional(readOnly = true)
    public List<StoneShaping.Op> everyShapingOperation() {
        return jdbc.query(
            "SELECT shaping_key, display_name, keywords, becomes_shape, sharpness_delta, smoothness_delta, " +
            "       mass_removed_pct, min_mass_after, max_smoothness_in, tool_items, tool_asks, " +
            "       duration_minutes, yields_item, narration FROM stone_shaping ORDER BY shaping_key",
            (rs, n) -> new StoneShaping.Op(
                rs.getString("shaping_key"), rs.getString("display_name"), rs.getString("keywords"),
                rs.getString("becomes_shape"), rs.getInt("sharpness_delta"), rs.getInt("smoothness_delta"),
                rs.getInt("mass_removed_pct"), rs.getInt("min_mass_after"),
                rs.getObject("max_smoothness_in") == null ? null : rs.getInt("max_smoothness_in"),
                List.of((String[]) rs.getArray("tool_items").getArray()),
                rs.getString("tool_asks"), rs.getInt("duration_minutes"),
                rs.getString("yields_item"), rs.getString("narration")));
    }

    /** A {@code TEXT[]} column as a set, because JDBC hands it back as a java.sql.Array or a String. */
    static java.util.Set<String> shapesOf(Object column) {
        if (column == null) return null;
        if (column instanceof java.sql.Array a) {
            try {
                Object raw = a.getArray();
                if (raw instanceof Object[] values) {
                    java.util.Set<String> out = new java.util.LinkedHashSet<>();
                    for (Object v : values) if (v != null) out.add(String.valueOf(v));
                    return out.isEmpty() ? null : out;
                }
            } catch (java.sql.SQLException e) { return null; }
        }
        String s = String.valueOf(column).replaceAll("^\\{|}$", "");
        if (s.isBlank()) return null;
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (String part : s.split(",")) {
            String t = part.trim().replaceAll("^\"|\"$", "");
            if (!t.isEmpty()) out.add(t);
        }
        return out.isEmpty() ? null : out;
    }
    @Transactional
    public UUID createCarriedItem(UUID chronicle, String itemKey, String displayName, Instant occurredAt, String transitionType) {
        return createCarriedItem(chronicle, itemKey, displayName, occurredAt, transitionType, QualityGrade.SOUND);
    }
    /**
     * An item held by some other world object than the Chronicle — a native community's store (#111), for one. It is
     * a real item with a transition on the ledger, and if it is food it keeps on the same clock food keeps on
     * anywhere else, so a store's stock can spoil and run out rather than being a number that never changes.
     */
    @Transactional
    public UUID createHeldItem(UUID holder, String itemKey, String displayName, Instant occurredAt, String transitionType) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, displayName, holder);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state,quality_grade) VALUES (?,?,'SOUND','SOUND')", id, itemKey);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,?,jsonb_build_object('itemKey',?))", id, Timestamp.from(occurredAt), transitionType, itemKey);
        String keep = keepKindFor(itemKey);
        if (keep != null) registerPreserved(id, keep, occurredAt);
        return id;
    }

    /**
     * The tier an item keeps on, or null for anything that is not food (#37, #60).
     *
     * <p>The named map is the authority where a preparation decides the span — salting, smoking, drying, a wet
     * cooked dish. <b>Everything else that is FOOD falls back to the foraged reading rather than to nothing</b>,
     * and that fallback is the point of this method: the map was a hand-written list standing in for a table, and
     * a made food missing from it never spoiled at all.
     *
     * <p>Eight made foods were in exactly that state — acorn flour, grain flour, wild grain, hazelnut and walnut
     * kernels, a peeled root, a washed root and a bait pouch — because nothing had added them. A washed root is
     * the #60 defect again: <i>processing a perishable food laundered it into food that never spoiled</i>, the
     * same way gutting a fish once did. The dry keepers genuinely do keep for weeks and take DRIED; a prepared
     * root is produce and takes FRESH; worms and crushed berries in a pouch are produce too.
     *
     * <p>Fixing it by adding eight cases would have left the next made food to be found the same way. Both paths
     * already agreed on all eight, so the honest fix is to stop asking the list and let the fallback answer.
     */
    private String keepKindFor(String itemKey) {
        String named = preservationKind(itemKey);
        if (named != null) return named;
        return "FOOD".equals(jdbc.query("SELECT category FROM item_definition WHERE item_key=?",
                                        rs -> rs.next() ? rs.getString(1) : null, itemKey))
             ? foragedKeepKind(itemKey) : null;
    }

    /** As above, but with an explicit quality grade — used by processes and assemblies whose output grade flows from their inputs (M3b). */
    public UUID createCarriedItem(UUID chronicle, String itemKey, String displayName, Instant occurredAt, String transitionType, QualityGrade grade) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, displayName, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state,quality_grade,made_by) VALUES (?,?,'SOUND',?,?)",
            id, itemKey, grade.name(), whoseHandsThese(chronicle, transitionType));
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,?,jsonb_build_object('itemKey',?))", id, Timestamp.from(occurredAt), transitionType, itemKey);
        assertCarryCapacity(chronicle);
        return id;
    }

    /**
     * WHOSE HANDS MADE IT (#1013, V506) — recorded where it is known, and nowhere else.
     *
     * <p>The maker is the first argument to every one of these creation methods and was being thrown away,
     * so a knife a predecessor knapped read exactly like one knapped this morning and <i>"it was crafted by
     * hand"</i> was the most the game could say about either.
     *
     * <p>Only for what a Chronicle SHAPED. {@code current_owner_id} is who holds it NOW, which is the thing
     * the ticket is most insistent must not be confused with this: picking a thing up makes you its bearer
     * and never its maker. And nobody made a berry — a foraged thing gets no maker at all rather than being
     * credited to whoever bent down for it.
     */
    private static UUID whoseHandsThese(UUID chronicle, String transitionType) {
        return com.devosphere.draugr.chronicle.WhoseWork.aChronicleShapedIt(transitionType) ? chronicle : null;
    }

    /** The Chronicle's current sustained mass-carrying capacity in grams, including any equipped carrying aid (#57). */
    @Transactional(readOnly = true)
    public int sustainedMassCapacity(UUID chronicle) { return loadState(chronicle).sustainedMassCapacityGrams(); }

    /** How much a draft beast tires from one bout of work (moving/travelling with a vehicle hitched), and how much a
     *  spell of rest gives back. Fatigue scales its haul in loadState (#100/#101). */
    private static final int DRAFT_FATIGUE_PER_WORK = 20;
    // What geared work costs is now draft_gear.eases_fatigue_to, per piece of gear (#106, V371). The constant is
    // gone rather than kept beside the table: two answers to one question is how the reed-goods list drifted.
    private static final int DRAFT_REST_RECOVERY = 40;

    /** Terrain the draft team crosses easily — open ground a vehicle rolls or drags over without a fight. Everything
     *  else (forest, mountain, highland, wetland, bog) is rough going that strains a hauling beast half again as hard,
     *  so a keeper routes a loaded team over open country to spare it (#103 terrain/route). */
    private boolean isEasyDraftGround(String biome) {
        return "GRASSLAND".equals(biome) || "PLAINS".equals(biome) || "COAST".equals(biome);
    }

    /** Work the Chronicle's hitched draft beasts (#101): moving or travelling with a draft vehicle to hand tires every
     *  tamed draft-capable beast bonded to them, up to spent. A beast with no vehicle to pull is not worked. Proper
     *  draft gear — a harness or a yoke (#102) — spreads the load, so a harnessed beast tires slower for the same work.
     *  Rough ground (#103) tires it half again as hard — the reason a loaded team is routed over open country. */
    @Transactional
    public String workDraftBeasts(UUID chronicle) {
        String biome = jdbc.query("SELECT ch.biome FROM world_object cw JOIN world_chunk ch ON ch.id=cw.current_location_id WHERE cw.id=?",
            rs -> rs.next() ? rs.getString(1) : null, chronicle);
        // Rough going strains the team half again as hard, geared or not. The numerator is the ungeared cost;
        // what gear takes off it is `draft_gear.eases_fatigue_to` (#106, V371), read per beast in the statement
        // below rather than baked into a constant here, so a heavier yoke can be worth more than a light one.
        boolean easy = isEasyDraftGround(biome);
        int hard = easy ? DRAFT_FATIGUE_PER_WORK : DRAFT_FATIGUE_PER_WORK * 3 / 2;
        jdbc.update(
            // A harness is worn by ONE beast (#106). This was a single EXISTS over the keeper's goods, so one
            // harness spread the load across a team of any size — buy one strap, and eight oxen pull easy for
            // ever. The winter blanket three lines of this class away already had the honest rule, counting
            // covers against beasts by bond, and this is the same rule in the same shape.
            //
            // And a BROKEN harness spread nothing, because a broken strap is a strap that parted: the draft
            // VEHICLE in the same statement was already checked for that, and the gear that hitches the beast
            // to it was not.
            // AND A LAME BEAST DRAWS AS THOUGH IT HAD NO GEAR AT ALL (#106, V414). A collar spreads a load across
            // the shoulder; it does nothing whatever for a foot the animal will not stand on. Written as a CASE
            // around the gear rather than as a separate statement, so a lame beast cannot be charged twice — and
            // so the gear's own figure is still what the sound ones pay.
            "UPDATE wildlife_bond wb SET draft_fatigue = LEAST(100, draft_fatigue + " +
            "  CASE WHEN wb.hoof_condition <= " + FOOT_IS_LAME + " THEN ? " +
            "       ELSE COALESCE(" + gearOnBeast(easy) + ", ?) END), " +
            "  draft_conditioning = LEAST(100, draft_conditioning + 3) " +
            beastsAtWork(),
            hard, hard, chronicle, chronicle);
        return haulageReport(chronicle, easy);
    }

    /**
     * Which of a keeper's bonded beasts are actually at work when they travel: tamed, of a draft species, and with
     * a sound draft vehicle of the keeper's to pull. A beast with nothing to pull is not worked.
     *
     * <p>Shared by the two statements that must never disagree about it — the one that tires the team, and the one
     * that tells the keeper what the pull cost them. Takes the chronicle twice.
     */
    private static String beastsAtWork() {
        return "WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED' " +
            "AND EXISTS (SELECT 1 FROM wildlife_population wp JOIN draft_species ds ON ds.species_key=wp.species_key WHERE wp.id=wb.population_id) " +
            "AND EXISTS (SELECT 1 FROM item_instance ti JOIN world_object tw ON tw.id=ti.object_id " +
            "  WHERE ti.item_key IN (SELECT item_key FROM draft_vehicle) AND ti.condition_state <> 'BROKEN' AND tw.current_owner_id=? AND tw.lifecycle_state='ACTIVE')";
    }

    /**
     * What your team can pull, asked standing still (#37).
     *
     * <p>The draft subsystem is finished and almost entirely invisible. Gear is sized to the body, so a collar
     * harness eases a goat and does nothing whatever for an ox; four vehicles have four different beds; rough
     * ground tires a team half again as hard; fatigue, hunger, thirst and conditioning all scale what a beast can
     * draw. <b>All of it is computed inside an UPDATE that runs only when you walk</b>, and the one line of prose
     * about it comes back as part of a journey. A keeper standing in their own camp could not ask what their
     * oxen would pull, whether the strap they own fits them, or which of them was blown.
     *
     * <p>Worse than silent: every sentence that asked was answered by a recipe for a cart. "pull the cart",
     * "load the cart", "hitch the ox to the cart" all reached the cart's own assembly and were told what timber
     * they lacked.
     *
     * <p>Read-only, and nothing here is new: it is the same {@code gearOnBeast} expression the haul charges by
     * and the same {@code bestBed} cap the load uses, said out loud. Deliberately a LOOSER clause than
     * {@link #beastsAtWork()}, which requires a vehicle to exist — a keeper with two tamed oxen and no cart has
     * the most to be told, and that clause would tell them nothing.
     */
    @Transactional(readOnly = true)
    public String judgeHaulage(UUID chronicle) {
        String biome = jdbc.query("SELECT ch.biome FROM world_object cw JOIN world_chunk ch ON ch.id=cw.current_location_id WHERE cw.id=?",
            rs -> rs.next() ? rs.getString(1) : null, chronicle);
        boolean easy = isEasyDraftGround(biome);

        java.util.List<java.util.Map<String,Object>> team = jdbc.queryForList(
            "SELECT (SELECT wp2.species_key FROM wildlife_population wp2 WHERE wp2.id=wb.population_id) AS species, " +
            "  (" + gearOnBeast(easy) + ") IS NOT NULL AS geared, wb.draft_fatigue AS spentness, " +
            "  GREATEST(wb.draft_hunger, wb.draft_thirst) AS want, wb.draft_conditioning AS seasoned, " +
            "  wb.hoof_condition AS foot, " +
            "  (SELECT ws7.feet_need_paring FROM wildlife_population wp7 JOIN wildlife_species ws7 " +
            "     ON ws7.species_key=wp7.species_key WHERE wp7.id=wb.population_id) AS has_feet " +
            "FROM wildlife_bond wb WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED' " +
            "AND EXISTS (SELECT 1 FROM wildlife_population wp JOIN draft_species ds ON ds.species_key=wp.species_key " +
            "            WHERE wp.id=wb.population_id) ORDER BY wb.draft_fatigue DESC",
            // One parameter, not two: gearOnBeast carries no placeholder of its own (it reaches the keeper
            // through wb.chronicle_id), and this clause is the looser one rather than beastsAtWork's pair.
            chronicle);

        java.util.List<String> vehicles = jdbc.queryForList(
            "SELECT DISTINCT w.display_name FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "JOIN draft_vehicle dv ON dv.item_key=i.item_key " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.condition_state <> 'BROKEN' " +
            "ORDER BY w.display_name", String.class, chronicle);
        java.util.List<String> gear = jdbc.queryForList(
            "SELECT DISTINCT w.display_name FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "JOIN draft_gear dg ON dg.item_key=i.item_key " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.condition_state <> 'BROKEN' " +
            "ORDER BY w.display_name", String.class, chronicle);

        if (team.isEmpty())
            return vehicles.isEmpty()
                ? "You have nothing tamed that pulls, and nothing for it to pull. A beast has to be tamed to the "
                + "hand before it will draw anything, and then it needs something to draw."
                : "You have " + joinAnd(withArticle(vehicles)) + " and nothing tamed to put in front of it. It will "
                + "sit where you left it until there is a beast that answers to you.";

        java.util.List<String> said = new java.util.ArrayList<>();
        int geared = 0, blown = 0, wanting = 0, lame = 0, longInTheFoot = 0;
        java.util.List<String> bare = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> beast : team) {
            String name = String.valueOf(beast.get("species")).replace('_', ' ');
            if (Boolean.TRUE.equals(beast.get("geared"))) geared++; else bare.add(name);
            if (((Number) beast.get("spentness")).intValue() >= UNFIT_TO_CARRY) blown++;
            if (((Number) beast.get("want")).intValue() >= UNFIT_TO_CARRY) wanting++;
            // The foot (#106, V414), counted here because this is the statement that charges the haul and so the
            // one place the keeper is owed the reason their team is paying full rate in good gear.
            boolean hasFeet = Boolean.TRUE.equals(beast.get("has_feet"));
            int foot = beast.get("foot") == null ? 100 : ((Number) beast.get("foot")).intValue();
            if (hasFeet && foot <= FOOT_IS_LAME) lame++;
            else if (hasFeet && foot <= FEET_WANT_PARING) longInTheFoot++;
        }
        // The team and what it has to draw are ONE sentence, joined by a comma: said as two they read as
        // "You have 1 tamed to the draught. and a cart for them to draw", which is how the first cut read.
        said.add("You have " + team.size() + (team.size() == 1 ? " beast" : " beasts") + " tamed to the draught"
               + (vehicles.isEmpty()
                  ? ", and nothing for them to pull — a beast with no load behind it is a beast standing still"
                  : ", and " + joinAnd(withArticle(vehicles)) + " for them to draw"));

        if (gear.isEmpty())
            said.add("You keep no gear for them at all, so they would haul against bare rope and pay for every mile of it");
        else if (geared == team.size())
            said.add("The " + joinAnd(lower(gear)) + " you keep fits them, and the weight would ride spread rather than on one strap");
        else if (geared == 0)
            said.add("The " + joinAnd(lower(gear)) + " you keep goes on none of them — nothing you have will fit an "
                   + "animal that size, so the whole load would hang off bare rope");
        else
            said.add("Your gear fits some of them; the " + joinAnd(bare) + " would pull bare alongside");

        // THE FOOT BEFORE THE GEAR'S VERDICT MEANS ANYTHING (#106, V414). Said here rather than left to
        // CHECK_STOCK because this is the statement that charges the haul, and a lame beast pays the ungeared
        // rate no matter what is on its shoulders — so a keeper reading "the collar harness fits them" and still
        // watching their team blow is owed the reason in the same breath.
        if (lame > 0) said.add(lame == 1
            ? "One of them is lame, and a foot it will not stand on is not helped by any strap you own — it pays "
              + "the full rate of a bare-rope haul until the foot is pared"
            : lame + " of them are lame, and feet they will not stand on are not helped by any strap you own — "
              + "they pay the full rate of a bare-rope haul until those feet are pared");
        if (longInTheFoot > 0) said.add(longInTheFoot == 1
            ? "One of them is getting long in the foot and wants the knife before it goes lame"
            : longInTheFoot + " of them are getting long in the foot and want the knife before they go lame");
        if (blown > 0) said.add(blown == 1 ? "One of them is blown and will haul nothing until it has stood a long while"
                                           : blown + " of them are blown and will haul nothing until they have stood a long while");
        if (wanting > 0) said.add(wanting == 1 ? "One of them wants feeding or watering before it draws well"
                                               : wanting + " of them want feeding or watering before they draw well");
        if (!vehicles.isEmpty())
            said.add(easy ? "The ground here is open going, which is the easiest work they will get"
                          : "The ground here is broken going, and they would labour half again as hard over it as over open country");
        return String.join(". ", said) + ".";
    }

    /** Lower-cased for prose. */
    private static java.util.List<String> lower(java.util.List<String> names) {
        return names.stream().map(n -> n.toLowerCase(java.util.Locale.ROOT)).toList();
    }

    /** Lower-cased and given its article, so a list reads "a cart and an ox-yoke" rather than "cart, ox-yoke".
     *  Used where the sentence does not supply a determiner of its own — "Your an ox-yoke" was the first cut. */
    private static java.util.List<String> withArticle(java.util.List<String> names) {
        return lower(names).stream()
            .map(s -> s.isEmpty() ? s : ("aeiou".indexOf(s.charAt(0)) >= 0 ? "an " + s : "a " + s))
            .toList();
    }

    private static String joinAnd(java.util.List<String> parts) {
        if (parts.isEmpty()) return "";
        if (parts.size() == 1) return parts.get(0);
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
    }

    /**
     * What a keeper sees of their own team after a haul (#106), or "" when nothing of theirs pulled.
     *
     * <p><b>The gear was silent.</b> V371 sized draft gear to the body, so a collar harness eases a goat and does
     * nothing whatever for an ox, and {@link #gearThatFitsNothingKept} says so at the moment such gear is MADE.
     * But a keeper who already owns the wrong strap hauls with it for ever and is told nothing, because the tiring
     * happens inside an UPDATE with no prose attached to it: the gear is exactly as invisible as having no gear.
     * This is the hauling half of that same sentence, and it names the one thing the keeper cannot otherwise see —
     * how many of the team were in gear that fitted them, and how many pulled bare.
     *
     * <p>Read with the SAME clauses as the statement above and the same {@link #gearOnBeast} expression, so the
     * report can never claim a beast worked that the update did not tire, nor call a beast geared that the update
     * charged the full ungeared price. That is why the clause is a method rather than a second copy.
     */
    private String haulageReport(UUID chronicle, boolean easy) {
        java.util.List<java.util.Map<String, Object>> team = jdbc.queryForList(
            "SELECT (SELECT wp2.species_key FROM wildlife_population wp2 WHERE wp2.id=wb.population_id) AS species, " +
            "  (" + gearOnBeast(easy) + ") IS NOT NULL AS geared, wb.draft_fatigue AS spentness " +
            "FROM wildlife_bond wb " + beastsAtWork() + " ORDER BY geared, species", chronicle, chronicle);
        if (team.isEmpty()) return "";

        int geared = 0;
        String bare = null, blown = null;
        for (java.util.Map<String, Object> beast : team) {
            String name = String.valueOf(beast.get("species")).replace('_', ' ');
            if (Boolean.TRUE.equals(beast.get("geared"))) geared++;
            else if (bare == null) bare = name;
            if (((Number) beast.get("spentness")).intValue() >= UNFIT_TO_CARRY && blown == null) blown = name;
        }

        StringBuilder said = new StringBuilder();
        if (geared == team.size()) {
            said.append(" The load comes on behind you steadily, the weight of it spread over gear that fits.");
        } else if (geared == 0) {
            said.append(team.size() == 1
                ? " The " + bare + " hauls against bare rope: you have nothing that will go on an animal that size, "
                  + "and the whole of the load hangs off the one strap and its shoulders."
                : " The team hauls against bare rope. Nothing you keep fits any of them, and each mile takes more "
                  + "out of them than it needs to.");
        } else {
            said.append(" Some of the team are in gear that fits them and lean into it easily. The " + bare
                + " is not: you keep nothing that will go on it, so it pulls bare alongside and pays for the "
                + "difference.");
        }
        if (!easy) said.append(" The ground is broken going, and they labour harder for it than they would on open country.");
        if (blown != null) said.append(" The " + blown + " is blown, head down and blowing hard. It will haul nothing "
            + "more until it has stood a long while.");
        return said.toString();
    }

    /**
     * What a bout costs THIS beast in the best gear it has that actually fits it (#106, V371), or NULL when it is
     * working bare — the caller supplies the ungeared cost for that case.
     *
     * <p>Three rules, and each of them was missing something:
     * <ul>
     *   <li><b>One piece of gear to one animal</b>, counted the way {@link #coveredBy} counts winter blankets: a
     *       keeper with two harnesses and three oxen harnesses two of them, decided by bond so the answer never
     *       depends on the order rows arrive in. This was a single EXISTS, so one strap geared a team of any size.</li>
     *   <li><b>Sound gear only.</b> A parted strap pulls nothing. The draft <i>vehicle</i> in the same statement
     *       was always checked for this; the gear hitching the beast to it was not.</li>
     *   <li><b>Gear that fits the body.</b> V369's ceiling, read with the same {@code body_size_rank()}: a collar
     *       harness is not a thing you put on the neck of an ox.</li>
     * </ul>
     *
     * @param easy whether this is easy draft ground; rough going strains a geared beast half again as hard too
     */
    private static String gearOnBeast(boolean easy) {
        String cost = easy ? "g.eases_fatigue_to" : "((g.eases_fatigue_to * 3) / 2)";
        return "(SELECT MIN(" + cost + ") FROM draft_gear g " +
               " WHERE body_size_rank(g.fits_up_to_size) >= body_size_rank(" +
               "         (SELECT ws5.size_tier FROM wildlife_population wp5 JOIN wildlife_species ws5 ON ws5.species_key=wp5.species_key " +
               "           WHERE wp5.id=wb.population_id)) " +
               "   AND (SELECT count(*) FROM item_instance hi JOIN world_object hw ON hw.id=hi.object_id " +
               "         WHERE hi.item_key=g.item_key AND hw.current_owner_id=wb.chronicle_id " +
               "           AND hw.lifecycle_state='ACTIVE' AND hi.condition_state <> 'BROKEN') " +
               "     >= (SELECT count(*) FROM wildlife_bond h3 JOIN wildlife_population p3 ON p3.id=h3.population_id " +
               "          JOIN draft_species d3 ON d3.species_key=p3.species_key " +
               "          WHERE h3.chronicle_id=wb.chronicle_id AND h3.bond_stage='TAMED' AND h3.id <= wb.id " +
               "            AND body_size_rank(g.fits_up_to_size) >= body_size_rank(" +
               "                  (SELECT ws6.size_tier FROM wildlife_species ws6 WHERE ws6.species_key=p3.species_key))))";
    }

    /** Rest the Chronicle's draft beasts (#101): a spell of rest or sleep lets every bonded beast recover some fatigue,
     *  down to fresh. The beast rests where its handler rests. */
    @Transactional
    public void restDraftBeasts(UUID chronicle) {
        jdbc.update("UPDATE wildlife_bond SET draft_fatigue = GREATEST(0, draft_fatigue - ?) WHERE chronicle_id=? AND draft_fatigue > 0",
            DRAFT_REST_RECOVERY, chronicle);
    }

    /** How much a penned beast recovers each turn of the world (#100/#108). */
    private static final int PEN_REST_RECOVERY = 25;

    /** Rest the draft beasts of any keeper who has somewhere at hand to keep them (#108): each turn of the world, a
     *  beast whose keeper stands where a stock shelter stands recovers draft-fatigue even as the keeper works — so a
     *  pen keeps the draft team fresh.
     *
     *  <p>Which structures those are is <b>data</b>, not a list written here (V293). This named three literals —
     *  ANIMAL_PEN, HITCHING_POST, TETHER_LINE — while the catalogue grew the animal houses a keeper would actually
     *  raise: a cattle byre, a goat fold, a pig sty, a poultry coop, a timber barn, every one of them buildable
     *  today from a verified assembly. None of them rested anything. A byre exists to be the place an ox stands
     *  overnight, and it was scenery. {@code construction_kind.shelters_stock} is now the question, so raising one
     *  more animal house is a data row rather than another literal to remember.
     *
     *  <p>A ruined shelter holds nothing, so integrity is required here as it is everywhere else stock are kept.
     *  Set-based over the whole world; runs in the tick. */
    @Transactional
    public void restPennedDraftBeasts(Instant now) {
        jdbc.update(
            "UPDATE wildlife_bond wb SET draft_fatigue = GREATEST(0, draft_fatigue - ?) " +
            // A KEEPING, NOT MERELY A BOND (#108). This pass and exposeYoungToTheCold were the two of ten that
            // never read the stage, so they rested and watched over animals that were never tamed — and, once
            // the death path began releasing a dead keeper's stock, would have gone on resting a corpse's ox in
            // a byre nobody owned while the other eight correctly stopped.
            // A PEN RESTS WHAT IS IN IT (#37/V450). An animal turned out to grass stands out all night; the
            // byre it is not in does not take the weather off it.
            "WHERE wb.draft_fatigue > 0 AND wb.bond_stage = 'TAMED' AND wb.released_at IS NULL " +
            "  AND wb.at_pasture_since IS NULL AND EXISTS (" +
            "  SELECT 1 FROM world_object cw JOIN construction_project cp ON " + stillSound("cp") + " " +
            "    AND EXISTS(SELECT 1 FROM construction_kind ck WHERE ck.project_kind=cp.project_kind AND ck.shelters_stock) " +
            "  JOIN world_object pw ON pw.id=cp.object_id AND pw.lifecycle_state='ACTIVE' AND pw.current_location_id=cw.current_location_id " +
            "  WHERE cw.id=wb.chronicle_id)", PEN_REST_RECOVERY);
    }

    /** What being out ON the grass is worth, over and above the relief a beast got for its keeper merely
     *  standing on grassland. Smaller than that base relief: turning them out is a help, not a transformation. */
    private static final int AT_PASTURE_EXTRA_RELIEF = 6;

    private static final int DRAFT_THIRST_PER_TURN = 4;   // a beast dries out faster than it grows hungry
    private static final int DRAFT_WATER_RELIEF    = 40;  // reaching water settles it quickly

    /**
     * Turn of the world for draft thirst (V267). wildlife_bond tracked fatigue, conditioning and hunger but nothing
     * for water, so an animal never needed a drink and every watering structure was inert by construction. Thirst
     * mirrors hunger: it rises as the world turns, and falls where the keeper's ground actually holds water — wet
     * ground, a freshwater site, or a built trough or catchment. Stock kept on dry ground must have water brought to
     * them, and a thirsty beast hauls less (the haul formula weighs thirst alongside fatigue and hunger).
     */
    @Transactional
    public void advanceDraftThirst(Instant now) {
        jdbc.update(
            "UPDATE wildlife_bond wb SET draft_thirst = CASE WHEN EXISTS (" +
            "  SELECT 1 FROM world_object cw JOIN world_chunk ch ON ch.id=cw.current_location_id WHERE cw.id=wb.chronicle_id AND (" +
            "     ch.biome IN ('WETLAND','RIVER_BANK') " +
            "     OR EXISTS(SELECT 1 FROM ecology_site es WHERE es.chunk_id=ch.id AND (" + com.devosphere.draugr.ecology.FreshWater.sites("es") + ")) " +
            "     OR EXISTS(SELECT 1 FROM construction_project cp JOIN world_object tw ON tw.id=cp.object_id " +
            "               WHERE cp.project_kind IN ('WATERING_STATION','RAINWATER_CATCHMENT') AND " + stillSound("cp") + " " +
            "                 AND tw.lifecycle_state='ACTIVE' AND tw.current_location_id=ch.id))) " +
            "  THEN GREATEST(0, draft_thirst - ?) ELSE LEAST(100, draft_thirst + ? + " + heatOnStock() + ") END " +
            // Every kept animal (#122), for the same reason as hunger above: a beast that cannot be thirsty makes
            // every trough, catchment and watering station beside it decoration for all but eleven species.
            "WHERE wb.bond_stage='TAMED'",
            DRAFT_WATER_RELIEF, DRAFT_THIRST_PER_TURN);
    }

    /** Above this, the day is hot enough that stock are working to shed heat rather than just standing in it. */
    private static final int HOT_ENOUGH_TO_TELL_C = 26;
    /** What a hot day adds to a beast's thirst, on top of the ordinary turn. */
    private static final int HEAT_THIRST = 5;

    /**
     * What the heat adds to a beast's thirst (#108/V303) — a SQL fragment, because it belongs inside the single
     * set-based thirst statement rather than in a second pass over the same rows.
     *
     * <p>Thirst has risen by a flat amount in every weather there is since V267: a buffalo in a July heatwave
     * dried out at exactly the same rate as a reindeer in a cold drizzle. Weather is the one thing that decides
     * how much water an animal needs, and it was the one thing the rule did not look at. That is also why #108's
     * shade shelter and wallows were blocked — both are answers to heat, and there was no heat.
     *
     * <p><b>Two answers, and they are not interchangeable.</b> Most stock shed heat by sweating and panting and
     * want <em>shade</em>; a keeper with a byre has already solved it. <b>Pigs and buffalo cannot sweat</b> —
     * that is not a flourish, it is why both species wallow — so shade does nothing for them and only a
     * <em>wallow</em> will do. {@code needs_a_wallow} says which is which.
     */
    private static String heatOnStock() {
        return "(CASE WHEN EXISTS (" +
            "  SELECT 1 FROM world_object cw2 JOIN world_chunk ch2 ON ch2.id=cw2.current_location_id " +
            "  CROSS JOIN LATERAL local_sky(ch2.id) ww " +
            "  WHERE cw2.id=wb.chronicle_id AND ww.ambient_temperature_c >= " + HOT_ENOUGH_TO_TELL_C +
            // Relief from the heat, and which relief depends on the animal rather than on what is cheapest to build.
            "    AND NOT EXISTS (SELECT 1 FROM construction_project cp2 JOIN world_object sw2 ON sw2.id=cp2.object_id " +
            "                    JOIN construction_kind ck2 ON ck2.project_kind=cp2.project_kind " +
            "                    JOIN wildlife_population wp2 ON wp2.id=wb.population_id " +
            "                    JOIN wildlife_species ws2 ON ws2.species_key=wp2.species_key " +
            "                    WHERE " + stillSound("cp2") + " AND sw2.lifecycle_state='ACTIVE' " +
            "                      AND sw2.current_location_id=ch2.id " +
            "                      AND (CASE WHEN ws2.needs_a_wallow THEN ck2.is_wallow ELSE ck2.gives_shade END))" +
            ") THEN " + HEAT_THIRST + " ELSE 0 END)";
    }

    private static final int LIVESTOCK_FOULING_PER_TURN = 4; // kept stock foul the ground they stand on

    /**
     * Foul the ground where tamed draft stock are kept (#106). Beasts stood at a camp produced nothing at all before
     * this: the ground never grew foul however long stock were kept on it, which is the one certainty of keeping
     * animals. A completed <b>manure pit</b> or <b>compost bay</b> at that ground CONTAINS the muck, so it is gathered
     * rather than trodden through camp, and the ground stays clean.
     *
     * <p>Refuse is already wired to real consequences — it draws wildlife, costs the body condition, and lets pests
     * dock the shelf life of stored food — so keeping stock without mucking out now carries those costs. MAINTAIN_CAMP
     * still clears refuse, so a fouled camp is always recoverable. Grouped by chunk so a keeper with several beasts
     * fouls the ground once per turn, not once per animal. Run in the world tick.
     */
    @Transactional
    public void foulGroundWithLivestock(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);
        jdbc.update(
            "INSERT INTO chunk_refuse (chunk_id, refuse_level, last_updated_at) " +
            "SELECT cw.current_location_id, LEAST(100, ?), ? FROM wildlife_bond wb " +
            "JOIN world_object cw ON cw.id = wb.chronicle_id " +
            "WHERE wb.bond_stage='TAMED' AND cw.current_location_id IS NOT NULL " +
            "AND EXISTS (SELECT 1 FROM wildlife_population wp JOIN draft_species ds ON ds.species_key=wp.species_key WHERE wp.id=wb.population_id) " +
            "AND NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object mw ON mw.id=cp.object_id " +
            "                WHERE cp.project_kind IN ('MANURE_PIT','COMPOST_BAY') AND " + stillSound("cp") + " " +
            "                  AND mw.lifecycle_state='ACTIVE' AND mw.current_location_id=cw.current_location_id) " +
            "GROUP BY cw.current_location_id " +
            "ON CONFLICT (chunk_id) DO UPDATE SET refuse_level = LEAST(100, chunk_refuse.refuse_level + ?), last_updated_at = ?",
            LIVESTOCK_FOULING_PER_TURN, ts, LIVESTOCK_FOULING_PER_TURN, ts);
    }

    /** A beast in this state is not thriving, and stock that are not thriving do not breed. */
    /** Above this in hunger, thirst or fatigue, a beast is not in condition — to conceive (#100) or to give (#122). */
    public static final int NOT_IN_CONDITION = 60;

    /**
     * Turn of the world for breeding (#52/#79/#108): kept stock in good condition get in calf, carry, give birth,
     * and their young grow up into stock of their own.
     *
     * <p>Everything about keeping animals existed except the one thing that makes it husbandry rather than
     * ownership. A keeper could tame a goat, feed it, water it, rest it in a byre, muck out after it, milk it and
     * shear it — and the number of goats in the world would never change except downward. A herd was a fixed
     * count to draw down and could never be built.
     *
     * <p>Three conditions, and each is something a keeper does rather than a die roll:
     * <ul>
     *   <li><b>Two of a kind.</b> Breeding needs two tamed animals of the species. Sex is deliberately not
     *       modelled (see V296), and two is the honest floor of what a herd requires without claiming to know
     *       which is which.</li>
     *   <li><b>Condition.</b> A beast that is hungry, thirsty or worked to exhaustion does not conceive. This is
     *       the first thing in the simulation that makes feeding and watering matter beyond haulage.</li>
     *   <li><b>Somewhere to be kept.</b> A completed, intact stock shelter on the ground (V293's
     *       {@code shelters_stock}) — the byre, fold, sty, coop or barn a keeper raised. Stock scattered on open
     *       ground do not settle to breed, which is the oldest reason to build a pen.</li>
     * </ul>
     *
     * <p>And a recovery period after birth, because a dam worked straight back into calf is how a herd is ruined.
     * Set-based over the whole world; runs in the tick.
     */
    @Transactional
    public void advanceBreeding(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);

        // 1. Conceive. One pregnancy per bond, so the primary key is the guard against a beast carrying twice.
        jdbc.update(
            "INSERT INTO tamed_gestation (bond_id, species_key, conceived_at, due_at) " +
            // Every timestamp parameter in interval arithmetic is cast explicitly. A bare `?` beside
            // make_interval gives the driver nothing to infer from, and Postgres resolves it as an interval —
            // "operator does not exist: timestamp with time zone <= interval", at runtime, in every test that
            // ticks the world. A PREPARE with a declared parameter type will not reproduce it, because the
            // declaration is exactly the thing JDBC does not supply.
            "SELECT wb.id, wp.species_key, ?::timestamptz, ?::timestamptz + make_interval(hours => bp.gestation_hours) " +
            "FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN breeding_profile bp ON bp.species_key = wp.species_key " +
            "JOIN wildlife_species ws ON ws.species_key = wp.species_key " +
            "JOIN world_object cw ON cw.id = wb.chronicle_id " +
            "WHERE wb.bond_stage = 'TAMED' " +
            // Condition, and health (V299). A sick animal does not get in calf — the same rule as hunger and
            // thirst, and the second thing that makes looking after stock matter rather than merely owning them.
            "  AND wb.draft_hunger < ? AND wb.draft_thirst < ? AND wb.draft_fatigue < ? AND wb.sickness < ? " +
            "  AND (wb.last_birth_at IS NULL OR wb.last_birth_at <= ?::timestamptz - make_interval(hours => bp.recovery_hours)) " +
            // TWO OF A KIND, COUNTED IN ANIMALS (#37/#99). This counted BONDS, and taming creates one bond per
            // POPULATION — so a keeper who tamed a herd of four goats had one bond, and the pair rule found one
            // animal and refused. Breeding was reachable only by taming two SEPARATE populations of the same
            // species, which is not how a keeper comes by a herd.
            //
            // Measured on a kept flock: bonds=1, head=4 per species, and `are the goats in kid` answered "You
            // keep one mountain goat, and one is not a pair" with four goats standing there. The same four gave
            // four lots of milk a moment later, because tamed_yield reads population_count — as do the pasture
            // line (headAtPasture sums it) and the crowding line (HEAD_ON_THIS_GROUND). Four readers of the
            // same quantity and only these three counted bonds.
            //
            // The rule's own words are about animals: "one is not a pair". So it counts animals.
            "  AND (SELECT COALESCE(SUM(op.population_count), 0) FROM wildlife_bond o " +
            "        JOIN wildlife_population op ON op.id = o.population_id " +
            "        WHERE o.chronicle_id = wb.chronicle_id AND o.bond_stage = 'TAMED' " +
            "          AND o.released_at IS NULL AND op.species_key = wp.species_key) >= 2 " +
            // Somewhere to be kept: a completed, intact stock shelter on the keeper's ground.
            "  AND EXISTS (SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "              JOIN construction_kind ck ON ck.project_kind = cp.project_kind AND ck.shelters_stock " +
            "              WHERE " + stillSound("cp") + " " +
            "                AND sw.lifecycle_state = 'ACTIVE' AND sw.current_location_id = cw.current_location_id " +
            // And it is a shelter these bodies fit in (#108, V369). A hen house standing on the ground was what
            // let a keeper's aurochs settle to breed, because shelters_stock meant "animals, any of them".
            "                AND body_size_rank(ck.shelters_up_to_size) >= body_size_rank(ws.size_tier)) " +
            "ON CONFLICT (bond_id) DO NOTHING",
            ts, ts, NOT_IN_CONDITION, NOT_IN_CONDITION, NOT_IN_CONDITION, TOO_SICK_TO_GIVE, ts);

        // 2. Give birth. The litter size is deterministic per pregnancy rather than random, so a save resumed
        //    twice does not produce two different herds — the bond id and the hour it was conceived decide it.
        //
        //    Not all of them live (V298). Perinatal loss is the largest single loss in keeping stock, far larger
        //    than winter, and it is the one thing a purpose-built birthing house is for — which is what stops
        //    #108's farrowing shelter being a fourth name for a byre. Three tiers, each of them something the
        //    keeper built:
        //
        //        open ground             -> the full loss the species carries
        //        a roofed stock shelter  -> half of it
        //        a birthing house        -> none
        //
        //    Rolled per ANIMAL, from the pregnancy and its index in the litter, so a resumed save loses the same
        //    young. Per animal rather than per litter because a cow carries one, and a percentage of a litter of
        //    one rounds to nothing — a foaling stall that helped every species except horses would be absurd.
        //    Each tier is sized to the animal being born (#108, V369). A brooder shelter is a warmed box for
        //    day-old chicks, and it was reading as a birthing house for a water buffalo — perinatal loss zero,
        //    from a structure the dam could not have got her head into.
        String bodyBeingBorn =
            "body_size_rank((SELECT ws2.size_tier FROM wildlife_species ws2 WHERE ws2.species_key = tg.species_key))";
        String birthingHouseHere =
            "EXISTS (SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "        JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "        WHERE ck.shelters_birth AND " + stillSound("cp") + " " +
            "          AND sw.lifecycle_state='ACTIVE' AND sw.current_location_id = cw.current_location_id " +
            "          AND body_size_rank(ck.shelters_up_to_size) >= " + bodyBeingBorn + ")";
        String roofOverStockHere =
            "EXISTS (SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "        JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "        WHERE ck.shelters_stock AND ck.encloses AND " + stillSound("cp") + " " +
            "          AND sw.lifecycle_state='ACTIVE' AND sw.current_location_id = cw.current_location_id " +
            "          AND body_size_rank(ck.shelters_up_to_size) >= " + bodyBeingBorn + ")";
        jdbc.update(
            "INSERT INTO tamed_young (bond_id, species_key, born_at, matures_at) " +
            "SELECT tg.bond_id, tg.species_key, tg.due_at, tg.due_at + make_interval(hours => bp.maturity_hours) " +
            "FROM tamed_gestation tg " +
            "JOIN breeding_profile bp ON bp.species_key = tg.species_key " +
            "JOIN wildlife_bond wb ON wb.id = tg.bond_id " +
            "JOIN world_object cw ON cw.id = wb.chronicle_id " +
            "CROSS JOIN LATERAL generate_series(1, bp.litter_min + " +
            "  (('x' || substr(md5(tg.bond_id::text || tg.conceived_at::text), 1, 8))::bit(32)::bigint " +
            "   % (bp.litter_max - bp.litter_min + 1))::int) AS n " +
            "WHERE tg.due_at <= ?::timestamptz " +
            "  AND (('x' || substr(md5(tg.bond_id::text || tg.conceived_at::text || n::text), 1, 8))::bit(32)::bigint % 100) >= " +
            "      CASE WHEN " + birthingHouseHere + " THEN 0 " +
            "           WHEN " + roofOverStockHere + " THEN bp.birth_loss_percent / 2 " +
            "           ELSE bp.birth_loss_percent END", ts);
        jdbc.update("UPDATE wildlife_bond SET last_birth_at = tg.due_at FROM tamed_gestation tg " +
                    "WHERE tg.bond_id = wildlife_bond.id AND tg.due_at <= ?", ts);
        jdbc.update("DELETE FROM tamed_gestation WHERE due_at <= ?", ts);

        // 3. Grow up. A matured animal JOINS THE HERD — its parent's population, which is what a herd is in this
        //    model: one bond is a Chronicle's relationship with a population, not with an individual beast.
        //
        //    An earlier draft gave each matured animal a bond of its own and could not have worked: wildlife_bond
        //    is UNIQUE (chronicle_id, population_id), so a keeper holds exactly one bond per population, and
        //    wildlife_population is UNIQUE (site_id), so a second population would have needed a second ecology
        //    site — a new "site" in the world for every kid born, which perception reads and would have littered
        //    the ground with phantom habitats. The herd is the count. That is what the schema already says.
        jdbc.update(
            "UPDATE wildlife_population wp SET population_count = wp.population_count + grown.n " +
            "FROM (SELECT parent.population_id AS pid, COUNT(*) AS n FROM tamed_young ty " +
            "      JOIN wildlife_bond parent ON parent.id = ty.bond_id " +
            "      WHERE ty.matures_at <= ? GROUP BY parent.population_id) grown " +
            "WHERE wp.id = grown.pid", ts);
        // Carrying capacity is what the ground will support. A herd grown past it is a herd outgrowing its
        // pasture, and the ecology simulation already knows what to do about that — this only makes sure the
        // ceiling rises with a herd a keeper has deliberately built, rather than capping it at the wild number.
        jdbc.update(
            "UPDATE wildlife_population SET carrying_capacity = GREATEST(carrying_capacity, population_count) " +
            "WHERE population_count > carrying_capacity");
        jdbc.update("DELETE FROM tamed_young WHERE matures_at <= ?", ts);
    }

    /** What a day does to a coat nobody touches, and what it does to one standing in its own filth (#106). */
    public static final int COAT_WEARS = 2, COAT_WEARS_IN_FILTH = 7;
    /** Below this a coat is matted and verminous: it makes an animal ill, and its fleece is not worth taking. */
    public static final int COAT_IS_MATTED = 40;
    /** What one working-over with a comb puts back, and what it takes out of an animal's sickness. */
    public static final int GROOMING_PUTS_BACK = 30, GROOMING_RELIEF = 2;
    /** A coat already this good has nothing in it worth a Chronicle's half-hour. */
    private static final int COAT_IS_CLEAN = 95;
    /** What a comb is: anything in the catalogue that is made for combing out a coat. */
    private static final String[] COMBS = {"bone_comb", "wooden_comb", "antler_comb"};

    /** What tending a beast with a herbal remedy takes out of its sickness. */
    private static final int TENDING_RELIEF = 35;

    /**
     * Tend a sick animal (#106/#108).
     *
     * <p>V299 gave stock sickness and two ways out of it: clean ground, and time. Both are things a keeper does
     * to the GROUND. There was nothing a keeper could do to the ANIMAL — no tending, no dosing, no sitting up
     * with it — which is why #106's grooming-and-health group (`animal_first_aid_roll`, `animal_bandage`,
     * `hoof_wrap`, `curry_comb` and the rest) had nothing to hang on.
     *
     * <p>This closes that loop with the medicine the catalogue already carries: a herbal poultice, an infusion,
     * or a bundle of dried herbs. No new item — those exist, they are already made by a Chronicle who has learned
     * to, and until now the only patient they had was the Chronicle themselves.
     *
     * <p>Takes the worst-off animal first, which is what a keeper walking into a byre actually does. The remedy
     * is consumed, so tending a herd through a bad spell costs what it should.
     */
    @Transactional
    public String[] tendSickAnimal(UUID chronicle, Instant at) {
        java.util.Map<String,Object> patient = jdbc.query(
            "SELECT wb.id, wp.species_key, wb.sickness FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' AND wb.sickness > 0 " +
            "ORDER BY wb.sickness DESC LIMIT 1 FOR UPDATE OF wb",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject(1, UUID.class),
                    "species", rs.getString(2), "sickness", rs.getInt(3)) : null, chronicle);
        if (patient == null)
            return new String[]{"FAILED", "You go among the stock looking for one that needs tending, and find none that is ailing."};

        String remedy = hasAtLeast(chronicle, "herbal_poultice", 1) ? "herbal_poultice"
                      : hasAtLeast(chronicle, "herbal_infusion", 1) ? "herbal_infusion"
                      : hasAtLeast(chronicle, "dried_herb_bundle", 1) ? "dried_herb_bundle" : null;
        if (remedy == null)
            return new String[]{"FAILED", "You have nothing to treat it with — no poultice, no infusion, nothing dried and put by."};

        consumeOne(chronicle, remedy, at);
        jdbc.update("UPDATE wildlife_bond SET sickness = GREATEST(0, sickness - ?) WHERE id = ?", TENDING_RELIEF, patient.get("id"));
        int now = Math.max(0, (Integer) patient.get("sickness") - TENDING_RELIEF);
        String beast = ((String) patient.get("species")).replace('_', ' ');
        return new String[]{"SUCCEEDED", now == 0
            ? "You work the " + remedy.replace('_', ' ') + " into the " + beast + " and stay with it a while. By the end of it the animal is standing easy again."
            : "You dose the " + beast + " with the " + remedy.replace('_', ' ') + " and stay with it a while. It is not well yet, but it is better than it was."};
    }

    /** A beast this tired, hungry, thirsty or ill will not carry anyone. */
    private static final int UNFIT_TO_CARRY = 70;
    /** Carrying this share of what you can bear makes getting up onto a tall animal the hard part. */
    private static final double LADEN_ENOUGH_TO_NEED_A_LEG_UP = 0.55;
    /** What a journey on horseback takes out of the animal, per chunk crossed. */
    private static final int RIDDEN_FATIGUE_PER_DISTANCE = 6;

    /**
     * The beast a Chronicle would ride if they set out now, or null if they would walk (#108/#106/#100).
     *
     * <p>Eight species pull, and <b>nothing in the world could be ridden</b> — a horse and an ox were the same
     * animal to this simulation, a number of grams. Riding is not a convenience; it is the reason a horse was
     * worth more than the meat on it, and its absence is what left #108's mounting block and the tack half of
     * #106 blocked.
     *
     * <p><b>Riding is not a state here.</b> There is no mount action, no dismount, no saddle to lose track of.
     * It is how you travel: set out with a beast that can be ridden and something to guide it by, and you ride.
     * A Chronicle who does not qualify walks, and is told nothing about it, because walking is not a failure.
     *
     * <p>Four things decide it, and each is something the keeper did:
     * <ul>
     *   <li>a TAMED beast of a species people actually rode ({@code draft_species.rideable});</li>
     *   <li>that beast fit to carry — not worked out, starved, parched or ill;</li>
     *   <li>a harness to guide it by, which the catalogue already has;</li>
     *   <li>and a way up, if the handler is laden: a mounting block, or a light enough load.</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public UUID beastToRide(UUID chronicle, UUID at) {
        if (!hasAtLeast(chronicle, "draft_harness", 1) && !hasAtLeast(chronicle, "rope_harness", 1)) return null;

        UUID beast = jdbc.query(
            "SELECT wb.id FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN draft_species ds ON ds.species_key = wp.species_key AND ds.rideable " +
            "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' AND wp.population_count > 0 " +
            "  AND wb.draft_fatigue < ? AND wb.draft_hunger < ? AND wb.draft_thirst < ? AND wb.sickness < ? " +
            "ORDER BY wb.draft_fatigue LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
            chronicle, UNFIT_TO_CARRY, UNFIT_TO_CARRY, UNFIT_TO_CARRY, TOO_SICK_TO_GIVE);
        if (beast == null) return null;

        // Getting up onto a tall animal while carrying a load is the part that actually stops people, and a
        // block is the oldest answer to it. Under that load it does not arise.
        LoadState load = currentLoad(chronicle);
        boolean laden = load.sustainedMassCapacityGrams() > 0
            && (double) load.massGrams() / load.sustainedMassCapacityGrams() >= LADEN_ENOUGH_TO_NEED_A_LEG_UP;
        if (!laden) return beast;

        boolean somethingToClimbFrom = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id = cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "WHERE ck.aids_mounting AND " + stillSound("cp") + " " +
            "  AND w.lifecycle_state='ACTIVE' AND w.current_location_id = ?)", Boolean.class, at));
        return somethingToClimbFrom ? beast : null;
    }

    /**
     * The journey's cost, moved rather than removed: it tires the ANIMAL.
     *
     * <p>Draft fatigue already gates haulage, so a horse ridden hard all week is a horse that cannot pull — and
     * a keeper who rides everywhere finds their draft team useless exactly when they need it. That is the trade
     * real keepers made, and it costs no new state to express.
     */
    @Transactional
    public void tireRiddenBeast(UUID bond, int distance) {
        jdbc.update("UPDATE wildlife_bond SET draft_fatigue = LEAST(100, draft_fatigue + ?), " +
                    "  draft_conditioning = LEAST(100, draft_conditioning + 2) WHERE id = ?",
            Math.max(1, distance) * RIDDEN_FATIGUE_PER_DISTANCE, bond);
    }

    /** How long a vehicle stands out in the open before the weather takes a step out of it. */
    private static final int GEAR_WEATHER_HOURS = 240;   // ten days of rain on unprotected timber

    /**
     * A cart left in the rain (#108/#100).
     *
     * <p>Metal rusts, hides rot, unfired pottery slakes back to mud — and a wooden cart left standing in the open
     * through a winter was exactly as good as the day it was built, for ever. It is the largest wooden thing a
     * Chronicle owns and the only one the weather could not touch.
     *
     * <p>What protects it is a roofed store the keeper already builds ({@code shelters_gear}, V300) — a tool
     * shed, a barn, a covered wood store. There is deliberately no cart shed: nothing in this model distinguishes
     * what will fit inside a building, so a cart shed would keep a cart dry exactly as a tool shed does under
     * another name.
     *
     * <p>Graded rather than fatal, on the {@code condition_state} ladder the catalogue already carries: SOUND to
     * WORN to BROKEN, and no further. REPAIR_ITEM takes it back up again with cordage, so a neglected cart is a
     * job to do rather than a thing lost. Only gear left ON THE GROUND weathers — what a Chronicle carries is
     * with them, not standing out in it.
     */
    @Transactional
    public void weatherExposedGear(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);
        java.util.List<java.util.Map<String,Object>> exposed = jdbc.queryForList(
            "SELECT i.object_id, i.weathered_at, i.condition_state FROM item_instance i " +
            "JOIN world_object w ON w.id = i.object_id " +
            "WHERE w.lifecycle_state='ACTIVE' AND w.current_owner_id IS NULL AND w.current_location_id IS NOT NULL " +
            "  AND i.item_key IN (SELECT item_key FROM draft_vehicle) " +
            "  AND i.condition_state IN ('SOUND','WORN') " +
            "  AND NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "                  JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "                  WHERE ck.shelters_gear AND " + stillSound("cp") + " " +
            "                    AND sw.lifecycle_state='ACTIVE' AND sw.current_location_id = w.current_location_id)");
        for (java.util.Map<String,Object> r : exposed) {
            UUID id = (UUID) r.get("object_id");
            java.sql.Timestamp since = (java.sql.Timestamp) r.get("weathered_at");
            if (since == null) { // first spell in the open: the clock starts, it does not bite yet
                jdbc.update("UPDATE item_instance SET weathered_at=? WHERE object_id=?", ts, id);
                continue;
            }
            if (java.time.Duration.between(since.toInstant(), now).toHours() < GEAR_WEATHER_HOURS) continue;
            String next = "SOUND".equals(r.get("condition_state")) ? "WORN" : "BROKEN";
            jdbc.update("UPDATE item_instance SET condition_state=?, weathered_at=? WHERE object_id=?", next, ts, id);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) " +
                        "VALUES (?,?,'WEATHERED',jsonb_build_object('to',?))", id, ts, next);
        }
        // Put away, or the rain stopped mattering: the spell breaks and the clock is cleared, so ten days under
        // cover and ten days out is not twenty days of weather.
        jdbc.update(
            "UPDATE item_instance i SET weathered_at = NULL FROM world_object w " +
            "WHERE w.id = i.object_id AND i.weathered_at IS NOT NULL " +
            "  AND i.item_key IN (SELECT item_key FROM draft_vehicle) " +
            "  AND (w.current_owner_id IS NOT NULL OR EXISTS (" +
            "        SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "        JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "        WHERE ck.shelters_gear AND " + stillSound("cp") + " " +
            "          AND sw.lifecycle_state='ACTIVE' AND sw.current_location_id = w.current_location_id))");
    }

    /** The refuse level at which the ground a beast stands on starts to make it ill. */
    private static final int FOUL_GROUND_SICKENS = 40;
    private static final int SICKNESS_PER_TURN   = 5;   // standing in filth
    private static final int SICKNESS_SPREAD     = 4;   // caught from the rest of the keeper's stock
    private static final int SICKNESS_RECOVERY   = 7;   // clean ground, and the animal mends
    /** At or past this, an animal is too ill to give anything or to get in calf. */
    public  static final int TOO_SICK_TO_GIVE    = 50;

    /**
     * What spreads through a herd (#108/#52/#79).
     *
     * <p>Stock could be hungry, thirsty and worked to exhaustion, and their newborns could die of cold. They
     * could not get sick — which is why #108's quarantine pen and sick-animal shelter sat recorded as blocked for
     * three cycles: there was nothing to isolate an animal <em>from</em>.
     *
     * <p>It also left a hole in the middle of a loop that already runs. Kept stock have fouled the ground they
     * stand on since {@link #foulGroundWithLivestock}, and a manure pit or compost bay contains that muck. But the
     * cost was only ever paid by the Chronicle and their larder — refuse draws predators, costs body condition,
     * docks the shelf life of stored food — and <b>the animals standing in it were unaffected</b>, which is
     * exactly backwards. Filth is the oldest reason stock sicken and the oldest reason to muck out.
     *
     * <p>So this is not a new system bolted on; it is the missing consequence of one that already ran:
     * <em>stock foul the ground, the ground sickens the stock, the keeper mucks out or does not.</em>
     *
     * <p><b>It spreads</b> through a keeper's animals of the same species, and an isolation shelter is what stops
     * it — the whole of that structure's job, and why it is not a fourth pen. Set-based; runs in the tick.
     */
    @Transactional
    public void advanceHerdSickness(Instant now) {
        // Fouled ground underfoot, and nowhere to put the sick apart from the rest.
        String groundIsFoul =
            "EXISTS (SELECT 1 FROM chunk_refuse cr WHERE cr.chunk_id = cw.current_location_id AND cr.refuse_level >= ?)";
        // The isolation shelter is sized too (#108, V369): you cannot shut an ox in a brooder box and call the
        // rest of the herd safe. Correlated on wp, which is in scope in the statement that spreads it.
        String isolationHere =
            "EXISTS (SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "        JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "        WHERE ck.isolates_sick AND " + stillSound("cp") + " " +
            "          AND sw.lifecycle_state='ACTIVE' AND sw.current_location_id = cw.current_location_id " +
            "          AND body_size_rank(ck.shelters_up_to_size) >= " +
            "              body_size_rank((SELECT ws4.size_tier FROM wildlife_species ws4 WHERE ws4.species_key = wp.species_key)))";

        // Standing in filth makes an animal ill; clean ground lets it mend. One statement so a beast cannot both
        // sicken and recover in the same turn. A matted coat is its own small illness and adds to it (#106).
        jdbc.update(
            "UPDATE wildlife_bond wb SET sickness = CASE WHEN " + groundIsFoul +
            "    THEN LEAST(100, wb.sickness + ? + CASE WHEN wb.coat_condition < ? THEN ? ELSE 0 END) " +
            "    ELSE GREATEST(0, wb.sickness - ? + CASE WHEN wb.coat_condition < ? THEN ? ELSE 0 END) END, " +
            "  coat_condition = GREATEST(0, wb.coat_condition - CASE WHEN " + groundIsFoul + " THEN ? ELSE ? END) " +
            "FROM world_object cw WHERE cw.id = wb.chronicle_id AND wb.bond_stage = 'TAMED'",
            FOUL_GROUND_SICKENS, SICKNESS_PER_TURN, COAT_IS_MATTED, MATTED_COAT_SICKENS,
            SICKNESS_RECOVERY, COAT_IS_MATTED, MATTED_COAT_SICKENS,
            FOUL_GROUND_SICKENS, COAT_WEARS_IN_FILTH, COAT_WEARS);

        // And it runs through the rest of the keeper's stock of the same kind — unless there is somewhere to put
        // the sick one. The shelter does not cure what is already in it; it stops the next animal catching it.
        jdbc.update(
            "UPDATE wildlife_bond wb SET sickness = LEAST(100, wb.sickness + ?) " +
            "FROM world_object cw, wildlife_population wp " +
            "WHERE cw.id = wb.chronicle_id AND wp.id = wb.population_id AND wb.bond_stage = 'TAMED' " +
            "  AND wb.sickness < ? " +
            "  AND NOT " + isolationHere +
            "  AND EXISTS (SELECT 1 FROM wildlife_bond o JOIN wildlife_population op ON op.id = o.population_id " +
            "              WHERE o.chronicle_id = wb.chronicle_id AND o.id <> wb.id AND o.bond_stage = 'TAMED' " +
            "                AND op.species_key = wp.species_key AND o.sickness >= ?)",
            SICKNESS_SPREAD, TOO_SICK_TO_GIVE, TOO_SICK_TO_GIVE);
    }

    /**
     * What a night packed in tighter than the pens hold adds to an animal's illness.
     *
     * <p>More than {@link #SICKNESS_RECOVERY}, deliberately, and that is the whole of why this number is what
     * it is: clean ground mends an animal by seven in the same turn, so a crowding cost of less than that would
     * be paid off before the keeper could ever see it — a rule that fires every turn and changes nothing. Over
     * the line, a herd left packed in goes slowly downhill until it is too ill to breed or to give, which is
     * the <em>existing</em> gate on both and needs no new one.
     */
    private static final int CROWDING_SICKENS = 8;
    /** And what it costs the coat: stock pressed together rub, soil each other and go matted. */
    private static final int CROWDING_WEARS_COAT = 3;

    /**
     * SQL for the head count a keeper has standing on their ground, young included (#108, V434).
     *
     * <p>Correlated on {@code cw}, the keeper's own world_object, which is how every husbandry rule in this
     * file already asks where stock are: the bond names the KEEPER, not the chunk, so a kept herd goes where
     * its keeper goes. The young are counted because they are animals in the pen — a sow and ten piglets in a
     * creep built for one sow is the overcrowding a keeper would recognise first.
     */
    private static final String HEAD_ON_THIS_GROUND =
        "(SELECT COALESCE(SUM(wp2.population_count),0) + " +
        "        (SELECT COUNT(*) FROM tamed_young ty2 JOIN wildlife_bond wb3 ON wb3.id = ty2.bond_id " +
        "          WHERE wb3.chronicle_id = cw.id) " +
        "   FROM wildlife_bond wb2 JOIN wildlife_population wp2 ON wp2.id = wb2.population_id " +
        // AND NOT THE ONES OUT AT GRASS (#37/V450). Crowding is a question about a pen, and an animal
        // turned out is not in it: a keeper with a small fold and the herd on the hill is not crowding
        // anything. The room side needs no such clause — the pens hold what they hold either way.
        "  WHERE wb2.chronicle_id = cw.id AND wb2.bond_stage = 'TAMED' AND wb2.at_pasture_since IS NULL)";

    /** SQL for how many beasts the sound stock structures on that same ground hold between them (#108, V434). */
    private static final String ROOM_ON_THIS_GROUND =
        "(SELECT COALESCE(SUM(ck2.holds_how_many),0) FROM construction_project cp2 " +
        "   JOIN world_object sw2 ON sw2.id = cp2.object_id " +
        "   JOIN construction_kind ck2 ON ck2.project_kind = cp2.project_kind " +
        "  WHERE ck2.holds_how_many IS NOT NULL AND " + stillSound("cp2") + " " +
        "    AND sw2.lifecycle_state = 'ACTIVE' AND sw2.current_location_id = cw.current_location_id)";

    /**
     * Overcrowding (#108, V434). The population half of #108's criterion that welfare, disease and breeding
     * "use the actual structure condition AND ANIMAL POPULATION" — and nothing in this world asked how many
     * went in. A keeper could hold forty goats in one nesting box: every structure was a boolean, standing or
     * not, and the herd could grow without limit inside it.
     *
     * <p>Packed in, stock sicken and go matted. Both are states that already exist and already have ways out
     * of them, so crowding costs a keeper exactly what neglect costs them, and the way out is the honest one:
     * build more room, or keep fewer beasts.
     *
     * <p><b>It bites only where stock are shut in.</b> Ground with nothing built on it is not overcrowded
     * however many animals stand on it — they spread out, and the costs of keeping them loose are the ones the
     * stray and the night raid already charge. It is the PEN that concentrates them, which is also why the
     * remedy is more pen rather than less.
     *
     * <p>Runs after {@link #advanceHerdSickness} in the tick, deliberately: that pass both sickens and mends in
     * one statement, and crowding added before it would be half taken back off by the same turn's recovery.
     */
    @Transactional
    public void crowdingTellsOnStock(Instant now) {
        jdbc.update(
            "UPDATE wildlife_bond wb SET sickness = LEAST(100, wb.sickness + ?), " +
            "  coat_condition = GREATEST(0, wb.coat_condition - ?) " +
            "FROM world_object cw " +
            "WHERE cw.id = wb.chronicle_id AND wb.bond_stage = 'TAMED' " +
            "  AND wb.at_pasture_since IS NULL " +
            "  AND " + ROOM_ON_THIS_GROUND + " > 0 " +
            "  AND " + HEAD_ON_THIS_GROUND + " > " + ROOM_ON_THIS_GROUND,
            CROWDING_SICKENS, CROWDING_WEARS_COAT);
    }

    /**
     * How many beasts a keeper has on this ground and how many the pens there hold (#108, V434) — for the
     * welfare report and for nothing else to act on.
     *
     * <p>Read-only, and it asks the same two questions the tick asks, so what the keeper is told cannot drift
     * from what the world does to their stock.
     *
     * @return {@code [head, room]}
     */
    @Transactional(readOnly = true)
    public int[] theRoomTheStockHave(UUID chronicle) {
        java.util.Map<String,Object> r = jdbc.queryForMap(
            "SELECT " + HEAD_ON_THIS_GROUND + " AS head, " + ROOM_ON_THIS_GROUND + " AS room " +
            "FROM world_object cw WHERE cw.id = ?", chronicle);
        return new int[]{((Number) r.get("head")).intValue(), ((Number) r.get("room")).intValue()};
    }

    /** What a verminous coat adds to an animal's illness each turn, or takes off its mending. */
    private static final int MATTED_COAT_SICKENS = 2;

    /** A foot at or under this is lame: the animal will not put its weight on it (#106, V414). */
    public static final int FOOT_IS_LAME = 30;
    /** At or under this the horn is long and wants the knife, before it is a lameness. */
    public static final int FEET_WANT_PARING = 60;
    /** Horn grows faster than easy ground wears it, so a foot goes off on its own even standing still. */
    private static final int HOOF_GROWS_OUT = 1;
    /** Stony, broken going chips and bruises a foot rather than merely lengthening it. */
    private static final int HOOF_WEARS_ON_STONE = 4;
    /**
     * SQL for "the keeper has taken the water off this ground" (#108, V435), correlated on the chunk alias
     * {@code ch} that the hoof statement already stands the keeper on.
     *
     * <p>Condition is read, not merely existence: a ditch silted up and falling in is a ditch that drains
     * nothing, which is the same rule the rest of the husbandry now keeps.
     */
    private static final String DRAINED_HERE =
        "EXISTS (SELECT 1 FROM construction_project dcp JOIN world_object dw ON dw.id = dcp.object_id "
      + "        JOIN construction_kind dck ON dck.project_kind = dcp.project_kind "
      + "         WHERE dck.drains_the_ground AND " + stillSound("dcp")
      + "           AND dw.lifecycle_state = 'ACTIVE' AND dw.current_location_id = ch.id)";

    /** Standing wet softens the horn and rots it, which is the one a keeper underestimates. */
    private static final int HOOF_ROTS_IN_WET = 3;
    /** What paring a foot properly puts back. */
    private static final int PARING_PUTS_BACK = 45;
    /** At or over this there is nothing to take off yet. */
    private static final int FEET_ARE_SOUND = 95;

    /**
     * The feet under a working animal (#106, V414).
     *
     * <p><b>The last genuine model gap on #106</b>, and the asking already worked: `is he lame`, `is she limping`
     * and `is the goat lame` have always reached CHECK_STOCK, which reports hunger, thirst, fatigue and sickness
     * — four real, maintained states — and had nothing whatever to say about a foot. Its all-clear even read
     * <em>"fed, watered, rested and sound"</em>, and *sound* is the husbandry word for *not lame*: the prose was
     * already making the claim this makes true.
     *
     * <p>Horn grows faster than easy ground wears it, so a foot goes off <b>on its own</b> — that is the baseline,
     * and it is why this is a chore and not an accident. Two kinds of ground make it worse, and they are opposite
     * faults: stony, broken going <em>chips and bruises</em>, while standing wet <em>softens the horn and rots
     * it</em>. Both are read from the ground the KEEPER stands on, exactly as thirst and hunger are, because a
     * kept animal goes where its keeper goes.
     *
     * <p>Only for the kinds that have such feet, by {@code feet_need_paring} — a declared fact rather than a list
     * in this file, because a list in this file is precisely how tending knew nine species, grooming knew none,
     * and feeding knew seven and not the goat.
     *
     * <p>Set-based, one statement, so a foot cannot both grow out and be worn down in the same turn.
     */
    @Transactional
    public void advanceHoofCondition(Instant now) {
        jdbc.update(
            "UPDATE wildlife_bond wb SET hoof_condition = GREATEST(0, wb.hoof_condition - (? "
            + "  + CASE WHEN ch.biome IN ('MOUNTAIN','ALPINE','ROCKY','CAVE_INTERIOR','BADLANDS') THEN ? ELSE 0 END "
            // Standing wet, UNLESS THE KEEPER HAS DRAINED IT (#108, V435). The ditch has been buildable all
            // along and read by nothing, while this very line charged a keeper by the river for the one thing
            // a ditch is for.
            + "  + CASE WHEN ch.biome IN ('WETLAND','RIVER_BANK') AND NOT " + DRAINED_HERE + " THEN ? ELSE 0 END)) "
            + "FROM world_object cw JOIN world_chunk ch ON ch.id = cw.current_location_id, "
            + "     wildlife_population wp JOIN wildlife_species ws ON ws.species_key = wp.species_key "
            + "WHERE cw.id = wb.chronicle_id AND wp.id = wb.population_id "
            + "  AND wb.bond_stage = 'TAMED' AND ws.feet_need_paring AND wb.hoof_condition > 0",
            HOOF_GROWS_OUT, HOOF_WEARS_ON_STONE, HOOF_ROTS_IN_WET);
    }

    /**
     * Paring a foot (#106, V414) — the act the whole state exists for.
     *
     * <p>Modelled on {@link #groomAnimal} deliberately: a keeper's state that falls on its own, an act that puts
     * it back, a tool that is required and that wears for being used. The tool here is any registered CUTTING
     * edge rather than a named implement, because a hoof knife is not in this catalogue and a keeper pares a foot
     * with whatever blade they have — and asking the tool registry rather than a hand-kept list is what keeps
     * this from drifting the way the husbandry vocabularies did.
     *
     * <p>It takes the <b>worst</b> foot in the keeper's stock, which is the one that needs them, and it refuses
     * honestly on a foot that has nothing to take off rather than quietly spending a tool's life on nothing.
     *
     * @return {outcome, narration}
     */
    @Transactional
    public String[] pareHooves(UUID chronicle, Instant at) {
        Map<String, Object> worst = jdbc.query(
            "SELECT wb.id, wp.species_key, wb.hoof_condition FROM wildlife_bond wb "
            + "JOIN wildlife_population wp ON wp.id = wb.population_id "
            + "JOIN wildlife_species ws ON ws.species_key = wp.species_key "
            + "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' AND ws.feet_need_paring "
            + "ORDER BY wb.hoof_condition LIMIT 1 FOR UPDATE OF wb",
            rs -> rs.next() ? Map.of("id", rs.getObject(1, UUID.class), "species", rs.getString(2),
                                     "foot", rs.getInt(3)) : null, chronicle);
        if (worst == null)
            return new String[]{"FAILED", "You keep nothing here with feet that want paring — no hooved animal "
                + "of yours, tamed and to hand."};

        String beast = ((String) worst.get("species")).replace('_', ' ');
        int foot = (Integer) worst.get("foot");
        if (foot >= FEET_ARE_SOUND)
            return new String[]{"PARTIAL", "You pick up each of the " + beast + "'s feet in turn and look them "
                + "over. The horn is tight, the sole is hard, and there is nothing on any of them worth taking "
                + "off yet."};

        // A blade, by the registry rather than by name — and the same CUTTING class every other blade job asks
        // for, so a knife that can skin a deer can pare a foot.
        UUID blade = anyToolOfClass(chronicle, "CUTTING");
        if (blade == null)
            return new String[]{"FAILED", "You get the " + beast + "'s foot up onto your knee and have nothing to "
                + "do it with. Overgrown horn wants a blade; a hand will not take it back."};

        jdbc.update("UPDATE wildlife_bond SET hoof_condition = LEAST(100, hoof_condition + ?) WHERE id = ?",
            PARING_PUTS_BACK, worst.get("id"));
        wearTool(blade, at);

        return new String[]{"SUCCEEDED", foot <= FOOT_IS_LAME
            ? "You get the " + beast + " to lean its weight off the bad foot and work the blade in under the "
              + "overgrown horn, a paring at a time. There is heat in it and the sole has carried the wall away "
              + "from the quick. By the end it sets the foot down flat and stands on it, which it would not do "
              + "before."
            : "You take up each of the " + beast + "'s feet in turn, pare the long horn back to the sole and "
              + "clean out what has packed into it. The animal shifts its weight once and then stands for the "
              + "rest of it."};
    }

    /** The first sound tool of a class the Chronicle can reach, as an object id — the finder {@link #hasToolOfClass} answers yes/no for. */
    private UUID anyToolOfClass(UUID chronicle, String toolClass) {
        return jdbc.query(
            "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' "
            + "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id "
            + "  JOIN world_object n ON n.id=ic.item_id WHERE n.lifecycle_state='ACTIVE') "
            + "SELECT x.id FROM reachable x JOIN item_instance i ON i.object_id=x.id "
            + "  JOIN tool_profile t ON t.item_key=i.item_key "
            + "  WHERE t.tool_class=? AND i.condition_state NOT IN ('BROKEN','DESTROYED') LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, chronicle, toolClass);
    }

    /** Wear a tool one use, as every hand job in this class does, and record the step down if it takes one. */
    private void wearTool(UUID tool, Instant at) {
        Map<String, Object> row = jdbc.queryForMap(
            "SELECT i.item_key, i.use_count, i.condition_state FROM item_instance i WHERE i.object_id=?", tool);
        int uses = ((Number) row.get("use_count")).intValue() + 1;
        int[] wears = toolWearThresholds((String) row.get("item_key"));
        String was = (String) row.get("condition_state");
        String now = uses >= wears[1] ? "BROKEN" : uses >= wears[0] ? "WORN" : was;
        jdbc.update("UPDATE item_instance SET use_count=?, condition_state=? WHERE object_id=?", uses, now, tool);
        if (!now.equals(was))
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) "
                + "VALUES (?,?,'TOOL_WORN',jsonb_build_object('from',?,'to',?))", tool, Timestamp.from(at), was, now);
    }

    /** Hard cold: at or below freezing, where a young animal without a roof cannot keep its own heat. */
    private static final double HARD_COLD_C = 0.0;
    /** Three days of unbroken hard cold with nothing over them takes the young (#52/#108). */
    private static final int COLD_HOURS_THAT_KILL = 72;

    /**
     * Combing out a coat (#106): the one thing the grooming tools were named for and could not do.
     *
     * <p>A kept animal's coat is a real state that a keeper keeps. Left alone it mats, and faster where the ground
     * is foul; matted and verminous, the animal sickens more readily and its fleece is not worth the shearing.
     * Working it over with a comb puts most of that back and takes a little of the sickness with it — which is why
     * a comb in a keeper's pack is not an ornament.
     *
     * @return {outcome, narration}
     */
    @Transactional
    public String[] groomAnimal(UUID chronicle, Instant at) {
        UUID comb = null;
        for (String key : COMBS) { comb = findReachable(chronicle, key); if (comb != null) break; }
        if (comb == null)
            return new String[]{"FAILED", "You run a hand down the animal's flank and feel the matted hair under it. Fingers will not do this; it wants a comb."};
        Map<String, Object> worst = jdbc.query(
            "SELECT wb.id, wp.species_key, wb.coat_condition FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN wildlife_species ws ON ws.species_key = wp.species_key " +
            "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' AND ws.kingdom_class = 'MAMMALIA' " +
            "ORDER BY wb.coat_condition LIMIT 1 FOR UPDATE OF wb",
            rs -> rs.next() ? Map.of("id", rs.getObject(1, UUID.class), "species", rs.getString(2), "coat", rs.getInt(3)) : null, chronicle);
        if (worst == null)
            return new String[]{"FAILED", "You have nothing tamed here with a coat to comb out."};
        String beast = ((String) worst.get("species")).replace('_', ' ');
        int coat = (Integer) worst.get("coat");
        if (coat >= COAT_IS_CLEAN)
            return new String[]{"PARTIAL", "The " + beast + "'s coat is already clean and lying flat. You take a few passes down it anyway, and the comb comes away with almost nothing."};
        jdbc.update("UPDATE wildlife_bond SET coat_condition = LEAST(100, coat_condition + ?), sickness = GREATEST(0, sickness - ?) WHERE id = ?",
            GROOMING_PUTS_BACK, GROOMING_RELIEF, worst.get("id"));
        // The comb wears like any other tool in a hand doing work with it.
        Map<String, Object> tool = jdbc.queryForMap("SELECT i.item_key, i.use_count, i.condition_state FROM item_instance i WHERE i.object_id=?", comb);
        int uses = ((Number) tool.get("use_count")).intValue() + 1;
        int[] wears = toolWearThresholds((String) tool.get("item_key"));
        String was = (String) tool.get("condition_state");
        String now = uses >= wears[1] ? "BROKEN" : uses >= wears[0] ? "WORN" : was;
        jdbc.update("UPDATE item_instance SET use_count=?, condition_state=? WHERE object_id=?", uses, now, comb);
        if (!now.equals(was))
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'TOOL_WORN',jsonb_build_object('from',?,'to',?))",
                comb, Timestamp.from(at), was, now);
        return new String[]{"SUCCEEDED", coat < COAT_IS_MATTED
            ? "You work the comb down through the matted hair a handful at a time, and what comes out of it is dirt, old shed coat and things that move. "
              + "By the end the " + beast + " is leaning into it, and the skin underneath is no longer crawling."
            : "You comb the " + beast + " over from neck to flank. The coat comes up clean and lies flat, and the animal stands for all of it."};
    }

    /**
     * A hard winter takes the young (#52/#108).
     *
     * <p>V296 gave the world young animals and nothing could interrupt them: a kid born into a January night on
     * open ground reached maturity as reliably as one born in a byre in May. The young were a timer rather than
     * something a keeper keeps alive — which is also why #108's farrowing and brooder shelters could not honestly
     * be built, since a structure that reduces losses is meaningless while there are no losses.
     *
     * <p><b>What decides it was already in the catalogue.</b> {@code construction_kind.encloses} has meant "can a
     * Chronicle be inside this, out of the weather" since V280, and the stock shelters split cleanly along it: a
     * byre, a coop and a barn are buildings; a pen, a fold and a sty are fences. Until now those two kinds were
     * identical to a keeper — both rested a beast, both stood in a wolf's way — and the difference between walls
     * and hurdles meant nothing. It means this.
     *
     * <p><b>The shape of the loss is a deadline, not a dice game.</b> {@code cold_since} marks when an unbroken
     * hard spell began and is cleared the moment the animal is sheltered or the weather turns, so a keeper who
     * sees the frost coming and raises a byre saves them, and a keeper away for a week does not. Set-based over
     * the whole world; runs in the tick, after birth so a newborn is not judged before it exists.
     */
    @Transactional
    public void exposeYoungToTheCold(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);

        // Exposed: hard cold on the keeper's ground, and nothing roofed standing over the stock. The clock starts
        // once and is not restarted while the spell holds, which is what makes it a spell.
        String exposed =
            "SELECT ty.id FROM tamed_young ty " +
            // The young of a KEEPING, by the same reasoning as restPennedDraftBeasts above: a released bond's
            // young are feral young, and the keeper who would have housed them is dead.
            "JOIN wildlife_bond wb ON wb.id = ty.bond_id AND wb.bond_stage = 'TAMED' AND wb.released_at IS NULL " +
            "JOIN world_object cw ON cw.id = wb.chronicle_id " +
            "JOIN world_chunk ch ON ch.id = cw.current_location_id " +
            "CROSS JOIN LATERAL local_sky(ch.id) ww " +
            "WHERE ww.ambient_temperature_c <= ? " +
            "  AND NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "                  JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "                  WHERE ck.shelters_stock AND ck.encloses AND " + stillSound("cp") + " " +
            "                    AND sw.lifecycle_state = 'ACTIVE' " +
            "                    AND sw.current_location_id = ch.id " +
            // Sized to the kind it will grow into (#108, V369): a calf is small for an aurochs and is still not
            // going to spend a frost inside a hen house.
            "                    AND body_size_rank(ck.shelters_up_to_size) >= " +
            "                        body_size_rank((SELECT ws.size_tier FROM wildlife_species ws WHERE ws.species_key = ty.species_key)))";

        jdbc.update("UPDATE tamed_young SET cold_since = ?::timestamptz " +
                    "WHERE cold_since IS NULL AND id IN (" + exposed + ")", ts, HARD_COLD_C);

        // Sheltered again, or the thaw came. Either breaks the spell outright — three days of cold either side of
        // a warm week is not three days of cold.
        jdbc.update("UPDATE tamed_young SET cold_since = NULL " +
                    "WHERE cold_since IS NOT NULL AND id NOT IN (" + exposed + ")", HARD_COLD_C);

        jdbc.update("DELETE FROM tamed_young WHERE cold_since IS NOT NULL " +
                    "AND cold_since <= ?::timestamptz - make_interval(hours => ?)", ts, COLD_HOURS_THAT_KILL);
    }

    /**
     * A bull among the young (#108/V304).
     *
     * <p>V302 gave species a temperament, and a DANGEROUS animal hurts the keeper who works on it unrestrained.
     * It did not yet hurt anything else: a bull, a boar or a buffalo stood in the same fold as the kids and lambs
     * and was no more trouble to them than a goose. That is the last thing #108's boar pen was waiting on, and
     * why V302 deliberately did not build it — restraining an animal while you work and keeping it away from the
     * herd are two different jobs, and the second needs the herd to be able to come to harm.
     *
     * <p>Trampling and goring by breeding males is a real and ordinary loss in stock-keeping, and separating the
     * boar is the ordinary answer. The young are what is at risk, being the small and slow thing in a herd —
     * and already the fragile thing in this simulation, lost to cold (V297) and to a hard birth (V298).
     *
     * <p>Takes the <b>youngest</b> first, which is what actually happens, and takes one per turn rather than a
     * herd at a stroke: a keeper who notices has time to build the yard. Runs in the tick after the cold.
     */
    @Transactional
    public void dangerousStockAmongTheYoung(Instant now) {
        jdbc.update(
            "DELETE FROM tamed_young WHERE id IN (" +
            "  SELECT ty.id FROM tamed_young ty " +
            "  JOIN wildlife_bond wb ON wb.id = ty.bond_id " +
            "  JOIN world_object cw ON cw.id = wb.chronicle_id " +
            // A dangerous animal the same keeper holds, standing on the same ground as the young.
            "  WHERE EXISTS (SELECT 1 FROM wildlife_bond d " +
            "                JOIN wildlife_population dp ON dp.id = d.population_id " +
            "                JOIN wildlife_species ds ON ds.species_key = dp.species_key " +
            "                WHERE d.chronicle_id = wb.chronicle_id AND d.bond_stage = 'TAMED' " +
            "                  AND ds.temperament = 'DANGEROUS') " +
            // Unless there is somewhere to keep it apart.
            "    AND NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
            "                    JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "                    WHERE ck.separates_dangerous AND " + stillSound("cp") + " " +
            "                      AND sw.lifecycle_state='ACTIVE' AND sw.current_location_id = cw.current_location_id) " +
            "  ORDER BY ty.born_at DESC LIMIT 1)");
    }

    /** How many young this Chronicle is raising, and of what — for perception, not for working with. */
    @Transactional(readOnly = true)
    public int youngInCare(UUID chronicle) {
        Integer n = jdbc.queryForObject(
            "SELECT COUNT(*) FROM tamed_young ty JOIN wildlife_bond wb ON wb.id = ty.bond_id WHERE wb.chronicle_id = ?",
            Integer.class, chronicle);
        return n == null ? 0 : n;
    }

    private static final int DRAFT_HUNGER_PER_TURN = 3;   // a beast grows hungry as the world turns
    private static final int DRAFT_GRAZE_RELIEF   = 10;   // pasture feeds it faster than it hungers
    private static final int DRAFT_FEED_RELIEF     = 60;   // a bundle of fodder is a good feed
    private static final int DRAFT_FEED_RELIEF_RACKED = 90; // fed from a rack or dry store, far less is trampled and wasted

    /** Turn of the world for draft hunger (#104): every tamed draft beast grows a little hungrier, UNLESS its keeper is
     *  on grassland — there it grazes the pasture and stays fed. A beast on bare or wooded ground must be brought fodder.
     *  Set-based; runs in the tick. */
    @Transactional
    public void advanceDraftHunger(Instant now) {
        // The weather's cost is added in both branches (#106, V325): a beast on good pasture still burns feed to keep
        // warm in a frost, it just has more to burn.
        String cold = coldOnStock();
        jdbc.update(
            "UPDATE wildlife_bond wb SET draft_hunger = CASE " +
            "  WHEN EXISTS (SELECT 1 FROM world_object cw JOIN world_chunk ch ON ch.id=cw.current_location_id " +
            "               WHERE cw.id=wb.chronicle_id AND ch.biome='GRASSLAND') " +
            // ...AND BETTER WHEN THEY ARE ACTUALLY OUT ON IT (#37/V450). Grazing relief was given to every
            // beast whose keeper stood on grassland, penned or not. Turning them out is now worth something:
            // the extra is ADDED to what they already had, so no herd in any existing world is worse fed for
            // this landing — which is the only safe way to change a rule a player has been living under.
            "  THEN LEAST(100, GREATEST(0, draft_hunger - ? " +
            "       - CASE WHEN wb.at_pasture_since IS NOT NULL THEN ? ELSE 0 END + " + cold + ")) " +
            "  ELSE LEAST(100, draft_hunger + ? + " + cold + ") END " +
            // EVERY kept animal, not only the ones that pull (#122). Hunger rose only for a species in
            // draft_species, while feedDraftBeasts below relieves every TAMED bond with no such filter — so a
            // keeper could feed a hen that was constitutionally incapable of being hungry, and a milk goat went
            // through her whole life at nought. The relief was already universal; this is the other half of it.
            "WHERE wb.bond_stage='TAMED'",
            DRAFT_GRAZE_RELIEF, AT_PASTURE_EXTRA_RELIEF, DRAFT_HUNGER_PER_TURN);
    }

    /** At or below this, a grown beast is burning feed to keep its own heat. */
    private static final int HARD_FROST_C = 0;
    /** Rain under this chills a wet coat through. */
    private static final int WET_CHILL_C = 8;
    /** What a hard frost adds to a beast's hunger, on top of the ordinary turn. */
    private static final int FROST_HUNGER = 4;
    /** What cold rain adds — less than a frost, because a beast's own coat still does some of the work. */
    private static final int WET_COLD_HUNGER = 2;

    /**
     * What the cold costs a grown beast (#106/#108, V325) — a SQL fragment over {@code wildlife_bond wb}, the hunger
     * counterpart of {@link #heatOnStock()}.
     *
     * <p>Heat has cost stock water since V303 and cold cost them nothing: a horse stood through a January night on an
     * open hill as fed as one in a byre, so a stock blanket had nothing to be for. A beast keeps warm by burning feed,
     * so cold is paid in hunger.
     *
     * <p><b>The answers are not interchangeable.</b> An enclosed stock shelter keeps off frost and rain both; a roof
     * that does not enclose keeps off only the rain. A winter blanket answers both; a rain sheet only the wet. What
     * counts as a cover is {@code stock_cover}, and a cover is worn by one beast: a keeper with two blankets and three
     * horses keeps two warm — the first two by bond, so the answer never depends on the order rows happen to arrive.
     */
    private static String coldOnStock() {
        String weatherHere =
            "SELECT 1 FROM world_object cw3 JOIN world_chunk ch3 ON ch3.id=cw3.current_location_id " +
            "CROSS JOIN LATERAL local_sky(ch3.id) ww3 WHERE cw3.id=wb.chronicle_id ";
        String shelterHere =
            "SELECT 1 FROM construction_project cp3 JOIN world_object sw3 ON sw3.id=cp3.object_id " +
            "JOIN construction_kind ck3 ON ck3.project_kind=cp3.project_kind " +
            "WHERE " + stillSound("cp3") + " AND sw3.lifecycle_state='ACTIVE' " +
            "AND sw3.current_location_id=ch3.id AND ck3.shelters_stock " +
            // A roof is only a roof for a beast that fits under it (#108, V369).
            "AND body_size_rank(ck3.shelters_up_to_size) >= body_size_rank(" +
            "  (SELECT ws3.size_tier FROM wildlife_population wp3 JOIN wildlife_species ws3 ON ws3.species_key=wp3.species_key " +
            "    WHERE wp3.id=wb.population_id)) ";
        return "(CASE WHEN EXISTS (" + weatherHere + "AND ww3.ambient_temperature_c <= " + HARD_FROST_C +
               " AND NOT EXISTS (" + shelterHere + "AND ck3.encloses) AND NOT " + coveredBy("against_hard_cold") +
               ") THEN " + FROST_HUNGER + " ELSE 0 END" +
               " + CASE WHEN EXISTS (" + weatherHere + "AND ww3.weather_kind IN ('RAIN','STORM') AND ww3.ambient_temperature_c < " + WET_CHILL_C +
               " AND NOT EXISTS (" + shelterHere + ") AND NOT " + coveredBy("against_wet_cold") +
               ") THEN " + WET_COLD_HUNGER + " ELSE 0 END)";
    }

    /** Whether this beast is among the ones the keeper has a sound cover of this kind for — one cover, one beast. */
    private static String coveredBy(String flag) {
        return "((SELECT count(*) FROM item_instance ci3 JOIN world_object co3 ON co3.id=ci3.object_id " +
               "  JOIN stock_cover sc3 ON sc3.item_key=ci3.item_key " +
               "  WHERE co3.current_owner_id=wb.chronicle_id AND co3.lifecycle_state='ACTIVE' " +
               "    AND ci3.condition_state <> 'BROKEN' AND sc3." + flag + ") " +
               " >= (SELECT count(*) FROM wildlife_bond b3 JOIN wildlife_population p3 ON p3.id=b3.population_id " +
               "  JOIN draft_species d3 ON d3.species_key=p3.species_key " +
               "  WHERE b3.chronicle_id=wb.chronicle_id AND b3.bond_stage='TAMED' AND b3.id <= wb.id))";
    }

    /** Feed the keeper's draft beasts a bundle of cut fodder (#104): consumes one dry grass bundle to ease the hunger of
     *  every tamed draft beast bonded to them. Wants a bundle to hand and a hungry beast to feed. */
    @Transactional
    public String[] feedDraftBeasts(UUID chronicle, Instant at) {
        // EVERY kept animal, not only the ones that pull (#106). The relief below never filtered on draft_species
        // and the hunger tick stopped doing so for #122 — "a milk goat went through her whole life at nought" is
        // the comment on it — but THIS gate still did. So a kept goat grew hungry every turn of the world, by a
        // tick that was fixed to include her, and "feed the goat" answered "none of your draft beasts is hungry"
        // while she stood there at thirty-five. Measured on a booted world; the gate was the last holdout.
        Integer hungry = jdbc.queryForObject(
            "SELECT COUNT(*) FROM wildlife_bond wb WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED' AND wb.draft_hunger>0",
            Integer.class, chronicle);
        if (hungry == null || hungry == 0) return new String[]{"FAILED", "None of your animals is hungry — there is nothing of yours to feed."};
        if (!hasAtLeast(chronicle, "dry_grass_bundle", 1))
            return new String[]{"FAILED", "You have no fodder to hand, and your beasts stay as hungry as they were."};
        consumeOne(chronicle, "dry_grass_bundle", at);
        // A hay rack or a dry fodder store makes the same bundle go much further (#106): fodder shaken out on bare
        // ground is trampled and soiled, while a rack holds it at muzzle height and a store keeps it sweet. The
        // structure never feeds the beasts by itself — the bundle is still cut, carried, and consumed here.
        boolean racked = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_object cw JOIN construction_project cp ON cp.project_kind IN ('HAY_RACK','FODDER_STORE') " +
            "AND " + stillSound("cp") + " " +
            "JOIN world_object rw ON rw.id=cp.object_id AND rw.lifecycle_state='ACTIVE' AND rw.current_location_id=cw.current_location_id " +
            "WHERE cw.id=?)", Boolean.class, chronicle));
        jdbc.update("UPDATE wildlife_bond SET draft_hunger = GREATEST(0, draft_hunger - ?) WHERE chronicle_id=? AND bond_stage='TAMED'",
            racked ? DRAFT_FEED_RELIEF_RACKED : DRAFT_FEED_RELIEF, chronicle);
        return new String[]{"SUCCEEDED", racked
            ? "You fill the rack and let the beasts work through it at their own height, and almost none of the fodder is trodden into the ground and lost."
            : "You shake out the bundle of dry grass and let the beasts feed, muzzles working through the fodder until the sharp edge of their hunger is off."};
    }

    // ---- water handling (#71) ----------------------------------------------------------------------------
    // soapstone_bowl was listed as fireproof but not as a water vessel, so a Chronicle could boil water in one and
    // yet not collect any into it — a vessel you can set on the flame must be able to hold what goes in it. The
    // folded bark cup is a drinking vessel by construction, and matters early: it holds water before there is any
    // pottery to hold it in. bark_scoop is deliberately left out — a scoop lifts water, it does not carry it.
    //
    // water_ladle joins them (#915): it was catalogued as a TOOL with no container row, so a Chronicle who
    // carved one, equipped it and stood at the marsh was told "nothing you carry will hold it" — while
    // `drink water` in the same place described dipping that same ladle and drinking from it. The world knew
    // the ladle held water when it suited one action and not the other. V468 gives it the capacity.
    //
    // field_stone_bowl joins them for #917: a bowl for Chronicles who arrive nowhere near soapstone.
    private static final String[] WATER_VESSELS = {"waterskin","wooden_bucket","clay_pot","clay_jar","fired_bowl","fired_cup","clay_water_filter","wooden_bowl","wooden_trough","soapstone_bowl","folded_bark_cup","water_ladle","field_stone_bowl"};
    /** Whether the Chronicle carries anything that can hold water to fill or boil in (#71). */
    @Transactional(readOnly = true)
    public boolean hasWaterVessel(UUID chronicle) { for (String v : WATER_VESSELS) if (hasAtLeast(chronicle, v, 1)) return true; return false; }

    /**
     * Is there water here to work a process in — retting flax, leaching a mordant, soaking bast?
     *
     * <p>This gate accepted the single string {@code "WETLAND"} and nothing else, so the only place in the world
     * a Chronicle could ret flax was a marsh. Not a river. Not a spring. Not a stream, and not a rainwater
     * catchment they had built for exactly this. Every other reader of "is there water here" in the codebase
     * already knew about all four — this one had been left behind, and running water (#156) made the gap plain:
     * standing on a river bank is the most obvious place there is to ret flax, and the world said the ground was
     * dry. Kept deliberately in step with ChronicleActionService.waterInReach.
     */
    @Transactional(readOnly = true)
    /**
     * Salt water within reach (#157) — a different question from {@link #waterToWorkWith}, and deliberately not
     * folded into it. Retting, tanning, liming and the rest want fresh water and would be spoiled by brine, so the
     * freshwater gate rightly excludes the shore; the shore is exactly where this one must succeed.
     *
     * <p>Standing on the shore counts. So does standing on ground that touches open sea, because a Chronicle on a
     * sea cliff or a spit can reach the water below without the chunk itself being a beach. A salt marsh counts
     * too — it is brine at the surface, which is why the world places salt there.
     */
    public boolean saltWaterToWorkWith(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_chunk c WHERE c.id=? AND c.biome='COAST') " +
            "    OR EXISTS(SELECT 1 FROM world_chunk here JOIN world_chunk sea ON sea.world_id=here.world_id " +
            "              AND sea.biome='OCEAN' AND abs(sea.grid_x-here.grid_x)<=1 AND abs(sea.grid_y-here.grid_y)<=1 " +
            "              WHERE here.id=?) " +
            "    OR EXISTS(SELECT 1 FROM ecology_site es WHERE es.chunk_id=? AND lower(es.site_kind) LIKE '%salt%')",
            Boolean.class, location, location, location));
    }

    public boolean waterToWorkWith(UUID location) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        if ("WETLAND".equals(biome) || "RIVER_BANK".equals(biome)) return true;
        Integer sites = jdbc.queryForObject(
            "SELECT COUNT(*) FROM ecology_site WHERE chunk_id=? AND (site_category='WATER' OR " + com.devosphere.draugr.ecology.FreshWater.sites() + ")",
            Integer.class, location);
        if (sites != null && sites > 0) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind IN ('RAINWATER_CATCHMENT','WATERING_STATION','WELL') " +
            "AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, location));
    }
    /** Vessels that can sit on the flame without charring or melting — fired clay or stone (#125/#986). Only
     *  these boil water directly; a wooden or hide vessel needs a boiling_stone_set instead. The list itself
     *  lives in {@code fireproof_vessel} (V484); see {@link #hasFireproofVessel} for why it had to move. */
    /**
     * Does this Chronicle carry something that can sit in the flame (#986)?
     *
     * <p>⚠ THIS WAS A LITERAL ARRAY OF SIX KEYS, and V482 added a pecked field stone bowl the array could
     * not grow to hold — so a player who spent 120 minutes and three field stones making the vessel the
     * Materials guide lists was told they had "nothing that can take a boil" while holding it. The
     * catalogue says which vessels are fireproof now ({@code fireproof_vessel}, V484), so adding a vessel
     * is adding a row rather than remembering to edit this line.
     */
    public boolean hasFireproofVessel(UUID chronicle) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM fireproof_vessel f " +
            "   JOIN item_instance i ON i.item_key = f.item_key " +
            "   JOIN world_object w ON w.id = i.object_id " +
            "  WHERE w.current_owner_id = ? AND w.lifecycle_state = 'ACTIVE')", Boolean.class, chronicle));
    }
    /** Create up to {@code count} units of a water kind, capped by carry room. Returns how many were made. */
    @Transactional
    public int makeWater(UUID chronicle, String key, String name, int count, Instant at) {
        int made = 0;
        for (int i = 0; i < count; i++) { if (capacityHeadroomUnits(chronicle, key) < 1) break; createCarriedItem(chronicle, key, name, at, "COLLECTED"); made++; }
        return made;
    }

    /**
     * The catalogue's name for the best water vessel this Chronicle carries, for prose that must name it (#907).
     *
     * <p>Fireproof first, because the sentence that needed this is the one about setting a vessel on the fire.
     * Falls back to "vessel" rather than to nothing, so a line is never left with a hole in it.
     */
    @Transactional(readOnly = true)
    public String plainNameOfBestVessel(UUID chronicle) {
        // The same catalogue the boil gate reads (V484), so the vessel the player is TOLD about is always
        // the vessel the rule actually accepted — two readers of one question, kept to one answer.
        String fireproof = jdbc.query(
            "SELECT d.display_name FROM fireproof_vessel f " +
            "   JOIN item_instance i ON i.item_key = f.item_key " +
            "   JOIN world_object w ON w.id = i.object_id " +
            "   JOIN item_definition d ON d.item_key = f.item_key " +
            "  WHERE w.current_owner_id = ? AND w.lifecycle_state = 'ACTIVE' ORDER BY d.display_name LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle);
        if (fireproof != null) return fireproof.toLowerCase(java.util.Locale.ROOT);
        for (String key : WATER_VESSELS) if (hasAtLeast(chronicle, key, 1)) return namedInTheCatalogue(key);
        return "vessel";
    }

    /**
     * THE PLANTS A SET OF ITEMS WERE GATHERED FROM, by item key (#1004) — the names a player who picked a
     * thing by its plant will reach for again.
     *
     * <p>{@code flora_drop} holds 123 plant-to-item pairs whose plant is named differently from what it drops:
     * a bramble berry yields blackberries, an oak yields acorns, a nettle yields leaves. One query for the
     * whole set, because the alternative is a query per candidate in a naming loop.
     */
    @Transactional(readOnly = true)
    public java.util.Map<String, java.util.List<String>> plantNamesFor(java.util.Collection<String> itemKeys) {
        if (itemKeys == null || itemKeys.isEmpty()) return java.util.Map.of();
        java.util.List<String> keys = itemKeys.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (keys.isEmpty()) return java.util.Map.of();
        String places = String.join(",", java.util.Collections.nCopies(keys.size(), "?"));
        java.util.Map<String, java.util.List<String>> byItem = new java.util.HashMap<>();
        jdbc.query("SELECT DISTINCT fd.item_key, replace(fd.flora_key,'_',' ') FROM flora_drop fd " +
                   " WHERE fd.item_key IN (" + places + ")",
            rs -> { byItem.computeIfAbsent(rs.getString(1), k -> new java.util.ArrayList<>()).add(rs.getString(2)); },
            keys.toArray());
        return byItem;
    }

    /**
     * EVERY OTHER NAME A SET OF ITEMS TRULY ANSWERS TO, by item key (#1128). That is the plants they were
     * gathered from ({@link #plantNamesFor}) and the plain descriptions the catalogue records in
     * {@code item_spoken_name} (V520), such as "stone spear" for a Primitive spear whose point is a shaped stone.
     *
     * <p>This is what every act that finds a belonging by name hands to {@link #howWellNamed}, which scores these
     * at the weakest reading. Before it, the #37 qualifier guard refused "my stone spear" for a spear that IS
     * stone-pointed, because nothing had told the reader what the spear was made of.
     */
    @Transactional(readOnly = true)
    public java.util.Map<String, java.util.List<String>> alsoCalledFor(java.util.Collection<String> itemKeys) {
        java.util.Map<String, java.util.List<String>> byItem = new java.util.HashMap<>();
        plantNamesFor(itemKeys).forEach((k, v) -> byItem.computeIfAbsent(k, x -> new java.util.ArrayList<>()).addAll(v));
        if (itemKeys == null || itemKeys.isEmpty()) return byItem;
        java.util.List<String> keys = itemKeys.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (keys.isEmpty()) return byItem;
        String places = String.join(",", java.util.Collections.nCopies(keys.size(), "?"));
        jdbc.query("SELECT item_key, spoken_name FROM item_spoken_name WHERE item_key IN (" + places + ")",
            rs -> { byItem.computeIfAbsent(rs.getString(1), k -> new java.util.ArrayList<>()).add(rs.getString(2)); },
            keys.toArray());
        return byItem;
    }

    /** The catalogue's own word for an item key, lower-cased; the key itself if the catalogue has no row.
     *  Public since #1028: eleven other files prettify an item key into prose because they could not reach it. */
    public String namedInTheCatalogue(String itemKey) {
        String name = jdbc.query("SELECT display_name FROM item_definition WHERE item_key=?",
            rs -> rs.next() ? rs.getString(1) : null, itemKey);
        return name == null ? itemKey.replace('_', ' ') : name.toLowerCase(java.util.Locale.ROOT);
    }

    /** What a filling actually did: how many measures went in, and what they went into (#918). */
    public record Filled(int measures, String vessel) { }

    /**
     * Fill the Chronicle's water vessels, PUTTING THE WATER IN THEM (#918).
     *
     * <p>{@link #makeWater} creates water in the Chronicle's hands and nothing else. So the narration said
     * "you fill your vessel" while Storage showed 0.0 L in the bark cup AND the bark fold container, and Load
     * listed Raw water carried loose — three panels disagreeing about one act. A vessel the world checks for
     * before it will let you collect, and then never puts anything into, is a vessel in name only.
     *
     * <p>Fills the SMALLEST vessel that can take a measure first, so a cup is used before a bucket is opened
     * and the big vessel is kept for the big fill. Equipped vessels count: a ladle in the hand is in reach
     * (#915), and the ledger owns an equipped item exactly as it owns a carried one.
     *
     * @return how many measures went in, and the name of the vessel the first one went into
     */
    @Transactional
    public Filled fillWaterVessels(UUID chronicle, String key, String name, int wanted, Instant at) {
        Integer measure = jdbc.queryForObject("SELECT unit_volume_ml FROM item_definition WHERE item_key=?", Integer.class, key);
        if (measure == null || measure <= 0) return new Filled(0, null);
        String vesselKeys = String.join(",", java.util.Collections.nCopies(WATER_VESSELS.length, "?"));
        Object[] args = new Object[WATER_VESSELS.length + 1];
        args[0] = chronicle;
        System.arraycopy(WATER_VESSELS, 0, args, 1, WATER_VESSELS.length);
        // A VESSEL MADE BY ANY PATH CAN HOLD WATER. Only createCraftedItem writes a container_properties row;
        // a vessel that arrived through createCarriedItem (a starting kit, a find, a fixture) had none, so the
        // query below never saw it and an EMPTY cup was reported "already brimful" (CI on #928: five suites).
        // Give each such vessel the capacity its catalogue declares before measuring the free space in it.
        jdbc.update("INSERT INTO container_properties (object_id,max_mass_grams,max_volume_ml) " +
            "SELECT w.id, c.max_mass_grams, c.max_volume_ml FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "JOIN container_capacity_default c ON c.item_key=i.item_key " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key IN (" + vesselKeys + ") " +
            "ON CONFLICT (object_id) DO NOTHING", args);
        // Free volume = the vessel's own capacity less what is already inside it. Smallest free space first.
        List<java.util.Map<String,Object>> vessels = jdbc.queryForList(
            "SELECT w.id, w.display_name, cp.max_volume_ml - COALESCE((" +
            "   SELECT SUM(object_volume_ml(ii.object_id)) FROM item_containment ic JOIN item_instance ii ON ii.object_id=ic.item_id " +
            "   JOIN item_definition d ON d.item_key=ii.item_key JOIN world_object inner_o ON inner_o.id=ic.item_id " +
            "   WHERE ic.container_id=w.id AND inner_o.lifecycle_state='ACTIVE'), 0) AS free " +
            "FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "JOIN container_properties cp ON cp.object_id=w.id " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key IN (" + vesselKeys + ") " +
            "ORDER BY free ASC", args);

        int made = 0;
        String first = null;
        for (java.util.Map<String,Object> vessel : vessels) {
            int free = ((Number) vessel.get("free")).intValue();
            UUID id = (UUID) vessel.get("id");
            while (made < wanted && free >= measure) {
                if (capacityHeadroomUnits(chronicle, key) < 1) return new Filled(made, first);
                UUID water = createCarriedItem(chronicle, key, name, at, "COLLECTED");
                placeInContainer(water, id);
                free -= measure;
                made++;
                if (first == null) first = ((String) vessel.get("display_name")).toLowerCase(java.util.Locale.ROOT);
            }
            if (made >= wanted) break;
        }
        return new Filled(made, first);
    }
    /** Convert up to {@code max} carried units of one water kind into another (raw→filtered, raw→boiled). */
    @Transactional
    public int convertWater(UUID chronicle, String fromKey, String toKey, String toName, int max, Instant at) {
        int n = 0;
        for (int i = 0; i < max; i++) { if (!hasAtLeast(chronicle, fromKey, 1) || !consumeOne(chronicle, fromKey, at)) break; createCarriedItem(chronicle, toKey, toName, at, "PROCESSED"); n++; }
        return n;
    }
    /**
     * Spend ONE carried measure of water on washing (#1205), and say which: {item_key, the vessel's name}, or null
     * when nothing carried holds water. The least valuable water goes first -- unboiled before filtered before
     * boiled, because a wash needs none of what boiling bought -- and from a vessel the sentence names when one
     * does. The measure is retired like any other consumption, so the same water cannot be washed with and then
     * drunk or boiled.
     */
    @Transactional
    public String[] spendCarriedWaterToWash(UUID chronicle, String lowerText, Instant at) {
        java.util.List<java.util.Map<String,Object>> measures = jdbc.queryForList(
            "WITH RECURSIVE carried(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' " +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN carried c ON c.id=ic.container_id " +
            "  JOIN world_object o ON o.id=ic.item_id WHERE o.lifecycle_state='ACTIVE') " +
            "SELECT i.object_id, i.item_key, lower(COALESCE(v.display_name, 'water')) AS vessel " +
            "FROM carried c JOIN item_instance i ON i.object_id=c.id " +
            "LEFT JOIN item_containment ic ON ic.item_id=i.object_id LEFT JOIN world_object v ON v.id=ic.container_id " +
            "WHERE i.item_key IN ('raw_water','filtered_water','clean_water') " +
            "ORDER BY CASE i.item_key WHEN 'raw_water' THEN 0 WHEN 'filtered_water' THEN 1 ELSE 2 END, i.object_id", chronicle);
        // A VESSEL NAMED IS THE ONE USED. "from the waterskin" with the skin dry must not quietly pour from the cup:
        // the answer is that the waterskin is empty, as {null, its name}.
        String namedVessel = jdbc.query(
            "SELECT lower(w.display_name) FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key IN (" +
            String.join(",", java.util.Collections.nCopies(WATER_VESSELS.length, "?")) + ") ORDER BY length(w.display_name) DESC",
            rs -> { while (rs.next()) if (namesVessel(lowerText, rs.getString(1))) return rs.getString(1); return null; },
            concat(chronicle, WATER_VESSELS));
        if (namedVessel != null) {
            java.util.Map<String,Object> inIt = measures.stream().filter(m -> namedVessel.equals(m.get("vessel"))).findFirst().orElse(null);
            if (inIt == null) return new String[]{null, namedVessel};
            measures = java.util.List.of(inIt);
        }
        if (measures.isEmpty()) return null;
        java.util.Map<String,Object> chosen = measures.get(0);
        UUID id = (UUID) chosen.get("object_id");
        String key = (String) chosen.get("item_key");
        retire(id, at, "CONSUMED", key);
        return new String[]{key, (String) chosen.get("vessel")};
    }

    /** Whether the words name this vessel: its last word (cup, waterskin, bowl) as a whole word. */
    private static boolean namesVessel(String lowerText, String vesselName) {
        String[] words = vesselName.split("[^a-z]+");
        return words.length > 0 && com.devosphere.draugr.narration.Words.word(lowerText, words[words.length - 1]);
    }

    private static Object[] concat(Object first, Object[] rest) {
        Object[] all = new Object[rest.length + 1];
        all[0] = first;
        System.arraycopy(rest, 0, all, 1, rest.length);
        return all;
    }
    /** The safest water the Chronicle carries — boiled &gt; filtered &gt; raw — or null if none. */
    @Transactional(readOnly = true)
    public String bestWaterCarried(UUID chronicle) {
        if (hasAtLeast(chronicle, "clean_water", 1)) return "clean_water";
        if (hasAtLeast(chronicle, "filtered_water", 1)) return "filtered_water";
        if (hasAtLeast(chronicle, "raw_water", 1)) return "raw_water";
        return null;
    }

    /** The chunk the Chronicle currently stands in — where a too-heavy craft is set down. */
    private UUID chronicleLocation(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /** Non-throwing carry-capacity test — the same rule as {@link #assertCarryCapacity} without the exception. */
    @Transactional(readOnly = true)
    public boolean withinCarryCapacity(UUID chronicle) {
        LoadState s = loadState(chronicle);
        return s.massGrams() <= s.sustainedMassCapacityGrams()
            && s.bulkMl() <= s.directBulkCapacityMl()
            && s.heaviestObjectGrams() <= s.maximumSingleLiftGrams();
    }

    /**
     * Place a freshly made object: carried if the Chronicle can bear it, otherwise set on the ground
     * in front of them. A craft must never fail with a raw carry-capacity error (GitHub #19) — if your
     * arms and pack are full, the thing you just made lies at your feet to pick up or leave. Never
     * throws. Returns true if it ended up carried, false if it was set down in front.
     */
    public boolean createCraftedItem(UUID chronicle, UUID location, UUID id, String itemKey, String displayName, Instant occurredAt, String transitionType, QualityGrade grade) {
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, displayName, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state,quality_grade,made_by) VALUES (?,?,'SOUND',?,?)",
            id, itemKey, grade.name(), whoseHandsThese(chronicle, transitionType));
        // If this kind is a container with a declared default capacity, give the new object its container
        // properties so it can actually hold things (#56). Process-made containers (bark_container, leather_pouch,
        // burden_basket, and the V75 batch) used to be created without this and so could store nothing.
        jdbc.update("INSERT INTO container_properties (object_id,max_mass_grams,max_volume_ml) SELECT ?,max_mass_grams,max_volume_ml FROM container_capacity_default WHERE item_key=? ON CONFLICT (object_id) DO NOTHING", id, itemKey);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,?,jsonb_build_object('itemKey',?))", id, Timestamp.from(occurredAt), transitionType, itemKey);
        if (withinCarryCapacity(chronicle)) return true;
        jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? WHERE id=?", location, id);
        return false;
    }

    /**
     * The worst quality grade among the chronicle's reachable items of the given keys
     * — the grade that will flow into anything made from them. SOUND when none of the
     * keys is actually held (an untracked or absent input does not drag quality down).
     */
    @Transactional(readOnly = true)
    public QualityGrade worstGradeAmong(UUID chronicle, java.util.Collection<String> itemKeys) {
        QualityGrade worst = null;
        UUID location = chronicleLocation(chronicle);
        for (String k : itemKeys) {
            String g = jdbc.query(REACHABLE_CTE +
                "SELECT i.quality_grade FROM reachable r JOIN item_instance i ON i.object_id=r.id WHERE i.item_key=? " +
                "ORDER BY CASE i.quality_grade WHEN 'DEFECTIVE' THEN 0 WHEN 'POOR' THEN 1 WHEN 'SOUND' THEN 2 ELSE 3 END LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null, chronicle, location, k);
            if (g != null) { QualityGrade q = QualityGrade.of(g); worst = worst == null ? q : QualityGrade.worst(worst, q); }
        }
        return worst == null ? QualityGrade.SOUND : worst;
    }
    /** The id of one reachable item of a kind — carried, in a carried container, or in an on-site store — or null. */
    @Transactional(readOnly = true)
    public UUID findReachable(UUID chronicle, String itemKey) {
        return jdbc.query(REACHABLE_CTE + "SELECT r.id FROM reachable r JOIN item_instance i ON i.object_id=r.id WHERE i.item_key=? ORDER BY r.id LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, chronicle, chronicleLocation(chronicle), itemKey);
    }
    /** Strip a workable sheet of bark from a tree — a writing surface. Wooded terrain only. */
    @Transactional
    public int stripBark(UUID chronicle, UUID location, Instant occurredAt) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        // A broadleaf with workable bark: the temperate wood, the willow of the wet ground (#879), or any broadleaf
        // stand the chunk records. A wetland whose survey reports a full willow stand used to answer that no tree
        // here had workable bark. Conifers stay out, as they do for coppicing.
        boolean broadleafHere = "TEMPERATE_FOREST".equals(biome) || "WETLAND".equals(biome) || "RIVER_BANK".equals(biome)
            || Boolean.TRUE.equals(jdbc.query(
                "SELECT EXISTS (SELECT 1 FROM chunk_flora cf JOIN flora_definition fd ON fd.flora_key=cf.flora_key " +
                "WHERE cf.chunk_id=? AND fd.organism_type='TREE' AND cf.quantity>0 AND cf.flora_key NOT IN ('pine','spruce'))",
                rs -> rs.next() && rs.getBoolean(1), location));
        if (!broadleafHere) return 0; // No trees with workable bark here.
        if (capacityHeadroomUnits(chronicle, "bark_sheet") <= 0) return 0;
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Bark sheet',?)", id, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'bark_sheet','SOUND')", id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'GATHERED',jsonb_build_object('material','bark_sheet'))", id, Timestamp.from(occurredAt));
        return 1;
    }
    /** Dig clay from wet earth. Yield scales with biome: CLAY_DEPOSIT > RIVER_BANK > WETLAND. Dry biomes yield nothing. */
    @Transactional
    public int gatherClay(UUID chronicle, UUID location, Instant occurredAt) { return gatherClay(chronicle, location, occurredAt, 0); }
    @Transactional
    public int gatherClay(UUID chronicle, UUID location, Instant occurredAt, int extra) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        int yield = switch (biome != null ? biome : "") {
            case "CLAY_DEPOSIT" -> 3;
            case "RIVER_BANK"   -> 2;
            case "WETLAND"      -> 1;
            default -> 0;
        };
        if (yield == 0) return 0;
        int desired = Math.min(yield + extra, capacityHeadroomUnits(chronicle, "clay_lump"));
        if (desired <= 0) return 0;
        for (int i = 0; i < desired; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Clay lump',?)", id, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'clay_lump','SOUND')", id);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'GATHERED',jsonb_build_object('biome',?))", id, Timestamp.from(occurredAt), biome);
        }
        assertCarryCapacity(chronicle);
        return desired;
    }
    /** Split a flat stone slab from rock — a heavy, permanent writing surface. Stony highland terrain only. */
    @Transactional
    public int gatherStoneSlab(UUID chronicle, UUID location, Instant occurredAt) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        if (!"MOUNTAIN".equals(biome) && !"HIGHLAND".equals(biome)) return 0; // No workable rock face here.
        if (capacityHeadroomUnits(chronicle, "stone_slab") <= 0) return 0;
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Stone slab',?)", id, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'stone_slab','SOUND')", id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'GATHERED',jsonb_build_object('biome',?))", id, Timestamp.from(occurredAt), biome);
        assertCarryCapacity(chronicle);
        return 1;
    }
    /** Take a piece of charcoal from a spent fire — a writing implement. Requires a fire that was lit here and has since burned out. */
    @Transactional
    public boolean makeCharcoal(UUID chronicle, UUID location, Instant occurredAt) {
        // Charcoal comes from wood that has actually burned. A fire pit that was
        // built but never lit is just a ring of cold stone. Require a fire_state
        // row (the pit was lit at least once) that is no longer burning.
        Integer spent = jdbc.queryForObject("SELECT COUNT(*) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id JOIN fire_state fs ON fs.construction_id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind IN (SELECT project_kind FROM construction_kind WHERE holds_fire) AND cp.state='COMPLETED' AND fs.active=false", Integer.class, location);
        if (spent == null || spent == 0) return false;
        if (capacityHeadroomUnits(chronicle, "charcoal") <= 0) return false;
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Charcoal',?)", id, chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'charcoal','SOUND')", id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'MADE_CHARCOAL','{}'::jsonb)", id, Timestamp.from(occurredAt));
        return true;
    }
    /**
     * Gather a plant from the flora_drop table — mushroom, herb, berry, root, or
     * any non-tree flora. The action text is used to infer the target species; if
     * unrecognised, the first matching flora in the chunk's biome is used.
     * Season gates and tool requirements are enforced. Returns [outcome, narration].
     */
    /** Things that grow, by every name the catalogue has for them. Kept for an hour: the flora catalogue does
     *  not change during a sitting, and this is asked of every action a Chronicle takes. */
    private volatile java.util.Set<String> growingThings = java.util.Set.of();
    private volatile Instant growingThingsRead = Instant.EPOCH;

    /**
     * Words a foraging intent must never take, because another intent already does the work properly: GRAIN is
     * the crop (HARVEST_CROP reaps it) and BARK is stripped from a standing tree (STRIP_BARK, with its tool gate).
     * A phrase containing one of these is left alone entirely, so "gather willow bark" still reaches the act that
     * knows how bark comes off a tree rather than becoming a handful of something else.
     */
    private static final java.util.Set<String> OWNED_ELSEWHERE = java.util.Set.of("grain", "bark");

    /**
     * Whether these words name something that grows (#37) — asked of the catalogue rather than of a list somebody
     * wrote out. The classifier's forage rule carried thirty nouns, and "gather some grass" was UNKNOWN because
     * grass was not among them, though the world grows meadow grass and it drops four different things.
     *
     * <p>The same shape as {@link #namesAKeptAnimal}, and for the same reason: the catalogue is the authority on
     * what the world contains, and a hand-list beside it is a second answer that drifts.
     */
    public boolean namesSomethingThatGrows(String text) {
        if (text == null || text.isBlank()) return false;
        if (java.time.Duration.between(growingThingsRead, Instant.now()).compareTo(java.time.Duration.ofHours(1)) >= 0 || growingThings.isEmpty()) {
            try {
                growingThings = java.util.Set.copyOf(jdbc.queryForList(
                    "SELECT DISTINCT phrase FROM (" +
                    "  SELECT replace(flora_key,'_',' ') AS phrase FROM flora_definition WHERE organism_type <> 'TREE' " +
                    // AND THE PLANT'S OWN NAME, without the head noun its key happens to carry (#877). The
                    // catalogue calls it woundwort_plant, so the phrase set held "woundwort plant" and
                    // "woundwort leaf" but never "woundwort" — and `gather woundwort`, standing in front of the
                    // plant, fell past this to the poultice process, which answered "you have not got enough
                    // woundwort leaf within reach". A player names a plant by its name.
                    //
                    // Only plant/bush/shrub/herb are stripped, because those are the words that say nothing: the
                    // other head nouns carry the meaning. `meadow_grass` must not become "meadow" and
                    // `climbing_vine` must not become "climbing". Twenty-seven plants gain their bare name by
                    // this, and none of them collides with anything but itself.
                    "  UNION ALL SELECT regexp_replace(replace(flora_key,'_',' '), ' (plant|bush|shrub|herb)$', '') " +
                    "    FROM flora_definition WHERE organism_type <> 'TREE' " +
                    "  UNION ALL SELECT regexp_replace(replace(d.item_key,'_',' '), ' (bundle|tuft|head|piece|strip|sprig|handful)$', '') FROM flora_drop d JOIN flora_definition f ON f.flora_key=d.flora_key AND f.organism_type <> 'TREE' " +
                    "  UNION ALL SELECT lower(i.display_name) FROM flora_drop d JOIN item_definition i ON i.item_key=d.item_key JOIN flora_definition f2 ON f2.flora_key=d.flora_key AND f2.organism_type <> 'TREE'" +
                    ") named WHERE length(phrase) >= 4", String.class));
                growingThingsRead = Instant.now();
            } catch (RuntimeException couldNotRead) {
                return false; // A classifier that cannot read the catalogue holds nothing against the words.
            }
        }
        String said = " " + text.toLowerCase(java.util.Locale.ROOT) + " ";
        // Said the word at all, and the intent that owns it may have it: "gather willow bark" is bark-stripping,
        // even though the world does grow a willow.
        for (String owned : OWNED_ELSEWHERE) if (said.contains(" " + owned + " ") || said.contains(" " + owned + "s ")) return false;
        for (String phrase : growingThings) {
            if (OWNED_ELSEWHERE.stream().anyMatch(owned -> (" " + phrase + " ").contains(" " + owned + " "))) continue;
            if (said.contains(" " + phrase + " ") || said.contains(" " + phrase + "s ")) return true;
            // And the plain family word at the end of it (#37): the catalogue grows MEADOW grass and drops DRY
            // grass, and a person asks for grass. A head noun is only held to be a plant when it is long enough
            // to be unmistakable and is not a word another intent owns.
            int space = phrase.lastIndexOf(' ');
            if (space < 0) continue;
            String head = phrase.substring(space + 1);
            if (head.length() < 4 || OWNED_ELSEWHERE.contains(head)) continue;
            if (said.contains(" " + head + " ") || said.contains(" " + head + "s ")) return true;
        }
        return false;
    }

    @Transactional
    public String[] gatherPlant(UUID chronicle, UUID location, String actionText, Instant occurredAt) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        String lower = actionText.toLowerCase(java.util.Locale.ROOT);
        String season = seasonOf(occurredAt);

        // Find a flora in this biome that the action text names (or any available)
        java.util.List<java.util.Map<String,Object>> candidates = jdbc.queryForList(
            "SELECT fd.flora_key, fd.organism_type, fd.tool_required, fd.is_poisonous, " +
            "  (SELECT d.item_key FROM flora_drop d WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_item, " +
            "  (SELECT id.category FROM item_definition id JOIN flora_drop d ON d.item_key=id.item_key WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_category " +
            "FROM flora_definition fd " +
            "JOIN chunk_flora cf ON cf.flora_key=fd.flora_key " +
            "WHERE cf.chunk_id=? AND cf.quantity > 0 AND fd.organism_type <> 'TREE' " +
            "ORDER BY fd.flora_key", location);

        // A recorded stand is a PATCH — a brake of blackberry, a bed of nettle — that a Chronicle works down and
        // that grows back. It was never meant to be the whole of what grows on a piece of ground, and until genesis
        // planted anything (#224) the distinction did not arise: a chunk had no stands at all, so this always fell
        // through to the biome's general growth below. Now that every chunk carries three, taking the stands as the
        // complete list would quietly narrow foraging from "what this country grows" to "these three things" — a
        // change nobody asked for, made as a side effect of planting. So the stands are ADDED to the general growth
        // rather than replacing it: the patch is depletable and visible, the rest of the country still grows what it
        // grows, and gathering is exactly as broad as it was.
        java.util.List<java.util.Map<String,Object>> general = jdbc.queryForList(
            "SELECT fd.flora_key, fd.organism_type, fd.tool_required, fd.is_poisonous, " +
            "  (SELECT d.item_key FROM flora_drop d WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_item, " +
            "  (SELECT id.category FROM item_definition id JOIN flora_drop d ON d.item_key=id.item_key WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_category " +
            "FROM flora_definition fd " +
            "WHERE fd.organism_type <> 'TREE' AND fd.biome_affinity ILIKE ? " +
            "  AND fd.flora_key NOT IN (SELECT cf.flora_key FROM chunk_flora cf WHERE cf.chunk_id=? AND cf.quantity > 0) " +
            "ORDER BY fd.flora_key", "%" + biome + "%", location);
        candidates = new java.util.ArrayList<>(candidates);
        candidates.addAll(general);

        if (candidates.isEmpty()) return new String[]{"FAILED", "You search through the growth, but find nothing here worth taking."};

        // Choose what to take, in order of how specific the request is:
        //   1. A species the text names outright — by the plant's own name, or by what it yields
        //      (so "gather vines" finds the climbing vine that drops vine, "gather birch polypore"
        //      finds the polypore).
        //   2. A generic food word — "mushroom"/"fungi" wants an EDIBLE fungus, "berries" wants a
        //      berry — so these no longer fall through to whatever sorts first.
        //   3. Failing a name, prefer anything EDIBLE (a FOOD drop) over a MATERIAL.
        // (GitHub #23: the old fallback took candidates.get(0), alphabetically birch_polypore — a
        // MATERIAL tinder fungus — so "gather mushrooms"/"gather berries" credited the wrong thing.)
        boolean wantsMushroom = lower.contains("mushroom") || lower.contains("fungi") || lower.contains("fungus");
        boolean wantsBerry = lower.contains("berr");
        final java.util.List<java.util.Map<String,Object>> pool = candidates;

        // A specifically named material (vine, bark, root, reed, sap...) that does not grow on this
        // ground must fail as "not here", never silently become whatever food sorts first — the plain
        // was crediting "gather tree vines" as berries (#42). Only a GENERIC forage ("gather plants",
        // "forage for greens") may fall through to best-available food below.
        String namedTarget = null;
        for (String s : new String[]{"vine","bark","root","reed","rush","cattail","bulrush","sap","resin",
                "nettle","yarrow","comfrey","mint","dandelion","wild garlic","burdock","watercress",
                "chanterelle","porcini","oyster mushroom","polypore","rose hip","elderberry","hawthorn",
                "juniper","hazel","willow","flax","hemp","withy","thatch","tuber"})
            if (lower.contains(s)) { namedTarget = s; break; }

        // What the catalogue itself calls the things that grow (#37). The list above is thirty words somebody
        // wrote out, and it is exactly why "gather dry grass" came back with six beech mast: grass is not on it,
        // so nothing was "named", and the request fell through to best-available-food. Three faults compounded —
        // the hand-list has no grass, the flora is called meadow_grass rather than grass, and the drop is
        // dry_grass_bundle rather than dry grass, so neither the plant nor its yield matched the words a person
        // would use for either.
        //
        // The world knows all of this: 102 plants and 126 distinct drops, each with a key and a display name. So
        // the question is asked of the catalogue, and the hand-list is kept only as a fallback for the words it
        // carries that the catalogue does not (bark, root, sap, tuber and the like are qualities of plants rather
        // than names of them).
        java.util.List<java.util.Map<String,Object>> vocabulary = jdbc.queryForList(
            // Trees are not foraged -- gatherPlant excludes them from its candidates above -- so naming one must not
            // produce the "none grows within reach" refusal on ground where an oak plainly stands.
            "SELECT fd.flora_key AS flora_key, replace(fd.flora_key,'_',' ') AS phrase, CAST(NULL AS varchar) AS drop_key FROM flora_definition fd " +
            "UNION ALL " +
            // The unit word is how the catalogue COUNTS a thing, not what anybody calls it: "dry grass bundle"
            // is a bundle of dry grass, and a person asks for dry grass.
            "SELECT d.flora_key, regexp_replace(replace(d.item_key,'_',' '), ' (bundle|tuft|head|piece|strip|sprig|handful)$', ''), d.item_key FROM flora_drop d " +
            "UNION ALL " +
            "SELECT d.flora_key, lower(i.display_name), d.item_key FROM flora_drop d JOIN item_definition i ON i.item_key=d.item_key " +
            "UNION ALL " +
            // ...and the HEAD NOUN of a compound name, which is the word a person actually uses (#106). The
            // catalogue was asked and asked only for whole names: the flora is meadow_grass and the drop is a
            // dry grass bundle, so "gather grass" named NOTHING — and falling through to best-available-food
            // answered it with "you gather 4 elderberry from the elder shrub growing here". Asked for grass,
            // given berries, in the same even voice as every true answer.
            //
            // KIND WORDS ARE HELD BACK BY NAME, with the reason: shrub, plant, fungus, tree and bed are how the
            // catalogue says WHAT A THING IS, not what it is called — 13 floras end in _shrub and 12 in _plant —
            // so letting them through would make "gather a plant" mean agrimony, which is the generic-word
            // defect pointed the other way. Every other head noun is a real name: grass, rose, garlic, cress,
            // polypore, mast, resin, withy.
            "SELECT fd.flora_key, regexp_replace(replace(fd.flora_key,'_',' '), '^.* ', ''), CAST(NULL AS varchar) " +
            "  FROM flora_definition fd WHERE fd.flora_key LIKE '%\\_%' " +
            "   AND regexp_replace(fd.flora_key, '^.*_', '') NOT IN ('shrub','plant','fungus','tree','bed','bush') " +
            "UNION ALL " +
            "SELECT d.flora_key, regexp_replace(regexp_replace(replace(d.item_key,'_',' '), " +
            "         ' (bundle|tuft|head|piece|strip|sprig|handful)$', ''), '^.* ', ''), d.item_key " +
            "  FROM flora_drop d WHERE d.item_key LIKE '%\\_%' " +
            "   AND regexp_replace(d.item_key, '^.*_', '') NOT IN ('bundle','tuft','head','piece','strip','sprig','handful') " +
            "UNION ALL " +
            // ...AND THE WORD IN FRONT OF THE KIND WORD, which is the complement of the pass above and the
            // other half of the same rule (#37). Where the last word says WHAT A THING IS — plantain HERB,
            // chickweed PLANT, elder SHRUB — the first word is what it is CALLED, and only the last was ever
            // indexed. Measured live: `pick the plantain`, standing on six plantain, came back "you gather 5
            // chickweed from the chickweed plant growing here". Asked for one plant, given another, in the same
            // even voice as a true answer.
            "SELECT fd.flora_key, regexp_replace(replace(fd.flora_key,'_',' '), ' .*$', ''), CAST(NULL AS varchar) " +
            "  FROM flora_definition fd WHERE fd.flora_key LIKE '%\\_%' " +
            "   AND regexp_replace(fd.flora_key, '^.*_', '') IN ('shrub','plant','fungus','tree','bed','bush','herb')");

        // Every phrase that matches at the LONGEST length, not merely the first of them. Head nouns tie by
        // construction — meadow_grass and wild_grass are both "grass", dog_rose and wild_rose both "rose" — and
        // taking whichever the query happened to return first would refuse "gather grass" on ground where grass
        // plainly grows, because the OTHER grass is the one that does not. The tie is settled by the world: the
        // one that is actually here wins. (The same fault as the equal-length keyword ties V318 settled.)
        java.util.List<java.util.Map<String,Object>> spokenAll = new java.util.ArrayList<>();
        int longest = 0;
        for (java.util.Map<String,Object> word : vocabulary) {
            String phrase = (String) word.get("phrase");
            if (phrase == null || phrase.length() < 4 || phrase.length() < longest) continue;
            // The plural a person says, including the one that is not an s (#37): the catalogue holds a
            // plantain LEAF and nobody asks for plantain leafs.
            //
            // ASKED OF pluralOf, WHICH IS THE ONE READER OF THIS QUESTION (#1057). The three rules written out
            // here were a second, poorer copy of it, and the rule they were missing is the one the catalogue
            // needs most: a consonant and a y turn to IES. "hawthorn berry" pluralised to "hawthorn berrys",
            // so `gather ripe hawthorn berries` matched the DROP name not at all, fell back to the shorter
            // "hawthorn" — the flora, which names no drop — and took whatever hawthorn yields in winter.
            // That is hawthorn THORN. The player asked for food and was handed two thorns, and the eating
            // step behind it failed for want of berries. Thirteen of the fourteen y-ending item names in this
            // catalogue are berries, which is the food a player gathers by the handful and so almost always
            // names in the plural.
            String plural = pluralOf(phrase);
            if ((" " + lower + " ").contains(" " + phrase + " ") || (" " + lower + " ").contains(" " + phrase + "s ")
                || (" " + lower + " ").contains(" " + plural + " ")) {
                if (phrase.length() > longest) { spokenAll.clear(); longest = phrase.length(); }
                spokenAll.add(word);
            }
        }
        java.util.Set<String> growsHere = new java.util.HashSet<>();
        for (java.util.Map<String,Object> c : candidates) growsHere.add((String) c.get("flora_key"));
        java.util.Map<String,Object> spoken = spokenAll.stream()
            .filter(w -> growsHere.contains((String) w.get("flora_key")))
            .findFirst()
            .orElse(spokenAll.isEmpty() ? null : spokenAll.get(0));
        final String wantedDrop = spoken == null ? null : (String) spoken.get("drop_key");
        final String spokenFlora = spoken == null ? null : (String) spoken.get("flora_key");
        final String spokenPhrase = spoken == null ? null : (String) spoken.get("phrase");

        java.util.Optional<java.util.Map<String,Object>> named = pool.stream()
            .filter(c -> c.get("flora_key").equals(spokenFlora))
            .findFirst()
            // A TREE that the Chronicle named and that actually stands here. Trees are kept out of the general
            // pool on purpose — felling and coppicing are their own acts, and "forage for plants" should never
            // come back with acorns — but gathering fallen mast under an oak is an ordinary thing to do, and
            // "gather acorns" was answering with an arrowhead tuber because nothing could ever match it.
            .or(() -> java.util.Optional.ofNullable(spokenFlora).flatMap(key -> jdbc.query(
                "SELECT fd.flora_key, fd.organism_type, fd.tool_required, fd.is_poisonous, " +
                "  (SELECT d.item_key FROM flora_drop d WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_item, " +
                "  (SELECT i.category FROM item_definition i JOIN flora_drop d ON d.item_key=i.item_key WHERE d.flora_key=fd.flora_key ORDER BY d.item_key LIMIT 1) AS drop_category " +
                "FROM flora_definition fd JOIN chunk_flora cf ON cf.flora_key=fd.flora_key " +
                "WHERE fd.flora_key=? AND fd.organism_type='TREE' AND cf.chunk_id=? AND cf.quantity > 0 LIMIT 1",
                rs -> {
                    if (!rs.next()) return java.util.Optional.empty();
                    java.util.Map<String,Object> row = new java.util.HashMap<>();
                    row.put("flora_key", rs.getString(1)); row.put("organism_type", rs.getString(2));
                    row.put("tool_required", rs.getString(3)); row.put("is_poisonous", rs.getBoolean(4));
                    row.put("drop_item", rs.getString(5)); row.put("drop_category", rs.getString(6));
                    return java.util.Optional.of(row);
                }, key, location)))
            .or(() -> pool.stream()
                .filter(c -> lower.contains(((String)c.get("flora_key")).replace("_"," "))
                    || (c.get("drop_item") != null && lower.contains(((String)c.get("drop_item")).replace("_"," "))))
                .findFirst());

        // Named something the world grows somewhere, but not here. That is a different answer from "nothing here
        // is worth taking", and the Chronicle is owed the difference.
        if (named.isEmpty() && spokenPhrase != null)
            return new String[]{"FAILED", "You look for " + spokenPhrase + " here, but none grows within reach — "
                + "this is the wrong ground for it."};
        if (named.isEmpty() && namedTarget != null && !wantsMushroom && !wantsBerry) {
            return new String[]{"FAILED", "You look for " + namedTarget + " here, but none grows within reach — this is the wrong ground for it. It wants damper cover, or the trees you would find it under."};
        }
        java.util.Map<String,Object> target = named
            .or(() -> pool.stream().filter(c -> !Boolean.TRUE.equals(c.get("is_poisonous")) && (
                (wantsMushroom && "FUNGI".equals(c.get("organism_type")) && "FOOD".equals(c.get("drop_category")))
                || (wantsBerry && c.get("drop_item") != null && ((String)c.get("drop_item")).contains("berr"))))
                .findFirst())
            .or(() -> pool.stream().filter(c -> "FOOD".equals(c.get("drop_category")) && !Boolean.TRUE.equals(c.get("is_poisonous"))).findFirst())
            .orElse(pool.get(0));

        String floraKey = (String) target.get("flora_key");
        String toolRequired = (String) target.get("tool_required");

        // Tool gate — only KNIFE_CLASS tools apply here (no flora needs axe bare-hand)
        if (toolRequired != null && toolRequired.contains("KNIFE") && !hasCuttingTool(chronicle)) {
            return new String[]{"FAILED", "You reach for the plant, but it needs cutting and you carry no blade."};
        }

        // Get drops for this flora, filtered by season
        java.util.List<java.util.Map<String,Object>> drops = jdbc.queryForList(
            "SELECT item_key, yield_min, yield_max, season FROM flora_drop " +
            "WHERE flora_key=? AND (season IS NULL OR season=? OR ? IS NULL) " +
            "ORDER BY item_key", floraKey, season, season);

        if (drops.isEmpty()) {
            return new String[]{"FAILED", "You find the plant but nothing here is ready to take — wrong season or nothing ripe."};
        }

        // THE PART THAT WAS ASKED FOR IS NOT INTERCHANGEABLE WITH THE PLANT'S OTHER PARTS (#1057).
        //
        // A hawthorn yields berries in autumn and thorns all year. Asked for berries in winter, this fell
        // through the drop preferences below — the named drop is absent, so "a drop carrying the plant's own
        // name" won — and gathered two hawthorn THORN, reported as a success in the same even voice as a true
        // answer. The eating step behind it then failed for want of berries, and three further steps were
        // lost with it. An honest out-of-season refusal would have been fine; replacing food with thorns is
        // the defect.
        //
        // So a named part that this plant cannot give now is a refusal, and the refusal says what the plant
        // DOES carry — the ticket's "alternative products may be suggested, not silently substituted". Only
        // when the Chronicle named a part of THIS plant: a drop named off some other flora has nothing to say
        // about this one.
        if (wantedDrop != null && floraKey.equals(spokenFlora)
                && drops.stream().noneMatch(d -> wantedDrop.equals(d.get("item_key")))) {
            boolean thePlantHasItAtAll = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM flora_drop WHERE flora_key=? AND item_key=?)",
                Boolean.class, floraKey, wantedDrop));
            String asked = jdbc.queryForObject(
                "SELECT lower(display_name) FROM item_definition WHERE item_key=?", String.class, wantedDrop);
            // WHAT IT CARRIES, IN THE ORDER IT WOULD BE TAKEN (#1153). This named drops.get(0), the drop that
            // sorts first, which is the same mistake #37 took out of the gather below: a hazel in winter answered
            // "What it carries now is shed birch bark". The data was wrong too (V521 moves that bark to the birch),
            // but the first in alphabetical order is no answer to "what is on it" even when the data is right. So it
            // names up to three, in the order the gather prefers them: the plant's own, then food, then the rest.
            String instead = whatThePlantCarries(floraKey, drops);
            String plant = floraKey.replace("_", " ");
            return new String[]{"FAILED", thePlantHasItAtAll
                ? "You look the " + plant + " over, but there is no " + asked + " on it at this season. What it "
                  + "carries now is " + instead + ", and that is not what you asked for."
                : "You look the " + plant + " over, but it bears no " + asked + " at all. What it carries is "
                  + instead + "."};
        }

        // The drop the Chronicle NAMED, where they named one (#37). Meadow grass yields dry grass, green grass,
        // straw and thatch, and this took whichever sorted first — so asking for thatch got you dry grass, and
        // the four drops the catalogue carefully distinguishes were one drop with three spare names.
        // ...and failing that, THE DROP THE PLANT IS KNOWN FOR rather than the one that sorts first (#37). A
        // hazel yields hazelnuts, hazel rods, loose bark, shed BIRCH bark, leaf litter and dry twig, and
        // `pick the hazel` came back "you gather 2 shed birch bark from the hazel growing here" — birch bark
        // off a hazel, because birch_bark_shed sorts before hazelnut. A drop that carries the plant's own name
        // is what the plant is for; after that, food before material; after that, the catalogue's order.
        String plantWord = floraKey.contains("_") ? floraKey.substring(0, floraKey.indexOf('_')) : floraKey;
        java.util.Map<String,Object> drop = drops.stream()
            .filter(d -> d.get("item_key").equals(wantedDrop)).findFirst()
            .or(() -> drops.stream().filter(d -> ((String) d.get("item_key")).startsWith(plantWord)).findFirst())
            .or(() -> drops.stream().filter(d -> "FOOD".equals(jdbc.queryForObject(
                    "SELECT category FROM item_definition WHERE item_key=?", String.class, d.get("item_key"))))
                .findFirst())
            .orElse(drops.get(0));
        String itemKey = (String) drop.get("item_key");
        int yieldMin = ((Number) drop.get("yield_min")).intValue();
        int yieldMax = ((Number) drop.get("yield_max")).intValue();
        int yield = yieldMin + (yieldMax > yieldMin ? (int)(Math.random() * (yieldMax - yieldMin + 1)) : 0);
        int available = capacityHeadroomUnits(chronicle, itemKey);
        int count = Math.min(yield, Math.max(1, available));
        if (available <= 0) return new String[]{"FAILED", "You cannot carry any more of what you find here."};

        // Look up display name from item_definition
        String displayName = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, itemKey);
        // Gathered food is perishable from the moment it is picked (V264). Before this, foraged plant food was
        // created with no preservation state at all and so never spoiled — only hunted and caught animal food was
        // ever registered. Produce keeps for days on the FRESH tier; nuts, mast and grain keep for weeks on DRIED.
        String category = jdbc.queryForObject("SELECT category FROM item_definition WHERE item_key=?", String.class, itemKey);
        String keepKind = "FOOD".equals(category) ? foragedKeepKind(itemKey) : null;

        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, displayName, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, itemKey);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'GATHERED',jsonb_build_object('floraKey',?,'biome',?))", id, Timestamp.from(occurredAt), floraKey, biome);
            if (keepKind != null) registerPreserved(id, keepKind, occurredAt);
        }
        // Deplete chunk_flora if present
        jdbc.update("UPDATE chunk_flora SET quantity=GREATEST(0,quantity-?), last_harvested_at=? WHERE chunk_id=? AND flora_key=?", count, Timestamp.from(occurredAt), location, floraKey);
        assertCarryCapacity(chronicle);
        String plantName = floraKey.replace("_", " ");
        return new String[]{"SUCCEEDED", "You gather " + (count == 1 ? "a" : count + "") + " " + displayName.toLowerCase() + " from the " + plantName + " growing here."};
    }

    /** How many mature trees a natural, uncut wooded chunk holds (#200/#201) — not a flat figure but a stand with its
     *  own density: a deep, well-watered wood stands thicker than a sparse one. Deterministic per ground, so the same
     *  chunk always reads the same but neighbouring ground differs. Generous overall (floor 10), so ordinary felling
     *  never notices the ceiling; sustained clear-cutting does. */
    public static int natStandFor(UUID chunk) {
        int h = Math.floorMod((chunk.toString() + ":stand").hashCode(), 100); // 0..99, fixed for this ground
        return 10 + (int) Math.round((h / 100.0) * 12);                       // 10 (sparse) .. 22 (deep wood)
    }

    /**
     * Fell a tree in the current chunk — requires an axe-class tool equipped or
     * carried. Yields logs and any secondary drops from flora_drop. Returns [outcome, narration].
     */
    @Transactional
    public String[] fellTree(UUID chronicle, UUID location, Instant occurredAt) {
        return fellTree(chronicle, location, null, occurredAt);
    }

    /**
     * Fell the tree the player NAMED, when it stands here (#879). The stand query took whichever tree the chunk
     * listed first, so "fell a willow" on ground holding willow and alder cut what came first. A named tree is
     * preferred; an unnamed or absent one falls back to the old order.
     */
    @Transactional
    public String[] fellTree(UUID chronicle, UUID location, String actionText, Instant occurredAt) {
        return fellTree(chronicle, location, actionText, occurredAt, lost -> lost);
    }

    /**
     *  handling how much of the timber a poor fall would lose is actually lost in THESE hands (#1133). A tree
     *        holds up to {@code yield_max} logs; a fall that splits the butt, hangs up in a neighbour or shatters on
     *        rock gives less, and that shortfall is the feller's to lose or keep. It can only reduce the shortfall:
     *        never past the tree's own most, and a young tree still gives its one pole.
     */
    @Transactional
    public String[] fellTree(UUID chronicle, UUID location, String actionText, Instant occurredAt,
                             java.util.function.IntUnaryOperator handling) {
        String named = null;
        if (actionText != null && !actionText.isBlank())
            for (String key : jdbc.queryForList("SELECT flora_key FROM flora_definition WHERE organism_type='TREE' ORDER BY length(flora_key) DESC", String.class))
                if (namesTheTree(actionText, key)) { named = key; break; }
        // Axe-class tool: stone_axe, stone_hatchet, or any future axe item. Pick the soundest one in reach, so a
        // spare good axe is used before a worn one; a tool wears with the work (V139), and a broken axe will not
        // bite until it is mended.
        java.util.Map<String,Object> axe = jdbc.query(
            "WITH RECURSIVE reachable(id) AS (" +
            "  SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE'" +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic" +
            "  JOIN reachable r ON r.id=ic.container_id" +
            "  JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE')" +
            "SELECT i.object_id, i.condition_state, i.use_count, i.item_key FROM reachable r JOIN item_instance i ON i.object_id=r.id " +
            // Which items are axes is tool_profile's answer, not a list kept here (#93). The list this replaces
            // named 'hand_axe', which is not an item key the catalogue has ever held — a phantom that could never
            // match anything — and would have gone on missing any axe added after it was written.
            "WHERE i.item_key IN (SELECT item_key FROM tool_profile WHERE tool_class='AXE') " +
            "ORDER BY CASE i.condition_state WHEN 'SOUND' THEN 0 WHEN 'WORN' THEN 1 WHEN 'BROKEN' THEN 2 ELSE 3 END, i.use_count LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject(1, UUID.class), "cond", rs.getString(2), "uses", rs.getInt(3), "key", rs.getString(4)) : null,
            chronicle);
        if (axe == null) return new String[]{"FAILED", "You set your hands against the trunk. Without an axe, you cannot fell a tree."};
        if ("BROKEN".equals(axe.get("cond")) || "DESTROYED".equals(axe.get("cond")))
            return new String[]{"FAILED", "Your axe is past biting — the head loose, the edge gone. Mend it against a whetstone before you can fell with it."};

        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        // Check that there is a tree here via chunk_flora
        java.util.Map<String,Object> tree = jdbc.query(
            "SELECT cf.flora_key, fd.organism_type FROM chunk_flora cf " +
            "JOIN flora_definition fd ON fd.flora_key=cf.flora_key " +
            "WHERE cf.chunk_id=? AND fd.organism_type='TREE' AND cf.quantity>0 " +
            // Only a named tree reorders the stand; unnamed felling keeps the order it always had.
            (named != null ? "ORDER BY (cf.flora_key = ?) DESC " : "") + "LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("flora_key", rs.getString(1), "organism_type", rs.getString(2)) : null,
            named != null ? new Object[]{location, named} : new Object[]{location});

        if (tree == null) {
            // Fall back: biome has trees by nature even without chunk_flora rows
            String treeKey = switch (biome != null ? biome : "") {
                case "FOREST", "TEMPERATE_FOREST" -> "oak";
                case "MOUNTAIN" -> "spruce";
                case "HIGHLAND" -> "pine";
                case "WETLAND", "RIVER_BANK" -> "willow";
                default -> null;
            };
            if (treeKey == null) return new String[]{"FAILED", "There are no trees here to fell."};
            // #200/#201: bring natural woodland into the finite-stand system. A wooded chunk with no recorded stand
            // is entered lazily at a full natural stand the first time it is cut — so felling draws it down, the
            // regrowth clock runs (WildlifeSimulationService), and a clear-cut recolonises or must be replanted,
            // instead of the old bottomless fallback. A stand already worked to nothing gives no more here.
            Integer standQty = jdbc.query("SELECT quantity FROM chunk_flora WHERE chunk_id=? AND flora_key=?",
                rs -> rs.next() ? rs.getInt(1) : null, location, treeKey);
            if (standQty != null && standQty <= 0)
                return new String[]{"FAILED", "The stand here is cut out — only stumps and low brush remain. It will take years to come back on its own, unless you plant and let it grow."};
            if (standQty == null)
                jdbc.update("INSERT INTO chunk_flora (chunk_id, flora_key, quantity, capacity, last_harvested_at) VALUES (?,?,?,?,NULL)",
                    location, treeKey, natStandFor(location), natStandFor(location));
            tree = java.util.Map.of("flora_key", treeKey, "organism_type", "TREE");
        }

        String floraKey = (String) tree.get("flora_key");
        // Get log drop for this tree
        java.util.List<java.util.Map<String,Object>> drops = jdbc.queryForList(
            "SELECT item_key, yield_min, yield_max FROM flora_drop WHERE flora_key=? AND tool_condition='AXE_CLASS'", floraKey);
        if (drops.isEmpty()) return new String[]{"FAILED", "The tree stands but offers nothing your axe can shape."};

        String logKey = (String) drops.get(0).get("item_key");
        int yieldMin = ((Number)drops.get(0).get("yield_min")).intValue();
        int yieldMax = ((Number)drops.get(0).get("yield_max")).intValue();
        int count = Math.max(1, yieldMin + (yieldMax > yieldMin ? (int)(Math.random() * (yieldMax - yieldMin + 1)) : 0));
        // #201 stewardship: a young cohort — planted, or recolonised after a clear-cut — is thin poles, not timber,
        // until it has stood for its species' regrowth span. Felling it yields a single thin log, the standing cost of
        // stripping a wood bare rather than harvesting it selectively and letting it grow. An old natural stand
        // (established_at NULL) is mature and gives its full timber.
        boolean young = Boolean.TRUE.equals(jdbc.query(
            "SELECT cf.established_at IS NOT NULL AND cf.established_at > ?::timestamptz - make_interval(days => fd.regrowth_days) " +
            "FROM chunk_flora cf JOIN flora_definition fd ON fd.flora_key=cf.flora_key WHERE cf.chunk_id=? AND cf.flora_key=?",
            rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, Timestamp.from(occurredAt), location, floraKey));
        if (!young && count < yieldMax) {
            int wouldLose = yieldMax - count;
            int lost = Math.max(0, Math.min(wouldLose, handling.applyAsInt(wouldLose)));
            count = yieldMax - lost;
        }
        if (young) count = 1;
        String logName = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, logKey);

        // A felled trunk is not shouldered whole — it lies where it fell, on the ground at
        // this location (no owner), for the chronicle to buck and split into pieces they can
        // actually carry. Felling therefore never fails on carry capacity (GitHub #17); the
        // wood becomes portable only once worked (e.g. "split the log into planks").
        for (int i = 0; i < count; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ITEM',?,?)", id, logName, location);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, logKey);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'FELLED',jsonb_build_object('floraKey',?,'biome',?,'placedAt',?::text))", id, Timestamp.from(occurredAt), floraKey, biome, location.toString());
        }
        jdbc.update("UPDATE chunk_flora SET quantity=GREATEST(0,quantity-1), last_harvested_at=? WHERE chunk_id=? AND flora_key=?", Timestamp.from(occurredAt), location, floraKey);
        // The axe wears with the felling (V139, #220). Each fell adds a use; at thresholds the edge and head give
        // way a step (SOUND -> WORN -> BROKEN). A worn axe still fells; a broken one will not, until it is mended
        // (which resets the wear). Kept in history when the condition steps down.
        UUID axeId = (UUID) axe.get("id");
        String axeCond = (String) axe.get("cond");
        int uses = (int) axe.get("uses") + 1;
        // Harder metal holds its edge through far more work: a bronze axe outlasts a knapped stone one, iron
        // outlasts bronze, steel outlasts iron. The wear thresholds scale with the metal, so the durability of the
        // metal is a real, felt payoff of the whole extraction chain (#180), beside its keener edge and finer work.
        int[] wear = toolWearThresholds((String) axe.get("key"));
        String wornCond = uses >= wear[1] ? "BROKEN" : uses >= wear[0] ? "WORN" : axeCond;
        jdbc.update("UPDATE item_instance SET use_count=?, condition_state=? WHERE object_id=?", uses, wornCond, axeId);
        if (!wornCond.equals(axeCond))
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'TOOL_WORN',jsonb_build_object('from',?,'to',?))", axeId, Timestamp.from(occurredAt), axeCond, wornCond);
        String treeName = floraKey.replace("_", " ");
        String logLower = logName.toLowerCase();
        return new String[]{"SUCCEEDED", "The " + treeName + " comes down with a crack that carries across the ground. " +
            count + " " + logLower + (count > 1 ? "s lie" : " lies") + " where " + (count > 1 ? "they" : "it") +
            " fell — far too heavy to shoulder whole, and nothing your arms can do will shift them from where they are." +
            (young ? " The trees here are young growth — thin poles, not the timber a grown wood gives; there is little to take from a stand not left to mature." : "")};
    }

    /** How long a coppiced stand must rest before its stools have thrown up rods worth cutting again (#204). */
    private static final int COPPICE_REGROWTH_DAYS = 90;

    /**
     * Coppice a wood in the current chunk (#200/#204): cut the rods and poles from living stools and leave the stools
     * to throw up fresh growth, so the stand yields a crop without ever being felled. Needs a cutting edge; a stand
     * cut out to nothing has no living stools; and the stools must have rested since the last cutting. The tree count
     * is never reduced — this is the renewable counterpart to felling. Returns [outcome, narration].
     */
    @Transactional
    public String[] coppice(UUID chronicle, UUID location, Instant occurredAt) {
        return coppice(chronicle, location, null, occurredAt);
    }

    /**
     * What a cutting of a coppiced stand yields (#906). Willow throws up withies, and the catalogue already holds
     * them as {@code willow_branch} — the very material the wattle, the lookout pole and the shed wall accept beside
     * hazel. Every other broadleaf stays on the rod it always gave.
     */
    static boolean namesTheTree(String actionText, String treeKey) {
        // The WHOLE name, never its last word: saidAsASpeciesName's head-noun fallback would hear the
        // chestnut_tree in "coppice the tree". The catalogue's _tree suffix is dropped (a walnut, not a walnut tree).
        String v = " " + actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        String name = treeName(treeKey);
        String plural = name.endsWith("sh") || name.endsWith("ch") ? name + "es" : pluralOf(name); // ashes, birches
        return v.contains(" " + name + " ") || v.contains(" " + plural + " ");
    }

    static String treeName(String treeKey) {
        return treeKey.replaceFirst("_tree$", "").replace('_', ' ');
    }

    private static String coppiceYieldOf(String treeKey) {
        return "willow".equals(treeKey) ? "willow_branch" : "hazel_rod";
    }

    /**
     * Coppice the stand the player NAMED when they named one (#906). {@code coppice willow} used to cut whatever
     * tree the chunk listed first and hand back a Hazel Rod regardless — the handler never received the words.
     * Now a named tree is the one cut; a named tree that is not standing here is refused by name rather than
     * quietly swapped for another; and with no name, a broadleaf is preferred over a conifer the chunk happens to
     * list first, since only the broadleaf will coppice at all.
     */
    @Transactional
    public String[] coppice(UUID chronicle, UUID location, String actionText, Instant occurredAt) {
        if (!hasCuttingTool(chronicle) && !hasAtLeast(chronicle,"stone_axe",1) && !hasAtLeast(chronicle,"stone_hatchet",1)
            && !hasAtLeast(chronicle,"copper_axe",1) && !hasAtLeast(chronicle,"bronze_axe",1) && !hasAtLeast(chronicle,"iron_axe",1) && !hasAtLeast(chronicle,"steel_axe",1))
            return new String[]{"FAILED", "You take hold of the rods, but without a blade to cut them there is no coppicing this stand."};

        String named = null;
        if (actionText != null && !actionText.isBlank())
            for (String key : jdbc.queryForList("SELECT flora_key FROM flora_definition WHERE organism_type='TREE' ORDER BY length(flora_key) DESC", String.class))
                if (namesTheTree(actionText, key)) { named = key; break; }

        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        List<String> standing = jdbc.queryForList(
            "SELECT cf.flora_key FROM chunk_flora cf JOIN flora_definition fd ON fd.flora_key=cf.flora_key " +
            "WHERE cf.chunk_id=? AND fd.organism_type='TREE' AND cf.quantity>0 " +
            "ORDER BY (cf.flora_key IN ('pine','spruce')), cf.flora_key", String.class, location);
        String treeKey = named == null ? (standing.isEmpty() ? null : standing.get(0))
                       : standing.contains(named) ? named : null;
        if (named != null && treeKey == null && !standing.isEmpty())
            return new String[]{"FAILED", "There is no " + treeName(named) + " standing here to coppice — the wood here is "
                + String.join(" and ", standing.stream().map(PhysicalItemService::treeName).toList()) + "."};
        if (treeKey == null) {
            treeKey = switch (biome != null ? biome : "") {
                case "FOREST", "TEMPERATE_FOREST" -> "oak";
                case "MOUNTAIN" -> "spruce";
                case "HIGHLAND" -> "pine";
                case "WETLAND", "RIVER_BANK" -> "willow";
                default -> null;
            };
            if (named != null && !named.equals(treeKey))
                return new String[]{"FAILED", "There is no " + treeName(named) + " standing here to coppice."};
            if (treeKey == null) return new String[]{"FAILED", "There is no wood here to coppice."};
            Integer standQty = jdbc.query("SELECT quantity FROM chunk_flora WHERE chunk_id=? AND flora_key=?",
                rs -> rs.next() ? rs.getInt(1) : null, location, treeKey);
            if (standQty != null && standQty <= 0)
                return new String[]{"FAILED", "The stand here is cut out — only dead stumps remain, and a dead stump throws up nothing to cut."};
            if (standQty == null)
                jdbc.update("INSERT INTO chunk_flora (chunk_id, flora_key, quantity, capacity, last_harvested_at) VALUES (?,?,?,?,NULL)",
                    location, treeKey, natStandFor(location), natStandFor(location));
        }
        // Conifers do not coppice — a pine or a spruce will not throw up new shoots from a cut stump the way a
        // broadleaf will. Coppicing is a craft of the broadleaf woods (oak, ash, willow, hazel, and the like).
        if (treeKey.equals("pine") || treeKey.equals("spruce"))
            return new String[]{"FAILED", "These are conifers — a " + treeKey + " will not throw up new growth from a cut stump, so there is nothing to coppice here. Coppicing is for the broadleaf woods."};

        Boolean rested = jdbc.query(
            "SELECT last_coppiced_at IS NULL OR last_coppiced_at <= ?::timestamptz - make_interval(days => ?) " +
            "FROM chunk_flora WHERE chunk_id=? AND flora_key=?",
            rs -> rs.next() ? (Boolean) rs.getObject(1) : Boolean.TRUE, Timestamp.from(occurredAt), COPPICE_REGROWTH_DAYS, location, treeKey);
        if (Boolean.FALSE.equals(rested))
            return new String[]{"FAILED", "The stools you cut before have not yet thrown up new rods worth taking — coppice needs a rest between cuttings."};

        int rods = 2 + (int) (Math.random() * 3); // 2..4 rods a cutting
        String yieldKey = coppiceYieldOf(treeKey);
        String yieldName = jdbc.query("SELECT display_name FROM item_definition WHERE item_key=?",
            rs -> rs.next() ? rs.getString(1) : null, yieldKey);
        if (yieldName == null) yieldName = "willow_branch".equals(yieldKey) ? "Willow Branch" : "Hazel Rod";
        int room = capacityHeadroomUnits(chronicle, yieldKey);
        int take = Math.min(rods, room);
        if (take <= 0) return new String[]{"FAILED", "You have cut all the rods you can carry."};
        for (int i = 0; i < take; i++) createCarriedItem(chronicle, yieldKey, yieldName, occurredAt, "COPPICED");
        // The stools are cut but the tree lives on — the stand is NOT reduced. Only the coppice clock is set.
        jdbc.update("UPDATE chunk_flora SET last_coppiced_at=? WHERE chunk_id=? AND flora_key=?", Timestamp.from(occurredAt), location, treeKey);
        String tree = treeName(treeKey);
        String crop = "willow_branch".equals(yieldKey) ? "pliant willow withies" : "straight rods";
        String one = yieldName.toLowerCase(java.util.Locale.ROOT);
        String counted = take == 1 ? one : one + (one.endsWith("ch") || one.endsWith("sh") ? "es" : "s");
        return new String[]{"SUCCEEDED", "You work along the " + tree + " stand cutting the low rods and poles from the living stools and bundling them — "
            + take + " " + counted
            + " — and leave the stools standing to throw up fresh growth again: a crop of " + crop + " taken without losing the wood."};
    }

    /**
     * Plant a tree seed to establish or restore a woodland stand here (#200/#204 — the counter-play to felling and
     * clear-cutting). A carried acorn grows an oak, a pine nut a pine — pressed into ground that suits the species
     * (its biome_affinity). It seeds a young stand (or adds a sapling to a thin one) with room to grow to a small
     * wood, and starts its regrowth clock, so a clear-cut a Chronicle replants comes back over the years where it
     * would otherwise have stayed bare. The seed comes from foraging (acorns under oaks, nuts from cones, #257).
     */
    @Transactional
    public String[] plantTree(UUID chronicle, UUID location, Instant occurredAt) {
        String seed = null, species = null;
        if (hasAtLeast(chronicle, "acorn", 1)) { seed = "acorn"; species = "oak"; }
        else if (hasAtLeast(chronicle, "pine_nut", 1)) { seed = "pine_nut"; species = "pine"; }
        if (seed == null) return new String[]{"FAILED", "You have no seed to plant — gather acorns under an oak, or pine nuts from the cones, and come back."};
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        String affinity = jdbc.queryForObject("SELECT biome_affinity FROM flora_definition WHERE flora_key=?", String.class, species);
        if (biome == null || affinity == null || !java.util.Arrays.asList(affinity.split(",")).contains(biome))
            return new String[]{"FAILED", "This ground will not take a " + species + " — it does not grow in country like this."};
        if (!consumeOne(chronicle, seed, occurredAt)) return new String[]{"FAILED", "The " + seed + " is no longer in reach to plant."};
        Timestamp ts = Timestamp.from(occurredAt);
        int updated = jdbc.update("UPDATE chunk_flora SET quantity = LEAST(GREATEST(capacity, 3), quantity + 1), capacity = GREATEST(capacity, 3), last_harvested_at = ?, established_at = ? WHERE chunk_id=? AND flora_key=?", ts, ts, location, species);
        if (updated == 0)
            jdbc.update("INSERT INTO chunk_flora (chunk_id, flora_key, quantity, last_harvested_at, capacity, established_at) VALUES (?,?,1,?,3,?)", location, species, ts, ts);
        return new String[]{"SUCCEEDED", "You press the " + seed + " into the turned earth and firm the soil over it — a sapling that, given years and left to stand, will grow into a " + species + " where none was."};
    }

    /**
     * Every made thing that breaks ground, best first (#905). Three acts dig: tillage, a latrine pit and clay from a
     * bank. Each kept its own list of digging tools, and the latrine's and the clay bank's had never heard of the
     * fire-hardened digging stick. So a Chronicle could harden one, be told it would bite earth, and then be refused
     * a latrine for having only bare hands. This is the one list all three read.
     */
    public static final java.util.List<String> DIGGING_TOOLS =
        java.util.List.of("wooden_shovel", "fire_hardened_digging_stick", "digging_stick");

    /** The best digging tool the Chronicle can reach, or null when it has only its hands (#905). */
    @Transactional(readOnly = true)
    public String diggingTool(UUID chronicle) {
        for (String key : DIGGING_TOOLS) if (hasAtLeast(chronicle, key, 1)) return key;
        return null;
    }

    /** How many of an item the Chronicle can reach where it stands: carried, on the ground, in a store here. */
    @Transactional(readOnly = true)
    public int howManyInReach(UUID chronicle, String itemKey) {
        return reachCount(chronicle, chronicleLocation(chronicle), itemKey);
    }

    /**
     * ONE LINE OF A BILL FOR HAND-BUILT WORK (#1152): {@code count} of any ONE of {@code anyOf}, all of a kind,
     * or, when {@code tool} is set, a tool of that class (CUTTING, STRIKING, AXE, DIG).
     *
     * <p>Traps and the camp structures keep their bills in Java rather than in material_process. The builders
     * spend against them; this is how the same bill is SAID, so that asking what a snare needs is answered
     * from what setting one actually checks.
     */
    public record Need(int count, java.util.List<String> anyOf, String tool) {
        public static Need of(int count, String... anyOf) { return new Need(count, java.util.List.of(anyOf), null); }
        public static Need tool(String toolClass) { return new Need(1, java.util.List.of(), toolClass); }
    }

    private boolean hasTheTool(UUID chronicle, String toolClass) {
        return "DIG".equals(toolClass) ? diggingTool(chronicle) != null : hasToolOfClass(chronicle, toolClass);
    }

    /** Whether one need is met from what is in reach. */
    @Transactional(readOnly = true)
    public boolean meets(UUID chronicle, Need need) {
        if (need.tool() != null) return hasTheTool(chronicle, need.tool());
        for (String key : need.anyOf()) if (hasAtLeast(chronicle, key, need.count())) return true;
        return false;
    }

    private static final String[] SMALL_NUMBERS =
        {"no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve"};
    static String counted(int n) { return n >= 0 && n < SMALL_NUMBERS.length ? SMALL_NUMBERS[n] : Integer.toString(n); }

    private static String aToolOfTheClassSaid(String toolClass) {
        return switch (toolClass) {
            case "CUTTING" -> "a blade";
            case "STRIKING" -> "something to strike with";
            case "AXE" -> "an axe";
            case "DIG" -> "a tool to dig with";
            default -> "the right tool";
        };
    }

    /** A catalogue name in lower case, so the bill says "dry grass bundle" and never "dry_grass_bundle". */
    private String spokenName(String key) {
        try {
            String name = jdbc.query("SELECT display_name FROM item_definition WHERE item_key=?",
                rs -> rs.next() ? rs.getString(1) : null, key);
            if (name != null) return name.toLowerCase(java.util.Locale.ROOT);
        } catch (RuntimeException ignored) { }
        return key.replace('_', ' ');
    }

    /** "two of reed bundle, thatch bundle or dry grass bundle", "a blade", "eight dry branch". */
    public String needSaid(Need need) {
        if (need.tool() != null) return aToolOfTheClassSaid(need.tool());
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String key : need.anyOf()) names.add(need.count() == 1 ? spokenName(key) : pluralOf(spokenName(key)));
        if (names.size() == 1) return (need.count() == 1 ? "one " : counted(need.count()) + " ") + names.get(0);
        return (need.count() == 1 ? "one " : counted(need.count()) + ", all of one kind, ") + "of " + joinOr(names);
    }

    /** What is in hand toward an unmet need: the best of its kinds, or nothing. */
    private String towardIt(UUID chronicle, Need need) {
        if (need.tool() != null) return "you have none";
        String best = null; int most = 0;
        for (String key : need.anyOf()) { int n = howManyInReach(chronicle, key); if (n > most) { most = n; best = key; } }
        return best == null ? "you have none" : "you have " + counted(most) + " " + (most == 1 ? spokenName(best) : pluralOf(spokenName(best)));
    }

    /**
     * WHAT A PIECE OF HAND-BUILT WORK TAKES, against what is in reach (#1152). {@code ways} are the bills it
     * can be made by, tried in the order its builder tries them; the one nearest to hand is the one reckoned.
     * Read-only. The answer to a question, so it SUCCEEDS whether or not the Chronicle can make the thing.
     */
    @Transactional(readOnly = true)
    public String[] sayTheBill(UUID chronicle, String name, java.util.List<java.util.List<Need>> ways, String also) {
        StringBuilder b = new StringBuilder(Character.toUpperCase(name.charAt(0)) + name.substring(1) + " takes ");
        java.util.List<String> said = new java.util.ArrayList<>();
        for (java.util.List<Need> way : ways) {
            java.util.List<String> parts = new java.util.ArrayList<>();
            for (Need n : way) parts.add(needSaid(n));
            said.add(joinAnd(parts));
        }
        b.append(said.size() == 1 ? said.get(0) : "either " + String.join("; or ", said)).append('.');
        if (also != null && !also.isBlank()) b.append(' ').append(also);

        java.util.List<Need> nearest = null; java.util.List<Need> missingFromNearest = null;
        for (java.util.List<Need> way : ways) {
            java.util.List<Need> missing = new java.util.ArrayList<>();
            for (Need n : way) if (!meets(chronicle, n)) missing.add(n);
            if (missingFromNearest == null || missing.size() < missingFromNearest.size()) { nearest = way; missingFromNearest = missing; }
        }
        if (missingFromNearest == null || missingFromNearest.isEmpty())
            return new String[]{"SUCCEEDED", b + " You have all of it to hand."};
        java.util.List<String> lack = new java.util.ArrayList<>();
        for (Need n : missingFromNearest) lack.add(needSaid(n) + " (" + towardIt(chronicle, n) + ")");
        b.append(" You are still short of ").append(joinAnd(lack)).append('.');
        return new String[]{"SUCCEEDED", b.toString()};
    }

    @Transactional(readOnly = true)
    public boolean hasAtLeast(UUID chronicle, String itemKey, int required) {
        return reachCount(chronicle, chronicleLocation(chronicle), itemKey) >= required;
    }

    /**
     * True when this action text resolves to a VERIFIED material process, without side
     * effects (no miss recorded — this is a question, not an attempt).
     *
     * <p>The intent classifier in {@code ChronicleActionService} matches on raw
     * substrings and so cannot tell "salt the fish" (preserve) from "catch a fish"
     * (angle), or "carve a spoon" (make) from "carve a blaze" (mark). This lets it
     * defer those ambiguous, noun-driven intents to the two-axis matcher, which agrees
     * on category, keyword and subject before it claims anything — the word boundaries
     * the substring classifier lacks. It is the same authority {@code runProcess} uses,
     * so a "yes" here means the very next fallback to PROCESS_MATERIAL will resolve.
     */
    @Transactional(readOnly = true)
    public boolean actionMatchesProcess(String actionText) {
        return matcher.match(actionText) != null;
    }

    /**
     * Whether the material process this action resolves to burns a fire — a smoky working (a smelt, a kiln firing, a
     * forge, a charcoal char). Used to lay a smoke footprint (#219) when such a process succeeds. Non-recording match,
     * so asking does not touch the play-path matcher's miss log.
     */
    @Transactional(readOnly = true)
    public boolean actionIsFireProcess(String actionText) {
        String key = matcher.match(actionText);
        if (key == null) return false;
        return Boolean.TRUE.equals(jdbc.query(
            "SELECT requires_fire FROM material_process WHERE process_key=? AND review_state='VERIFIED'",
            rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, key));
    }

    /**
     * Whether the text reads as physical work on materials or the world (#68) — its verb classifies to a
     * material category — even when no process matches it yet. Lets an unresolved gather/prep/craft verb fail
     * with a grounded "you work the material but find no way" rather than the generic gibberish line.
     */
    @Transactional(readOnly = true)
    public boolean isMaterialWork(String actionText) {
        String c = matcher.activityCategory(actionText);
        return c != null && (c.equals("PROCESS") || c.equals("ACQUIRE") || c.equals("CRAFT") || c.equals("CONSTRUCT") || c.equals("MAINTAIN"));
    }

    /**
     * Why not one more of an item can be carried, in the player's words, or {@code null} when it fits (#896).
     *
     * <p>Every gather asks {@link #capacityHeadroomUnits} before it looks at the ground, and a full load came back as
     * the same zero as an empty wood. A player at 26.5 of 27.0 L of bulk, with ample weight to spare, was told they
     * "search the leaf litter for dry wood, then leave with empty hands" — a sentence about the ground, when the
     * ground was never searched. This names which limit it was (bulk, weight, or the one thing being too heavy to
     * lift at all), because only then does the player know that setting something down is the fix.
     */
    @Transactional(readOnly = true)
    public String noRoomToCarry(UUID chronicle, String itemKey, String what) {
        LoadState s = loadState(chronicle);
        int[] dims = jdbc.query("SELECT unit_mass_grams,unit_volume_ml FROM item_definition WHERE item_key=?", rs -> rs.next() ? new int[]{rs.getInt(1), rs.getInt(2)} : new int[]{0, 0}, itemKey);
        int unitMass = dims[0], unitVol = dims[1];
        if (unitMass > 0 && unitMass > s.maximumSingleLiftGrams())
            return "You cannot take up the " + what + " at all — a single piece is more than you can lift.";
        boolean massFull = unitMass > 0 && s.sustainedMassCapacityGrams() - s.massGrams() < unitMass;
        boolean bulkFull = unitVol > 0 && s.directBulkCapacityMl() - s.bulkMl() < unitVol;
        if (!massFull && !bulkFull) return null;
        String limit = massFull && bulkFull ? "at its limit in both bulk and weight"
                     : bulkFull ? "at its bulk already, though not its weight" : "as heavy as you can bear, though there is space in it";
        return "You leave the " + what + " where it lies: your load is " + limit
             + ", and there is no room about you for even one more. Set something down and there will be.";
    }

    /** Whether the chronicle could carry one more of an item without breaking capacity. */
    @Transactional(readOnly = true)
    public boolean hasCarryRoomFor(UUID chronicle, String itemKey) {
        return capacityHeadroomUnits(chronicle, itemKey) > 0;
    }

    /**
     * Run a material process from the declarative table (V52): splitting planks,
     * dressing stone, twisting cordage, tanning hide, rendering pitch, firing a pot.
     *
     * <p>The whole chain is data. Nothing here knows what a plank is — it reads which
     * process the action names, checks that the inputs, tool class, fire and water it
     * declares are actually present, then consumes and produces. Adding a material
     * chain is a migration, not a code change, which is the point: every gap in that
     * table is a moment the simulation cannot resolve on its own and has to spend an
     * AI call instead.
     *
     * @return [outcome, narration]
     */
    @Transactional
    public String[] runProcess(UUID chronicle, UUID location, String actionText, Instant at) {
        // WORKING A STONE IS NOT MAKING A THING OF IT (#916, V512). Tried first, and safe to try first
        // because every phrase it answers to was measured against the live catalogue and found unclaimed:
        // the bare verbs belong to eighteen processes and these name the PROPERTY instead. A sentence that
        // does not name a stone AND one of those properties gets null back and falls straight through, so
        // nothing else in the catalogue can be reached any differently than before.
        String[] worked = shapeStone(chronicle, location, actionText, at);
        if (worked != null) return worked;
        // A process may run only when the text agrees with it on the kind of work, the
        // verb, and the material — see ProcessMatcher, which holds the rule and the
        // reasoning. Keyword alone was how "split the fish" reached split_planks, and
        // a wrong match does not throw: it quietly does the wrong thing to a
        // chronicle's inventory. The narration says nothing about why nothing matched;
        // the world simply does not yet know how to do it.
        // matchAndRecord, not match: this is the play path, so a miss here is a real
        // gap a player walked into and belongs in the backlog (V56).
        ProcessMatcher.Result resolved = matcher.resolveAndRecord(actionText, chronicle);
        String key = resolved.processKey();
        // Words that fit several pieces of work equally — "carve a bowl" is soapstone and wood alike — used to run
        // whichever key sorted first, so a Chronicle holding wood was told they had no soapstone (#38). What is in
        // reach settles it when only one of them can be worked; otherwise the Chronicle is asked, by name, and
        // nothing is spent.
        if (resolved.ambiguous()) {
            // The guard below runs on the TIE as well, and first. "wall the path" fit both daub a wattle panel and
            // lay a mortared course once each of them answered to "wall", and the Chronicle was asked which of two
            // walls they meant — while either one alone would have been refused as a sentence about a path. A
            // tie is only a question worth asking between pieces of work the words actually asked for.
            java.util.List<String> meant = resolved.tied().stream().filter(k -> !sentenceMeantSomethingElse(actionText, k)).toList();
            java.util.List<String> workable = meant.stream().filter(k -> inputsInReach(chronicle, location, k)).toList();
            if (meant.isEmpty()) key = resolved.tied().get(0);   // refused by the guard below, as one match would be
            else if (meant.size() == 1) key = meant.get(0);
            else if (workable.size() == 1) key = workable.get(0);
            else {
                matcher.recordAmbiguity(actionText, meant);
                return new String[]{"FAILED", whichOfThese(workable.isEmpty() ? meant : workable, workable.isEmpty())};
            }
        }
        // The words must have asked for WORK, not merely named a thing the world can make (#37).
        //
        // "wash the bowl" reached "carve a wooden bowl"; "break the ice on the trough" reached "carve a wooden
        // trough"; "shield the fire from the wind" reached "build a war shield". The matcher agrees on category,
        // keyword and subject — and none of those three is the VERB. 1,317 of the catalogue's 2,552 verified
        // keywords are bare nouns, so any sentence containing one of those nouns can reach the making of it,
        // whatever the sentence was doing to it. Measured: six of sixteen such sentences did.
        // Returned as the ordinary MISS, not as a process failure: ChronicleActionService reads this exact
        // opening to tell "a process ran and could not" from "no process was meant", and falls the action through
        // to the witness line for the second. Washing a bowl is not a failed carving; it is a thing the world does
        // not know how to do.
        if (key != null && sentenceMeantSomethingElse(actionText, key)) key = null;
        if (key != null) {
            String[] ran = executeProcess(chronicle, location, key, actionText, at);
            // AND WHAT WAS LEARNED BY RUNNING IT (#37/#99), carried back as a third element so the caller can
            // record it. chronicle_discovery has existed since the beginning and was written in exactly TWO
            // places — a woven basket and a stone fire pit — out of a hundred and forty intents and five
            // hundred processes. A keeper who had tanned a hide, fired pottery, knapped a blade and raised a
            // shelter had, by the world's own record, learned nothing: `what have I discovered` had nothing to
            // answer from, and the journey summary's discovery count was 0 for every playthrough.
            //
            // Appended rather than returned in place, because a dozen tests and two call sites read [0] and [1].
            return "SUCCEEDED".equals(ran[0]) && ran.length == 2
                 ? new String[]{ran[0], ran[1], "PROCESS:" + key}
                 : ran;
        }

        // A deterministic miss. The AI Procedure Interpreter may compose this from existing processes
        // (DR-0021), but that orchestration lives in ChronicleActionService where the AI seam is; here
        // the world simply does not yet know how, and says so.
        return new String[]{"FAILED", "You turn the material over in your hands, but no way to work it into what you meant comes to you here. Whatever that would take, it is not a thing your hands find on their own."};
    }

    /** The verbs that mean MAKING. A sentence carrying one of these is asking for work, whatever else it says. */
    private static final java.util.Set<String> MAKING_VERBS = java.util.Set.of(
        "make", "craft", "build", "carve", "knap", "weave", "sew", "shape", "cut", "split", "dry", "smoke",
        "salt", "boil", "grind", "render", "tan", "fire", "forge", "smelt", "cast", "haft", "lash", "twist",
        "braid", "press", "brew", "bake", "cook", "assemble", "work", "prepare", "dress", "scrape", "flesh",
        "char", "burn", "melt", "mix", "pour", "raise", "dig", "plait", "spin", "stitch", "roll", "fold",
        "temper", "quench", "polish", "sharpen", "hollow", "bore", "drill", "peel", "strip", "pound", "crush",
        "mill", "sift", "knead", "churn", "ferment", "steep", "infuse", "distil", "wind", "coil", "trim",
        "fit", "join", "pin", "bind", "rive", "whittle", "turn", "fashion", "construct", "put together");

    /**
     * Whether these words asked for something OTHER than making the thing they name (#37).
     *
     * <p>The matcher settles category, keyword and subject, and not one of those is the verb — so a bare-noun
     * keyword is reachable from any sentence containing the noun. "wash the bowl" reached <i>carve a wooden
     * bowl</i>; "break the ice on the trough" reached <i>carve a wooden trough</i>.
     *
     * <p>The test is deliberately conservative, and mostly asks the DATA rather than a list:
     * <ul>
     *   <li>a sentence with no leading verb at all is left alone, because that is how the plain family word
     *       reaches its family — "a poultice", "a bowl" — which is a thing this project worked to get;</li>
     *   <li>a sentence whose verb is a MAKING verb is left alone;</li>
     *   <li>a sentence whose verb appears in the matched process's OWN keywords is left alone, which is what
     *       keeps "break the flint" reaching the knapping that declares "break";</li>
     *   <li>only a sentence whose verb is none of those, against a keyword that carries no verb of its own, is
     *       refused — and it is refused honestly rather than answered with the wrong act.</li>
     * </ul>
     */
    private boolean sentenceMeantSomethingElse(String actionText, String processKey) {
        String said = actionText == null ? "" : actionText.toLowerCase(java.util.Locale.ROOT).trim();
        if (said.isEmpty()) return false;
        String verb = said.split("[^a-z]+")[0];
        if (verb.isEmpty() || MAKING_VERBS.contains(verb)) return false;
        // A sentence of one word is a NAME, not a verb phrase — "shield", "poultice", "bowl" — and reaching the
        // family from the bare family word is a thing this project worked to get. Several of those names are also
        // plain verbs, so without this they would be read as sentences about an object they never mention.
        if (said.split("[^a-z]+").length <= 1) return false;

        // What this process calls itself.
        java.util.List<String> keywords = jdbc.queryForList(
            "SELECT lower(keywords) FROM material_process WHERE process_key=?", String.class, processKey);
        String vocabulary = keywords.isEmpty() ? "" : keywords.get(0);
        boolean vocabularyKnowsTheVerb = (" " + vocabulary.replace(',', ' ') + " ").contains(" " + verb + " ");

        // What else the sentence is about. Articles, prepositions and pronouns say nothing about the subject, so
        // they are passed over; what is left is the thing the sentence names.
        java.util.List<String> aboutWords = new java.util.ArrayList<>();
        String[] words = said.split("[^a-z]+");
        for (int i = 1; i < words.length; i++)
            if (words[i].length() >= 3 && !SAYS_NOTHING_ABOUT_THE_SUBJECT.contains(words[i])) aboutWords.add(words[i]);
        boolean namesWhatTheProcessIsAbout = aboutWords.stream()
            .anyMatch(w -> com.devosphere.draugr.narration.Words.word(vocabulary, w));

        // The verb alone is not enough to make the sentence this process's. A process names itself with a bare
        // noun so that the plain family word reaches its family — "shield", "comb", "hoe", "roof", "wedge" — and
        // that bare noun was being read as a declaration of the VERB, so every one of them answered a sentence
        // about something else with a recipe for itself. The verb counts only when the sentence ALSO names
        // something this process is about, which is what keeps "break the stone" and "skin the fish".
        //
        // AND "WHAT THIS PROCESS IS ABOUT" IS WRITTEN IN TWO PLACES, NOT ONE (#37). The question above is asked
        // of the keywords alone, and a recipe's keywords are only half of what it says about itself: the other
        // half is its SUBJECT TERMS, which are derived in the migration from the recipe's own inputs and
        // outputs and are the catalogue's plainest statement of the material it works on.
        //
        //   taper the billet   ->  nothing at all
        //
        // `taper` is a keyword of shape_components and `billet` is a subject term of shape_components. Both
        // halves of that recipe claim the sentence. The guard refused it because it looked for "billet" among
        // the keywords, where it was never going to be — and so a Chronicle holding a billet, with a knife in
        // hand, was told the world had no idea what they meant. `trim the plank` worked, because `plank` also
        // sits in the keywords, which is what made it look like a phrasing problem rather than this.
        //
        // Asked of the subjects as well, and only on this arm. The arm below — a sentence whose verb this
        // process has never heard of — keeps asking the keywords alone, because there the whole point is that
        // the process has no claim on the sentence at all. So this can only ever turn a refusal into an answer,
        // and only where the recipe's own two halves already agree the sentence is theirs.
        if (vocabularyKnowsTheVerb
            && (namesWhatTheProcessIsAbout || namesASubjectOfThisProcess(processKey, aboutWords))) return false;

        // A sentence that opens with an ordinary verb this process has never heard of, against a thing the
        // process happens to name. That is a sentence about the object, not a request to make one (#739).
        if (isAPlainVerb(verb)) return true;

        // And a sentence that names nothing this process is about matched on the verb and nothing else, whatever
        // that verb was. "skin the fire" is not a fish; "tar the path" is not a timber. A sentence carrying no
        // subject at all — "ret it" — is left alone, because there is nothing in it to contradict the process.
        return !aboutWords.isEmpty() && !namesWhatTheProcessIsAbout;
    }

    /**
     * Whether the sentence names one of this process's own SUBJECT TERMS — the other half of what a recipe
     * says about itself, and the half {@code sentenceMeantSomethingElse} could not see (#37).
     *
     * <p>Asked of the data, not a list, and plural-tolerant in the same way the matcher's own subject gate is,
     * so the two cannot disagree about "billet" and "billets".
     */
    private boolean namesASubjectOfThisProcess(String processKey, java.util.List<String> aboutWords) {
        if (aboutWords.isEmpty()) return false;
        java.util.List<String> subjects = jdbc.queryForList(
            "SELECT lower(subject_term) FROM process_subject WHERE process_key=?", String.class, processKey);
        // Asked of the words the sentence is ABOUT rather than the whole sentence, so the verb the sentence
        // opens with cannot answer for itself; and of those words joined as well, because 285 of the subject
        // terms are phrases ("green hide", "clay bead") and a word-at-a-time reading could never meet one.
        String joined = com.devosphere.draugr.routing.ActivityClassifier.normalise(String.join(" ", aboutWords));
        for (String s : subjects) {
            if (com.devosphere.draugr.routing.ActivityClassifier.containsSubject(joined, s)) return true;
            for (String w : aboutWords)
                if (com.devosphere.draugr.routing.ActivityClassifier.containsSubject(" " + w + " ", s)) return true;
        }
        return false;
    }

    /** Words that are in every sentence and tell you nothing about what it is about. */
    private static final java.util.Set<String> SAYS_NOTHING_ABOUT_THE_SUBJECT = java.util.Set.of(
        "the", "and", "with", "for", "from", "into", "onto", "upon", "that", "this", "these", "those", "some",
        "any", "all", "out", "off", "down", "over", "under", "your", "mine", "them", "there", "here", "then",
        "more", "most", "less", "than", "what", "when", "where", "now", "again", "just", "one", "two", "bit",
        "little", "much", "very", "really", "properly", "carefully", "well", "good", "ready", "about", "around",
        "back", "away", "together", "enough", "few", "can", "will", "should", "would", "could", "have",
        "has", "had", "get", "got", "let", "its", "his", "her", "their", "our", "ours", "yours", "theirs");

    /** Whether a word is a verb a person would use for an ordinary act — as against a noun or an article. Kept
     *  short deliberately: a word that is not clearly a verb leaves the sentence alone. */
    private static boolean isAPlainVerb(String word) {
        return java.util.Set.of("wash", "clean", "rinse", "break", "smash", "shield", "protect", "cover",
            "clear", "carry", "bring", "hang", "move", "shift", "empty", "fill", "open", "close", "throw",
            "put", "lift", "drop", "sit", "look", "smell", "listen", "count", "wear", "ride", "feed", "water",
            "check", "test", "find", "search", "follow", "read", "eat", "drink", "sleep", "rest", "walk",
            "climb", "swim", "wait", "watch", "guard", "hide", "bury", "mourn", "thank", "sing", "shout")
            .contains(word);
    }

    /**
     * Whether every input a process wants is within reach: each fixed input in quantity, and at least one member of each
     * either/or group — the same test executeProcess applies before it spends anything. Read only to settle a tie (#38).
     */
    private boolean inputsInReach(UUID chronicle, UUID location, String processKey) {
        for (java.util.Map<String,Object> in : jdbc.queryForList(
                "SELECT item_key, quantity FROM material_process_input WHERE process_key=?", processKey))
            if (!hasAtLeastHere(chronicle, location, (String) in.get("item_key"), ((Number) in.get("quantity")).intValue())) return false;
        for (String g : jdbc.queryForList(
                "SELECT DISTINCT group_name FROM material_process_input_group WHERE process_key=?", String.class, processKey)) {
            boolean any = false;
            for (java.util.Map<String,Object> o : jdbc.queryForList(
                    "SELECT item_key, quantity FROM material_process_input_group WHERE process_key=? AND group_name=?", processKey, g))
                if (hasAtLeastHere(chronicle, location, (String) o.get("item_key"), ((Number) o.get("quantity")).intValue())) { any = true; break; }
            if (!any) return false;
        }
        return true;
    }

    /** The question put to a Chronicle whose words named more than one piece of work (#38). */
    private String whichOfThese(java.util.List<String> processKeys, boolean noneInReach) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String k : processKeys)
            names.add(jdbc.queryForObject("SELECT lower(display_name) FROM material_process WHERE process_key=?", String.class, k));
        String choices = names.size() == 2 ? names.get(0) + ", or " + names.get(1)
            : String.join(", ", names.subList(0, names.size() - 1)) + ", or " + names.get(names.size() - 1);
        return noneInReach
            ? "Those words fit more than one piece of work — " + choices + " — and you have the makings of none of them within reach. Say which you mean."
            : "Those words fit more than one piece of work you could do here — " + choices + ". Say which you mean, and your hands will know where to begin.";
    }

    /** True if a verified process by this key exists (canonical). Used to validate an AI-composed plan. */
    @Transactional(readOnly = true)
    public boolean processExists(String processKey) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM material_process WHERE process_key=? AND review_state='VERIFIED')", Boolean.class, processKey));
    }

    /** The distinct item keys the chronicle can reach — carried, in carried containers, or on the ground here. */
    @Transactional(readOnly = true)
    public java.util.List<String> reachableItemKeys(UUID chronicle, UUID location) {
        return jdbc.query(REACHABLE_CTE +
            "SELECT DISTINCT i.item_key FROM reachable r JOIN item_instance i ON i.object_id=r.id ORDER BY i.item_key",
            (rs, row) -> rs.getString(1), chronicle, location);
    }

    /**
     * The reachable pool as quantified "item_key x&lt;count&gt;" lines — the inventory the AI reasons over, so
     * it can weigh "5 branches is enough" rather than only "branches present" (F2). Same reachability model as
     * everything else (carried + on-site storage + racked tools), grouped with counts.
     */
    @Transactional(readOnly = true)
    public java.util.List<String> reachableInventory(UUID chronicle, UUID location) {
        return jdbc.query(REACHABLE_CTE +
            "SELECT i.item_key, COUNT(*) FROM reachable r JOIN item_instance i ON i.object_id=r.id GROUP BY i.item_key ORDER BY i.item_key",
            (rs, row) -> rs.getString(1) + " x" + rs.getInt(2), chronicle, location);
    }

    /**
     * If a needed item is not here but sits at a place the chronicle has NAMED in another chunk, the name of
     * that place — so a reject becomes a decision ("what there is of it sits at your Wood Store") rather than a
     * blank wall (DR-0022 reachability principle). Null when there is no such known store. Scoped to the
     * chronicle's own named settlements, never the whole world.
     */
    /**
     * Where a thing of yours is, asked directly (#37).
     *
     * <p><b>The world already knew this and would only say it by accident.</b> A process refusal has told
     * players "what there is of it sits at your Wood Store" for some time, built on {@link #knownLocationOf} —
     * so the knowledge was there, reachable from exactly one place, and the direct question reached nothing:
     *
     * <pre>
     *   where is my knife       -&gt; nothing at all
     *   where did I put the axe -&gt; nothing at all
     * </pre>
     *
     * <p>This answers it properly, and more fully than the refusal could: in hand, inside a container that is
     * itself named, here on the ground, at a place you have named, or on ground you have not named — in which
     * case it is placed by bearing and distance from where you stand, the same way a trap line is. A thing you
     * have never had is said to be a thing you have never had, rather than being silently absent.
     *
     * <p>Returns null when the sentence names no catalogue item at all, so the caller can fall through rather
     * than inventing an answer about nothing.
     */
    /**
     * The catalogue item a sentence names, longest name first, or null. One resolver read by both the question
     * and the rule that decides whether to ask it, so the classifier can never route a sentence the answer
     * cannot speak to.
     *
     * <p>Longest first so "where is my stone knife" is not answered about every knife in the world — the same
     * rule the process matcher settles ties by, for the same reason.
     */
    @Transactional(readOnly = true)
    public String[] itemNamedIn(String actionText) {
        if (actionText == null || actionText.isBlank()) return null;
        String v = " " + actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        java.util.List<java.util.Map<String,Object>> all = jdbc.queryForList(
                "SELECT item_key, display_name FROM item_definition ORDER BY length(display_name) DESC");
        for (java.util.Map<String,Object> row : all) {
            String k = (String) row.get("item_key");
            String name = ((String) row.get("display_name")).toLowerCase(java.util.Locale.ROOT);
            if (v.contains(" " + name + " ") || v.contains(" " + k.replace('_', ' ') + " ")) return new String[]{k, name};
        }
        // THE HEAD NOUN, as a second pass and never a first. The catalogue calls it an "Everyday shirt", so
        // "where is my shirt" matched neither the name nor the key — the same omission that made paired gear
        // unnameable, one table over. Second pass because the full name must always win: somebody asking after
        // a stone knife is answered about the stone knife and not about the first knife in the catalogue.
        for (java.util.Map<String,Object> row : all) {
            String k = (String) row.get("item_key");
            String name = ((String) row.get("display_name")).toLowerCase(java.util.Locale.ROOT);
            String head = name;
            if (head.endsWith(" (left)") || head.endsWith(" (right)")) head = head.substring(0, head.lastIndexOf(" ("));
            int cut = head.lastIndexOf(' ');
            if (cut <= 0) continue;
            head = head.substring(cut + 1);
            // THE KEY IS LEFT NULL AND THE ASKER'S OWN WORD RETURNED. The first cut returned the longest
            // catalogue match, and told a Chronicle wearing an everyday shirt "you have no FIBRE WRAP SHIRT
            // anywhere" — a confident falsehood about a shirt on their back, and about a garment they had not
            // mentioned. Which particular knife or shirt is meant can only be settled by what the Chronicle
            // actually has; the caller settles it and keeps the word that was used.
            if (v.contains(" " + head + " ")) return new String[]{null, head};
            // And in the number the asker used. "where are my shoes" was answered "You have your SHOE on you"
            // about a pair, which reads as a loss rather than an answer.
            if (v.contains(" " + head + "s ")) return new String[]{null, head + "s"};
        }
        return null;
    }

    /** The asker's word without its plural, for looking the catalogue up by a name it only holds in the singular. */
    private static String singular(String word) {
        return word.endsWith("s") && word.length() > 3 ? word.substring(0, word.length() - 1) : word;
    }

    @Transactional(readOnly = true)
    public String whereDidIPutIt(UUID chronicle, UUID location, String actionText) {
        String[] named = itemNamedIn(actionText);
        if (named == null) return null;
        String key = named[0], spoken = named[1];

        // A FAMILY WORD IS SETTLED BY WHAT YOU HAVE. "where is my shirt" names no particular shirt, and the
        // catalogue holds several — so the one meant is the one that exists somewhere for this Chronicle, in
        // hand first, then on this ground, then anywhere at all. Only if none of them exists is the question
        // answered in the negative, and then in the asker's own word rather than some garment they never named.
        if (key == null) {
            key = jdbc.query(
                "SELECT i.item_key FROM item_instance i JOIN world_object w ON w.id=i.object_id "
                + "JOIN item_definition d ON d.item_key=i.item_key "
                + "WHERE w.lifecycle_state='ACTIVE' AND (w.current_owner_id=? OR w.current_location_id IS NOT NULL) "
                + "  AND (lower(d.display_name) = ? OR lower(d.display_name) LIKE ? OR lower(d.display_name) LIKE ?) "
                + "ORDER BY (w.current_owner_id=?) DESC, (w.current_location_id=?) DESC LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null,
                // The asker's number is kept for the ANSWER and dropped for the LOOKUP: the catalogue names a
                // shoe, never shoes, so searching on "shoes" would match nothing and a worn pair would be
                // reported missing — a wrong answer produced by being polite about grammar.
                chronicle, singular(spoken), "% " + singular(spoken), "% " + singular(spoken) + " (%", chronicle, location);
            if (key == null)
                return "You have no " + spoken + " anywhere — none in hand, none set down, and none you have made.";
        }

        // In hand, or inside something you are carrying — and if inside, say what it is inside, because "in your
        // pack" and "in the basket in your pack" are different answers to a person looking for it.
        String container = jdbc.query(
            "SELECT cd.display_name FROM item_instance i JOIN world_object w ON w.id=i.object_id "
            + "JOIN item_containment ic ON ic.item_id=w.id JOIN world_object cw ON cw.id=ic.container_id "
            + "JOIN item_instance ci ON ci.object_id=cw.id JOIN item_definition cd ON cd.item_key=ci.item_key "
            + "WHERE i.item_key=? AND w.lifecycle_state='ACTIVE' AND cw.current_owner_id=? LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, key, chronicle);
        if (container != null) return "Your " + spoken + " is in your " + container.toLowerCase(java.util.Locale.ROOT) + ".";

        Integer carried = jdbc.queryForObject(
            "SELECT count(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id "
            + "WHERE i.item_key=? AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, key, chronicle);
        if (carried != null && carried > 0)
            return carried == 1 ? "You have your " + spoken + " on you." : "You are carrying " + carried + " of them.";

        Integer here = jdbc.queryForObject(
            "SELECT count(*) FROM item_instance i JOIN world_object w ON w.id=i.object_id "
            + "WHERE i.item_key=? AND w.current_location_id=? AND w.lifecycle_state='ACTIVE'", Integer.class, key, location);
        if (here != null && here > 0) return "Your " + spoken + " is here, on the ground at your feet.";

        // Somewhere else in the world. A place you have named is named; ground you have not named is placed by
        // bearing and distance, which is the only honest way to say where a thing is on open country.
        String elsewhere = jdbc.query(
            "SELECT nl.name, c.grid_x - here.grid_x AS dx, c.grid_y - here.grid_y AS dy "
            + "FROM item_instance i JOIN world_object w ON w.id=i.object_id "
            + "JOIN world_chunk c ON c.id=w.current_location_id "
            + "CROSS JOIN (SELECT grid_x, grid_y FROM world_chunk WHERE id=?) here "
            + "LEFT JOIN chronicle_named_location nl ON nl.chunk_id=c.id AND nl.chronicle_id=? "
            + "WHERE i.item_key=? AND w.lifecycle_state='ACTIVE' LIMIT 1",
            rs -> {
                if (!rs.next()) return null;
                String placeName = rs.getString(1);
                if (placeName != null) return "Your " + spoken + " is at " + placeName + ".";
                int dx = rs.getInt(2), dy = rs.getInt(3);
                String bearing = com.devosphere.draugr.world.Compass.of(dx, dy);
                int steps = Math.max(Math.abs(dx), Math.abs(dy));
                return bearing == null
                    ? "Your " + spoken + " is somewhere on this ground."
                    : "Your " + spoken + " lies " + steps + (steps == 1 ? " chunk " : " chunks ") + bearing + " of here.";
            }, location, chronicle, key);
        if (elsewhere != null) return elsewhere;

        return "You have no " + spoken + " anywhere — none in hand, none set down, and none you have made.";
    }

    private String knownLocationOf(UUID chronicle, String itemKey, UUID currentLocation) {
        return jdbc.query(
            "SELECT nl.name FROM chronicle_named_location nl " +
            "JOIN world_object w ON w.current_location_id=nl.chunk_id AND w.lifecycle_state='ACTIVE' " +
            "JOIN item_instance i ON i.object_id=w.id " +
            "WHERE nl.chronicle_id=? AND nl.chunk_id<>? AND i.item_key=? LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle, currentLocation, itemKey);
    }

    /**
     * Run one specific, already-chosen material process end to end — the executor shared by a direct
     * matcher hit and an AI-composed plan step. Every gate (tool, fire, water, inputs, mass via the
     * fixed yields) still applies, so a composed step that does not physically fit fails exactly as a
     * typed one would.
     */
    @Transactional
    public String[] executeProcess(UUID chronicle, UUID location, String key, String actionText, Instant at) {
        java.util.Map<String,Object> match = jdbc.queryForMap(
            "SELECT process_key, display_name, output_item_key, output_min, output_max, tool_class, " +
            "requires_fire, requires_water, requires_salt_water, narration, station_kind FROM material_process WHERE process_key=?", key);

        // A workstation (bench/loom) sited within reach EASES this operation — it never gates it (bare-handed
        // always works) and never decides its grade (skill + materials do). See V69: it gives efficiency (less
        // waste) plus a minor, bounded quality assist. Detected through the unified reachability model (Layer 1),
        // so a bench standing in an on-site workshop counts.
        String stationKind = (String) match.get("station_kind");
        // A workstation you BUILT counts as the bench it is — which is true for a rack, and is NOT yet true for
        // the tables, so the claim is corrected here rather than left standing.
        //
        // WEAVING_TABLE, WOODWORKING_TABLE, STONEWORKING_TABLE, SEWING_TABLE and KNOWLEDGE_STATION are rows in
        // construction_kind and nothing anywhere creates a construction_project with any of those kinds: they have
        // no assembly, and craftFurniture makes an ITEM standing at a location, not a build. So the three cases in
        // stationStructureFor below are, for now, a mapping to something that cannot exist.
        //
        // Nothing is broken by that, because the item path is the live one and it works: craftFurniture places the
        // bench on the ground, and REACHABLE_CTE counts what is on the ground where the Chronicle stands, so a
        // crafted bench eases the work exactly as it should. The mapping is kept rather than deleted because the
        // same method now has a genuinely live structure path (a smoke rack, a drying rack), and because making
        // the tables raisable is the honest fix if #77 wants them.
        //
        // That fix is not free, and the reason is worth recording: CRAFT_DESK matches (craft|make|build|construct|
        // assemble) beside (desk|table|workbench|bench), so any assembly keyword naming a table or a bench is
        // shadowed by a Java intent before the assembly matcher ever sees it — the #513 trap. A buildable
        // workshop needs vocabulary that does not collide, not just a migration.
        boolean atStation = stationKind != null
            && (hasAtLeast(chronicle, stationKind, 1) || builtStationAt(location, stationKind));

        // The tool this work turns on (#220): pick the soundest one in reach. A broken tool no longer counts — it
        // must be mended first — and the chosen tool wears a little with the work (applied on success, below).
        // Tool classes without a keyed toolset gate on nothing, exactly as before.
        String toolClass = (String) match.get("tool_class");
        java.util.Map<String,Object> toolUsed = null;
        if (toolClass != null && (toolClass.equals("CUTTING") || toolClass.equals("STRIKING") || toolClass.equals("AXE"))) {
            toolUsed = soundestToolOfClass(chronicle, location, toolClass);
            if (toolUsed == null)
                // Name the work and name the tool (#37). "an edge, a hammer, an axe, whatever it needs" is a
                // shrug, and the process is not vague about it — tool_class is right there in the row that was
                // just read. #706 fixed the same shrug on assembly stages; this is the material-process half.
                return new String[]{"FAILED", capitalise(((String) match.get("display_name")).toLowerCase(java.util.Locale.ROOT))
                    + " turns on " + toolPhrase(toolClass) + ", and there is none within reach. Bare hands only bruise the material."};
            if ("BROKEN".equals(toolUsed.get("cond")) || "DESTROYED".equals(toolUsed.get("cond")))
                return new String[]{"FAILED", "The tool this work turns on is past biting — its edge gone or its head loose. Mend it against a whetstone or with cordage before it will serve."};
        }
        if (Boolean.TRUE.equals(match.get("requires_fire")) && !heatToWorkWith(location, at)) {
            return new String[]{"FAILED", "This work needs heat, and none is within reach of it — no fire burning, and no stone still holding yesterday's. Cold, the material will not give."};
        }
        if (Boolean.TRUE.equals(match.get("requires_salt_water")) && !saltWaterToWorkWith(location)) {
            return new String[]{"FAILED", "This work turns on salt water, and there is none within reach of it. Fresh water will not do — what it takes from the sea is not in a spring."};
        }
        if (Boolean.TRUE.equals(match.get("requires_water")) && !waterToWorkWith(location)) {
            return new String[]{"FAILED", "This work needs water, and there is none at hand to work it with. Dry, the process cannot even begin."};
        }

        // Fixed inputs, then each either/or group.
        // Inputs may be carried OR lying on the ground at the chronicle's location, so a
        // felled log is worked where it fell rather than needing to be shouldered whole (#17).
        java.util.List<java.util.Map<String,Object>> fixed = jdbc.queryForList(
            "SELECT item_key, quantity FROM material_process_input WHERE process_key=?", key);
        for (java.util.Map<String,Object> in : fixed)
            if (!hasAtLeastHere(chronicle, location, (String) in.get("item_key"), ((Number) in.get("quantity")).intValue())) {
                // THE CATALOGUE'S WORD FOR IT, NOT THE KEY (#1012). This prettified the item_key into prose, and
                // the either/or groups forty lines below have asked namedInTheCatalogue since #894 — one question
                // with two readers, and only one of them was ever fixed.
                //
                // A runtime-authored item is what made it visible. The Architect scopes a new item per Chronicle
                // by suffixing its key (RuntimeAuthoringService.insertScopedProcess: "_c" + the first eight hex
                // digits of the chronicle id), so `bark_strips_ce830be15` became the sentence "You have not got
                // enough bark strips ce830be15 within reach." The display_name was correct the whole time.
                //
                // It was never only an AI problem: 167 of 752 catalogued items have a display_name that the
                // prettified key does not match, so a fifth of the catalogue was being named to the player by
                // its database key.
                String need = namedInTheCatalogue((String) in.get("item_key"));
                String where = knownLocationOf(chronicle, (String) in.get("item_key"), location);
                // Three situations, and there used to be two sentences (#37). A Chronicle holding two bundles of
                // fibre for a three-bundle job was told "it lies wherever you last set it down, and you have not
                // brought it" — about fibre that was in their hands. Short is not the same as absent, and telling
                // a player to go and fetch what they are already carrying is worse than saying nothing.
                int have = reachCount(chronicle, location, (String) in.get("item_key"));
                int wants = ((Number) in.get("quantity")).intValue();
                return new String[]{"FAILED", have > 0
                    ? "You lay out what you have — " + have + " " + need + " — and it is not enough: this takes " + wants + "."
                    : where != null
                    ? "You have not got enough " + need + " within reach. What there is of it sits at " + where + ", not here."
                    // AND NONE AT ALL IS NONE AT ALL (#1158). This said "it lies wherever you last set it down" to a
                    // Chronicle who had never had one: Chronicle 60 was carrying the pot it had just shaped, under a key the
                    // firing did not take, and was sent to look for an unfired vessel it had never set anywhere.
                    : "You have not got any " + need + ": it is not here, and you know of none set down anywhere else."};
            }

        // ENOUGH STONE IS NOT THE SAME AS A STONE THAT WILL DO (#916). The count above is blind to what a
        // stone IS: V504 records every stone's mass, shape, edge and surface, and until now all eighteen
        // processes that spend a field stone ignored every one of those columns. A rounded river cobble with
        // no edge on it made a precision tool stone; a 400 g pebble was hollowed into a bowl.
        //
        // Asked here, BEFORE anything is spent, so the answer is "go and find a bigger one" rather than a
        // ruined stone. The verdict comes from stone_suits -- the same function consumeFromReach orders by.
        String noFitStone = whyNoStoneSuits(chronicle, location, key);
        if (noFitStone != null) return new String[]{"FAILED", noFitStone};

        java.util.List<String> groups = jdbc.queryForList(
            "SELECT DISTINCT group_name FROM material_process_input_group WHERE process_key=?", String.class, key);
        java.util.Map<String,String> chosen = new java.util.LinkedHashMap<>();
        for (String g : groups) {
            String pick = null;
            java.util.List<java.util.Map<String,Object>> options = jdbc.queryForList(
                "SELECT item_key, quantity FROM material_process_input_group WHERE process_key=? AND group_name=? ORDER BY item_key", key, g);
            for (java.util.Map<String,Object> o : options)
                if (hasAtLeastHere(chronicle, location, (String) o.get("item_key"), ((Number) o.get("quantity")).intValue())) { pick = (String) o.get("item_key"); break; }
            if (pick == null) {
                // SAY WHICH GROUP WENT SHORT, AND WHAT WOULD ANSWER IT (#894). This said "Nothing within reach
                // is suitable to work from" — true of a recipe that wants greens AND clean water when the
                // greens are in hand and the water is not, and useless to the player, who had five bundles of
                // watercress and re-foraged more before working out it was the water. A fixed input has named
                // itself since #37; the either/or groups never did, so exactly the ingredients with a CHOICE
                // behind them were the ones the game would not name.
                java.util.List<String> wanted = new java.util.ArrayList<>();
                for (java.util.Map<String,Object> o : options) {
                    int q = ((Number) o.get("quantity")).intValue();
                    String named = namedInTheCatalogue((String) o.get("item_key"));
                    wanted.add(q > 1 ? q + " " + named : named);
                }
                String either = wanted.size() == 1 ? wanted.get(0)
                    : String.join(", ", wanted.subList(0, wanted.size() - 1)) + " or " + wanted.get(wanted.size() - 1);
                return new String[]{"FAILED", "This work wants " + either + ", and you have none of it within reach. "
                    + "The rest of what it takes you have."};
            }
            chosen.put(g, pick);
        }

        String outKey = (String) match.get("output_item_key");

        // Quality flows: the output is never better than the worst input or the care
        // of the attempt (M3b). Read the input grades before consuming them.
        java.util.List<String> inputKeys = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> in : fixed) inputKeys.add((String) in.get("item_key"));
        inputKeys.addAll(chosen.values());
        // Quality is majorly the craftsman: the attempt (skill/care) and the materials. A reachable workstation
        // lifts the attempt by ONE step (a stable held surface aids precision at the margin) — but worst() still
        // caps it against the materials, so the assist is minor and never rescues poor stock or poor work.
        QualityGrade attempt = QualityGrade.attempt(actionText);
        // A sewing kit — a bone awl to pierce the holes, a bone needle to draw the thread through — lifts the
        // stitching one step, the same minor, bounded assist a workstation gives, still capped against the
        // leather's own grade by worst(). Both were craftable but read by nothing until now (#257).
        boolean sewingKit = key.startsWith("sew_") && hasAtLeast(chronicle, "bone_needle", 1) && hasAtLeast(chronicle, "bone_awl", 1);
        // An antler pressure flaker presses fine flakes off the edge with a control a hammerstone's percussion
        // cannot match — it lifts the workmanship of a fine knap (arrowheads, a scraper, a burin) one step, the
        // same minor, bounded assist, still capped against the stone's own grade. Craftable but inert until now (#257).
        boolean flaker = (key.equals("knap_arrowheads") || key.equals("knap_scraper") || key.equals("knap_burin"))
            && hasAtLeast(chronicle, "antler_flaker", 1);
        // A bone comb cards and aligns the fibres before they are drawn out — combed wool spins to a finer, more
        // even thread, so it lifts a spin one grade (distinct from a drop spindle, which only speeds the yield).
        // Craftable but inert until now (#257); the finer yarn carries through to finer cloth by worst().
        boolean woolComb = key.equals("spin_wool_yarn") && hasAtLeast(chronicle, "bone_comb", 1);
        // A wooden spoon keeps a pot moving so it cooks evenly and nothing catches and scorches on the bottom —
        // it lifts a pot-cook one grade (stew, porridge, wilted greens, cooked mushrooms), the same bounded
        // assist, still capped against the ingredients by worst(). Terminal now that food grade scales
        // nourishment: a finer-cooked meal nourishes a little more (#271), so the spoon finally earns its keep (#257).
        boolean stirringSpoon = (key.equals("cook_root_stew") || key.equals("cook_porridge") || key.equals("cook_greens") || key.equals("cook_mushrooms"))
            && hasAtLeast(chronicle, "wooden_spoon", 1);
        // Seasoned wood holds true where green stock warps and checks as it dries, so joinery worked from seasoned
        // planks or timber comes out truer — it lifts the workmanship of a fit-and-assemble one grade, the same
        // minor, bounded assist, still capped against the stock's own grade by worst(). Closes the seasoned-wood
        // dead-read (#200/#203): the season processes made it, but nothing read it — a wood a Chronicle seasons
        // now earns better work from it. (Shares the single one-step lift, so it does not stack past the cap.)
        boolean seasonedStock = (key.equals("cut_mortise") || key.equals("cut_tenon") || key.equals("dovetail_corner")
                || key.equals("lap_joint_planks") || key.equals("scarf_joint") || key.equals("edge_join_boards")
                || key.equals("assemble_frame") || key.equals("turn_dowels") || key.equals("shape_components"))
            && (hasAtLeast(chronicle, "seasoned_plank", 1) || hasAtLeast(chronicle, "seasoned_timber", 1));
        // A copper chisel takes finer, more controlled parings than any stone or bone edge, and holds that edge
        // through the work — so a carve worked with one to hand comes out truer, lifting the workmanship one grade,
        // the same bounded assist (shared, capped by the stock's own grade). This is the first metal's terminal
        // payoff (#180/#184): the whole ore -> smelt -> forge chain finally earns better work than stone.
        boolean copperChisel = (key.equals("carve_wooden_bowl") || key.equals("carve_soapstone_bowl")
                || key.equals("carve_wooden_spoon") || key.equals("carve_water_ladle") || key.equals("carve_pegs"))
            && hasAtLeast(chronicle, "copper_chisel", 1);
        // A bronze knife holds a fine, edge-keeping blade that parts hide and fish far cleaner than a knapped flake
        // or a bone edge, so the close cutting work comes out truer — the same bounded, capped one-grade lift. The
        // era's everyday blade earning its keep beside the spear and axe (#180/#185).
        boolean bronzeKnife = (key.equals("skin_fish") || key.equals("fillet_fish") || key.equals("gut_fish")
                || key.equals("cut_lamellae") || key.equals("cut_boot_soles"))
            && hasAtLeast(chronicle, "bronze_knife", 1);
        // Finishing a cast sword is hammering AND grinding (#966): the hammer draws the edges, and an abrasive stone
        // takes off the file marks and sets the bevel true. The hammer is the gate (tool_class STRIKING); the stone
        // is the bounded one-grade lift, capped by the casting's own grade like every assist here. It is read here
        // rather than written as a keyword because "sharpen" and "grind ... blade" belong to mending (REPAIR_ITEM).
        // The iron blade is filed and ground true after the hammer, and a hardened steel blade is ground bright
        // before it is tempered (#967), so the same stone lifts those two finishes the same bounded grade.
        boolean abrasiveFinish = (key.equals("forge_sword_edges") || key.equals("forge_iron_sword_blade")
                || key.equals("harden_steel_sword_blade"))
            && (hasAtLeast(chronicle, "whetstone", 1) || hasAtLeast(chronicle, "stone_whetstone", 1)
                || hasAtLeast(chronicle, "sandstone_piece", 1));
        if (atStation || sewingKit || flaker || woolComb || stirringSpoon || seasonedStock || copperChisel || bronzeKnife || abrasiveFinish) attempt = attempt.up();
        QualityGrade grade = QualityGrade.worst(worstGradeAmong(chronicle, inputKeys), attempt);

        for (java.util.Map<String,Object> in : fixed)
            // Spent ON THIS WORK, so a work with a stone rule takes a stone that suits it (#916) rather
            // than whichever one sorted first -- the gate above passed on the strength of a fit stone being
            // in reach, and the spend must take that one or the two have disagreed.
            for (int i = 0; i < ((Number) in.get("quantity")).intValue(); i++) consumeOneHere(chronicle, location, (String) in.get("item_key"), at, key);
        for (java.util.Map.Entry<String,String> e : chosen.entrySet()) {
            Integer q = jdbc.queryForObject("SELECT quantity FROM material_process_input_group WHERE process_key=? AND group_name=? AND item_key=?", Integer.class, key, e.getKey(), e.getValue());
            for (int i = 0; i < (q == null ? 1 : q); i++) consumeOneHere(chronicle, location, e.getValue(), at, key);
        }

        // Yield: a workstation wastes less, so it biases the output toward the high end of the range (efficiency,
        // the station's real payoff) — the max of two rolls rather than one. Never changes the min guarantee.
        int lo = ((Number) match.get("output_min")).intValue(), hi = ((Number) match.get("output_max")).intValue();
        // A right tool in hand biases a yield toward its high end, the same way a workstation eases a bench
        // craft (#257). It never gates the work — bare hands still manage — only improves it, and only for the
        // processes it suits, so tools that were craftable-but-inert finally earn their keep.
        //
        // WHICH tool suits WHICH work, and what the better-of-two-rolls is worth, both live in WorkAssistance
        // now (#1051). They were five lines here, where nothing could reach them — so the rule was checked the
        // only way it could be, by doing it hundreds of times through the whole stack and comparing averages.
        // Five integration tests spent 907 seconds of every CI run on 660 database round-trips to measure one
        // expression. The expression is the same one; it is simply somewhere a test can ask it directly.
        boolean toolAssist = WorkAssistance.assists(key, item -> hasAtLeast(chronicle, item, 1));
        int made = WorkAssistance.yieldFrom(lo, hi, atStation || toolAssist, Math.random(), Math.random());
        String outName = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, outKey);
        String kind = keepKindFor(outKey);
        // Carried while there is room, then set on the ground in front — a process never fails for
        // want of carrying room (GitHub #19); the worked material lies where it was made.
        for (int i = 0; i < made; i++) {
            UUID madeId = UUID.randomUUID();
            createCraftedItem(chronicle, location, madeId, outKey, outName, at, "PROCESSED", grade);
            if (kind != null) registerPreserved(madeId, kind, at);
        }
        // Multi-output (V60): a process may yield several kinds in the same act, with
        // yield scaled by the grade of the work — a well-planned layout wastes less.
        double yieldFactor = switch (grade) { case DEFECTIVE -> 0.0; case POOR -> 0.34; case SOUND -> 0.67; case FINE -> 1.0; };
        for (java.util.Map<String,Object> o : jdbc.queryForList("SELECT item_key, qty_min, qty_max FROM material_process_output WHERE process_key=?", key)) {
            String ok = (String) o.get("item_key");
            int omin = ((Number) o.get("qty_min")).intValue(), omax = ((Number) o.get("qty_max")).intValue();
            int n = omin + (int) Math.round((omax - omin) * yieldFactor);
            if (n <= 0) continue;
            String on = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, ok);
            String okind = keepKindFor(ok);
            for (int i = 0; i < n; i++) { UUID mid = UUID.randomUUID(); createCraftedItem(chronicle, location, mid, ok, on, at, "PROCESSED", grade); if (okind != null) registerPreserved(mid, okind, at); }
        }
        // The tool wears with the work (#220), the same way the axe wears with felling: a use accrues and at
        // thresholds the edge/head steps down (SOUND->WORN at 8, ->BROKEN at 16), kept in history. A worn tool
        // still serves; a broken one is refused above until it is mended (which resets the wear).
        if (toolUsed != null) {
            UUID tid = (UUID) toolUsed.get("id");
            String tc = (String) toolUsed.get("cond");
            int tu = (int) toolUsed.get("uses") + 1;
            int[] tw = toolWearThresholds((String) toolUsed.get("key"));
            String nc = tu >= tw[1] ? "BROKEN" : tu >= tw[0] ? "WORN" : tc;
            jdbc.update("UPDATE item_instance SET use_count=?, condition_state=? WHERE object_id=?", tu, nc, tid);
            if (!nc.equals(tc))
                jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'TOOL_WORN',jsonb_build_object('from',?,'to',?))", tid, Timestamp.from(at), tc, nc);
        }
        return new String[]{"SUCCEEDED", (String) match.get("narration") + gearThatFitsNothingKept(chronicle, outKey)};
    }

    /**
     * A word at the one moment a keeper would want it (#106): they have just made a piece of draft gear that
     * will not go on any beast they keep.
     *
     * <p>V371 sized the gear to the body, and said nothing to anybody about it. {@code workDraftBeasts} runs in
     * the tick and has no narration — gear has always been silent — so a Chronicle whose only beasts are oxen
     * could make a collar harness, get no benefit from it for ever, and never be told why. Making it is the only
     * boundary where a person is stood over the thing with it in their hands, so this is where it is said.
     *
     * <p>It reports rather than refuses. The harness is real, it is theirs, and it will fit the horse they have
     * not tamed yet: a keeper may make gear ahead of the animal, and this is not the place to argue about it.
     * Silent for anything that is not draft gear, and for a keeper who keeps nothing at all — with no beasts,
     * there is nothing for it not to fit.
     */
    private String gearThatFitsNothingKept(UUID chronicle, String outKey) {
        if (outKey == null) return "";
        Integer ceiling = jdbc.query("SELECT body_size_rank(fits_up_to_size) FROM draft_gear WHERE item_key=?",
            rs -> rs.next() ? rs.getInt(1) : null, outKey);
        if (ceiling == null) return "";
        Integer biggest = jdbc.queryForObject(
            "SELECT COALESCE(MAX(body_size_rank(ws.size_tier)), 0) FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id=wb.population_id " +
            "JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
            "JOIN draft_species ds ON ds.species_key=wp.species_key " +
            "WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED'", Integer.class, chronicle);
        if (biggest == null || biggest == 0 || biggest <= ceiling) return "";
        return " You hold it up against the beasts you keep, and it is plainly too small for any of them — "
             + "made for something lighter-necked than anything standing here.";
    }

    /** Use-based wear thresholds {WORN-at, BROKEN-at} for a tool, scaled by its metal: harder metal holds its edge
     *  through far more work, so stone(8/16) &lt; copper(12/24) &lt; bronze(16/32) &lt; iron(24/48) &lt; steel(32/64).
     *  Keyed on the metal prefix so it covers every metal axe, knife, or other worn tool at once (#180 durability). */
    private static int[] toolWearThresholds(String key) {
        String k = key == null ? "" : key;
        if (k.startsWith("steel_"))  return new int[]{32, 64};
        if (k.startsWith("iron_"))   return new int[]{24, 48};
        if (k.startsWith("bronze_")) return new int[]{16, 32};
        if (k.startsWith("copper_")) return new int[]{12, 24};
        return new int[]{8, 16}; // knapped stone, bone, flint, and the bare-hand tools
    }

    /** A day of lying in standing water accrues a use of corrosion — a metal tool rusts noticeably over a wet fortnight. */
    private static final int RUST_HOURS_PER_USE = 12;

    /**
     * Corrode the iron and steel left on wet ground (#220 rust). Unlike use-wear (V139), this bites unmaintained metal
     * by exposure alone: an iron axe or a steel striker dropped in a bog or left out in the wet rusts as it lies there.
     * Only <b>unowned ground stock at a wet biome</b> corrodes — metal carried on the body is kept dry and maintained,
     * and bronze/copper/stone/bone do not rust. Elapsed hours since it was last accounted accrue use-count wear (a use
     * per {@link #RUST_HOURS_PER_USE} hours), and at the metal's thresholds the condition steps down the same
     * SOUND→WORN→BROKEN ladder work climbs; the step is kept as RUSTED evidence. Run in the world tick.
     */
    @Transactional
    public void weatherExposedMetal(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);
        java.util.List<java.util.Map<String,Object>> exposed = jdbc.queryForList(
            "SELECT i.object_id, i.item_key, i.use_count, i.condition_state, i.weathered_at " +
            "FROM item_instance i JOIN world_object w ON w.id=i.object_id JOIN world_chunk wc ON wc.id=w.current_location_id " +
            "WHERE w.lifecycle_state='ACTIVE' AND w.current_owner_id IS NULL AND wc.biome IN ('WETLAND','RIVER_BANK') " +
            "AND i.condition_state <> 'BROKEN' AND i.item_key <> 'iron_pyrite' " +
            "AND (i.item_key LIKE 'iron\\_%' OR i.item_key LIKE 'steel\\_%')");
        for (java.util.Map<String,Object> r : exposed) {
            java.util.UUID id = (java.util.UUID) r.get("object_id");
            java.sql.Timestamp weatheredAt = (java.sql.Timestamp) r.get("weathered_at");
            if (weatheredAt == null) { // first exposure: start the clock, corrode from here on
                jdbc.update("UPDATE item_instance SET weathered_at=? WHERE object_id=?", ts, id);
                continue;
            }
            long hours = java.time.Duration.between(weatheredAt.toInstant(), now).toHours();
            int add = (int) (hours / RUST_HOURS_PER_USE);
            if (add <= 0) continue;
            int newUses = ((Number) r.get("use_count")).intValue() + add;
            int[] wear = toolWearThresholds((String) r.get("item_key"));
            String cond = newUses >= wear[1] ? "BROKEN" : newUses >= wear[0] ? "WORN" : "SOUND";
            jdbc.update("UPDATE item_instance SET use_count=?, condition_state=?, weathered_at=? WHERE object_id=?", newUses, cond, ts, id);
            if (!cond.equals(r.get("condition_state")))
                jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'RUSTED',jsonb_build_object('condition',?))", id, ts, cond);
        }
    }

    /** A raw hide, pelt, or length of sinew left in the wet putrefies in a few days — the reason a fresh hide must be fleshed, dried, or salted before it is lost. */
    private static final int ROT_HOURS_TO_DESTROY = 96;

    /**
     * Rot the raw animal tissue left on wet ground (#220 rot). A fresh hide, pelt, or sinew is meat still: dropped in a
     * bog or left out in the wet, it putrefies and is lost. Only <b>unowned ground stock at a wet biome</b> rots —
     * carried stock is kept and worked, and a hide once salted (or tanned into leather goods) is preserved. Unlike
     * metal, which weakens by degrees, raw tissue rots away entirely: after {@link #ROT_HOURS_TO_DESTROY} hours of
     * exposure the item is destroyed (ROTTED), since a rotted material must actually be gone to matter — its condition
     * alone is not read. Shares the {@code weathered_at} exposure clock with corrosion. Run in the world tick.
     */
    /** Unfired clay is soft earth: hours of wet destroy it outright, faster than raw tissue rots. */
    private static final int SLAKE_HOURS_TO_DESTROY = 12;

    /**
     * Slake unfired greenware left out on wet ground (#59). A formed-but-unfired bowl or cup is still soft earth —
     * left in the wet it takes up water, slumps, and is lost; only the fire makes it permanent. Like
     * {@link #rotExposedOrganics}, only <b>unowned ground stock at a wet biome</b> slakes: greenware carried or set
     * under cover is kept dry, and a vessel once fired is stone and immune. Shares the {@code weathered_at} exposure
     * clock. Run in the world tick.
     */
    @Transactional
    public void slakeExposedGreenware(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);
        java.util.List<java.util.Map<String,Object>> exposed = jdbc.queryForList(
            "SELECT i.object_id, i.weathered_at FROM item_instance i JOIN world_object w ON w.id=i.object_id JOIN world_chunk wc ON wc.id=w.current_location_id " +
            "WHERE w.lifecycle_state='ACTIVE' AND w.current_owner_id IS NULL AND wc.biome IN ('WETLAND','RIVER_BANK') " +
            // Green ware is anything not yet fired, and the catalogue names it so. The two keys this replaces
            // missed unfired_vessel — which form_vessel makes and fire_vessel fires, wet clay by every test that
            // matters — so a bowl and a cup slumped in the rain while the same clay called a vessel did not.
            // clay_jar deliberately stays out: no process fires it, so treating it as green ware would leave it
            // slumping with no way to save it.
            "AND i.item_key LIKE 'unfired%'");
        for (java.util.Map<String,Object> r : exposed) {
            java.util.UUID id = (java.util.UUID) r.get("object_id");
            java.sql.Timestamp weatheredAt = (java.sql.Timestamp) r.get("weathered_at");
            if (weatheredAt == null) { // first exposure: start the clock, slake from here on
                jdbc.update("UPDATE item_instance SET weathered_at=? WHERE object_id=?", ts, id);
                continue;
            }
            if (java.time.Duration.between(weatheredAt.toInstant(), now).toHours() >= SLAKE_HOURS_TO_DESTROY) {
                jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=?, destroyed_location_id=current_location_id, destroyed_cause='SLAKED', current_location_id=NULL WHERE id=?", ts, id);
                jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'SLAKED','{}'::jsonb)", id, ts);
            }
        }
    }

    @Transactional
    public void rotExposedOrganics(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);
        java.util.List<java.util.Map<String,Object>> exposed = jdbc.queryForList(
            "SELECT i.object_id, i.weathered_at FROM item_instance i JOIN world_object w ON w.id=i.object_id JOIN world_chunk wc ON wc.id=w.current_location_id " +
            "WHERE w.lifecycle_state='ACTIVE' AND w.current_owner_id IS NULL AND wc.biome IN ('WETLAND','RIVER_BANK') " +
            "AND ((i.item_key LIKE '%hide' AND i.item_key <> 'salted_hide') OR i.item_key LIKE '%pelt' OR i.item_key = 'animal_sinew')");
        for (java.util.Map<java.lang.String,java.lang.Object> r : exposed) {
            java.util.UUID id = (java.util.UUID) r.get("object_id");
            java.sql.Timestamp weatheredAt = (java.sql.Timestamp) r.get("weathered_at");
            if (weatheredAt == null) { // first exposure: start the clock, rot from here on
                jdbc.update("UPDATE item_instance SET weathered_at=? WHERE object_id=?", ts, id);
                continue;
            }
            if (java.time.Duration.between(weatheredAt.toInstant(), now).toHours() >= ROT_HOURS_TO_DESTROY) {
                jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=?, destroyed_location_id=current_location_id, destroyed_cause='ROTTED', current_location_id=NULL WHERE id=?", ts, id);
                jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'ROTTED','{}'::jsonb)", id, ts);
            }
        }
    }

    /** How long sown grain takes to come up as a ripe stand — a season in the open ground. */
    private static final int CROP_MATURITY_DAYS = 30;
    /** One sown seed comes up as a stand worth several heads — the multiplication that makes cultivation worth the labour. */
    private static final int CROP_YIELD_HEADS = 4;
    /** A tilled seedbed yields a fuller stand — the reward for breaking the ground before sowing. */
    private static final int CROP_YIELD_HEADS_TILLED = 6;
    /** Below this the soil is worn and gives a thinner stand (#164). */
    private static final int FERTILITY_LOW_THRESHOLD = 60;
    /**
     * Heat enough to work by, here and now (#77) — a fire burning, or stone still holding one.
     *
     * <p>An earth oven is a pit lined with close-set stone, filled with fire until the rock is soaked through,
     * then raked out and covered. The stones hold that heat for hours and the food cooks in it with no flame at
     * all. That is the whole technology, it is how people have cooked in pits everywhere they have lived, and it
     * is the only reason to dig one rather than lay a fire on the ground.
     *
     * <p>Which structures do it, and for how long, is declared in {@code construction_kind.retained_heat_minutes}
     * rather than named here — the same move V289 made for what can hold a fire at all. A hearth with no retained
     * heat reads as zero and behaves exactly as it always has, so nothing that worked before changes.
     *
     * <p><b>Public since #37's fire reading,</b> which must report usable heat by exactly the definition the
     * processes accept it by. A reading that said the stone was still warm while a smelt refused for want of
     * heat would be the worse kind of wrong answer: one that contradicts the game rather than the world.
     */
    public boolean heatToWorkWith(UUID location, Instant at) {
        Boolean burning = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM fire_state fs JOIN world_object w ON w.id=fs.construction_id " +
            "WHERE w.current_location_id=? AND fs.active=true)", Boolean.class, location);
        if (Boolean.TRUE.equals(burning)) return true;
        // A fire that has gone out in something built to hold its heat still counts, until the stone gives it up.
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM fire_state fs " +
            "JOIN world_object w ON w.id=fs.construction_id " +
            "JOIN construction_project cp ON cp.object_id=fs.construction_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND fs.active=false AND ck.retained_heat_minutes > 0 " +
            // The cast is not decoration: without it Postgres cannot infer the parameter's type and reads the
            // whole expression as an interval — "operator does not exist: timestamp with time zone > interval".
            "  AND fs.last_updated_at > CAST(? AS timestamptz) - make_interval(mins => ck.retained_heat_minutes))",
            Boolean.class, location, java.sql.Timestamp.from(at)));
    }

    /** What one harvest takes from a field's fertility. */
    private static final int FERTILITY_COST_PER_HARVEST = 30;
    /** How much fertility a field wins back for each day left fallow. */
    private static final int FERTILITY_RECOVER_PER_DAY = 2;
    /**
     * What a floodplain wins back instead (#156). A floodplain is farmland that renews itself: the flood lays new
     * silt over it, which is why river valleys were cropped continuously for thousands of years while ground on
     * the terrace above had to be rested. It is the one piece of ground where working it hard is not a mistake.
     */
    private static final int FERTILITY_RECOVER_PER_DAY_ON_FLOODPLAIN = 5;

    /** A shell bed on this ground (#157) — dense enough to reseed itself, unlike a scatter over open shore. */
    /** Is the place this colony concentrates in standing on this ground (V339)? Matched as a fragment of the kind. */
    private boolean concentrationAt(UUID chunk, String siteKind) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? AND site_kind ILIKE ?)",
            Boolean.class, chunk, "%" + siteKind + "%"));
    }

    /** Ground the river renews — a floodplain site, which the world places on a river bank or a marsh margin. */
    private boolean floodplainAt(UUID chunk) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? AND site_kind ILIKE '%floodplain%')",
            Boolean.class, chunk));
    }

    /** A field's current fertility (#164), pristine ground reading full — the stored level plus what fallow time since
     *  it was last worked has restored (not persisted until the next harvest writes it). */
    private int fieldFertility(UUID chunk, Instant at) {
        java.util.Map<String,Object> soil = jdbc.query(
            "SELECT fertility, last_updated_at FROM field_soil WHERE chunk_id=?",
            rs -> rs.next() ? java.util.Map.of("f", rs.getInt(1), "t", rs.getTimestamp(2).toInstant()) : null, chunk);
        if (soil == null) return 100; // never cropped — pristine
        long fallowDays = Math.max(0, java.time.Duration.between((Instant) soil.get("t"), at).toDays());
        int perDay = floodplainAt(chunk) ? FERTILITY_RECOVER_PER_DAY_ON_FLOODPLAIN : FERTILITY_RECOVER_PER_DAY;
        // Dung and compost put back what a harvest took (#77, V332). A sound manure pit or compost bay on this ground
        // renews the field faster than resting it; the faster rate applies, since a flood already spreads what a heap
        // would. Read from construction_kind.fertilises_field, not named here.
        Integer dunged = jdbc.queryForObject(
            "SELECT COALESCE(MAX(ck.fertilises_field),0) FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE'",
            Integer.class, chunk);
        if (dunged != null && dunged > perDay) perDay = dunged;
        return Math.min(100, (int) soil.get("f") + (int) (fallowDays * perDay));
    }

    /** Draw a field's fertility down by a harvest (#164), from its fallow-recovered current level, and stamp the time. */
    private void depleteFertility(UUID chunk, Instant at) {
        int next = Math.max(0, fieldFertility(chunk, at) - FERTILITY_COST_PER_HARVEST);
        java.sql.Timestamp ts = java.sql.Timestamp.from(at);
        jdbc.update("INSERT INTO field_soil (chunk_id, fertility, last_updated_at) VALUES (?,?,?) " +
            "ON CONFLICT (chunk_id) DO UPDATE SET fertility=EXCLUDED.fertility, last_updated_at=EXCLUDED.last_updated_at", chunk, next, ts);
    }
    /**
     * Open, workable ground in wet country (#156) — a floodplain, or a marsh island standing dry above the water.
     *
     * <p>This is what the floodplain was missing. The flood-silt fertility rule above was written against ground no
     * Chronicle could ever sow: a floodplain sits on RIVER_BANK or WETLAND, which {@link #isArable} refused, and
     * {@link #clearLand} takes woodland only — so the ground that renews itself fastest was ground you could not
     * put a field on at all. The rule was real and unreachable, which is the same as absent.
     */
    private boolean dryWorkableGroundAt(UUID chunk) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? " +
            "AND (site_kind ILIKE '%floodplain%' OR site_kind ILIKE '%marsh island%'))", Boolean.class, chunk));
    }

    /** Ground a crop will take (#164/#165): open grassland by nature, forest ground a Chronicle has cleared, or the
     *  dry silt of a floodplain or marsh island. Rock, ocean, mountain, open bog, and standing forest are not arable
     *  until the trees are taken off them. */
    private boolean isArable(UUID location) {
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, location);
        if ("GRASSLAND".equals(biome)) return true;
        if (dryWorkableGroundAt(location)) return true;
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM cleared_ground WHERE chunk_id=?)", Boolean.class, location));
    }

    /**
     * Clear wooded ground into arable land (#165 land-clearing). Cultivation began only on open grassland; a Chronicle
     * standing in forest could not make a field. With an axe, the trees are felled, the brush cut back, and the roots
     * grubbed out until an open patch of arable earth lies where the forest stood — ground that tilling and sowing will
     * then take. Clearing is permanent: the field, once won, stays open. Wants wooded ground and an axe to take it off.
     */
    @Transactional
    public String[] clearLand(UUID chronicle, UUID location, Instant at) {
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, location);
        if (!"TEMPERATE_FOREST".equals(biome) && !"FOREST".equals(biome))
            return new String[]{"FAILED", "This ground bears no timber or brush to clear for a field — clearing is for turning wooded ground into arable land, and this is not woodland."};
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM cleared_ground WHERE chunk_id=?)", Boolean.class, location)))
            return new String[]{"FAILED", "This ground is already cleared — the trees are off it and it lies open, arable. There is nothing left to clear."};
        boolean axe = Boolean.TRUE.equals(jdbc.queryForObject(
            "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE'" +
            " UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id" +
            " JOIN world_object n ON n.id=ic.item_id WHERE n.lifecycle_state='ACTIVE')" +
            " SELECT EXISTS(SELECT 1 FROM reachable r JOIN item_instance i ON i.object_id=r.id" +
            // Same registry, same reason (#93): the felled-tree question is "have I an axe", and tool_profile is
            // where the catalogue answers it. Note a hand axe is deliberately not one: you can cut and scrape
            // with a knapped biface, but you cannot fell woodland with a stone held in the fist.
            " WHERE i.item_key IN (SELECT item_key FROM tool_profile WHERE tool_class='AXE')" +
            " AND i.condition_state <> 'BROKEN')", Boolean.class, chronicle));
        if (!axe)
            return new String[]{"FAILED", "Clearing wooded ground wants an axe to fell the trees and cut back the brush, and you have none sound to hand."};
        jdbc.update("INSERT INTO cleared_ground (chunk_id, cleared_at) VALUES (?,?) ON CONFLICT (chunk_id) DO NOTHING",
            location, java.sql.Timestamp.from(at));
        return new String[]{"SUCCEEDED", "You work the wooded ground clear — trees felled, brush cut and hauled off, the roots grubbed out — until an open patch of arable earth lies where the forest stood, ready to be broken for a seedbed."};
    }

    /** How long a tilled seedbed stays workable before the sod closes over again. */
    private static final int TILL_WINDOW_DAYS = 7;

    /**
     * Break and turn open ground into a seedbed (#165 land preparation). With a digging tool, a Chronicle loosens a
     * grassland patch so a sowing takes better root — tilled ground a later sowing draws on for a fuller stand. It
     * wants open, workable ground and a tool to break it; it holds for a few days before the sod closes over.
     */
    /**
     * Whether tillage will be refused before a stroke is struck (#1175): no workable ground here, or nothing to break it
     * with. Asked BEFORE the clock runs, from the same two readers tillGround asks, so a refusal costs a moment rather
     * than the hours that were asked for: Chronicle 1 lost two hours of a requested sleep to "breaking ground wants a
     * tool". Read-only.
     */
    public boolean tillageRefusedBeforeItBegins(UUID chronicle, UUID location) {
        return !isArable(location) || diggingTool(chronicle) == null;
    }

    @Transactional
    public String[] tillGround(UUID chronicle, UUID location, Instant at) {
        if (!isArable(location))
            return new String[]{"FAILED", "Tillage wants open, workable ground — a grassland clearing, wooded ground you have first cleared, or the dry silt of a floodplain — and this ground is not it."};
        if (diggingTool(chronicle) == null)
            return new String[]{"FAILED", "Breaking ground wants a tool — a digging stick or a shovel — and you have none to hand."};
        Integer growing = jdbc.queryForObject("SELECT COUNT(*) FROM crop_stand WHERE chunk_id=? AND harvested=false", Integer.class, location);
        if (growing != null && growing > 0)
            return new String[]{"FAILED", "A crop already stands on this ground; there is nothing to till until it is reaped."};
        jdbc.update("INSERT INTO tilled_ground (chunk_id, tilled_at) VALUES (?,?) ON CONFLICT (chunk_id) DO UPDATE SET tilled_at=EXCLUDED.tilled_at",
            location, java.sql.Timestamp.from(at));
        return new String[]{"SUCCEEDED", "You break and turn the open ground, loosening the sod into a seedbed ready to take the seed."};
    }
    /** How long a ripe stand yields in full before the heads begin to shatter and a late harvest saves less. */
    private static final int CROP_FULL_YIELD_DAYS = 14;

    /**
     * Sow seed grain into open ground (#162 agriculture — seed → soil → crop). The grain a Chronicle carries can be
     * worked into a grassland clearing as a crop, rather than eaten or ground: it comes up, over a season, as a stand
     * that yields far more than the seed put in. One stand per ground at a time; grain wants open workable ground, not
     * forest, mountain, or bog. This is the first step of farming — the wild-forage grain finally has somewhere to go
     * but the quern.
     */
    @Transactional
    public String[] sowCrop(UUID chronicle, UUID location, Instant at) {
        return sowCrop(chronicle, location, at, 0.0);
    }

    /**
     *  establishedShare how much fuller than an ordinary stand this sowing will come up, from the sower's
     *        FARMING (#1133, V535): seed set at an even depth and spacing, covered and firmed, establishes more of
     *        itself. Stored on the stand and read at the harvest, so it is the SOWER's hand that counts, read when
     *        the seed went in. 0 for a novice; bounded by the profile (at most 0.20 of the stand).
     */
    @Transactional
    public String[] sowCrop(UUID chronicle, UUID location, Instant at, double establishedShare) {
        if (!isArable(location))
            return new String[]{"FAILED", "Grain wants open, workable ground — a grassland clearing, wooded ground you have first cleared, or the dry silt of a floodplain — and this ground is not it."};
        Integer growing = jdbc.queryForObject("SELECT COUNT(*) FROM crop_stand WHERE chunk_id=? AND harvested=false", Integer.class, location);
        if (growing != null && growing > 0)
            return new String[]{"FAILED", "A crop is already coming up on this ground; there is no room to sow another until it is reaped."};
        if (!hasAtLeast(chronicle, "wild_grain", 1))
            return new String[]{"FAILED", "You have no seed grain to sow — a handful of grain must come to hand first."};
        // A seedbed tilled within the last few days gives a fuller stand; sowing consumes that prepared ground.
        boolean tilled = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM tilled_ground WHERE chunk_id=? AND tilled_at >= ?)",
            Boolean.class, location, java.sql.Timestamp.from(at.minus(java.time.Duration.ofDays(TILL_WINDOW_DAYS)))));
        consumeOne(chronicle, "wild_grain", at);
        jdbc.update("INSERT INTO crop_stand (id, chunk_id, crop_key, sown_at, maturity_days, harvested, tilled, established_share) VALUES (?,?,?,?,?,false,?,?)",
            UUID.randomUUID(), location, "wild_grain", java.sql.Timestamp.from(at), CROP_MATURITY_DAYS, tilled,
            Math.max(0.0, Math.min(0.40, establishedShare)));
        jdbc.update("DELETE FROM tilled_ground WHERE chunk_id=?", location);
        return new String[]{"SUCCEEDED", tilled
            ? "You work the seed grain into the tilled seedbed and cover it over — the broken ground will give it a fuller root, and a fuller stand come the season's turn."
            : "You work the seed grain into the unbroken ground and cover it over. It will come up, though thinner than from a tilled seedbed, by the season's turn."};
    }

    /**
     * Reap a ripe crop stand (#162 — harvest). A stand grown to maturity is cut and gathered as wild grain heads —
     * several for the one seed sown — which thresh to grain and grind to flour by the chain that already exists, so the
     * cultivated grain is functional end-to-end. A green stand is refused: reaping it early only wastes the crop.
     */
    /**
     * How the crop stands (#37/#164/#165/#166).
     *
     * <p><b>Seven things decide what a harvest gives, and a player could not learn one of them until the grain
     * was in.</b> {@link #harvestCrop} weighs all of these, every one of them simulated and every one of them
     * invisible:
     *
     * <ul>
     *   <li>a <b>tilled</b> seedbed gives a fuller base stand — six heads against four;</li>
     *   <li><b>worn soil</b> below {@link #FERTILITY_LOW_THRESHOLD} takes two off, won back only by fallow rest;</li>
     *   <li>a stand the animals <b>grazed</b> loses two, and a fence would have kept it whole;</li>
     *   <li><b>weeding</b> it even once adds one, for freeing the grain from what competes with it;</li>
     *   <li><b>dry ground never watered</b> loses two, and the penalty lifts for a stand that was watered;</li>
     *   <li><b>pollinators</b> add one or two, which is the whole reason to keep bees beside a plot;</li>
     *   <li>and left past its clean window the ripe heads <b>shatter</b> and halve the yield — which keeping the
     *       birds off buys time against, but does not buy back.</li>
     * </ul>
     *
     * <p>Every one of those is something the keeper can still act on while the crop stands. A model this careful
     * that says nothing until the reaping is the "world knew and would not say" defect at its most expensive:
     * the information arrives exactly one moment after it could have been used.
     *
     * <p>Read-only. It reports what the reaping will weigh, by the same thresholds the reaping weighs it by.
     */
    @Transactional(readOnly = true)
    public String[] cropStanding(UUID chronicle, UUID location, Instant at) {
        java.util.Map<String,Object> crop = jdbc.query(
            "SELECT crop_key, sown_at, maturity_days, tilled, grazed, (weeded_at IS NOT NULL) AS weeded, " +
            "       (watered_at IS NOT NULL) AS watered, birds_scared_at " +
            "FROM crop_stand WHERE chunk_id=? AND harvested=false ORDER BY sown_at LIMIT 1",
            rs -> {
                if (!rs.next()) return null;
                java.util.Map<String,Object> row = new java.util.HashMap<>();
                row.put("crop", rs.getString(1));
                row.put("sown", rs.getTimestamp(2).toInstant());
                row.put("days", rs.getInt(3));
                row.put("tilled", rs.getBoolean(4));
                row.put("grazed", rs.getBoolean(5));
                row.put("weeded", rs.getBoolean(6));
                row.put("watered", rs.getBoolean(7));
                row.put("scared", rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant());
                return row;
            }, location);

        int fertility = fieldFertility(location, at);
        // HOW THE GROUND MENDS ITSELF, which was as invisible as the rest. Fertility climbs with every fallow day,
        // faster on a floodplain where the flood lays down silt, and faster again where a manure pit or compost bay
        // stands — read from construction_kind.fertilises_field, so a keeper is told about the thing they built
        // rather than about a rule. "Let the ground rest" and "manure the ground" are answered by this.
        boolean dunged = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind AND ck.fertilises_field > 0 " +
            "WHERE w.current_location_id=? AND cp.state='COMPLETED' AND cp.integrity_percent>0 " +
            "  AND w.lifecycle_state='ACTIVE')", Boolean.class, location));
        boolean renewsItself = floodplainAt(location);
        String mends = dunged
            ? "A heap stands here putting back what the cropping takes, and the ground mends faster for it."
            : renewsItself
              ? "This is ground the flood silts over, so it mends itself faster than most without anybody's help."
              : "It mends by being left alone — every day nothing is taken off it — and faster still beside a "
                + "manure pit or a compost bay.";
        String soil = (fertility < FERTILITY_LOW_THRESHOLD
            ? "The soil here is worn: cropped without rest, and it will give a thinner stand until it has had some. "
            : "The soil here still has heart in it. ") + mends;

        if (crop == null)
            return new String[]{"SUCCEEDED", "Nothing is sown on this ground. " + soil};

        String what = ((String) crop.get("crop")).replace('_', ' ');
        Instant ripe = ((Instant) crop.get("sown")).plus(java.time.Duration.ofDays((int) crop.get("days")));
        long daysOff = java.time.Duration.between(at, ripe).toDays();
        StringBuilder b = new StringBuilder();
        b.append("A stand of ").append(what).append(" is in the ground here");

        if (daysOff > 0) {
            b.append(", green yet — ").append(daysOff).append(daysOff == 1 ? " day" : " days")
             .append(" off ripe by the look of it. ");
        } else {
            long late = -daysOff;
            Instant scared = (Instant) crop.get("scared");
            boolean kept = scared != null && !scared.isBefore(ripe)
                && java.time.Duration.between(scared, at).toDays() <= BIRDS_STAY_OFF_DAYS;
            long window = CROP_FULL_YIELD_DAYS + (kept ? BIRDS_STAY_OFF_DAYS : 0);
            b.append(late > window
                ? ", and you have left it too long: the ripe heads are shattering onto the ground and the birds "
                  + "have been at them. Reap what is left, and reap it now. "
                : ", ripe and standing. " + (window - late <= 3
                    ? "It will not stand many more days before the heads begin to shatter. "
                    : "There is time to get it in cleanly — about " + (window - late) + " days of it. "));
        }

        // What it has had, and what is against it — each named with what it is worth, because a keeper told their
        // stand is thinner and not told why has been given a fact and no use for it.
        java.util.List<String> going = new java.util.ArrayList<>();
        java.util.List<String> against = new java.util.ArrayList<>();
        if ((boolean) crop.get("tilled")) going.add("it went into broken ground, which carries it fuller");
        else against.add("it was sown on unbroken ground, which costs it from the start");
        if ((boolean) crop.get("weeded")) going.add("it has been worked clean at least once");
        else against.add("nothing has been weeded out of it, and the weeds are taking their share");
        if ((boolean) crop.get("grazed")) against.add("animals have been through it, and a fence would have kept it whole");
        if (fertility < FERTILITY_LOW_THRESHOLD) against.add("the soil under it is worn");

        Integer moisture = jdbc.queryForObject("SELECT COALESCE(moisture, 500) FROM world_chunk WHERE id=?", Integer.class, location);
        boolean dry = moisture != null && moisture < GROUND_DRY_ENOUGH_TO_WANT_WATERING;
        if (dry && !(boolean) crop.get("watered")) against.add("this ground is dry and the stand has had no water carried to it");
        else if (dry) going.add("it has been watered, which dry ground wants");

        int pollination = pollinationBonusAt(location, at);
        if (pollination >= 20) going.add("there is plenty working the flowers — bees and worms both, and the stand is the better for it");
        else if (pollination >= 10) going.add("there is some small life working the flowers");
        else against.add("nothing much is working the flowers; a hive kept beside a plot fills it out");

        if (!going.isEmpty()) b.append("In its favour: ").append(joinAnd(going)).append(". ");
        if (!against.isEmpty()) b.append("Against it: ").append(joinAnd(against)).append(". ");
        // Only how the ground MENDS, not the verdict on it — "the soil under it is worn" is already in the list
        // against the stand, and saying it twice in one answer reads as a report that has lost track of itself.
        return new String[]{"SUCCEEDED", b.append(mends).toString().trim()};
    }

    /**
     * Whether the Chronicle carries seed that goes in a FIELD rather than seed that grows a tree (#37).
     *
     * <p>"plant the seed" was answered <i>"you have no seed to plant — gather acorns under an oak, or pine nuts
     * from the cones"</i> to a keeper holding a handful of grain, because PLANT_TREE claims the bare word "seed"
     * and a crop seed and a tree seed are the same word. No wording settles it; what the keeper is carrying does.
     *
     * <p>Asked of {@code crop_stand}'s own sowable item, so a second grain added to the catalogue is covered.
     * No Chronicle id: one lives at a time, as {@code one_living_chronicle} enforces, and the classifier that
     * needs this has none to pass.
     */
    @Transactional(readOnly = true)
    public boolean carriesFieldSeed() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "WITH RECURSIVE reach(id) AS (" +
            "  SELECT w.id FROM world_object w JOIN chronicle c ON c.id = w.current_owner_id " +
            "   WHERE c.life_state='LIVING' AND w.lifecycle_state='ACTIVE' " +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reach r ON r.id=ic.container_id " +
            "    JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') " +
            "SELECT EXISTS(SELECT 1 FROM reach x JOIN item_instance i ON i.object_id=x.id " +
            "               WHERE i.item_key IN ('wild_grain_head','barley_grain','emmer_grain','seed_grain'))",
            Boolean.class));
    }

    @Transactional
    public String[] harvestCrop(UUID chronicle, UUID location, Instant at) {
        return harvestCrop(chronicle, location, at, lost -> lost);
    }

    /**
     *  handling how many of the heads a late stand would lose are actually lost in THESE hands (#1133). The
     *        shattering is the stand's; how much of it is lost as it is cut is the reaper's. A practised reaper cuts
     *        a brittle stand into a cloth and handles the heads gently, so keeps some of what a novice would scatter.
     *        It can only reduce the loss -- never past the full stand, never below the brittle remnant.
     */
    @Transactional
    public String[] harvestCrop(UUID chronicle, UUID location, Instant at, java.util.function.IntUnaryOperator handling) {
        java.util.Map<String,Object> crop = jdbc.query(
            "SELECT id, sown_at, maturity_days, tilled, grazed, (weeded_at IS NOT NULL) AS weeded, (watered_at IS NOT NULL) AS watered, birds_scared_at, established_share FROM crop_stand WHERE chunk_id=? AND harvested=false ORDER BY sown_at LIMIT 1 FOR UPDATE",
            rs -> {
                if (!rs.next()) return null;
                java.util.Map<String,Object> row = new java.util.HashMap<>();
                row.put("id", rs.getObject(1, UUID.class));
                row.put("sown", rs.getTimestamp(2).toInstant());
                row.put("days", rs.getInt(3));
                row.put("tilled", rs.getBoolean(4));
                row.put("grazed", rs.getBoolean(5));
                row.put("weeded", rs.getBoolean(6));
                row.put("watered", rs.getBoolean(7));
                // Map.of refuses a null value, and a stand nobody scared birds off has none — which is exactly the
                // case this reads, so the row is a HashMap.
                row.put("birdsScaredAt", rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant());
                row.put("established", rs.getDouble(9));
                return row;
            }, location);
        if (crop == null) return new String[]{"FAILED", "There is no crop growing here to reap."};
        Instant ripe = ((Instant) crop.get("sown")).plus(java.time.Duration.ofDays((int) crop.get("days")));
        if (at.isBefore(ripe))
            return new String[]{"FAILED", "The crop stands green and unripe; cut now, it would be wasted. It needs the rest of the season."};
        // A tilled seedbed gives a fuller base stand (#165). Reaped promptly, the full stand comes in; left standing
        // past the clean window, the ripe heads begin to shatter and the birds work at them, so a late harvest saves
        // less. (Left past the spoil window it is lost outright — advanceCrops takes it before it ever reaches here.)
        int base = ((boolean) crop.get("tilled")) ? CROP_YIELD_HEADS_TILLED : CROP_YIELD_HEADS;
        // Worn soil gives a thinner stand (#164): a field cropped without rest until its fertility is low yields less.
        if (fieldFertility(location, at) < FERTILITY_LOW_THRESHOLD) base = Math.max(2, base - 2);
        // A stand the animals got into is grazed down before it is reaped (#166) — a fence would have kept it whole.
        boolean grazed = (boolean) crop.get("grazed");
        if (grazed) base = Math.max(2, base - 2);
        // A stand worked clean through its season (#165 tending) fills out fuller: weeding at least once frees the
        // grain from the weeds that would compete with it for soil, light, and water, so a tended stand carries an
        // extra head over one left to itself. The reward for returning to the field to work it across the season.
        boolean weeded = (boolean) crop.get("weeded");
        if (weeded) base += 1;
        // A stand grown on dry ground and never watered fills out thinner (#37/#165). The same moisture that decides
        // how warm the body is here and whether a well reaches the table decides whether the roots got enough; the
        // answer to it is carrying water, which is why the penalty lifts for a stand that was watered. On damp
        // ground it never applies, and waterCrop refuses there rather than banking a bonus nobody earned.
        Integer moisture = jdbc.queryForObject("SELECT COALESCE(moisture, 500) FROM world_chunk WHERE id=?", Integer.class, location);
        boolean thirsted = moisture != null && moisture < GROUND_DRY_ENOUGH_TO_WANT_WATERING && !((boolean) crop.get("watered"));
        if (thirsted) base = Math.max(2, base - 2);
        // The small life working this ground fills the stand out (#162/#74). Bees carry the pollen a flowering crop
        // needs to set; worms open and enrich the soil it stands in. Declared on every colony kind and read by
        // nothing, so keeping bees beside a plot did exactly as much for the harvest as keeping none.
        int pollination = pollinationBonusAt(location, at);
        if (pollination >= 20) base += 2; else if (pollination >= 10) base += 1;
        // A WELL-SOWN STAND COMES UP FULLER (#1133, V535): the sower's share, fixed when the seed went in, of the
        // stand the ground and season have made. Rounded by a draw keyed on the stand itself, so a stand reaped twice
        // in a replay is the same stand. It fills the stand; it does not outlast a late reaping, which still shatters.
        double established = crop.get("established") == null ? 0.0 : (double) crop.get("established");
        if (established > 0) base += com.devosphere.draugr.skill.SkillCurve.wholeUnits(established * base, (UUID) crop.get("id"), "SUCCESS");
        long daysLate = java.time.Duration.between(ripe, at).toDays();
        // Keeping the birds off buys back part of the clean window (#37/#165) — the shattering rule already blamed
        // them, and there was no way to do anything about it. It buys TIME, not grain: the window widens while
        // somebody keeps walking the plot, and grain already shattered onto the ground is gone whatever is shouted.
        Instant scared = (Instant) crop.get("birdsScaredAt");
        boolean kept = scared != null && !scared.isBefore(ripe) && java.time.Duration.between(scared, at).toDays() <= BIRDS_STAY_OFF_DAYS;
        boolean shattering = daysLate > CROP_FULL_YIELD_DAYS + (kept ? BIRDS_STAY_OFF_DAYS : 0);
        int heads = shattering ? Math.max(2, base / 2) : base;
        if (shattering && heads < base) {
            int wouldLose = base - heads;
            int lost = Math.max(0, Math.min(wouldLose, handling.applyAsInt(wouldLose)));
            heads = base - lost;
        }
        // The harvest takes from the soil — the field's fertility falls, to be won back only by fallow rest.
        depleteFertility(location, at);
        for (int i = 0; i < heads; i++) createCarriedItem(chronicle, "wild_grain_head", "Wild grain head", at, "HARVESTED_CROP");
        jdbc.update("UPDATE crop_stand SET harvested=true, harvested_at=?, outcome='REAPED' WHERE id=?", java.sql.Timestamp.from(at), crop.get("id"));
        return new String[]{"SUCCEEDED", shattering
            ? "You reap the stand, but you left it late — much of the grain has already shattered from the heads and the birds have been at it. You gather what is left."
            : grazed
            ? "You reap what the animals left: the stand has been cropped and trampled where they grazed through it, and a fence would have kept it whole. You gather the rest."
            : pollination >= 20
            ? "You cut the ripe stand and gather the heavy heads. The bees have been over this ground all season and the ears show it — filled out to the tip, hardly a blank among them."
            : "You cut the ripe stand and gather the heavy heads — far more grain than the handful you sowed, the season's increase come in."};
    }

    /**
     * Tend a growing crop — weed the stand (#165 tending). A sown crop is a living thing that must be worked across
     * its season, not a set-and-forget button: a stand left to the weeds gives a thinner harvest, for they compete
     * with the grain for the soil, the light, and the water. Working it clean at least once through the season keeps
     * the yield full. Wants a stand still growing here; a ripe or reaped stand has nothing left to tend.
     */
    @Transactional
    public String[] tendCrop(UUID chronicle, UUID location, Instant at) {
        java.util.Map<String,Object> crop = jdbc.query(
            "SELECT id, (weeded_at IS NOT NULL) AS weeded FROM crop_stand WHERE chunk_id=? AND harvested=false ORDER BY sown_at LIMIT 1 FOR UPDATE",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject(1, UUID.class), "weeded", rs.getBoolean(2)) : null, location);
        if (crop == null) return new String[]{"FAILED", "There is no crop growing here to tend."};
        jdbc.update("UPDATE crop_stand SET weeded_at=? WHERE id=?", java.sql.Timestamp.from(at), crop.get("id"));
        return new String[]{"SUCCEEDED", ((boolean) crop.get("weeded"))
            ? "You work down the rows again, pulling the weeds that have crept back in. The stand stands clean, the grain with room to fill."
            : "You work down the rows, pulling the weeds crowding the young grain and loosening the soil around the stems. The stand stands clean, given the room to fill out its heads."};
    }

    /**
     * Below this, the ground is dry enough that a stand wants water carried to it — the same moisture scale that
     * decides how warm the body is where it stands (#709) and whether a well reaches the table (#726).
     *
     * <p>MEASURED, not chosen. At 450 this caught <b>50 of the world's 86 grassland chunks</b> — more than half of
     * all ordinary farmland would carry a permanent penalty unless somebody hauled water to it, which is a silent
     * rebalancing of every field in the game rather than a drought. CI found it the honest way: it erased the
     * difference an existing test asserts between a dunged field and a bare one, because two penalties of two and
     * a floor of two leave nothing to tell them apart. Those three fields sit at 394, 405 and 441.
     *
     * <p>At 350 it catches 16 of 86 grassland, 8 of 100 highland, 4 of 51 wetland and 1 of 141 forest: dry
     * COUNTRY, where carrying water is the difference, and ordinary fields left alone. The well keeps 450 because
     * it asks a different question — how deep the water table is, not how dry the topsoil is.
     */
    private static final int GROUND_DRY_ENOUGH_TO_WANT_WATERING = 350;

    /**
     * Carry water to a growing stand (#37/#165). The field reckoned six things — the tilled seedbed, the soil's
     * fertility, whether the animals got in, whether it was weeded, what the bees did for it, how late it was cut —
     * and not this one, though it is where most of a dry season's work goes. "water the seedlings" reached nothing
     * at all.
     *
     * <p>It matters where it would matter. On ground that is damp of itself there is nothing for a bucket to add,
     * and the refusal says so rather than quietly banking a bonus. On dry ground it is the difference between a
     * thin stand and a full one, which is read at the harvest.
     *
     * <p>Wants water within reach of the plot — this is hauling water, not wishing it. A well counts (#726),
     * which is the whole point of sinking one on dry ground: it is what makes a dry plot workable at all.
     */
    @Transactional
    public String[] waterCrop(UUID chronicle, UUID location, Instant at) {
        java.util.Map<String,Object> crop = jdbc.query(
            "SELECT id, (watered_at IS NOT NULL) AS watered FROM crop_stand WHERE chunk_id=? AND harvested=false ORDER BY sown_at LIMIT 1 FOR UPDATE",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject(1, UUID.class), "watered", rs.getBoolean(2)) : null, location);
        if (crop == null) return new String[]{"FAILED", "There is no crop growing here to water."};
        Integer moisture = jdbc.queryForObject("SELECT COALESCE(moisture, 500) FROM world_chunk WHERE id=?", Integer.class, location);
        if (moisture != null && moisture >= GROUND_DRY_ENOUGH_TO_WANT_WATERING)
            return new String[]{"FAILED", "You stoop to the rows and find the soil already dark and damp between the "
                + "stems. This ground holds its own water; carrying more to it would only tire you."};
        if (!waterToWorkWith(location))
            return new String[]{"FAILED", "The rows want water and there is none to give them: no stream, no spring, "
                + "no standing water and no well within reach of this ground to carry any from."};
        jdbc.update("UPDATE crop_stand SET watered_at=? WHERE id=?", java.sql.Timestamp.from(at), crop.get("id"));
        return new String[]{"SUCCEEDED", ((boolean) crop.get("watered"))
            ? "You carry water down the rows again and pour it in at the stems, where it will reach the roots rather than stand on the surface and go."
            : "You carry water to the plot and work along the rows, pouring it in close at the stems. The dry soil takes it slowly, then darkens."};
    }

    /**
     * Drive the birds off a standing crop (#37/#165). The harvest prose has always said "the birds have been at
     * it" about a stand cut late — and there was no way to do anything about the birds. "scare the birds off the
     * crop" reached nothing.
     *
     * <p>What it buys is time, not grain: keeping them off extends the clean window, and grain that has already
     * shattered onto the ground is gone whatever anybody shouts. A stand still green has nothing on it they want.
     */
    @Transactional
    public String[] scareBirdsFromCrop(UUID chronicle, UUID location, Instant at) {
        java.util.Map<String,Object> crop = jdbc.query(
            "SELECT id, sown_at, maturity_days FROM crop_stand WHERE chunk_id=? AND harvested=false ORDER BY sown_at LIMIT 1 FOR UPDATE",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject(1, UUID.class), "sown", rs.getTimestamp(2).toInstant(), "days", rs.getInt(3)) : null, location);
        if (crop == null) return new String[]{"FAILED", "There is no crop standing here for anything to be at."};
        Instant ripe = ((Instant) crop.get("sown")).plus(java.time.Duration.ofDays((int) crop.get("days")));
        if (at.isBefore(ripe.minus(java.time.Duration.ofDays(7))))
            return new String[]{"FAILED", "The stand is still green, and there is nothing in it yet that a bird "
                + "would cross a field for. They are working the open ground instead."};
        jdbc.update("UPDATE crop_stand SET birds_scared_at=? WHERE id=?", java.sql.Timestamp.from(at), crop.get("id"));
        return new String[]{"SUCCEEDED", "You walk the plot shouting and clapping, and they go up off the heads in a "
            + "loose cloud and settle in the trees to wait you out. While you keep coming back, they take less."};
    }

    /** How long the birds stay off a stand after being driven from it — and so how much of the clean window
     *  walking the plot buys back. Shorter than the window itself: it delays the loss, it does not cancel it. */
    private static final int BIRDS_STAY_OFF_DAYS = 5;


    /** The plain noun in a garment's display name: "fur boot (left)" is a boot, "grass rain cape" is a cape.
     *  A player names the thing, not the catalogue row, and a side is not part of what they call it. */
    private static String garmentNoun(String displayName) {
        String plain = displayName.replaceAll("\\(.*?\\)", " ").replaceAll("[^a-z ]", " ").trim();
        int space = plain.lastIndexOf(' ');
        return space < 0 ? plain : plain.substring(space + 1);
    }

    /**
     * Stuff or line a worn garment with soft material (#37). "stuff my boots with dry grass" reached nothing at
     * all, and the five things anybody would use for it sat in the catalogue declaring an insulation value of
     * zero — correctly, because loose grass is not a garment; it is what you put INSIDE one.
     *
     * <p>Worth doing only since #709. The body used to be warmed as though it stood in the lowlands wherever it
     * really was, so a few points of insulation bought almost nothing; now that altitude, biome and shelter all
     * reach the skin, the difference between bare boots and boots packed with grass is time on a mountain.
     *
     * <p>Lines the garment the Chronicle NAMES. It does not guess: with nothing named it says what is being worn
     * and leaves the choice, because stuffing the wrong thing wastes material that was gathered by hand.
     */
    @Transactional
    public String[] lineGarment(UUID chronicle, String text, Instant at) {
        String said = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);

        java.util.List<java.util.Map<String,Object>> worn = jdbc.queryForList(
            "SELECT e.item_id, lower(w.display_name) AS name, i.item_key, i.lining_bonus, d.insulation_value " +
            "FROM equipment_attachment e JOIN world_object w ON w.id=e.item_id " +
            "JOIN item_instance i ON i.object_id=e.item_id JOIN item_definition d ON d.item_key=i.item_key " +
            "WHERE e.chronicle_id=? AND w.lifecycle_state='ACTIVE' ORDER BY length(w.display_name) DESC", chronicle);
        if (worn.isEmpty())
            return new String[]{"FAILED", "You have nothing on you to line — what you would stuff has to be "
                + "something you are wearing."};

        // Matched on the word a person would actually use. The display name is "fur boot (left)" and nobody has
        // ever typed that: they say "my boots". So the full name matches, and so does the noun at the end of it
        // once the side is stripped — which is the same defect, in my own code, that #720 found in the catalogue.
        java.util.Map<String,Object> garment = worn.stream()
            .filter(g -> said.contains((String) g.get("name")) || said.contains(garmentNoun((String) g.get("name"))))
            .findFirst().orElse(null);
        if (garment == null) {
            java.util.List<String> names = worn.stream().map(g -> (String) g.get("name")).distinct().limit(6).toList();
            return new String[]{"FAILED", "You would have to say which — you are wearing " + String.join(", ", names)
                + ", and stuffing the wrong one wastes what you gathered."};
        }

        java.util.List<java.util.Map<String,Object>> stuffings = jdbc.queryForList(
            "SELECT lm.item_key, lm.adds_insulation FROM lining_material lm " +
            "WHERE EXISTS (SELECT 1 FROM item_instance i JOIN world_object w ON w.id=i.object_id " +
            "              WHERE i.item_key=lm.item_key AND w.current_owner_id=? AND w.lifecycle_state='ACTIVE') " +
            "ORDER BY lm.adds_insulation DESC", chronicle);
        if (stuffings.isEmpty())
            return new String[]{"FAILED", "You have nothing soft and dry to pack in — no grass, no moss, no wool "
                + "or shed fur in hand to do it with."};
        // The best of what is carried, unless the Chronicle named something else they are holding.
        java.util.Map<String,Object> stuffing = stuffings.stream()
            .filter(m -> said.contains(((String) m.get("item_key")).replace('_', ' '))
                      || said.contains(((String) m.get("item_key")).split("_")[0]))
            .findFirst().orElse(stuffings.get(0));

        int already = ((Number) garment.get("lining_bonus")).intValue();
        int adds = ((Number) stuffing.get("adds_insulation")).intValue();
        // "dry grass bundle" and "shed fur tuft" are how the catalogue counts the stuff; "dry grass" and "shed
        // fur" are what it is. The unit word is dropped so the prose reads as a person handling a material.
        String material = ((String) stuffing.get("item_key")).replace('_', ' ')
            .replaceAll("\\s+(bundle|tuft|handful|wad)$", "");
        String garmentName = garmentNoun((String) garment.get("name")).isEmpty()
            ? (String) garment.get("name")
            : ((String) garment.get("name")).replaceAll("\\(.*?\\)", "").trim();
        if (already >= adds)
            return new String[]{"FAILED", "The " + garmentName + " is already packed out with as much as "
                + material + " would add to it. More would only make it tight."};

        consumeOne(chronicle, (String) stuffing.get("item_key"), at);
        jdbc.update("UPDATE item_instance SET lining_bonus=? WHERE object_id=?", adds, garment.get("item_id"));
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) " +
            "VALUES (?,?,'LINED',jsonb_build_object('material',?,'addsInsulation',?))",
            garment.get("item_id"), java.sql.Timestamp.from(at), stuffing.get("item_key"), adds);
        return new String[]{"SUCCEEDED", already > 0
            ? "You pull the old packing out of the " + garmentName + " and work " + material
              + " in its place, pressing it down into every corner. It sits warmer than it did."
            : "You work " + material + " into the " + garmentName + ", pressing it well down and packing "
              + "it out to the seams. It is close and warm against you where it was only cloth before."};
    }

    /** How long a ripe stand holds before it goes over — three weeks past its season, then the heads shatter and the birds have it. */
    private static final int CROP_SPOIL_WINDOW_DAYS = 21;

    /**
     * Run the harvest deadline in the world tick (#162): a crop stand left un-reaped past its season goes over and is
     * lost — the heads shatter, the birds and weather take it — so the harvest is a decision under time, not a stand
     * that waits forever. A stand still within its ripe window, or already reaped, is untouched. Set-based: it loses
     * every over-ripe stand at once, marking the loss LOST (distinct from a REAPED harvest) so the ground reads spent.
     */
    @Transactional
    public void advanceCrops(Instant now) {
        java.sql.Timestamp ts = java.sql.Timestamp.from(now);
        // A ripe stand on ground a grazing animal reaches, with no fence to keep it out, is eaten and trampled (#166):
        // the reward for fencing the field, or reaping before the animals find it, is a fuller harvest. Marked as the
        // stand ripens; a wattle/brush fence, or simply no grazers near, keeps it whole.
        jdbc.update(
            "UPDATE crop_stand cs SET grazed=true WHERE cs.harvested=false AND cs.grazed=false " +
            "AND ? >= cs.sown_at + make_interval(days => cs.maturity_days) " +
            // A KEEPER'S OWN STOCK EAT THEIR OWN BARLEY (#37/V450). This read WILD herbivores only, so a
            // keeper could turn a dozen goats out beside a ripe stand and watch them ignore it — the one
            // grazing animal in the world that could not graze. Now either will do it: the fence is what
            // keeps a stand whole, whoever is on the other side of it.
            "AND (EXISTS (SELECT 1 FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
            "       WHERE es.chunk_id=cs.chunk_id AND wp.ecological_role='HERBIVORE' AND wp.population_count>0) " +
            "     OR EXISTS (SELECT 1 FROM wildlife_bond wb JOIN world_object cw ON cw.id=wb.chronicle_id " +
            "       WHERE cw.current_location_id=cs.chunk_id AND wb.bond_stage='TAMED' " +
            "         AND wb.released_at IS NULL AND wb.at_pasture_since IS NOT NULL)) " +
            "AND NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "  WHERE w.current_location_id=cs.chunk_id AND cp.project_kind IN ('WATTLE_FENCE','BRUSH_FENCE') " +
            "  AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')",
            ts);
        // A stand left un-reaped past its whole season goes over and is lost outright.
        jdbc.update(
            "UPDATE crop_stand SET harvested=true, harvested_at=?, outcome='LOST' " +
            "WHERE harvested=false AND sown_at + make_interval(days => maturity_days + ?) <= ?",
            ts, CROP_SPOIL_WINDOW_DAYS, ts);
    }
    /** The soundest reachable tool of a process tool-class (owned or on-site), sound before worn before broken, so
     *  a spare good tool is used before a failing one — or null when none is in reach. Shares the tool key sets
     *  with the executeProcess gate and {@code hasCuttingTool}. Used to gate (a broken tool is refused) and to wear. */
    private java.util.Map<String,Object> soundestToolOfClass(UUID chronicle, UUID location, String toolClass) {
        // Which items serve as this tool class is data-driven (#93): tool_profile is the single source of truth, so a
        // newly crafted knife/hammer/axe works the moment its row exists, no Java change. Guard the class name so an
        // unknown class still returns null (the old switch's default).
        if (!("CUTTING".equals(toolClass) || "STRIKING".equals(toolClass) || "AXE".equals(toolClass))) return null;
        return jdbc.query(REACHABLE_CTE +
            "SELECT i.object_id, i.condition_state, i.use_count, i.item_key FROM reachable r JOIN item_instance i ON i.object_id=r.id " +
            "WHERE i.item_key IN (SELECT item_key FROM tool_profile WHERE tool_class='" + toolClass + "') " +
            "ORDER BY CASE i.condition_state WHEN 'SOUND' THEN 0 WHEN 'WORN' THEN 1 WHEN 'BROKEN' THEN 2 ELSE 3 END, i.use_count LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject(1, UUID.class), "cond", rs.getString(2), "uses", rs.getInt(3), "key", rs.getString(4)) : null,
            chronicle, location);
    }

    /** The preservation kind a made food keeps as, or null if it is not a made food that keeps by a tier (V60/M4).
     *  Beyond the explicitly-preserved fish/meat, the cooked dishes (V92) keep by their nature: a dense, dry baked
     *  bread or cake keeps for weeks like other dried food, while a boiled or stewed wet dish keeps only days —
     *  before this they fell through to null and so never spoiled at all, an immortal pot of stew. */
    /** The built workstation that stands in for a bench a process asks for by item key. */
    private static String stationStructureFor(String stationKind) {
        return switch (stationKind) {
            case "woodworking_bench"  -> "WOODWORKING_TABLE";
            case "stoneworking_bench" -> "STONEWORKING_TABLE";
            case "loom"               -> "WEAVING_TABLE";
            default -> null;   // furnaces, kilns, querns and jigs remain objects you make, not builds you raise
        };
    }

    /**
     * Whether a completed workstation of the right kind stands on this ground, standing in for the bench itself.
     *
     * <p>Public so a test can ask it (#1051). Whether a raised rack is RECOGNISED is a database question, and it
     * was previously answered only by drying three hundred times on bare ground, three hundred times beside a
     * rack, and comparing the totals -- 318 seconds of every CI run. What the station is WORTH is arithmetic and
     * lives in {@link WorkAssistance}; whether it is found is this.
     */
    public boolean builtStationAt(UUID location, String stationKind) {
        if (location == null || stationKind == null) return false;
        String kind = stationStructureFor(stationKind);
        // A station can be a structure in its own right, not only a bench that also exists as an item you carry.
        // A smoke rack and a drying rack are raised and never carried, so the process names the construction kind
        // directly and it is looked up in the registry rather than mapped by a hand-written case. Without this a
        // SMOKE_RACK could be built and read by absolutely nothing.
        if (kind == null && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM construction_kind WHERE project_kind=?)", Boolean.class, stationKind)))
            kind = stationKind;
        if (kind == null) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind=? AND cp.state='COMPLETED' AND cp.integrity_percent>0 " +
            "AND w.lifecycle_state='ACTIVE')", Boolean.class, location, kind));
    }

    /** How long gathered produce keeps before it turns — days, not the 18 hours of raw meat (V264). */
    private static final int FRESH_PRODUCE_HOURS = 96;

    /**
     * How a foraged food keeps. Gathered plant food was created with no preservation state at all, so berries,
     * mushrooms, greens and roots never spoiled — only animal food was ever registered. Dry keepers (nuts, mast,
     * grain) genuinely do keep for weeks, so they take the DRIED tier; everything else is perishable produce and
     * takes FRESH. Returns null for anything that is not food, which is left untracked as before.
     *
     * <p>Two FOOD-category things are held back by name, because for them a spoilage clock would be the lie:
     * <b>raw honey does not spoil</b> — that is a real property of honey and the reason it was left out of the
     * named map in the first place — and <b>water is not perishable food</b>, though the catalogue files the three
     * water items under FOOD so that drinking can find them. Water carries its own risk, judged where it is drawn
     * and drunk, and a bucket does not go over in four days.
     */
    private static String foragedKeepKind(String itemKey) {
        String k = itemKey.toLowerCase(java.util.Locale.ROOT);
        if (KEEPS_INDEFINITELY.contains(k)) return null;
        boolean dryKeeper = k.contains("nut") || k.contains("mast") || k.contains("grain") || k.contains("rice")
                         || k.contains("acorn") || k.contains("chestnut") || k.contains("seed");
        return dryKeeper ? "DRIED" : "FRESH";
    }

    /** FOOD-category items that genuinely do not go over, each one for its own stated reason. */
    private static final java.util.Set<String> KEEPS_INDEFINITELY =
        java.util.Set.of("raw_honey", "clean_water", "filtered_water", "raw_water");

    private static String preservationKind(String itemKey) {
        return switch (itemKey) {
            // Lacto-fermented vegetables are preserved in their own brine (the recipe takes ground salt), so they
            // keep on the salted tier — long, but not forever. Before this they fell through to null and never
            // spoiled at all, an immortal crock of sauerkraut (#60).
            case "salted_fish", "salted_meat", "fermented_vegetables" -> "SALTED";
            case "smoked_fish", "smoked_meat", "smoked_fowl" -> "SMOKED";
            case "dried_fish", "dried_meat", "dried_mushroom", "pemmican", "preserved_berries",
                 "acorn_flatbread", "grain_flatbread", "trail_cake" -> "DRIED"; // dense, dry keeping breads and cakes
            // A wet pot of greens keeps no better than the other wet dishes — it was the one cooked dish still
            // missing from this map, and so never spoiled (#60).
            case "root_vegetable_stew", "grain_porridge", "herbal_infusion", "cooked_mushrooms", "berry_compote",
                 "cooked_greens" -> "COOKED";
            // Dressing a fish does not preserve it. A caught raw_fish is spoilage-tracked from the moment it comes
            // out of the water, but gutting/filleting/splitting it produced UNTRACKED objects — so cleaning a fish
            // laundered perishable food into food that never spoiled at all. These stay raw, and keep raw's span.
            case "gutted_fish", "fish_fillet", "fish_side" -> "RAW";
            // Shellfish and grubs off the water's edge go over faster than anything (V270): out of the water they
            // are dead within the day, and a mussel that has sat is the classic way to poison yourself.
            case "freshwater_mussel", "river_snail", "caddis_grub" -> "RAW";
            default -> null;
        };
    }

    /** Preserved food keeps far longer than raw: salted longest, then dried, then smoked, then a plain cooked dish. */
    private void registerPreserved(UUID item, String kind, Instant at) {
        // RAW must match FoodPreservationService.registerRaw (18h) — without its own case it would fall to the
        // dried default of 1080h and a gutted fish would keep for 45 days. FRESH is the produce span (V264).
        long hours = switch (kind) { case "SALTED" -> 1440; case "SMOKED" -> 720; case "COOKED" -> 72; case "RAW" -> 18; case "FRESH" -> FRESH_PRODUCE_HOURS; default -> 1080; };
        jdbc.update("INSERT INTO food_preservation_state (object_id,preparation_kind,safe_until,pest_checked_at) VALUES (?,?,?,?) ON CONFLICT (object_id) DO NOTHING",
            item, kind, Timestamp.from(at.plus(java.time.Duration.ofHours(hours))), Timestamp.from(at));
    }

    /**
     * Search the ground and exposed rock for a mineral (V50). What can be found is
     * decided by the geology of the biome, and whether it IS found by the mineral's
     * own rarity — searching stone for a flint nodule is patient work that often
     * comes to nothing. A named mineral is searched for specifically; an unnamed
     * search turns up whatever this ground most readily offers.
     *
     * @return [outcome, narration]
     */
    /** How much of a given mineral a fresh seam holds here before it is worked out (#181) — not a flat figure but a
     *  seam with its own richness. It scales with the mineral's commonness (common ores form broad seams, rare ones
     *  small pockets) and varies from one patch of ground to the next, deterministically, so some ground is genuinely
     *  richer than other ground for the same mineral. Generous overall, so only sustained extraction exhausts a seam. */
    /**
     * Ground where the rock has already been opened — a quarry face, or an outcrop that has been worked (#158).
     *
     * <p>Kept beside {@link #mineralSeedFor} rather than folded into it because that method is static and pure on
     * the chunk id, which is what makes the base richness of a piece of ground reproducible. The site is a fact
     * about the world rather than about the mineral, so it multiplies the result instead of changing the seed.
     */
    public boolean stoneWorkingsAt(UUID location) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? " +
            "AND (site_kind ILIKE '%quarry%' OR site_kind ILIKE '%outcrop%'))", Boolean.class, location));
    }

    public static int mineralSeedFor(UUID chunk, String mineralKey, double rarity) {
        int base = 20 + (int) Math.round(rarity * 50);               // rarity 0.15 -> 28, 0.40 -> 40, 0.55 -> 48
        int h = Math.floorMod((chunk.toString() + ":" + mineralKey).hashCode(), 100); // 0..99, fixed for this ground
        double richness = 0.6 + (h / 100.0) * 0.9;                    // 0.6 (poor) .. ~1.5 (rich)
        return Math.max(12, (int) Math.round(base * richness));
    }

    /**
     * Whether the text names, whole-word, a mineral that has to be broken out of the rock.
     *
     * <p>This exists so the intent classifier can stop keeping its own hand-written copy of part of
     * {@code mineral_definition}. It is deliberately narrowed to minerals with a {@code tool_required} rather
     * than asking about all of them, and the narrowing is what makes it safe to add: those are exactly the ones
     * a player must ask for by name, while the toolless ones are the ones whose names would be taken from
     * intents that already own them — "gather field stone" belongs to GATHER_STONE, "dig clay" to GATHER_CLAY,
     * and both are minerals here too.
     *
     * <p>Matched on a normalised copy with word boundaries, so " ore " does not fire on "forest" and a mineral
     * named "Lead ore (galena)" is reached by its key rather than by a display name no player would type.
     */
    @Transactional(readOnly = true)
    public boolean namesADugMineral(String actionText) {
        if (actionText == null || actionText.isBlank()) return false;
        String v = " " + actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        for (java.util.Map<String,Object> m : jdbc.queryForList(
                // Toolless minerals are left out so "field stone", "surface clay" and "river sand" stay with GATHER_STONE
                // and GATHER_CLAY (V305). A province-bound mineral is the exception: it is found only at its own site,
                // so it is only ever had by asking for it there, and its name — iron sand, obsidian, ochre — is no
                // one else's gather phrase. Without this, toolless iron sand (V320) could be smelted and never dug.
                "SELECT mineral_key, display_name FROM mineral_definition WHERE tool_required IS NOT NULL " +
                "OR mineral_key IN (SELECT mineral_key FROM mineral_province)")) {
            if (v.contains(" " + ((String) m.get("mineral_key")).replace('_', ' ') + " ")) return true;
            String shown = ((String) m.get("display_name")).toLowerCase(java.util.Locale.ROOT);
            if (v.contains(" " + shown + " ")) return true;
        }
        return false;
    }

    /**
     * Whether the text names a species a keeper actually keeps (#79): anything that pulls ({@code draft_species}) or
     * gives ({@code tamed_yield}). The feeding and tending intents named their animals as literals — ox, deer,
     * reindeer, goat — so a species added to the catalogue, a yak, could be kept and never fed or tended by name.
     * Asking the table is the same fix {@link #namesADugMineral} made for minerals.
     */
    @Transactional(readOnly = true)
    public boolean namesAKeptAnimal(String actionText) {
        if (actionText == null || actionText.isBlank()) return false;
        // Said in full, or by the word a keeper actually uses for it (#106). The catalogue was asked, correctly,
        // and asked only for the WHOLE compound key: the species are mountain_goat and bighorn_sheep, so "groom
        // the goat" and "shear the sheep" named nothing the table would own to. Nobody says "mountain goat"
        // twice a day about an animal they milk. The head noun is the last word of the key — goat, sheep,
        // goose, duck, buffalo, fowl, turkey, pigeon, ox, deer — and it is the name the animal goes by.
        //
        // Only the head noun, and only as a whole word: a prefix would make "water buffalo" answer to "water"
        // and a substring would find "ox" inside "oxbow" and "box". This project has been bitten by the
        // substring four times over; HeadNounsNameOnlyAnimalsIntegrationTest holds the line.
        //
        // AND IN EITHER NUMBER (#37/#99/V453). This read the key and the key with an s, which is silently none
        // of the 15 species in the registry whose plural is irregular: measured live, `feed the oxen` and `how
        // are the oxen` reached NOTHING while `feed the ox` worked. saidAsASpeciesName is the one reader of a
        // species name there is now, so the keeper's acts and the keeper's readings hear the same words.
        for (String key : jdbc.queryForList(
                "SELECT species_key FROM draft_species UNION SELECT species_key FROM tamed_yield", String.class))
            if (saidAsASpeciesName(actionText, key)) return true;
        return false;
    }

    /**
     * Whether the text names something the living Chronicle is actually carrying (#37).
     *
     * <p>The same fix {@link #namesADugMineral} made for minerals and {@link #namesAKeptAnimal} for stock, for the
     * last place that still kept a hand-written list: the gear-condition question. {@code condition_state} and
     * {@code use_count} are on <b>every</b> item, and the rule that reads them asked for the word "worn" beside
     * one of exactly four nouns — <i>the axe, the knife, the blade, my tool</i>. So
     *
     * <pre>
     *   how worn is the knife  ->  answered
     *   my shoe is worn        ->  nothing at all
     *   check my boots         ->  nothing at all
     * </pre>
     *
     * even though the shoe is a tracked item with a condition like any other. Four nouns is not a vocabulary, it
     * is a sample — and every garment, vessel, basket and cord in the game fell outside it.
     *
     * <p>Asks what is in REACH rather than what exists, because the question is about the player's own gear: the
     * same recursive containment walk {@link #carriesFieldSeed} uses, so a knife inside a basket inside a pack
     * still counts. A thing the Chronicle does not hold is not something they can be asking after the state of.
     *
     * <p>Matched on the whole key and on its HEAD NOUN, both as whole words, for the reason written out at length
     * in {@link #namesAKeptAnimal}: a prefix would make "fiber cordage" answer to "fiber", and a substring would
     * find "awl" in "trawl" and "pot" in "spot". This project has been bitten by the substring more times than by
     * anything else.
     */
    @Transactional(readOnly = true)
    public boolean namesSomethingYouCarry(String actionText) {
        if (actionText == null || actionText.isBlank()) return false;
        String v = " " + actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        for (String key : jdbc.queryForList(
                "WITH RECURSIVE reach(id) AS (" +
                "  SELECT w.id FROM world_object w JOIN chronicle c ON c.id = w.current_owner_id " +
                "   WHERE c.life_state='LIVING' AND w.lifecycle_state='ACTIVE' " +
                "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reach r ON r.id=ic.container_id " +
                "    JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') " +
                "SELECT DISTINCT i.item_key FROM reach x JOIN item_instance i ON i.object_id=x.id", String.class)) {
            String spoken = key.replace('_', ' ');
            if (v.contains(" " + spoken + " ") || v.contains(" " + spoken + "s ")) return true;
            // PAIRED GEAR NAMED ONLY A SIDE. The head noun of `hide_boot_left` is "left", so this could never
            // recognise a boot, a mitten, a glove, a sock, a bracer, a guard, a wrap, a sandal or a snowshoe —
            // 58 items in 29 kinds, every one of them worn, every one the sort of thing a person asks the state
            // of. `check my boots` is written into this method's own doc as the example it was added to fix, and
            // it had not in fact been fixed: the Chronicle wore two hide boots and was told that nothing within
            // reach took the shape of what they were after. Strip the side, then take the head.
            //
            // Only the ITEM matcher needs this. The two methods below walk species keys, which have no sides.
            if (spoken.endsWith(" left") || spoken.endsWith(" right"))
                spoken = spoken.substring(0, spoken.lastIndexOf(' '));
            if (v.contains(" " + spoken + " ") || v.contains(" " + spoken + "s ")) return true;
            int cut = spoken.lastIndexOf(' ');
            if (cut > 0) {
                String head = spoken.substring(cut + 1);
                if (v.contains(" " + head + " ") || v.contains(" " + head + "s ")) return true;
            }
        }
        return false;
    }

    /**
     * Whether the sentence names a beast the keeper ALREADY KEEPS (#106).
     *
     * <p>Taming claims "feed" together with a species — goat, fowl, deer, duck — because offering food to a wild
     * animal is how it is tamed. But a keeper feeding their own goat says exactly the same words, and got
     * <i>"it lets you come nearer than last time, and holds there, watching"</i>: the approach to a wild animal,
     * offered to someone whose goat is in the pen behind them. The words cannot tell the two apart. The data can,
     * and this is the question it answers — so taming yields the sentence once the animal is yours.
     *
     * <p>No Chronicle id: one lives at a time, which {@code one_living_chronicle} enforces, and the taming rule is
     * reached from {@link #namesAKeptAnimal}'s side of the classifier where there is none to pass.
     */
    /**
     * Whether this sentence names this species (#37/#99) - said in full, by its head noun, singular or plural.
     *
     * <p>SAY THE PLURAL AND BE UNDERSTOOD. Every matcher of species names in this project tried the key and the
     * key with an {@code s} on the end, which is 200 of the 215 species in the registry and silently none of
     * the other 15: {@code oxen}, {@code geese}, {@code mice}, {@code dormice}, {@code wolves}, and
     * {@code sheep}, {@code deer} and {@code trout}, which do not change at all. Measured live, {@code cull one
     * of the oxen} reached nothing while {@code cull the herd} worked - and the keeper who says <i>oxen</i> is
     * the keeper who has more than one, which is exactly who asks to cull.
     *
     * <p>Shared rather than copied, because a hand-rolled plural beside a registry is the same second answer
     * this project keeps finding: {@code keepsSuchABeast} reads it for the classifier, and the slaughter reads
     * it for the flock. The two cannot drift apart.
     *
     * <p>Whole words with the spaces kept, so a name cannot be found inside another word - the substring has
     * cost this project four separate defects. {@code fox} is why the {@code ox} rule tests for a word
     * boundary rather than a suffix: a red fox is not a red "foxen".
     */
    public static boolean saidAsASpeciesName(String actionText, String speciesKey) {
        if (actionText == null || actionText.isBlank() || speciesKey == null) return false;
        String v = " " + actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        String spoken = speciesKey.replace('_', ' ');
        if (saidHere(v, spoken)) return true;
        int cut = spoken.lastIndexOf(' ');
        return cut > 0 && saidHere(v, spoken.substring(cut + 1));
    }

    private static boolean saidHere(String padded, String name) {
        return padded.contains(" " + name + " ") || padded.contains(" " + pluralOf(name) + " ");
    }

    /**
     * The plural of an animal's name, for the handful of English words that do not simply take an {@code s}.
     *
     * <p>Only the forms the species registry actually needs. A general pluraliser would be a bigger thing than
     * this slice has any business adding, and every form here is checked against a real species key.
     *
     * <p>Public because {@code WildlifeEncounterService.registryNamesIn} - the hunt's and the butchering
     * gate's name matcher - needs the same plural and was still appending a bare {@code s} after V453 gave
     * the keeper's side this one. Two tables of English irregulars would be two tables to disagree.
     */
    public static String pluralOf(String name) {
        if (name.equals("ox") || name.endsWith(" ox")) return name + "en";              // ox, musk ox
        if (name.endsWith("mouse")) return name.substring(0, name.length() - 5) + "mice"; // field mouse, dormouse
        if (name.endsWith("goose")) return name.substring(0, name.length() - 5) + "geese";
        if (name.endsWith("wolf")) return name.substring(0, name.length() - 4) + "wolves";
        if (name.endsWith("calf")) return name.substring(0, name.length() - 4) + "calves";
        if (name.endsWith("louse")) return name.substring(0, name.length() - 5) + "lice";
        // The f that turns to v, which the species registry never needed and the ITEM catalogue does: eight of
        // its knives and fourteen of its leaves end this way, so "drop the knives" and "eat the nettle leaves"
        // were asking for things the one plural rule in this project could not say. Deliberately narrow — a
        // roof is not rooves and a cliff is not clives, and neither ends in these.
        if (name.endsWith("fe")) return name.substring(0, name.length() - 2) + "ves";    // knife, life
        if (name.endsWith("eaf") || name.endsWith("oaf"))                                 // leaf, sheaf, loaf
            return name.substring(0, name.length() - 1) + "ves";
        // Unchanged in the plural, which is its own trap: "two sheeps" is how a matcher gives itself away.
        if (name.endsWith("sheep") || name.endsWith("deer") || name.endsWith("trout")
            || name.endsWith("fish") || name.endsWith("swine")) return name;
        // THE y THAT TURNS TO ies, which this rule could not say and the catalogue needs badly (#1004). Fourteen
        // item names end in a consonant and a y, and THIRTEEN OF THEM ARE BERRIES — blackberry, cranberry,
        // cloudberry, lingonberry, elderberry, bilberry, wild strawberry, wild cherry and the rest. A berry is
        // the one food a player gathers by the handful and so almost always names in the plural, and "eat the
        // blackberries" was asking for a thing this project could not spell.
        //
        // The preceding letter decides it: clay and honey take a plain s, and "claies" would be a new defect
        // wearing a fix's clothes.
        if (name.length() >= 2 && name.endsWith("y") && "aeiou".indexOf(name.charAt(name.length() - 2)) < 0)
            return name.substring(0, name.length() - 1) + "ies";
        // And the ordinary rule for words an s cannot simply follow: fox -> foxes, thrush -> thrushes.
        if (name.endsWith("x") || name.endsWith("s") || name.endsWith("z")
            || name.endsWith("sh") || name.endsWith("ch")) return name + "es";
        return name + "s";
    }

    /**
     * How well a sentence names one particular belonging (#37).
     *
     * <p>Four places asked this question and all four asked it backwards: {@code lower.contains(displayName)},
     * which is true only when the player utters the catalogue's full spelling. Measured on a booted world, with
     * the thing in question in the pack or on the body the whole time:
     *
     * <pre>
     *   drop the hide         -> "You are not carrying anything by that name."   (an Animal hide was carried)
     *   drop the knife        -> "You are not carrying anything by that name."   (three knives were carried)
     *   improve my knife      -> "You have nothing by that name to improve."
     *   take off my trousers  -> "You are not wearing anything by that name."    (Everyday trousers, worn)
     *   put on my shirt       -> SUCCEEDED, and settled a stone knife into the hand
     * </pre>
     *
     * <p>So the same reading has two faces: it refuses what you are holding, and - where the caller fell back
     * to the first row rather than failing - it accepts what you do not own and gives you something else.
     *
     * <p>Three readings, strongest first, the same ladder {@link #foodTheSentenceAsksFor} already climbs for the
     * larder: <b>3</b> the display name in full, <b>2</b> the item key said as words (which is how
     * {@code stone_knife} is reachable as <i>stone knife</i>), <b>1</b> the head noun alone, because the word a
     * person says for their own gear is the family word - <i>the knife</i>, <i>my boots</i>. Every reading is
     * held to WHOLE WORDS on both sides, space-padded the way the process matcher does it, so "the hide" finds
     * an Animal hide and "hidden" does not.
     *
     * @param spoken what the player said, lowercase
     * @param displayName the item's name as the player would see it
     * @param itemKey its catalogue key, or null
     * @return 3, 2, 1, or 0 when the sentence does not name this thing at all
     */
    public static int howWellNamed(String spoken, String displayName, String itemKey) {
        return howWellNamed(spoken, displayName, itemKey, java.util.List.of());
    }

    /**
     * @param alsoCalled other names this same thing answers to — today, the PLANTS it was gathered from
     *        (#1004). Scored at the WEAKEST reading, so a sentence that names the item outright is never
     *        answered about a plant instead.
     *
     *        <p>#1032 taught {@code namedFoodInReach} that a bramble berry yields blackberries, and that
     *        reader serves EATING only. Storage, dropping, equipping and refining all come through here, and
     *        this one knew nothing of it — so "eat the bramble berries" worked and "store the bramble
     *        berries" did not. One question, two readers, and only one of them had been told.
     */
    public static int howWellNamed(String spoken, String displayName, String itemKey,
                                   java.util.Collection<String> alsoCalled) {
        int direct = howWellNamedDirectly(spoken, displayName, itemKey);
        if (direct > 0 || alsoCalled == null || alsoCalled.isEmpty()) return direct;
        String said = spoken == null ? "" : " " + spoken.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        for (String other : alsoCalled) {
            if (other == null || other.isBlank()) continue;
            String name = other.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
            if (saidWhole(said, name) || saidWhole(said, pluralOf(name))) return 1;
        }
        return 0;
    }

    private static int howWellNamedDirectly(String spoken, String displayName, String itemKey) {
        if (spoken == null || displayName == null) return 0;
        String said = " " + spoken.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        // A refined thing carries its revision in its name ("Stone knife Revision II"); nobody says that aloud.
        String name = displayName.replaceAll("(?i)\\s+Revision\\s+[IVXLC0-9]+$", "").trim()
            .toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        if (saidWhole(said, name)) return 3;
        if (itemKey != null && saidWhole(said, itemKey.replace('_', ' '))) return 2;
        // The head noun of a name already flattened to words, which is why the underscore matters: a
        // display_name of "stone_knife" - and three of the Chronicle's own belongings are spelt that way -
        // yielded no head noun at all while the class was split on spaces and hyphens only, so `wield the
        // knife` found nothing while three knives hung off the pack.
        int cut = name.lastIndexOf(' ');
        String head = cut < 0 ? name : name.substring(cut + 1);
        return !head.isEmpty() && saidWhole(said, head) && notQualifiedAway(said, head, name) ? 1 : 0;
    }

    /**
     * A head noun is the family word only when the player did not qualify it away (#37).
     *
     * <p>{@code equip the bone knife} matched a stone knife on the bare word <i>knife</i> and answered
     * SUCCEEDED, which is the first fix's own defect looking back at me: a family word reaches the wrong member
     * of the family. The player said <b>bone</b> knife; a stone one is not what they asked for.
     *
     * <p>So the word in front of the head noun must either be a word of this thing's own name, or one of the
     * function words a request is built out of. Any other word is a qualifier that belongs to something else,
     * and a qualifier the item cannot answer to refuses the match rather than guessing. "sharp knife" is
     * refused too, and that is the right way round: a refusal can be read, a wrong knife cannot.
     */
    private static boolean notQualifiedAway(String paddedSpoken, String head, String name) {
        int at = paddedSpoken.indexOf(" " + head + " ");
        if (at < 0) at = paddedSpoken.indexOf(" " + pluralOf(head) + " ");
        if (at <= 0) return true;
        String before = paddedSpoken.substring(0, at).trim();
        int lastSpace = before.lastIndexOf(' ');
        String prior = lastSpace < 0 ? before : before.substring(lastSpace + 1);
        if (prior.isEmpty() || (" " + name + " ").contains(" " + prior + " ")) return true;
        return REQUEST_WORDS.contains(prior);
    }

    /** The words a request is made of, as opposed to the words a thing is named with. */
    private static final java.util.Set<String> REQUEST_WORDS = java.util.Set.of(
        "the", "a", "an", "my", "mine", "our", "your", "their", "his", "her", "its", "this", "that", "these",
        "those", "some", "any", "one", "another", "other", "each", "both", "of", "on", "off", "up", "down",
        "out", "in", "with", "and", "to", "for", "please", "now", "again", "just",
        "take", "takes", "taking", "put", "puts", "putting", "wear", "wears", "wearing", "equip", "equips",
        "wield", "wields", "wielding", "hold", "holds", "holding", "carry", "carries", "drop", "drops",
        "remove", "removes", "doff", "don", "grab", "pick", "use", "improve", "refine", "rework", "better",
        "settle", "sling", "stow", "leave", "set", "lay", "get", "give", "me", "i", "want", "would", "like",
        // The mending verbs (#966): "sharpen sword" puts the verb straight in front of the head noun, and a verb
        // is not a qualifier that names some other sword.
        "mend", "repair", "fix", "sharpen", "hone", "whet", "strop", "reinforce", "rebind",
        // WHERE A THING IS, NOT WHICH THING IT IS (#1151). `hunt an ibex with my equipped spear` named the spear
        // in the hand, and "equipped" in front of the head noun read as a qualifier belonging to some other
        // spear, so the one the Chronicle was holding was refused. These words say how a thing is being held.
        "equipped", "held", "carried", "wielded", "readied");

    /**
     * Said as a whole word, in either number - {@code take off my shoes} must find a Left everyday shoe.
     *
     * <p>The plural comes from {@link #pluralOf}, the same reader the hunt and the stockyard use for an ox and
     * a goose. A second rule for English plurals would be a second rule to get wrong.
     */
    private static boolean saidWhole(String paddedSpoken, String phrase) {
        String p = phrase.replaceAll("[^a-z0-9]+", " ").trim();
        if (p.isEmpty()) return false;
        return paddedSpoken.contains(" " + p + " ") || paddedSpoken.contains(" " + pluralOf(p) + " ");
    }

    /**
     * The words a person uses to set a weapon going (#37/#99). A closed list, because every one of them is a
     * word some other work also owns: a line is cast, water is drawn, a kiln is fired, flint is struck, a log
     * is thrown on the fire, a pack is slung over a shoulder, an axe is swung at a tree. What makes them safe
     * is never the verb — it is the second half of {@link #anAttackWithAWeaponInHand}, which asks whether the
     * rest of the sentence names a weapon this Chronicle is actually carrying. A kiln is not a weapon.
     */
    private static final java.util.Set<String> ATTACK_VERBS = java.util.Set.of(
        "shoot", "shoots", "shot", "loose", "looses", "nock", "nocks", "draw", "draws", "aim", "aims",
        "throw", "throws", "hurl", "hurls", "cast", "casts", "fling", "flings", "pelt", "pelts", "lob", "lobs",
        "sling", "slings", "swing", "swings", "stab", "stabs", "thrust", "thrusts", "jab", "jabs",
        "strike", "strikes", "club", "clubs", "bash", "bashes", "smash", "smashes", "launch");
        // NOT "fire". Measured: it made `spin the fire bow` a hunt — strip the verb and "spin the bow" names
        // the Hunting bow in the pack, so a fire drill became an attack. The catalogue leads 22 recipe keywords
        // with "fire" (a kiln firing, a fire-hardened point), nobody in this era fires a bow, and no sentence
        // this rule exists for needs it.

    /**
     * Whether the sentence sets a weapon the Chronicle is carrying against something (#37/#99).
     *
     * <p>THE HUNT READS THE QUARRY AND NOTHING READS THE WEAPON. {@code WildlifeEncounterService} carries a
     * fully wired fight — archery only with an arrow nocked, a sling that turns a lobbed stone into a cast, an
     * atlatl that adds its leverage only when there is a dart, the whole stone→copper→bronze→iron→steel edge
     * ladder — and every bit of it was reachable only by naming the animal. Measured live, with a bow, arrows,
     * a javelin, a sling, a spear, an axe and a club all carried and an ox herd standing in the chunk:
     *
     * <pre>
     * throw the spear at the ox  -&gt; CONFRONT_WILDLIFE  SUCCEEDED  "The struggle ends in the wet earth."
     * throw the spear            -&gt; UNKNOWN
     * shoot the bow              -&gt; offered to ASSEMBLE a bow
     * loose an arrow             -&gt; "You have not got enough fletched shaft"
     * hurl the javelin           -&gt; "This work needs heat, and none is within reach"
     * sling a stone              -&gt; EQUIP SUCCEEDED, "You settle the Sling stone into place."
     * </pre>
     *
     * <p>The same spear, in the same hand, one named animal apart. A hunter says what they are doing it with.
     *
     * <p>THE VERB IS STRIPPED BEFORE THE THING IS READ, because several of these words are both. {@code sling
     * the pack over my shoulder} names a sling and means a shoulder; {@code sling a stone} names a stone and
     * means the weapon. Removing the leading verb first tells them apart with no second list of exceptions —
     * and it is why {@code club it} is left alone: strip the verb and nothing is named, which is the honest
     * reading of a sentence that names neither a weapon nor a target.
     *
     * <p>A WEAPON THAT IS ALSO A WORKING TOOL NEEDS THE ANIMAL NAMED. The catalogue draws this line itself:
     * nine of its thirty-six weapons have a {@code tool_profile} row — every axe, the hammers and mauls, the
     * hand axe, the field stone — and the other twenty-seven are weapons and nothing else. So {@code swing the
     * axe at the tree} stays felling and {@code swing the club} is a fight, decided by data rather than by a
     * list of exceptions written here and left behind by the next migration.
     */
    @Transactional(readOnly = true)
    public boolean anAttackWithAWeaponInHand(String actionText) {
        int verbAt = attackVerbAt(actionText);
        if (verbAt < 0) return false;
        if (makingVerbStandsBefore(actionText, verbAt)) return false;
        if (isARecipesOwnName(actionText)) return false;
        return anAttackNaming(actionText, weaponsCarriedForNaming());
    }

    /** The verb each recipe is asked for by, kept for an hour — see {@link #makingVerbStandsBefore}. */
    private volatile java.util.Set<String> makingVerbs = java.util.Set.of();
    private volatile Instant makingVerbsRead = Instant.EPOCH;

    /**
     * MAKING IS NOT DOING: whether a word that asks for a thing to be MADE stands in front of the attack verb.
     *
     * <p>Measured, after the first cut of this rule shipped nothing but the verbs: {@code shape a sling stone}
     * answered with a dead animal, because "sling" is a word this rule attacks with and also part of the name
     * of the thing being made. Strip the verb and "shape a stone" names the sling stone in the pack.
     *
     * <p>The first guard tried was {@link #actionMatchesProcess}, and MEASUREMENT KILLED IT: that matcher
     * answers yes for {@code loose an arrow} and {@code hurl the javelin} — it agrees on the subject word and
     * calls them work — which is the very defect this rule exists to end. A guard that cannot tell an arrow
     * being loosed from an arrow being fletched hands the defect straight back.
     *
     * <p>So the vocabulary is the one the recipes ask for themselves, and the catalogue states it in its own
     * keywords: A WORD FOLLOWED BY AN ARTICLE IN A RECIPE'S KEYWORD IS THAT RECIPE'S VERB. "make a sling",
     * "shape a sling stone", "knot an arm sling", "twist a carrying sling" — 215 verbs, and the same shape
     * leaves the noun-led keywords ("arm sling", "leather sling", "bow stave") out, which is what makes it
     * usable. None of shoot, loose, nock, hurl, sling or draw is among them; shape, twist, knot, sew and spin
     * all are. A recipe added by a later migration is covered without anything here being edited.
     *
     * <p>BEFORE, not merely present: {@code cast the spear} and {@code sling a stone} open with a word that is
     * both, and nothing stands in front of it. {@code forge a point then throw it} opens by naming the work.
     */
    private boolean makingVerbStandsBefore(String actionText, int verbAt) {
        if (verbAt == 0) return false;
        if (java.time.Duration.between(makingVerbsRead, Instant.now()).compareTo(java.time.Duration.ofHours(1)) >= 0
            || makingVerbs.isEmpty()) {
            try {
                makingVerbs = java.util.Set.copyOf(jdbc.queryForList(
                    "SELECT DISTINCT split_part(trim(k),' ',1) FROM (" +
                    "  SELECT trim(unnest(string_to_array(keywords,','))) k FROM material_process" +
                    ") said WHERE split_part(trim(k),' ',2) IN ('a','an','the','some','two','one','into','out','down','up')",
                    String.class));
                makingVerbsRead = Instant.now();
            } catch (RuntimeException couldNotRead) {
                return false; // A classifier that cannot read the catalogue holds nothing against the words.
            }
        }
        String[] said = actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        for (int i = 0; i < verbAt && i < said.length; i++) if (makingVerbs.contains(said[i])) return true;
        return false;
    }

    /**
     * Where the first attack verb stands in the sentence, or -1. Cheap, so the DB is spared every other action.
     *
     * <p>A WORD AFTER "MY" IS A THING, NOT A DOING. Measured live, and it answered with a dead animal:
     * {@code my spear and my bow and my sling} -&gt; CONFRONT_WILDLIFE, SUCCEEDED, a kill — because "sling" is
     * the one word in that sentence this rule knows as a verb, and striking it out leaves a spear and a bow
     * behind. I had written in the suite that the camp stocktake claims such a sentence first; it does not
     * ({@code what am i carrying} is claimed, a bare list is not), so the reassurance was false and the limit
     * was reachable in play. A determiner in front settles it: there is no sentence in which "my sling" is
     * someone slinging something.
     */
    private static int attackVerbAt(String actionText) {
        if (actionText == null) return -1;
        String[] said = actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        for (int i = 0; i < said.length; i++)
            if (ATTACK_VERBS.contains(said[i]) && !(i > 0 && DETERMINERS.contains(said[i - 1]))) return i;
        return -1;
    }

    /** Every phrase the catalogue advertises, normalised, kept for an hour — see {@link #isARecipesOwnName}. */
    private volatile java.util.Set<String> recipeNames = java.util.Set.of();
    private volatile Instant recipeNamesRead = Instant.EPOCH;

    /**
     * A SENTENCE THAT IS A RECIPE'S OWN NAME IS A REQUEST FOR THAT RECIPE.
     *
     * <p>Found by holding the rule against the whole catalogue before pushing rather than after a 50-minute
     * CI round: sixty catalogue phrases contain one of these verbs, and six of them this rule would have
     * taken. They are the ones where the verb stands in NOUN position inside the recipe's own name, so no
     * making verb precedes it to be caught by {@link #makingVerbStandsBefore}:
     *
     * <pre>
     * sling stone / sling stone pouch / shot sling / stone club / stone sling / stone-headed club
     * </pre>
     *
     * <p>Strip "sling" from "sling stone" and what is left names the Sling stone in the pack — so asking for
     * one to be made would have thrown it at something instead. The same reading also settles the one case a
     * verb list could never reach: {@code cast a bronze spear} opens with a word that is both a casting and a
     * throwing, and a bronze spear in the pack is no reason to refuse to found another.
     *
     * <p>Whole sentence, not substring. {@code cast the spear} is not a recipe's name and stays a throw.
     */
    boolean isARecipesOwnName(String actionText) {
        if (java.time.Duration.between(recipeNamesRead, Instant.now()).compareTo(java.time.Duration.ofHours(1)) >= 0
            || recipeNames.isEmpty()) {
            try {
                recipeNames = java.util.Set.copyOf(everyRecipeName());
                recipeNamesRead = Instant.now();
            } catch (RuntimeException couldNotRead) {
                return false; // A classifier that cannot read the catalogue holds nothing against the words.
            }
        }
        return recipeNames.contains(
            actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim());
    }

    /**
     * A SENTENCE THAT IS A RECIPE'S OWN NAME, AND THAT THE CATALOGUE CAN ANSWER, BELONGS TO THE CATALOGUE (#37).
     *
     * <p>Asked at the top of {@code ChronicleActionService.classify}, where it stands the Java intent chain
     * aside. The chain matches on raw substrings and has no word boundaries, so a hundred and twenty-six
     * branches written for other sentences were quietly claiming phrases the catalogue advertises. Every one of
     * these is a keyword of the recipe named beside it, measured through a running stack:
     *
     * <pre>
     * slake the quicklime           -&gt; DRINK               slake_lime_mortar
     * drop spindle                  -&gt; DROP                make_drop_spindle
     * recover the iron              -&gt; PICK_UP             reforge_iron_scrap
     * fix a meal                    -&gt; REPAIR_ITEM         cook_greens
     * ox yoke                       -&gt; JUDGE_HAULAGE       make_draft_yoke
     * hone stone / honing kit       -&gt; REPAIR_ITEM         dress_whetstone / assemble_sharpening_kit
     * make a tracking marker bundle -&gt; TRACK               make_tracking_marker_bundle
     * water dipper                  -&gt; COLLECT_WATER       carve_water_ladle
     * covered basket                -&gt; CLOSE_CONTAINER     weave_lidded_basket
     * take the flesh off            -&gt; UNEQUIP             (off, inside a hide-scraping phrase)
     * </pre>
     *
     * <p><b>AND THE CATALOGUE HAS TO BE ABLE TO KEEP THE PROMISE.</b> This is the half that makes the rule
     * safe, and it is why the question is asked here as one thing rather than in two places. Eight of the
     * sixty-six phrases a Java intent claims resolve to NOTHING even with the whole catalogue in play —
     * {@code dress rubble}, {@code fix the dye}, {@code hang it to dry}, {@code take the flesh off}, and the
     * bare verbs {@code fix}, {@code dress}, {@code carve}, {@code reinforce}. Standing the Java intent aside
     * for those would trade a wrong answer for no answer, which is worse: they are a missing subject term, data
     * work, not a routing defect. So the handoff happens only where a process actually answers.
     *
     * <p>That second half also settles the bare verbs with no list of exceptions and no word count. 273 of the
     * catalogue's 2,337 keywords are a single word; a bare verb names no material, so no process's subject gate
     * passes and the handoff never fires. {@code fix} stays a repair and {@code dress} stays getting dressed.
     *
     * <p>{@link #actionMatchesProcess} is the authority asked, which is the same authority {@code runProcess}
     * will use a moment later — so a yes here is a promise the next step keeps. An assembly's own name is
     * covered too without a second rule: {@code classify} returning UNKNOWN falls through to
     * {@code AssemblyService.advance} BEFORE {@code runProcess}, so {@code build a lime kiln} and
     * {@code reed screen} reach the same ADVANCE_ASSEMBLY they always did, by the other road.
     */
    @Transactional(readOnly = true)
    public boolean aRecipesOwnNameTheCatalogueCanAnswer(String actionText) {
        return isARecipesOwnName(actionText) && actionMatchesProcess(actionText);
    }

    /** Every phrase the catalogue advertises, already normalised. Overridden in the suite's DB-free harness. */
    protected java.util.List<String> everyRecipeName() {
        return jdbc.queryForList(
            "SELECT DISTINCT regexp_replace(lower(trim(k)), '[^a-z0-9]+', ' ', 'g') FROM (" +
            "  SELECT trim(unnest(string_to_array(keywords,','))) k FROM material_process" +
            "  UNION ALL SELECT trim(unnest(string_to_array(keywords,','))) FROM assembly_definition" +
            ") said", String.class);
    }

    /** The words that make the next one a thing. Kept apart from REQUEST_WORDS, which holds verbs of its own. */
    private static final java.util.Set<String> DETERMINERS = java.util.Set.of(
        "the", "a", "an", "my", "mine", "our", "your", "their", "his", "her", "its", "this", "that", "these",
        "those", "some", "any", "another", "other", "each", "both", "no", "every");

    /**
     * The reading itself, over a list of {display_name, item_key} pairs — pure, so the suite can hold it to
     * account on the real matcher rather than on a copy of its reasoning.
     */
    static boolean anAttackNaming(String actionText, java.util.List<String[]> weaponsCarried) {
        if (actionText == null || weaponsCarried.isEmpty()) return false;
        String[] said = actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        int verbAt = attackVerbAt(actionText);
        if (verbAt < 0) return false;
        StringBuilder rest = new StringBuilder();
        for (int i = 0; i < said.length; i++) if (i != verbAt) rest.append(said[i]).append(' ');
        for (String[] w : weaponsCarried) if (howWellNamed(rest.toString(), w[0], w[1]) >= 1) return true;
        return false;
    }

    /**
     * Whether the sentence asks for a thing called {@code word} to be MADE, rather than used or worn (#37).
     *
     * <p>CI caught the reason this exists, and it is the second time the same guard has been the wrong one.
     * The sling rule in the classifier stood aside for {@link #actionMatchesProcess}, and that matcher says
     * yes to any sentence merely naming something a recipe can produce — so
     * {@code I sling the burden frame on my back} stopped being an equip and fell through to the burden-frame
     * recipe, answering <i>"You have not got enough dry branch within reach"</i> about a frame the Chronicle
     * had just finished lashing. The local suite could never have caught it: that test is a DB-backed
     * integration test and those skip here.
     *
     * <p>So the question is asked precisely instead: a making verb standing in front of the word, or the
     * whole sentence being a recipe's own name. {@code make a sling}, {@code knot an arm sling} and
     * {@code twist a carrying sling} are makings; {@code leather sling} and {@code shot sling} are recipes'
     * names; {@code sling the burden frame on my back} and {@code put on the sling} are neither.
     */
    @Transactional(readOnly = true)
    public boolean asksForOneToBeMade(String actionText, String word) {
        if (actionText == null) return false;
        if (isARecipesOwnName(actionText)) return true;
        String[] said = actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim().split(" ");
        for (int i = 0; i < said.length; i++)
            if (said[i].equals(word)) return makingVerbStandsBefore(actionText, i);
        return false;
    }

    /** Every weapon-and-nothing-else this Chronicle is carrying. Overridden in the suite's DB-free harness. */
    protected java.util.List<String[]> weaponsCarriedForNaming() {
        UUID chronicle = activeChronicle();
        return jdbc.query(
            "SELECT w.display_name, i.item_key FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "JOIN weapon_profile p ON p.item_key=i.item_key LEFT JOIN tool_profile t ON t.item_key=i.item_key " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND t.item_key IS NULL " +
            // ...and under every other name the thing truly answers to (#1128/V520), so `throw my stone spear at
            // the boar` reaches the fight exactly as `throw my primitive spear at the boar` does.
            "UNION ALL SELECT s.spoken_name, i.item_key FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "JOIN weapon_profile p ON p.item_key=i.item_key LEFT JOIN tool_profile t ON t.item_key=i.item_key " +
            "JOIN item_spoken_name s ON s.item_key=i.item_key " +
            "WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND t.item_key IS NULL",
            (rs, n) -> new String[]{rs.getString(1), rs.getString(2)}, chronicle, chronicle);
    }

    /**
     * Every species this keeper still has standing (#37/#99).
     *
     * <p>Pulled out so the two questions the classifier asks of a keeper's flock - <i>do you keep THIS?</i> and
     * <i>do you keep ANYTHING?</i> - cannot answer from different data. Both are needed to route a slaughter:
     * the first for {@code kill the ox}, the second for {@code cull the herd}, which names no species at all.
     *
     * <p>TWO FILTERS WERE MISSING FROM THE ONLY READER THERE WAS. {@code released_at IS NULL} is how V439
     * records that a keeping has ended, and every other reader of {@code wildlife_bond} - turning stock out,
     * bringing them in, counting the head at pasture - filters on it. This one did not, so a keeper whose
     * keeping had ended still "kept" the animal as far as the classifier was concerned. And
     * {@code population_count > 0} is the other half of the same honesty: a bond whose animals have all been
     * taken by raids, or eaten by their keeper, is a bond to an empty herd. Neither mattered before a keeper
     * could end a keeping on purpose; both matter now.
     */
    @Transactional(readOnly = true)
    public java.util.List<String> keptSpecies() {
        return jdbc.queryForList(
            "SELECT DISTINCT wp.species_key FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN chronicle c ON c.id = wb.chronicle_id AND c.life_state = 'LIVING' " +
            "WHERE wb.bond_stage = 'TAMED' AND wb.released_at IS NULL AND wp.population_count > 0",
            String.class);
    }

    /**
     * Whether this keeper keeps anything at all (#37/#99).
     *
     * <p>Read by the slaughter rule for the sentences that name no species: {@code cull the herd},
     * {@code kill one of my animals}, {@code slaughter one of the flock}. Those are the keeper's words for
     * their own stock and they have to reach the act - the generic word for a thing has to reach it, or the
     * act only exists for whoever already knows the catalogue. But they are only the keeper's words if there
     * IS a flock: without this, {@code kill one of the animals} said by a hunter with nothing of their own
     * would be taken off the hunt and answered with a refusal about stock they never had.
     */
    @Transactional(readOnly = true)
    public boolean keepsAnyStock() {
        return !keptSpecies().isEmpty();
    }

    @Transactional(readOnly = true)
    public boolean keepsSuchABeast(String actionText) {
        if (actionText == null || actionText.isBlank()) return false;
        for (String key : keptSpecies()) if (saidAsASpeciesName(actionText, key)) return true;
        return false;
    }

    /**
     * Whether this ground carries a named mineral at all — the question {@code gatherMineral} answers with a
     * ROLL (#887).
     *
     * <p>Searching is a search: {@code gatherMineral} multiplies the mineral's rarity by 0.75 when it was
     * asked for by name, so a failed attempt means "you did not find a patch", not "there is none". A caller
     * that reads a failure as absence tells the player the ground is empty when the survey has just named a
     * material on it, which is the whole of #887. Ask this first, and the refusal can say which it was.
     *
     * <p>Affinity and province, exactly as the gather applies them: a province NARROWS, so a mineral with one
     * is here only if its site is here too, and a mineral without one is gated by affinity alone.
     */
    @Transactional(readOnly = true)
    public boolean mineralLiesHere(UUID location, String mineralKey) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM mineral_definition md, world_chunk c WHERE c.id=? AND md.mineral_key=? " +
            "  AND (md.biome_affinity ILIKE '%' || c.biome || '%' " +
            "       OR EXISTS (SELECT 1 FROM ecology_site s WHERE s.chunk_id=c.id AND s.site_category='RESOURCE' " +
            "                    AND lower(s.site_kind) LIKE '%clay%' AND md.biome_affinity ILIKE '%CLAY_DEPOSIT%')) " +
            "  AND (NOT EXISTS (SELECT 1 FROM mineral_province p WHERE p.mineral_key = md.mineral_key) " +
            "       OR EXISTS (SELECT 1 FROM mineral_province p JOIN ecology_site s ON s.site_kind = p.site_kind " +
            "                    WHERE p.mineral_key = md.mineral_key AND s.chunk_id = c.id)))",
            Boolean.class, location, mineralKey));
    }

    @Transactional
    public String[] gatherMineral(UUID chronicle, UUID location, String actionText, Instant occurredAt) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        String v = actionText.toLowerCase(java.util.Locale.ROOT);

        // A chunk carrying a resource deposit reads as that deposit for mineral affinity, on top of
        // its underlying biome: a salt flat is a SALT_DEPOSIT, a clay bank a CLAY_DEPOSIT. This is
        // what makes the SALT_DEPOSIT affinity resolve to the salt sites the generator already places
        // (a saline spring/flat), so rock salt is gatherable there and not only on the oceanside.
        java.util.List<String> affinity = new java.util.ArrayList<>();
        if (biome != null) affinity.add("%" + biome + "%");
        for (String deposit : jdbc.queryForList(
                "SELECT DISTINCT CASE WHEN lower(site_kind) LIKE '%salt%' THEN 'SALT_DEPOSIT' " +
                "WHEN lower(site_kind) LIKE '%clay%' THEN 'CLAY_DEPOSIT' END FROM ecology_site " +
                "WHERE chunk_id=? AND site_category='RESOURCE' AND (lower(site_kind) LIKE '%salt%' OR lower(site_kind) LIKE '%clay%')",
                String.class, location)) {
            affinity.add("%" + deposit + "%");
        }
        String affinityOr = affinity.stream().map(a -> "biome_affinity ILIKE ?").collect(java.util.stream.Collectors.joining(" OR "));

        // #160 geology: a broad biome label is not a deposit. A mineral with a province in mineral_province is
        // found ONLY on a chunk carrying its own site, on top of its affinity — both conditions, so a province
        // narrows and never widens. A mineral with no province is gated by affinity alone exactly as before,
        // which is what keeps flint, stone, clay, sand, iron and copper working as they always have.
        java.util.List<Object> args = new java.util.ArrayList<>(affinity);
        args.add(location);
        java.util.List<java.util.Map<String,Object>> here = jdbc.queryForList(
            "SELECT mineral_key, display_name, rarity, tool_required, yield_min, yield_max FROM mineral_definition md " +
            "WHERE (" + affinityOr + ") AND (" +
            "  NOT EXISTS (SELECT 1 FROM mineral_province p WHERE p.mineral_key = md.mineral_key) " +
            "  OR EXISTS (SELECT 1 FROM mineral_province p JOIN ecology_site s ON s.site_kind = p.site_kind " +
            "              WHERE p.mineral_key = md.mineral_key AND s.chunk_id = ?)) " +
            "ORDER BY rarity DESC", args.toArray());

        java.util.Map<String,Object> target = here.stream()
            .filter(m -> com.devosphere.draugr.narration.Words.names(v, (String)m.get("mineral_key"))
                || com.devosphere.draugr.narration.Words.word(v, ((String)m.get("display_name")).toLowerCase()))
            .findFirst().orElse(null);

        // Asking by name for something whose province is elsewhere must say so. A gate that answers "nothing but
        // dirt" teaches the player that the mineral does not exist; one that names the ground it belongs to
        // teaches them what to look for, which is the whole value of binding a mineral to its geology.
        if (target == null) {
            for (java.util.Map<String,Object> m : jdbc.queryForList(
                    "SELECT DISTINCT md.mineral_key, md.display_name, p.site_kind FROM mineral_definition md " +
                    "JOIN mineral_province p ON p.mineral_key = md.mineral_key " +
                    "WHERE NOT EXISTS (SELECT 1 FROM ecology_site s WHERE s.chunk_id=? AND s.site_kind=p.site_kind)", location)) {
                String askedKey = (String) m.get("mineral_key"), askedName = (String) m.get("display_name");
                if (!com.devosphere.draugr.narration.Words.names(v, askedKey)
                    && !com.devosphere.draugr.narration.Words.word(v, askedName.toLowerCase(java.util.Locale.ROOT))) continue;
                return new String[]{"FAILED", "You work over the ground looking for " + askedName.toLowerCase(java.util.Locale.ROOT)
                    + ". It does not come out of country like this — it comes from a " + ((String) m.get("site_kind")).toLowerCase(java.util.Locale.ROOT)
                    + ", and there is none here."};
            }
        }

        if (here.isEmpty())
            return new String[]{"FAILED", "You turn over what stone there is. This ground has nothing in it but dirt."};

        boolean named = target != null;
        if (target == null) target = here.get(0);

        String key = (String) target.get("mineral_key");
        String name = (String) target.get("display_name");
        String tool = (String) target.get("tool_required");
        if (tool != null && !hasCuttingTool(chronicle) && !hasAtLeast(chronicle,"stone_hammer",1) && !hasAtLeast(chronicle,"primitive_pickaxe",1) && !hasAtLeast(chronicle,"bronze_pickaxe",1) && !hasAtLeast(chronicle,"iron_pickaxe",1) && !hasAtLeast(chronicle,"granite_cobble",1) && !hasAtLeast(chronicle,"basalt_cobble",1))
            return new String[]{"FAILED", "The " + name.toLowerCase() + " is locked in the rock, and you have nothing to break it free with."};

        // #181 finite deposits: a seam holds only so much. If this ground has already been worked out for this
        // mineral, it gives nothing more here — fresh ground must be found. A seam not yet recorded is lazily full.
        Integer remainingHere = jdbc.query("SELECT remaining_units FROM mineral_deposit WHERE chunk_id=? AND mineral_key=?",
            rs -> rs.next() ? rs.getInt(1) : null, location, key);
        if (remainingHere != null && remainingHere <= 0)
            return new String[]{"FAILED", "The " + name.toLowerCase() + " here is worked out — the seam is spent, and you will have to find fresh ground for more."};

        // Searching for one specific mineral is harder than taking what is plainly there.
        double chance = ((Number) target.get("rarity")).doubleValue() * (named ? 0.75 : 1.0);
        if (Math.random() > chance)
            return new String[]{"FAILED", named
                ? "You work along the rock looking for " + name.toLowerCase() + ", turning over what looks promising. None of it is."
                : "You search the stone for a long while and come away with nothing worth carrying."};

        int lo = ((Number)target.get("yield_min")).intValue(), hi = ((Number)target.get("yield_max")).intValue();
        int want = lo + (hi > lo ? (int)(Math.random()*(hi-lo+1)) : 0);
        int room = capacityHeadroomUnits(chronicle, key);
        int take = Math.min(want, room);
        // A seam cannot give more than it still holds — the last working of it takes only what is left.
        if (remainingHere != null) take = Math.min(take, remainingHere);
        if (take <= 0) return new String[]{"FAILED", "You find what you were after and cannot carry another thing."};
        // Minerals are the quality materials — tool stone, flint — that seed the craft chains, so a
        // careful, deliberate search selects a FINE nodule while a careless one turns up poor stock.
        // This is the reachable source of FINE-grade inputs: careful gathering here, then careful work
        // downstream, is what lets a chain finish FINE rather than being capped at SOUND.
        QualityGrade grade = QualityGrade.attempt(actionText);
        // A metal pickaxe (bronze/iron) breaks the nodule out whole where a cobble or a stone hammer crushes it, so
        // a worker with one wins a finer stone — the same bounded one-grade lift a workstation gives, capped at FINE.
        // The smelted metal earning better ore, closing the extraction loop (#180): finer ore -> finer metal -> finer tools.
        if (hasAtLeast(chronicle,"bronze_pickaxe",1) || hasAtLeast(chronicle,"iron_pickaxe",1)) grade = grade.up();
        for (int i = 0; i < take; i++) {
            UUID id = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, name, chronicle);
            jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state,quality_grade) VALUES (?,?,'SOUND',?)", id, key, grade.name());
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'GATHERED',jsonb_build_object('mineral',?,'biome',?,'grade',?))", id, Timestamp.from(occurredAt), key, biome, grade.name());
        }
        assertCarryCapacity(chronicle);
        // #181: draw the seam down by what was taken. The first working of this ground records the deposit at full;
        // thereafter it is decremented, and floored at zero so it reads as worked out next time.
        int seam = mineralSeedFor(location, key, ((Number) target.get("rarity")).doubleValue());
        // Ground already opened gives up more of whatever is in it (#158). A quarry or a worked outcrop is rock
        // that has been broken into and left with a face standing, so the seam runs further before it is worked
        // out. Deliberately indifferent to WHICH mineral: what a quarry gives you is access to the rock, and
        // everything here is in that rock — a limestone face does not know it is supposed to withhold the flint.
        //
        // This is what makes those sites worth placing at all, and the state it corrects was worse than nothing.
        // The two "Stone outcrop" markers the world has always placed were not inert: a RESOURCE site raises the
        // gathering profile by 12, but ResourceEcologyService applies that to plant_fiber, wild_berries and
        // dry_branch only. Mineral richness came from mineralSeedFor(chunk, mineral, rarity) alone and took no
        // account of sites at all. So an outcrop made the BERRIES better and the STONE no better whatever — it
        // enriched everything except the one thing it is named for.
        if (stoneWorkingsAt(location)) seam = (int) Math.round(seam * 1.6);
        jdbc.update("INSERT INTO mineral_deposit (chunk_id, mineral_key, remaining_units) VALUES (?,?,?) " +
            "ON CONFLICT (chunk_id, mineral_key) DO UPDATE SET remaining_units = GREATEST(0, mineral_deposit.remaining_units - ?)",
            location, key, Math.max(0, seam - take), take);
        return new String[]{"SUCCEEDED", "You work it loose and turn it over in your hand: " + name.toLowerCase() + (take > 1 ? ", and more of it nearby." : ".")};
    }

    /**
     * Sew or weave a garment. Hide and fur come off animals the chronicle killed;
     * a woven tunic comes off the plants they gathered. Cutting work needs a blade.
     * The garment is created worn-ready but not equipped — putting it on is the
     * player's own decision, through EQUIP.
     *
     * @return [outcome, narration]
     */
    @Transactional
    public String[] craftGarment(UUID chronicle, String actionText, Instant occurredAt) {
        String v = actionText.toLowerCase(java.util.Locale.ROOT);
        record Pattern(String itemKey, String name, String hideKind, int hides, int fiber, boolean needsBlade) { }
        Pattern p =
            v.contains("cloak") || v.contains("fur")       ? new Pattern("fur_cloak",    "Fur cloak",     "pelt", 2, 1, true)
          : v.contains("legging") || v.contains("trouser") ? new Pattern("hide_leggings","Hide leggings", "hide", 1, 1, true)
          : v.contains("boot") || v.contains("shoe")       ? new Pattern("hide_boots",   "Hide boots",    "hide", 1, 1, true)
          : v.contains("tunic") || v.contains("woven")     ? new Pattern("fiber_tunic",  "Woven tunic",   null,   0, 6, false)
          : v.contains("coat") || v.contains("jacket") || v.contains("garment") || v.contains("cloth") || v.contains("wear")
                                                           ? new Pattern("hide_coat",    "Hide coat",     "hide", 2, 1, true)
          :                                                  null;
        // A BLANKET IS NOT A COAT (#1125). Anything unrecognised used to become a hide coat, so "craft a fibre
        // blanket" and "craft a bark shoulder cape" were answered with the skins a coat wants. The coat stays the
        // answer to a request for a coat, or for clothing in general; anything else is told what this makes.
        if (p == null)
            return new String[]{"FAILED", "Cutting and stitching garments here makes a hide coat, hide leggings, hide boots, a fur cloak or a woven tunic, and what you named is none of those."};

        if (p.needsBlade() && !hasCuttingTool(chronicle))
            return new String[]{"FAILED", "You lay the material out and reach for something to cut it with. You have no blade."};

        // Pelts are warmer than plain hide, so a cloak asks for them specifically;
        // anything else takes whatever skin is to hand.
        // Any worked skin or cloth serves as garment material; a fur cloak still asks for pelts specifically,
        // but a coat/tunic/leggings/boots take tanned leathers and woven/felted cloth as well as raw hide.
        java.util.List<String> hideKeys = "pelt".equals(p.hideKind())
            ? java.util.List.of("wolf_pelt","bear_pelt","fox_pelt","lynx_pelt","rabbit_pelt","dire_wolf_pelt")
            : java.util.List.of("animal_hide","deer_hide","boar_hide","troll_hide","wolf_pelt","bear_pelt","fox_pelt","lynx_pelt","rabbit_pelt",
                                "fish_skin_leather","leather_offcut","snake_skin","wool_cloth","felt_sheet","textile_material","leather_boot_sole","dyed_cloth");

        int haveHides = 0;
        for (String k : hideKeys) { Integer n = jdbc.queryForObject(
            "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object n ON n.id=ic.item_id WHERE n.lifecycle_state='ACTIVE') SELECT COUNT(*) FROM reachable r JOIN item_instance i ON i.object_id=r.id WHERE i.item_key=?",
            Integer.class, chronicle, k); haveHides += n == null ? 0 : n; }

        if (haveHides < p.hides())
            return new String[]{"FAILED", p.hides() == 0 ? "You have nothing to work with." :
                "You spread out what skins you have and turn them over. There is not enough here to make " + p.name().toLowerCase() + " that would cover anything."};
        if (!hasAtLeast(chronicle, "plant_fiber", p.fiber()) && !hasAtLeast(chronicle, "animal_sinew", p.fiber()) && !hasAtLeast(chronicle, "fiber_cordage", p.fiber())
                && !hasAtLeast(chronicle, "silk_fiber", p.fiber()) && !hasAtLeast(chronicle, "spider_silk_thread", p.fiber()))
            return new String[]{"FAILED", "The pieces sit together well enough, but you have nothing to stitch them with."};

        int taken = 0;
        for (String k : hideKeys) { while (taken < p.hides() && consumeOne(chronicle, k, occurredAt)) taken++; if (taken >= p.hides()) break; }
        for (int i = 0; i < p.fiber(); i++)
            if (!consumeOne(chronicle,"animal_sinew",occurredAt) && !consumeOne(chronicle,"fiber_cordage",occurredAt)
                    && !consumeOne(chronicle,"silk_fiber",occurredAt) && !consumeOne(chronicle,"spider_silk_thread",occurredAt))
                consumeOne(chronicle,"plant_fiber",occurredAt);

        createCarriedItem(chronicle, p.itemKey(), p.name(), occurredAt, "CRAFTED");
        return new String[]{"SUCCEEDED", "You work the material to shape and stitch it closed. The " + p.name().toLowerCase() + " is finished, and it is warm in the hand."};
    }

    /** Above this a want is worth naming, well before {@link #NOT_IN_CONDITION} stops the animal doing anything. */
    private static final int WORTH_NAMING = 25;

    /**
     * What a beast can be HELD with (#106).
     *
     * <p>{@code animal_restraint} is a wired mechanic that no sentence could reach: the best piece a keeper
     * CARRIES eases the handling while a bad-tempered beast is worked on, they do not stack — enough rope would
     * otherwise be as good as a milking stanchion, and nobody would raise the building — and a broken one holds
     * nothing. It works by being had, not by being fastened.
     *
     * <p>So there is no restrained state in this world, and this answer does not pretend there is one. "Hobble
     * the goat" is told what the keeper actually has for it and what that actually does, and when they have
     * nothing, which makeable things would answer. An invented <i>"the hobble is now on"</i> would change nothing
     * and say that it had, which is the defect this ticket is full of.
     */
    @Transactional(readOnly = true)
    public String holdingAnswer(UUID chronicle) {
        java.util.Map<String,Object> best = jdbc.query(
            "SELECT r.item_key, r.eases_handling_by, r.strains FROM animal_restraint r " +
            "WHERE EXISTS (SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id = w.id " +
            "               WHERE w.current_owner_id = ? AND w.lifecycle_state = 'ACTIVE' " +
            "                 AND i.item_key = r.item_key AND i.condition_state <> 'BROKEN') " +
            "ORDER BY r.eases_handling_by DESC LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("key", rs.getString(1), "eases", rs.getInt(2), "strains", rs.getBoolean(3)) : null,
            chronicle);
        if (best == null) {
            java.util.List<String> made = jdbc.queryForList(
                "SELECT DISTINCT replace(r.item_key,'_',' ') FROM animal_restraint r " +
                "JOIN material_process mp ON mp.output_item_key = r.item_key ORDER BY 1", String.class);
            String none = "You have nothing to hold a beast with. A hand on the head is a hand on the head, and a "
                + "grown animal that decides otherwise goes where it likes.";
            return made.isEmpty() ? none
                : none + " What would answer: " + joinAnd(made) + " — and each of them can be made.";
        }
        String held = ((String) best.get("key")).replace('_', ' ');
        return "You have a " + held + " to hand, and with it the work on a beast is possible rather than a wrestle. "
            + (Boolean.TRUE.equals(best.get("strains"))
               ? "It takes the animal's weight when it throws itself about, which is why it wears out."
               : "It was made to be pulled against, so the struggle does the animal no harm.")
            + " It holds while you have it; there is nothing to fasten and nothing to undo.";
    }

    /**
     * How many BEASTS, not how many bonds (#37/V450). A bond is a group — four goats under one row — so
     * counting rows told a keeper with a herd of four that they had driven out "the one beast". The welfare
     * report has always counted head; so do these.
     */
    private int headAtPasture(UUID chronicle, boolean out) {
        Integer n = jdbc.queryForObject(
            "SELECT COALESCE(SUM(wp.population_count),0) FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED' AND wb.released_at IS NULL " +
            "  AND wb.at_pasture_since IS " + (out ? "NOT NULL" : "NULL"), Integer.class, chronicle);
        return n == null ? 0 : n;
    }

    /**
     * Turn the stock out to grass (#37/V450).
     *
     * <p>Everything about keeping stock read one thing — whether a pen stood on the keeper's ground — so the
     * trade-off every stock-keeper in history makes twice a day was not the player's to make: a keeper who
     * raised a byre had their beasts in it always, and one on open grassland had them out always.
     * {@code let the animals out} reached nothing at all.
     *
     * <p>Out at grass they feed better, and the pen neither rests them nor keeps a wolf off them. The refusals
     * say which it is: nothing kept, or nothing that is in.
     */
    @Transactional
    public String[] turnOutStock(UUID chronicle, UUID location, Instant at) {
        Integer kept = jdbc.queryForObject(
            "SELECT COUNT(*) FROM wildlife_bond WHERE chronicle_id=? AND bond_stage='TAMED' AND released_at IS NULL",
            Integer.class, chronicle);
        if (kept == null || kept == 0)
            return new String[]{"FAILED", "You have no stock to turn out — nothing of yours to drive anywhere."};
        int out = jdbc.update(
            "UPDATE wildlife_bond SET at_pasture_since=? WHERE chronicle_id=? AND bond_stage='TAMED' " +
            "  AND released_at IS NULL AND at_pasture_since IS NULL", Timestamp.from(at), chronicle);
        if (out == 0) return new String[]{"FAILED", "They are already out at grass, every one of them."};
        int head = headAtPasture(chronicle, true);

        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        boolean grass = "GRASSLAND".equals(biome);
        boolean ripeStandHere = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM crop_stand cs WHERE cs.chunk_id=? AND cs.harvested=false)",
            Boolean.class, location));
        boolean fenced = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind AND ck.is_barrier " +
            "WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' AND cp.state='COMPLETED' " +
            "  AND cp.integrity_percent > 0)", Boolean.class, location));
        StringBuilder b = new StringBuilder("You open the way and drive them out — ")
            .append(head == 1 ? "the one beast" : "all " + head + " of them")
            .append(grass ? " — onto the grass, where they put their heads straight down and begin."
                          : " — though there is little enough here for them to eat; this is not pasture.");
        b.append(" Out at grass nothing shuts behind them: no pen rests them, and nothing stands between them "
               + "and whatever hunts at night.");
        if (ripeStandHere && !fenced)
            b.append(" And your own crop is standing on this ground with no fence round it, which they will "
                   + "find before you do.");
        return new String[]{"SUCCEEDED", b.toString()};
    }

    /**
     * Gather the stock off the grass and shut them in (#37/V450) — harder than turning them out, as anyone who
     * has done it at dusk knows.
     *
     * <p>Says plainly when there is nothing to shut them into: they come off the grass either way, because a
     * keeper can gather a herd without owning a byre, but what that is worth is told honestly.
     */
    @Transactional
    public String[] bringInStock(UUID chronicle, UUID location, Instant at) {
        Integer outside = jdbc.queryForObject(
            "SELECT COUNT(*) FROM wildlife_bond WHERE chronicle_id=? AND bond_stage='TAMED' " +
            "  AND released_at IS NULL AND at_pasture_since IS NOT NULL", Integer.class, chronicle);
        if (outside == null || outside == 0) {
            Integer kept = jdbc.queryForObject(
                "SELECT COUNT(*) FROM wildlife_bond WHERE chronicle_id=? AND bond_stage='TAMED' AND released_at IS NULL",
                Integer.class, chronicle);
            return new String[]{"FAILED", kept == null || kept == 0
                ? "You have no stock to bring in — nothing of yours is out there."
                : "They are already in; none of yours is out at grass."};
        }
        int head = headAtPasture(chronicle, true);
        jdbc.update("UPDATE wildlife_bond SET at_pasture_since=NULL WHERE chronicle_id=? AND bond_stage='TAMED' " +
                    "  AND released_at IS NULL AND at_pasture_since IS NOT NULL", chronicle);
        int[] room = theRoomTheStockHave(chronicle);
        StringBuilder b = new StringBuilder("You walk them in off the grass — ")
            .append(head == 1 ? "the one beast" : "all " + head + " of them").append('.');
        if (room[1] == 0)
            b.append(" There is nothing here to shut them into: they stand where you put them, and the night is "
                   + "the same night it would have been out at grass.");
        else if (room[0] > room[1])
            b.append(" The pens here hold ").append(room[1]).append(" between them and you have ").append(room[0])
             .append(" head to put in them, so they stand closer than is good for them.");
        else b.append(" The pens here have room for them, and behind a wall they will rest better and sleep safer "
                    + "— and eat what you bring them, not what grows.");
        return new String[]{"SUCCEEDED", b.toString()};
    }

    /**
     * How the stock are (#106). The plainest question a keeper asks, and nothing could answer it.
     *
     * <p><b>What the world already knew.</b> {@code wildlife_bond} carries hunger, thirst, fatigue and sickness on
     * every tamed beast; {@link #advanceDraftHunger} and {@link #advanceDraftThirst} move them every turn, the
     * haul formula weighs all three, breeding is gated on all four, and a thirsty beast gives less milk. Not one
     * sentence could ask after any of it. "How is the goat", "is the goat sick" and "check on the animals"
     * reached nothing at all, and <b>"water the animals" was answered "none of your draft beasts is hungry"</b> —
     * a question about thirst answered about appetite, by the only rule that would take the sentence.
     *
     * <p>Read-only, like {@link #breedingProspects} beside it: it reports the columns the tick maintains and
     * changes none of them. What relieves each want is named, because a keeper told their beast is thirsty and not
     * told that thirst falls on wet ground or at a watering station has been given a fact and no use for it.
     *
     * <p>When the sentence is about water, thirst is named first and named even when it is slight — "water the
     * animals" is an instruction, and the honest reply to it is what the animals' water actually depends on.
     */
    @Transactional(readOnly = true)
    public String[] stockWelfare(UUID chronicle, UUID location, String actionText) {
        String v = actionText == null ? "" : actionText.toLowerCase(java.util.Locale.ROOT);
        boolean aboutWater = v.contains("water") || v.contains("thirst") || v.contains("drink") || v.contains("trough");
        boolean aboutHolding = v.contains("tether") || v.contains("hobble") || v.contains("halter") || v.contains("tie up")
            || v.contains("lead the") || v.contains("catch the") || v.contains("hold the") || v.contains("restrain");

        java.util.List<java.util.Map<String,Object>> kinds = jdbc.queryForList(
            // MIN for the foot, not MAX: every other column here counts UP into trouble and hoof_condition counts
            // down out of it, so the animal that needs the keeper is the lowest one. The flag comes along so the
            // report can keep quiet about the feet of a bird (#106, V414).
            "SELECT wp.species_key, COALESCE(SUM(wp.population_count), 0) AS kept, MAX(wb.draft_hunger) AS hunger, MAX(wb.draft_thirst) AS thirst, " +
            "       MAX(wb.draft_fatigue) AS fatigue, MAX(wb.sickness) AS sickness, " +
            "       MIN(wb.hoof_condition) AS foot, bool_or(ws.feet_need_paring) AS has_feet " +
            "FROM wildlife_bond wb JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN wildlife_species ws ON ws.species_key = wp.species_key " +
            "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' " +
            // ASKING WHAT keptSpecies ASKS (#37/#99). Both reports left these two conditions out, so a keeper who
            // had RELEASED their stock went on being given reports about it, and a population worked down to
            // nothing was still named. keptSpecies — the shared reader for "does this keeper keep anything" —
            // has had both all along, so the reports disagreed with the very thing that decides whether there
            // is a flock to report on.
            "  AND wb.released_at IS NULL AND wp.population_count > 0 " +
            "GROUP BY wp.species_key ORDER BY wp.species_key", chronicle);
        if (kinds.isEmpty())
            return new String[]{"FAILED", "You keep no tamed animals, and there is nothing of yours to look over."};

        // If they named a kind, answer about that kind — by its catalogue name or by the word it goes by (#106).
        //
        // ASKED THROUGH THE ONE READER (#37/#99). This rolled its own: substring for the full name, a bare `s`
        // for the plural, and `word()` only on the head noun. Three defects measured against the 23 species a
        // Chronicle can actually keep:
        //
        //   look over the flock by the oxbow  -> narrowed to the OXEN       b-OX, inside another word
        //   check the stock near the fox run  -> narrowed to the OXEN       f-OX, the same
        //   how are the geese                 -> matched NOTHING            greylag_goose, and "gooses" is not a word
        //   how are the oxen                  -> found ox but not MUSK ox    its head arm tried "ox" and "oxs"
        //
        // The first two are the worst of them: a keeper of several kinds, asking about the flock beside an
        // oxbow, was answered about one of them. saidAsASpeciesName has done all of this correctly since V453 —
        // whole words, head noun, and pluralOf for the fifteen irregulars — and the keeper's ACTS already read
        // it while the keeper's READINGS did not. One matcher, many readers, or the two drift apart.
        java.util.List<java.util.Map<String,Object>> asked = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> k : kinds)
            if (saidAsASpeciesName(actionText, (String) k.get("species_key"))) asked.add(k);
        if (asked.isEmpty()) asked = kinds;

        boolean wetGround = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_chunk ch WHERE ch.id=? AND (ch.biome IN ('WETLAND','RIVER_BANK') " +
            "  OR EXISTS(SELECT 1 FROM ecology_site es WHERE es.chunk_id=ch.id AND (" +
            com.devosphere.draugr.ecology.FreshWater.sites("es") + "))))", Boolean.class, location));
        boolean watered = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object tw ON tw.id=cp.object_id " +
            "WHERE cp.project_kind IN ('WATERING_STATION','RAINWATER_CATCHMENT') " +
            "  AND " + stillSound("cp") + " AND tw.lifecycle_state='ACTIVE' AND tw.current_location_id=?)",
            Boolean.class, location));

        StringBuilder b = new StringBuilder();

        // Asked how to HOLD a beast, answer about holding it — not with a welfare report nobody asked for, which
        // is what the first cut did and is the same fault as answering a thirst question about appetite.
        if (aboutHolding) return new String[]{"SUCCEEDED", holdingAnswer(chronicle)};

        for (java.util.Map<String,Object> k : asked) {
            String name = ((String) k.get("species_key")).replace('_', ' ');
            int kept = ((Number) k.get("kept")).intValue();
            int hunger = ((Number) k.get("hunger")).intValue(), thirst = ((Number) k.get("thirst")).intValue();
            int fatigue = ((Number) k.get("fatigue")).intValue(), sickness = ((Number) k.get("sickness")).intValue();

            // Phrased so the sentence reads for one animal or for a dozen, and worst first: a sick beast matters
            // more than a tired one, and a keeper reading a list wants the thing that needs them at the front.
            java.util.List<String> wants = new java.util.ArrayList<>();
            // THE FOOT COMES FIRST, ahead of even sickness: a lame beast cannot be moved to better ground, and
            // everything else a keeper would do about the other four wants starts with walking the animal
            // somewhere. Only for the kinds that HAVE such feet — V414's declared flag, so the report never
            // offers to pare a duck (#106).
            boolean hasFeet = Boolean.TRUE.equals(k.get("has_feet"));
            int foot = k.get("foot") == null ? 100 : ((Number) k.get("foot")).intValue();
            if (hasFeet && foot <= FOOT_IS_LAME) wants.add("lame, and not fit to be worked until the foot is seen to");
            else if (hasFeet && foot <= FEET_WANT_PARING) wants.add("long in the foot and wanting the knife");
            if (sickness >= TOO_SICK_TO_GIVE) wants.add("sick enough to want tending");
            else if (sickness >= WORTH_NAMING) wants.add("off colour");
            if (thirst >= NOT_IN_CONDITION) wants.add("badly short of water");
            else if (thirst >= WORTH_NAMING || (aboutWater && thirst > 0)) wants.add("in want of water");
            if (hunger >= NOT_IN_CONDITION) wants.add("hungry enough that it is telling on them");
            else if (hunger >= WORTH_NAMING) wants.add("getting hungry");
            if (fatigue >= NOT_IN_CONDITION) wants.add("worked past what they will stand");
            else if (fatigue >= WORTH_NAMING) wants.add("tired");

            // pluralOf, not a bare `s` (#37/#99). This line could only ever say the singular before, because
            // `kept` counted BONDS and a keeper has one bond per population — so the plural branch had never
            // run in play and "The greylag gooses, 4 of them" came out the moment it did. The same reader the
            // keeper's acts and name-matching already use.
            b.append(kept == 1 ? "The " + name + " is" : "The " + pluralOf(name) + ", " + kept + " of them, are");
            if (wants.isEmpty()) b.append(" in good order — fed, watered, rested and sound. ");
            else b.append(' ').append(joinAnd(wants)).append(". ");
        }

        // What a beast can be HELD with (#106). There is no restrained state in this world and there should not
        // be a pretended one: `animal_restraint` works by being CARRIED — the best piece applies while a beast is
        // worked on, they do not stack, and a broken one holds nothing. That is a real mechanic that no sentence
        // could reach, so asking to tether or hobble an animal is answered with what you actually have for it and
        // what it actually does. An invented "the hobble is now on" would change nothing and say it had.
        // PACKED IN (#108, V434). The crowding the tick charges for, said out loud with both numbers in it, so
        // the keeper can see which way to mend it. Asking the same two questions the tick asks, so the report
        // cannot tell them the stock have room while the world is making them ill for want of it.
        // WHERE THEY ARE, which the keeper has just decided and the tick now acts on (#37/V450). The report
        // must change with the state or the state is invisible again: out at grass they feed themselves and
        // take their chances, in the pen they are rested and safe and eat what is brought.
        Integer outAtGrass = jdbc.queryForObject(
            "SELECT COUNT(*) FROM wildlife_bond WHERE chronicle_id=? AND bond_stage='TAMED' " +
            "  AND released_at IS NULL AND at_pasture_since IS NOT NULL", Integer.class, chronicle);
        if (outAtGrass != null && outAtGrass > 0)
            b.append(headAtPasture(chronicle, true) == 1 ? "The one beast is " : "They are ")
             .append("out at grass now, and feeding themselves — nothing shut behind them, and nothing "
                   + "between them and the dark. ");
        int[] theRoom = theRoomTheStockHave(chronicle);
        if (theRoom[1] > 0 && theRoom[0] > theRoom[1])
            b.append("They are packed in tighter than what you have raised for them holds — ").append(theRoom[0])
             .append(" head on ground with room for ").append(theRoom[1])
             .append(", and it is telling on their health and their coats. ");

        // WET UNDERFOOT (#108, V435). The hoof rule has always charged standing wet, and a keeper had no way
        // to learn that the ground was the reason or that a ditch would answer it. Only for stock that have
        // such feet, by the same declared flag the tick reads, so the report never offers to drain a duck's.
        if (asked.stream().anyMatch(k -> Boolean.TRUE.equals(k.get("has_feet")))) {
            boolean wetUnderfoot = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM world_chunk ch WHERE ch.id=? AND ch.biome IN ('WETLAND','RIVER_BANK'))",
                Boolean.class, location));
            boolean drained = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object dw ON dw.id=cp.object_id "
              + " JOIN construction_kind ck ON ck.project_kind=cp.project_kind "
              + " WHERE ck.drains_the_ground AND " + stillSound("cp")
              + "   AND dw.lifecycle_state='ACTIVE' AND dw.current_location_id=?)", Boolean.class, location));
            if (wetUnderfoot && !drained)
                b.append("The ground here lies wet, and standing in it is softening their feet faster than any ")
                 .append("paring will keep up with — a ditch cut to take the water off this ground would stop it. ");
            else if (wetUnderfoot)
                b.append("The ground here would lie wet, and what you have cut to drain it is keeping it off ")
                 .append("their feet. ");
        }

        // And what the want depends on, which is the half a keeper can act on.
        if (aboutWater || asked.stream().anyMatch(k -> ((Number) k.get("thirst")).intValue() >= WORTH_NAMING)) {
            b.append(wetGround
                ? "They drink where they stand; this ground holds water of its own and their thirst falls as fast as it rises."
                : watered
                  ? "The watering station here keeps them, and they come off it settled."
                  : "There is no water on this ground and nothing built to hold any, so what they drink has to be "
                    + "what you bring or where you take them — wet ground, a spring or a pool, or a watering "
                    + "station raised where they are kept.");
        }
        return new String[]{"SUCCEEDED", b.toString().trim()};
    }

    /**
     * Why the stock is not in calf (#37). Breeding is simulated and automatic — {@link #advanceBreeding} puts
     * tamed animals in kind and in condition together on the tick — and every one of its five gates was
     * invisible. A keeper whose goats would not settle had no way to learn that the reason was a shelter too
     * small for them, and no amount of waiting was going to tell them.
     *
     * <p>Read-only: it reports the same conditions the tick enforces, and changes nothing. Kept beside
     * advanceBreeding deliberately, so the two are edited together.
     */
    @Transactional(readOnly = true)
    public String[] breedingProspects(UUID chronicle, UUID location, String actionText) {
        java.util.List<java.util.Map<String,Object>> kinds = jdbc.queryForList(
            "SELECT wp.species_key, COALESCE(SUM(wp.population_count), 0) AS kept, " +
            "       MAX(wb.draft_hunger) AS hunger, MAX(wb.draft_thirst) AS thirst, " +
            "       MAX(wb.draft_fatigue) AS fatigue, MAX(wb.sickness) AS sickness, " +
            "       BOOL_OR(bp.species_key IS NOT NULL) AS can_breed, " +
            "       MAX(body_size_rank(ws.size_tier)) AS body_rank " +
            "FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN wildlife_species ws ON ws.species_key = wp.species_key " +
            "LEFT JOIN breeding_profile bp ON bp.species_key = wp.species_key " +
            "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' " +
            // The same two conditions keptSpecies asks, as in the welfare report above.
            "  AND wb.released_at IS NULL AND wp.population_count > 0 " +
            "GROUP BY wp.species_key ORDER BY wp.species_key", chronicle);
        if (kinds.isEmpty())
            return new String[]{"FAILED", "You keep no tamed animals, and nothing of yours is going to be in calf."};

        // If they named a kind, answer about that kind. Otherwise answer about all of them.
        //
        // AND THE SAME ONE READER AS THE WELFARE REPORT ABOVE (#37/#99). This was the barer of the two: a
        // substring and a bare `s`, with NO head-noun arm at all. So every one of these asked about the whole
        // flock when it had named a kind, and the two reports disagreed about what a keeper had just said:
        //
        //   are the goats in kid    welfare narrowed to the goats,  breeding answered about everything
        //   is the sheep in lamb    welfare narrowed to the sheep,  breeding answered about everything
        //   are the deer in calf    welfare narrowed to the deer,   breeding answered about everything
        //   are the geese laying    NEITHER heard it
        //   are the oxen in calf    both found ox, neither found MUSK ox
        //
        // and it inherited the substring hazard too: `near the fox run` narrowed to the oxen.
        java.util.List<java.util.Map<String,Object>> asked = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> k : kinds)
            if (saidAsASpeciesName(actionText, (String) k.get("species_key"))) asked.add(k);
        if (asked.isEmpty()) asked = kinds;

        StringBuilder b = new StringBuilder();
        for (java.util.Map<String,Object> k : asked) {
            String name = ((String) k.get("species_key")).replace('_', ' ');
            int kept = ((Number) k.get("kept")).intValue();
            if (!Boolean.TRUE.equals(k.get("can_breed"))) {
                b.append("The ").append(name).append(" will not breed in your keeping at all. ");
                continue;
            }
            if (kept < 2) { b.append("You keep one ").append(name).append(", and one is not a pair. "); continue; }
            java.util.List<String> wanting = new java.util.ArrayList<>();
            if (((Number) k.get("hunger")).intValue() >= NOT_IN_CONDITION) wanting.add("they are too hungry");
            if (((Number) k.get("thirst")).intValue() >= NOT_IN_CONDITION) wanting.add("they are short of water");
            if (((Number) k.get("fatigue")).intValue() >= NOT_IN_CONDITION) wanting.add("they are worked too hard");
            if (((Number) k.get("sickness")).intValue() >= TOO_SICK_TO_GIVE) wanting.add("there is sickness among them");
            boolean housed = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object sw ON sw.id = cp.object_id " +
                "JOIN construction_kind ck ON ck.project_kind = cp.project_kind AND ck.shelters_stock " +
                "WHERE " + stillSound("cp") + " AND sw.lifecycle_state = 'ACTIVE' " +
                "  AND sw.current_location_id = ? AND body_size_rank(ck.shelters_up_to_size) >= ?)",
                Boolean.class, location, ((Number) k.get("body_rank")).intValue()));
            if (!housed) wanting.add("there is nothing standing here that would house stock their size");
            b.append("You keep ").append(kept).append(" ").append(kept == 1 ? name : pluralOf(name)).append(": ");
            if (wanting.isEmpty()) b.append("nothing stands in the way, and they will settle to it in their own time. ");
            else b.append(String.join(", and ", wanting)).append(". ");
        }
        return new String[]{"SUCCEEDED", b.toString().trim()};
    }

    /** The outcome of an insect harvest: what happened, how it read, and any hazard the body took. */
    public record InsectHarvest(String outcome, String narration, int hazardSeverity, String hazardKind) { }

    /**
     * Raid a hive or nest for its products — honey and wax from bees, venom from
     * hornets. Bee stings are suppressed when the raider works smoke (an active
     * fire in the chunk and smoke described in the action); hornets sting
     * regardless. The colony kind is inferred from the biome when no colony
     * instance is placed here, mirroring flora gathering.
     */
    @Transactional
    public InsectHarvest raidHive(UUID chronicle, UUID location, String actionText, Instant occurredAt) {
        return harvestColony(chronicle, location, actionText, occurredAt, "RAID_HIVE");
    }

    /**
     * Collect insects by hand — silk cocoons, ant chitin, edible grasshoppers and
     * crickets, earthworm bait, spider silk. Some colonies bite or bear venom; the
     * hazard is applied by the caller from the returned severity and kind.
     */
    @Transactional
    public InsectHarvest collectInsects(UUID chronicle, UUID location, String actionText, Instant occurredAt) {
        return harvestColony(chronicle, location, actionText, occurredAt, "COLLECT_INSECTS");
    }

    /** A year, because a queenless colony does not come back before one (#122). */
    private static final int QUEENLESS_FOR_DAYS = 365;

    /** End a colony by taking the one creature that holds it together: nothing stands here now, and nothing will. */
    private void queenTaken(UUID location, String colonyKind, Instant at) {
        Timestamp ts = Timestamp.from(at);
        Timestamp comesBack = Timestamp.from(at.plus(java.time.Duration.ofDays(QUEENLESS_FOR_DAYS)));
        int updated = jdbc.update("UPDATE insect_colony SET health=0, product_ready_at=?, last_disturbed_at=?, queen_taken_at=? " +
            "WHERE chunk_id=? AND colony_kind=?", comesBack, ts, ts, location, colonyKind);
        if (updated == 0) {
            UUID object = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'INSECT_COLONY',?,?)",
                object, capitalise(colonyKind.replace('_', ' ')), location);
            jdbc.update("INSERT INTO insect_colony (object_id,colony_kind,chunk_id,health,product_ready_at,last_disturbed_at,queen_taken_at) " +
                "VALUES (?,?,?,0,?,?,?)", object, colonyKind, location, comesBack, ts, ts);
        }
    }

    /**
     * The colony the sentence names which THIS ground, or this season, does not hold (#1009) — or null when the
     * sentence names nothing, or names something that is genuinely here.
     *
     * <p>Says WHICH of the two it is, because they ask different things of the player: wrong country means go
     * somewhere else, wrong season means come back. A creature that is simply absent from the catalogue is not
     * this method's business — the generic "nothing worth taking here" below still answers that.
     */
    private String theNamedColonyThisGroundLacks(String lower, String intent, String biome, String season) {
        java.util.List<java.util.Map<String,Object>> all = jdbc.queryForList(
            "SELECT colony_kind, biome_affinity, season_active FROM insect_colony_kind " +
            " WHERE harvest_intent = ? ORDER BY colony_kind", intent);
        for (java.util.Map<String,Object> k : all) {
            if (!namedIn(lower, k)) continue;
            boolean here = ((String) k.get("biome_affinity")).contains(biome);
            boolean now = "ALL".equals(k.get("season_active"))
                || ((String) k.get("season_active")).contains(season);
            if (here && now) return null;   // named, and really here: the ordinary path answers it
            String what = creatureOf((String) k.get("colony_kind"));
            return here
                ? "You go looking for " + pluralOf(what) + ", and this is the wrong time of year for them. "
                  + "None are stirring on this ground until the season turns."
                : "You go looking for " + pluralOf(what) + ", and there are none on this ground. Other things "
                  + "live here, but they are not what you asked for.";
        }
        return null;
    }

    /** Does the action name this colony — by its own word, with the kind of place it is left off? */
    private static boolean namedIn(String lower, java.util.Map<String,Object> kind) {
        return saysTheCreature(lower, creatureOf((String) kind.get("colony_kind")));
    }

    /** The creature in a colony kind's name, with the kind of place left off: ant_colony -> "ant". */
    private static String creatureOf(String colonyKind) {
        return colonyKind.replace("_", " ")
            .replace(" colony", "").replace(" swarm", "").replace(" patch", "").replace(" den", "")
            .replace(" nest", "").replace(" bed", "").replace(" shallows", "").replace(" hive", "");
    }

    /**
     * Whether the sentence names this creature, AS A WHOLE WORD and in either number (#1009).
     *
     * <p>This asked {@code lower.contains(creature)}, and the shortest creature in the catalogue is <b>ant</b> —
     * which sits inside PLANT, WANT, ANTLER and DISTANT. While the answer only chose between colonies already
     * present it was a quiet mis-preference: "collect grubs from the plant" would have worked the ant colony.
     * Now that the same question can REFUSE a request, a substring match would refuse the wrong ones, so both
     * readers go through here and cannot drift apart. The classifier has used a word boundary for "ant" all
     * along; this is the catalogue side of the rule it already follows.
     */
    private static boolean saysTheCreature(String lower, String creature) {
        String padded = " " + lower.replaceAll("[^a-z0-9]+", " ").trim() + " ";
        return padded.contains(" " + creature + " ") || padded.contains(" " + pluralOf(creature) + " ");
    }

    /** Has this colony been worked recently enough that there is nothing yet to take? */
    private static boolean workedOut(java.util.Map<String,Object> kind, Instant at) {
        Object ready = kind.get("ready_at");
        return ready instanceof Timestamp t && at.isBefore(t.toInstant());
    }

    private static String capitalise(String s) { return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /**
     * How much the small life working this ground lifts what a field gives (#162/#74). {@code pollination_bonus}
     * was declared on every colony kind — 30 for a honeybee hive, 10 for a worm patch — and read by nothing at all,
     * so keeping bees beside a plot did exactly as much for the harvest as keeping none.
     *
     * <p>Reads the ground's standing colonies rather than any record of working them, because a hive pollinates a
     * field whether or not anyone has ever robbed it. A colony broken down to nothing stops giving: rob it flat and
     * the field feels it too.
     */
    private int pollinationBonusAt(UUID location, Instant at) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        if (biome == null) return 0;
        // A hive somebody KEEPS (#77, V338). The wild bees are where the world put them — forest, highland, open
        // grass — and they do not work the river bank, the marsh margin or the shore, which is exactly where the
        // best fields are: a floodplain wins its fertility back at 5 a day against a meadow's 2. So the ground a
        // Chronicle most wants to farm had no pollinator on it and nothing they could do about that. Beekeeping is
        // the oldest answer: you do not go to the bees, you bring them. Where a sound skep stands, a keepable
        // colony counts on ground its own affinity never reached — but the SEASON still rules, because bees do not
        // fly in winter and a straw dome does not change that.
        boolean kept = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND ck.keeps_bees AND cp.state='COMPLETED' AND cp.integrity_percent>0 " +
            "  AND w.lifecycle_state='ACTIVE')", Boolean.class, location));
        Integer best = jdbc.queryForObject(
            "SELECT COALESCE(MAX(ck.pollination_bonus),0) FROM insect_colony_kind ck " +
            "WHERE ck.pollination_bonus > 0 AND (ck.biome_affinity ILIKE ? OR (?::boolean AND ck.can_be_kept)) " +
            "  AND (ck.season_active='ALL' OR ck.season_active ILIKE ?) " +
            "  AND NOT EXISTS (SELECT 1 FROM insect_colony ic WHERE ic.chunk_id=? AND ic.colony_kind=ck.colony_kind AND ic.health <= 0)",
            Integer.class, "%" + biome + "%", kept, "%" + seasonOf(at) + "%", location);
        return best == null ? 0 : best;
    }

    /** Can these hands work this colony at all — does it want a tool, and is one within reach (V270)? */
    private boolean canWorkColony(java.util.Map<String,Object> kind, UUID chronicle) {
        String needed = (String) kind.get("requires_tool_class");
        return needed == null || needed.isBlank() || hasToolOfClass(chronicle, needed);
    }

    /** What to call the missing tool in the refusal, so it names a thing rather than a class name. */
    /**
     * What a tool class is called when a refusal has to name it. THE list: the colony refusal, the material
     * process refusal and the assembly stage refusal all come here, because three copies of this vocabulary had
     * already grown apart — a stage wanted "a cutting edge" while a hive wanted "a blade or a pry", and the
     * material processes had none of it and shrugged instead. Settled on the assembly wording from #706.
     */
    public static String toolPhrase(String toolClass) {
        return switch (toolClass == null ? "" : toolClass) {
            case "CUTTING" -> "a cutting edge";
            case "STRIKING" -> "something to strike with";
            case "AXE" -> "an axe";
            default -> "a tool";
        };
    }

    private InsectHarvest harvestColony(UUID chronicle, UUID location, String actionText, Instant occurredAt, String intent) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, location);
        String lower = actionText.toLowerCase(java.util.Locale.ROOT);
        String season = seasonOf(occurredAt);

        // Candidate colony kinds for this intent, present in this biome and season.
        java.util.List<java.util.Map<String,Object>> kinds = jdbc.queryForList(
            "SELECT ck.colony_kind, ck.hazard_kind, ck.hazard_min, ck.hazard_max, ck.smoke_suppresses, ck.requires_tool_class, ck.regrowth_days, ck.shellfish, ck.concentrated_at, " +
            "  ck.has_a_queen, " +
            "  (SELECT ic.product_ready_at FROM insect_colony ic WHERE ic.chunk_id=? AND ic.colony_kind=ck.colony_kind) AS ready_at, " +
            "  (SELECT ic.queen_taken_at FROM insect_colony ic WHERE ic.chunk_id=? AND ic.colony_kind=ck.colony_kind) AS queen_gone " +
            "FROM insect_colony_kind ck " +
            "WHERE ck.harvest_intent=? AND ck.biome_affinity ILIKE ? " +
            "AND (ck.season_active='ALL' OR ck.season_active ILIKE ?) " +
            "ORDER BY ck.colony_kind", location, location, intent, "%" + biome + "%", "%" + season + "%");
        // THE INSECT THE PLAYER NAMED, WHEN THIS GROUND HAS NONE OF IT (#1009).
        //
        // `collect grasshoppers` on a highland tile was answered "You take chitin fragment from the ant colony,
        // and the colony makes you pay for it before you withdraw." The grasshopper was filtered out by the
        // candidate query above, so the "prefer the colony the player named" step below never saw it, and the
        // first workable kind on that ground is the ant colony — with its chitin and its sting, neither of
        // which was asked for.
        //
        // V487 fixes the data that made this particular substitution possible. THIS fixes the substitution
        // itself, which is what the ticket actually asks for: naming an insect the ground does not hold must be
        // refused, and refused with the reason, rather than quietly answered about a different creature. The
        // method already refuses to substitute for a NAMED colony that is worked out, and for one that needs a
        // tool the Chronicle has not got — it simply could not see a named colony that was never a candidate.
        //
        // Asked only of colonies with the SAME harvest_intent, so each act speaks about its own creatures and
        // `raid the hive` is never refused on account of a grasshopper.
        String unavailable = theNamedColonyThisGroundLacks(lower, intent, biome, season);
        if (unavailable != null) return new InsectHarvest("FAILED", unavailable, 0, null);

        if (kinds.isEmpty()) {
            return new InsectHarvest("FAILED", intent.equals("RAID_HIVE")
                ? "You search for a hive or nest to raid, but find none here to work."
                : "You turn over the ground and growth for insects, but find nothing worth taking here.", 0, null);
        }
        // A colony worked here recently is a colony worked out. insect_colony carried health, product_ready_at and
        // last_disturbed_at, and insect_colony_kind carried regrowth_days, for a depletion model that never ran:
        // nothing anywhere created an insect_colony row, so the UPDATE recording disturbance matched nothing and a
        // single patch of ground yielded grubs, honey and silk forever. Colonies are a standing resource now — a
        // stretch of ground worked out has to be left alone to come back.
        // A colony the action names is answered for by name, whether or not it has anything left. Matching the
        // name against only the workable ones meant that naming the hive you emptied last week got you the
        // hornets' nest across the clearing instead, reported as a success — the same quiet substitution the
        // missing-tool branch below refuses to make.
        java.util.Optional<java.util.Map<String,Object>> named = kinds.stream().filter(k -> namedIn(lower, k)).findFirst();
        if (named.isPresent() && workedOut(named.get(), occurredAt)) {
            java.util.Map<String,Object> gone = named.get();
            String what = ((String) gone.get("colony_kind")).replace("_", " ");
            return new InsectHarvest("FAILED", gone.get("queen_gone") != null
                ? "You come back to the " + what + " and there is nothing there to come back to. What you left of it "
                  + "has gone quiet and cold, and nothing has taken the ground over yet."
                : "You find where you broke into the " + what + " before. It is still bare, and nowhere near ready to "
                  + "be worked again.", 0, null);
        }

        java.util.List<java.util.Map<String,Object>> ready = kinds.stream().filter(k -> !workedOut(k, occurredAt)).toList();
        if (ready.isEmpty()) {
            return new InsectHarvest("FAILED", intent.equals("RAID_HIVE")
                ? "You find where you broke into it before. The comb is still bare and the colony is nowhere near ready to be robbed again."
                : "You go over the same ground you worked before. It has not come back yet — turn it again and there would be nothing left to come back at all.", 0, null);
        }
        final java.util.List<java.util.Map<String,Object>> workable = ready;

        // Prefer a colony the action text names; otherwise the first one this pair of hands can actually work.
        // Some colonies need a tool: a mussel prised off its stone without a blade is a mussel lost with the shell
        // (V270). A named colony is attempted whatever the player carries — they asked for that one, and being
        // told plainly why it will not open is more use than quietly working something else.
        java.util.Map<String,Object> kind = named
            .orElseGet(() -> workable.stream().filter(k -> canWorkColony(k, chronicle)).findFirst().orElse(workable.get(0)));
        if (!canWorkColony(kind, chronicle)) {
            String needed = (String) kind.get("requires_tool_class");
            return new InsectHarvest("FAILED", "You find the " + ((String) kind.get("colony_kind")).replace("_", " ")
                + ", but it will not open to bare hands — this wants " + toolPhrase(needed)
                + ", and without one you would spoil what you were after.", 0, null);
        }
        String colonyKind = (String) kind.get("colony_kind");
        String hazardKind = (String) kind.get("hazard_kind");
        int hazardMin = ((Number) kind.get("hazard_min")).intValue();
        int hazardMax = ((Number) kind.get("hazard_max")).intValue();
        boolean smokeSuppresses = Boolean.TRUE.equals(kind.get("smoke_suppresses"));

        // Smoke is real only when there is an active fire in the chunk and the
        // action actually describes using its smoke.
        boolean describesSmoke = lower.contains("smoke") || lower.contains("smok") || lower.contains("smoulder") || lower.contains("smolder");
        boolean activeFire = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id JOIN fire_state fs ON fs.construction_id=cp.object_id WHERE w.current_location_id=? AND fs.active=true)",
            Boolean.class, location));
        boolean smokeWorking = describesSmoke && activeFire;

        int hazardSeverity = 0;
        if (hazardKind != null && hazardMax > 0) {
            boolean suppressed = smokeSuppresses && smokeWorking;
            if (!suppressed) hazardSeverity = hazardMin + (hazardMax > hazardMin ? (int)(Math.random() * (hazardMax - hazardMin + 1)) : 0);
        }

        // Yield each product by its rarity roll, respecting carry capacity.
        java.util.List<java.util.Map<String,Object>> products = jdbc.queryForList(
            // Only what the season gives (#161, V323): a hive holds no honey worth taking in winter, and crickets are
            // not adults until midsummer.
            //
            // ONE NOTION OF NOW PER HARVEST (#37). This asked in_season(), which reads the GLOBAL
            // simulation_clock, while the colony KIND five statements above is chosen from seasonOf(occurredAt)
            // — the moment this harvest actually happens. So a caller working a summer morning got summer
            // colonies and then had their products filtered by whatever month the world clock happened to
            // stand in. Cricket and grasshopper yields exist only in months 6-9, so with the clock outside
            // June-September a summer harvest of either came away EMPTY FOR EVER — and because nothing was
            // taken, the ground was never stamped as worked, so it could never be worked out either.
            //
            // Asked of occurredAt instead. in_season() stays as it is for the callers that genuinely mean
            // "now"; this one means "then", and says so.
            "SELECT item_key, yield_min, yield_max, rarity FROM insect_colony_product " +
            "WHERE colony_kind=? AND (available_months IS NULL OR ?::int = ANY(available_months)) ORDER BY rarity DESC",
            colonyKind, occurredAt.atZone(java.time.ZoneOffset.UTC).getMonthValue());
        int totalTaken = 0; String firstItemName = null;
        for (java.util.Map<String,Object> p : products) {
            double rarity = ((Number) p.get("rarity")).doubleValue();
            if (Math.random() > rarity) continue;
            String itemKey = (String) p.get("item_key");
            int ymin = ((Number) p.get("yield_min")).intValue();
            int ymax = ((Number) p.get("yield_max")).intValue();
            int want = ymin + (ymax > ymin ? (int)(Math.random() * (ymax - ymin + 1)) : 0);
            int room = capacityHeadroomUnits(chronicle, itemKey);
            int take = Math.min(want, room);
            if (take <= 0) continue;
            String displayName = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, itemKey);
            if (firstItemName == null) firstItemName = displayName;
            // A colony harvest wrote item rows and nothing else, so anything perishable that came off one kept
            // forever — a mussel out of the water is dead within the day (V270). Honey and chitin still keep
            // indefinitely: chitin is not food at all, and raw honey is held back by name in foragedKeepKind
            // because not spoiling is a real property of honey rather than an omission from a list.
            String keepKind = keepKindFor(itemKey);
            for (int i = 0; i < take; i++) {
                UUID id = UUID.randomUUID();
                jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM',?,?)", id, displayName, chronicle);
                jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, itemKey);
                jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'GATHERED',jsonb_build_object('colonyKind',?,'biome',?))", id, Timestamp.from(occurredAt), colonyKind, biome);
                if (keepKind != null) registerPreserved(id, keepKind, occurredAt);
            }
            totalTaken += take;
        }
        // The queen (#122). Cutting her out is not robbing a colony, it is ending one: the brood comb comes away
        // with her and what is left cannot make another. A colony that has lost its queen is health 0 with nothing
        // ready for a year, which is the same state as one robbed flat — reached in a single act, on purpose, and
        // recorded as its own thing so the world can tell the difference afterwards.
        boolean wantsTheQueen = lower.contains("queen") || lower.contains("brood comb") || lower.contains("cut out the comb")
            || lower.contains("take the comb") || lower.contains("whole nest") || lower.contains("destroy the");
        boolean hasAQueen = Boolean.TRUE.equals(kind.get("has_a_queen"));
        if (wantsTheQueen && hasAQueen) {
            queenTaken(location, colonyKind, occurredAt);
            return new InsectHarvest(totalTaken > 0 ? "SUCCEEDED" : "PARTIAL",
                "You cut the brood comb out whole and the queen with it. What is left of the colony boils out over your hands and "
                + "goes on working a thing that has already ended — there will be no more of them on this ground for a long while.",
                hazardSeverity, hazardKind);
        }
        if (wantsTheQueen)
            return new InsectHarvest(totalTaken > 0 ? "SUCCEEDED" : "PARTIAL",
                "You go looking for one creature the rest of them answer to, and there is not one: this is a colony of equals, "
                + "and taking it apart would only leave you with the parts." + (totalTaken > 0 ? " You take what the ground gives instead." : ""),
                hazardSeverity, hazardKind);

        // Record the working. The colony is materialised here the first time it is touched — the same lazy pattern
        // fish stock and mineral seams use — so untouched ground carries no rows, and worked ground remembers.
        if (totalTaken > 0) {
            int regrowth = ((Number) kind.get("regrowth_days")).intValue();
            // A concentration comes back faster than a scatter (#157/#224). A mussel bed is a dense mat cemented
            // to itself and the rock, and that density is what lets it recover: spat settles on the shells already
            // there, so the bed reseeds from its own population. A hollow tree a swarm has held for years is the
            // same fact about a different animal. Work a thin scatter as hard and you have taken the seed with the
            // crop.
            //
            // Which colony counts as concentrated WHERE is catalogue (V339 concentrated_at), not a boolean and a
            // site name spelled out here: those were two ways of saying one thing, and a third animal could not be
            // added without touching this file. A colony with no such site keeps the rate it always had.
            String concentration = (String) kind.get("concentrated_at");
            if (concentration != null && concentrationAt(location, concentration))
                regrowth = Math.max(1, regrowth / 2);
            Timestamp readyAgain = Timestamp.from(occurredAt.plus(java.time.Duration.ofDays(Math.max(1, regrowth))));
            UUID colonyId = jdbc.query("SELECT object_id FROM insect_colony WHERE chunk_id=? AND colony_kind=?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, location, colonyKind);
            if (colonyId == null) {
                colonyId = UUID.randomUUID();
                jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ECOLOGY_SITE',?,?)",
                    colonyId, capitalise(colonyKind.replace('_', ' ')), location);
                jdbc.update("INSERT INTO insect_colony (object_id,colony_kind,chunk_id,health,product_ready_at,last_disturbed_at) VALUES (?,?,?,?,?,?)",
                    colonyId, colonyKind, location, 85, readyAgain, Timestamp.from(occurredAt));
            } else {
                jdbc.update("UPDATE insect_colony SET last_disturbed_at=?, product_ready_at=?, health=GREATEST(0,health-15) WHERE object_id=?",
                    Timestamp.from(occurredAt), readyAgain, colonyId);
            }
        }
        if (totalTaken > 0) assertCarryCapacity(chronicle);

        String name = colonyKind.replace("_", " ");
        String narration;
        if (totalTaken == 0) {
            narration = intent.equals("RAID_HIVE")
                ? "You break into the " + name + ", but it yields nothing you can carry away this time."
                : "You work at the " + name + " for a while, but come away empty-handed.";
        } else if (hazardSeverity > 0) {
            narration = "You take " + firstItemName.toLowerCase() + " from the " + name + ", and the colony makes you pay for it before you withdraw.";
        } else {
            narration = "You take " + firstItemName.toLowerCase() + " from the " + name + ", working steadily until you have what you came for.";
        }
        String outcome = totalTaken > 0 ? "SUCCEEDED" : "FAILED";
        return new InsectHarvest(outcome, narration, hazardSeverity, hazardKind);
    }

    // A basket is woven from whatever flexible stock is to hand — split withies, vines, reeds, rush, fibre, or
    // twisted cordage — not plant fibre alone (#34). What counts, and how many "weave units" each length is worth,
    // is weaving_stock (#134, V314): this comment named withies for years while the code never accepted them.
    // Eight units make a basket. This is why a player carrying cordage, branches,
    // and vines can now actually reach a basket instead of being told, wrongly, that only fibre will do.
    private static final int BASKET_WEAVE_UNITS = 8;

    /** Reachable weave units for a basket, summed over weaving_stock — the same reach query craftBasket locks. */
    @Transactional(readOnly = true)
    public int basketWeaveUnitsInReach(UUID chronicle) {
        UUID location = chronicleLocation(chronicle);
        Integer units = jdbc.queryForObject(REACHABLE_CTE +
            "SELECT COALESCE(SUM(ws.weave_units),0) FROM reachable r JOIN item_instance i ON i.object_id=r.id " +
            "JOIN weaving_stock ws ON ws.item_key=i.item_key", Integer.class, chronicle, location);
        return units == null ? 0 : units;
    }

    @Transactional
    public ItemView craftBasket() {
        UUID chronicle=activeChronicle(); UUID location=chronicleLocation(chronicle);
        // Reachable flexible stock in weaving_stock.spare_order, most plentiful first so cordage (scarcer, wanted
        // by many recipes) is spared where fibre, rush or withies will do. Each row is one physical length carrying
        // its declared weave units. Reach is the
        // SAME as the dispatch guard (basketWeaveUnitsInReach) — carried, in carried containers, and on the
        // ground here — so the guard and the craft never disagree and drop a raw error on a stock mismatch.
        List<java.util.Map<String,Object>> stock=jdbc.query(REACHABLE_CTE + "SELECT r.id, i.item_key, ws.weave_units FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN weaving_stock ws ON ws.item_key=i.item_key ORDER BY ws.spare_order, r.id FOR UPDATE OF i", (rs,row)->java.util.Map.of("id",rs.getObject(1,UUID.class),"key",rs.getString(2),"units",rs.getInt(3)), chronicle, location);
        int units=0; for (java.util.Map<String,Object> m : stock) units += (Integer) m.get("units");
        if(units<BASKET_WEAVE_UNITS) throw new IllegalStateException("Weaving a basket needs eight lengths of flexible stock — fibre, vine, withies, reed, rush or cordage — within reach of the Chronicle.");
        Instant now=Instant.now(); UUID basket=UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'ITEM','Woven basket',?)",basket,chronicle);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,'woven_basket','SOUND')",basket);
        jdbc.update("INSERT INTO container_properties (object_id,max_mass_grams,max_volume_ml) VALUES (?,12000,18000)",basket);
        int consumed=0; for (java.util.Map<String,Object> m : stock) { if (consumed>=BASKET_WEAVE_UNITS) break; String key=(String)m.get("key"); retire((UUID)m.get("id"),now,"CONSUMED_FOR_CRAFTING",key); consumed += (Integer) m.get("units"); }
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CRAFTED',jsonb_build_object('recipe','woven_basket'))",basket,Timestamp.from(now));
        // A crafted thing goes to the carried load if it fits, not onto the body — the Chronicle
        // decides what to wear or wield ("sling the basket on my back" equips it). If there is no
        // room to carry it, it is set on the ground in front rather than failing (GitHub #19).
        // AND SAY WHERE IT WENT (#904). This returned the Chronicle as the owner whatever had just happened,
        // so a basket set on the ground for want of carrying room came back described as carried — and the
        // player, told only that "a rough basket holds its shape", found `drop the woven basket` answering
        // that they carried nothing by that name. A null owner here means it is on the ground, which is what
        // every other reader of an ItemView already understands.
        boolean carried = withinCarryCapacity(chronicle);
        if (!carried) jdbc.update("UPDATE world_object SET current_owner_id=NULL, current_location_id=? WHERE id=?", chronicleLocation(chronicle), basket);
        return new ItemView(basket,"Woven basket","woven_basket",carried ? chronicle : null,null);
    }
    /**
     * THE BEST THING THIS CHRONICLE HAS TO LASH WITH, or null if they have nothing (#899).
     *
     * <p>Five tool recipes each asked "have I got a binding" by naming {@code plant_fiber} as a literal, so a
     * Chronicle holding retted soft bast -- a BETTER lashing, and the one the documented hafting method uses --
     * could haft nothing at all, and was told "the stone and loose fiber never settle into a usable edge"
     * about fiber they were not using. This is the one place that question is answered now, from the
     * {@code binding_material} catalogue, so a new binding joins by being inserted.
     *
     * <p>Best first, by {@code holds_fast}: sinew over tarred cordage over cordage over withy over bast over
     * loose fibre. A Chronicle with sinew and loose fibre uses the sinew, because that is what a person does.
     */
    @Transactional(readOnly = true) public String aBindingInReach(UUID chronicle) {
        return jdbc.query(
            "SELECT b.item_key FROM binding_material b " +
            " WHERE EXISTS (SELECT 1 FROM item_instance i JOIN world_object w ON w.id = i.object_id " +
            "                WHERE i.item_key = b.item_key AND w.current_owner_id = ? " +
            "                  AND w.lifecycle_state = 'ACTIVE') " +
            " ORDER BY b.holds_fast DESC, b.item_key LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chronicle);
    }

    /** What to call a binding in a sentence: "soft bast strip", not "soft_bast_strip". */
    public String bindingNamed(String bindingKey) {
        if (bindingKey == null) return "cordage";
        return bindingKey.replace('_', ' ').replaceAll("\\s+(bundle|tuft|strip|handful|wad)$", "");
    }

    @Transactional public ItemView craftPrimitiveSpear(Instant at) { return craftPrimitiveSpear(aBindingInReach(activeChronicle()), at); }

    @Transactional public ItemView craftPrimitiveSpear(String binding, Instant at) { UUID chronicle=activeChronicle(); if(binding==null)throw new IllegalStateException("Insufficient physical material."); if(!hasAtLeast(chronicle,"dry_branch",1)||!hasAtLeast(chronicle,"field_stone",1)||!hasAtLeast(chronicle,binding,1))throw new IllegalStateException("Insufficient physical material."); if(!consumeOne(chronicle,"dry_branch",at)||!consumeOne(chronicle,"field_stone",at)||!consumeOne(chronicle,binding,at))throw new IllegalStateException("Material changed."); UUID spear=UUID.randomUUID(); createCraftedItem(chronicle,chronicleLocation(chronicle),spear,"primitive_spear","Primitive spear",at,"CRAFTED",QualityGrade.SOUND); return new ItemView(spear,"Primitive spear","primitive_spear",chronicle,null); }
    @Transactional public ItemView craftPrimitiveTool(String itemKey, String displayName, boolean needsBranch, Instant at) { return craftPrimitiveTool(itemKey, displayName, needsBranch, aBindingInReach(activeChronicle()), at); }

    @Transactional public ItemView craftPrimitiveTool(String itemKey, String displayName, boolean needsBranch, String binding, Instant at) { UUID chronicle=activeChronicle(); if(binding==null)throw new IllegalStateException("Insufficient physical material."); if(!hasAtLeast(chronicle,"field_stone",1)||!hasAtLeast(chronicle,binding,1)||(needsBranch&&!hasAtLeast(chronicle,"dry_branch",1)))throw new IllegalStateException("Insufficient physical material."); if(!consumeOne(chronicle,"field_stone",at)||!consumeOne(chronicle,binding,at)||(needsBranch&&!consumeOne(chronicle,"dry_branch",at)))throw new IllegalStateException("Material changed."); UUID tool=UUID.randomUUID(); createCraftedItem(chronicle,chronicleLocation(chronicle),tool,itemKey,displayName,at,"CRAFTED",QualityGrade.SOUND); return new ItemView(tool,displayName,itemKey,chronicle,null); }

    /**
     * What a thing takes, and what a material is for (#37).
     *
     * <p>The bill of every piece of work in this game is data — {@code material_process_input} for what is
     * always wanted, {@code material_process_input_group} for "any one of these will do" — and a Chronicle
     * could not ask. Measured on a booted world:
     *
     * <pre>
     *   what do I need for a basket  -> SENSE_BODY: "There is a hard pressure low in you…"
     *   what does a basket take      -> nothing
     *   what is clay good for        -> nothing
     *   what can I do with the clay  -> nothing
     * </pre>
     *
     * <p>The first of those is the worst kind of wrong answer there is: a question about materials answered
     * with the state of the player's bowels, in the same even voice as every true answer.
     *
     * <p>Two directions, because a player asks it both ways round. Name a piece of WORK and this reads its
     * bill and says which of it is within reach; name a MATERIAL and it says what that material goes into.
     * Both are readings of a thing the player NAMED — it is deliberately not "what can I make here", which
     * would be a menu of the catalogue, and this project answers questions rather than offering menus.
     */
    @Transactional(readOnly = true)
    public String[] judgeMaking(UUID chronicle, UUID location, String text) {
        String v = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);

        // ---- WHICH THING IS BEING ASKED ABOUT. Not {@code matcher.match}, which is the right tool for an
        // instruction and the wrong one for a question: it asks ActivityClassifier for a VERB first, and "what
        // do I need for a stone axe" has none. Measured — the matcher answered that one (the output's own name
        // is in the sentence) and refused `what do I need for a basket`, `what does tanning a hide take` and
        // `what is clay good for`: three of the four sentences that started this.
        //
        // A question names a THING, so the catalogue is searched by name: the longest process keyword, process
        // name or output name the sentence contains. Longest wins, which is how the keyword matcher settles its
        // own ties, so the two cannot disagree about which work a name belongs to. Four characters is the floor,
        // because below it every sentence contains somebody's keyword.
        // AS WHOLE WORDS, NOT AS SUBSTRINGS. The first cut of this asked `position(lower(name) in sentence) > 0`
        // and so answered `what do I need for a fur CAPE` with the bill for a fur CAP — "fur cap" is inside
        // "fur cape", and the catalogue holds both. That is this project's signature defect, committed inside
        // the very reading I built to fix another one of it, and found by playing the clothing chain.
        //
        // The sentence and the name are both padded and stripped to words, so a name only matches where it ends
        // at a word boundary — the same trick keepsSuchABeast uses on species keys for the same reason.
        String words = asWholeWords(v);
        java.util.List<java.util.Map<String,Object>> tiedOnTheSameWords = jdbc.queryForList(
            "WITH scored AS (" +
            "  SELECT mp.process_key, COALESCE(o.display_name, mp.display_name) AS name, GREATEST(" +
            "     COALESCE((SELECT MAX(length(k)) FROM unnest(string_to_array(mp.keywords, ',')) k " +
            "                WHERE ? LIKE '% ' || lower(trim(k)) || ' %'), 0), " +
            "     CASE WHEN ? LIKE '% ' || lower(mp.display_name) || ' %' THEN length(mp.display_name) ELSE 0 END, " +
            "     CASE WHEN o.display_name IS NOT NULL AND ? LIKE '% ' || lower(o.display_name) || ' %' " +
            "          THEN length(o.display_name) ELSE 0 END) AS hit " +
            "    FROM material_process mp LEFT JOIN item_definition o ON o.item_key = mp.output_item_key) " +
            "SELECT process_key, name FROM scored " +
            " WHERE hit >= 4 AND hit = (SELECT MAX(hit) FROM scored) ORDER BY name LIMIT 6",
            words, words, words);
        // ONE WORK, OR THE ASK — never the lexically first of several. Several processes declare the bare
        // keyword "cape" (the shoulder capes own it outright), so `what do I need for a fur cape` — a thing the
        // catalogue does not hold — matched them all equally and the old LIMIT 1 answered with whichever sorted
        // first: "Shingle a bark rain cape takes 3 bark sheet". A tie settled by name order is exactly what V318
        // settled for the ACTS, and the same answer serves here: say which works it could be.
        if (tiedOnTheSameWords.size() == 1)
            return judgeNamedWork(chronicle, location, (String) tiedOnTheSameWords.get(0).get("process_key"));
        if (tiedOnTheSameWords.size() > 1) {
            java.util.List<String> said = new java.util.ArrayList<>();
            for (java.util.Map<String,Object> row : tiedOnTheSameWords) said.add(lower((String) row.get("name")));
            return new String[]{"SUCCEEDED", "Those words fit more than one piece of work: " + joinOr(said)
                + ". Name which, and what it takes can be reckoned."};
        }

        // ---- Asked about a MATERIAL: what does this stuff go into? On the catalogue's own names, so a material
        // added later is askable the day it exists.
        java.util.List<java.util.Map<String,Object>> named = jdbc.queryForList(
            "SELECT d.item_key, d.display_name FROM item_definition d " +
            "WHERE ? LIKE '% ' || lower(d.display_name) || ' %' " +
            "   OR ? LIKE '% ' || replace(d.item_key,'_',' ') || ' %' " +
            "ORDER BY length(d.display_name) DESC LIMIT 1", words, words);
        if (!named.isEmpty()) {
            String key = (String) named.get(0).get("item_key");
            String name = lower((String) named.get(0).get("display_name"));
            java.util.List<String> into = jdbc.queryForList(
                "SELECT DISTINCT COALESCE(o.display_name, mp.display_name) FROM material_process mp " +
                "LEFT JOIN item_definition o ON o.item_key = mp.output_item_key " +
                "WHERE EXISTS (SELECT 1 FROM material_process_input i WHERE i.process_key=mp.process_key AND i.item_key=?) " +
                "   OR EXISTS (SELECT 1 FROM material_process_input_group g WHERE g.process_key=mp.process_key AND g.item_key=?) " +
                "ORDER BY 1 LIMIT 6", String.class, key, key);
            if (into.isEmpty()) return new String[]{"SUCCEEDED",
                "You turn the " + name + " over and cannot think of a thing in your experience that is made from it."};
            java.util.List<String> said = new java.util.ArrayList<>();
            for (String thing : into) said.add(lower(thing));
            return new String[]{"SUCCEEDED", "The " + name + " goes into " + joinAnd(said)
                + (into.size() >= 6 ? ", and more besides." : ".")};
        }

        // ---- A FAMILY WORD IS NOT A FAILURE. "what do I need for a basket" names no single thing — the
        // catalogue holds a large basket, a burden basket, a lidded basket, a backpack basket — and the honest
        // answer is the one V318 settled on for the same problem in the ACTS: say which works it could be and
        // let the player name one. Searched the other way round from the block above: the sentence's own head
        // word inside the catalogue's names, rather than a catalogue name inside the sentence.
        String head = nameAskedAbout(v);
        if (head.length() >= 3) {
            java.util.List<java.util.Map<String,Object>> couldBe = jdbc.queryForList(
                "SELECT mp.process_key, COALESCE(o.display_name, mp.display_name) AS name FROM material_process mp " +
                "LEFT JOIN item_definition o ON o.item_key = mp.output_item_key " +
                "WHERE ' ' || lower(COALESCE(o.display_name, mp.display_name)) || ' ' LIKE '% ' || ?::text || ' %' " +
                "ORDER BY 2 LIMIT 6", head);
            if (couldBe.size() == 1) return judgeNamedWork(chronicle, location, (String) couldBe.get(0).get("process_key"));
            if (couldBe.size() > 1) {
                java.util.List<String> said = new java.util.ArrayList<>();
                for (java.util.Map<String,Object> row : couldBe) said.add(lower((String) row.get("name")));
                return new String[]{"SUCCEEDED", "There is more than one of those: " + joinOr(said)
                    + ". Name which, and what it takes can be reckoned."};
            }
        }

        return new String[]{"FAILED", "You cast about for what that would take, and cannot bring the thing itself to mind "
            + "clearly enough to reckon it. Name the work or the stuff of it."};
    }

    /**
     * What a plant carries now, said in the order a gather would take it (#1153): the drops that carry the
     * plant's own name first, then food, then the rest by name. At most three, as "hazel rod, loose bark strip
     * and dry twig".
     */
    private String whatThePlantCarries(String floraKey, java.util.List<java.util.Map<String,Object>> drops) {
        String plantWord = floraKey.contains("_") ? floraKey.substring(0, floraKey.indexOf('_')) : floraKey;
        java.util.List<String[]> ranked = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> d : drops) {
            String key = (String) d.get("item_key");
            java.util.Map<String,Object> row = jdbc.queryForMap(
                "SELECT lower(display_name) AS name, category FROM item_definition WHERE item_key=?", key);
            int rank = key.startsWith(plantWord) ? 0 : "FOOD".equals(row.get("category")) ? 1 : 2;
            ranked.add(new String[]{Integer.toString(rank), key, (String) row.get("name")});
        }
        ranked.sort(java.util.Comparator.comparing((String[] a) -> a[0]).thenComparing(a -> a[1]));
        java.util.List<String> said = new java.util.ArrayList<>();
        for (int i = 0; i < ranked.size() && i < 3; i++) said.add(ranked.get(i)[2]);
        return joinAnd(said);
    }

    /** The bill of one named piece of work, from BOTH input tables, against what is within reach (#37). */
    /**
     * A thing that does not come on by waiting (#37).
     *
     * <p>{@code is the hide ready} is the question a player asks after a kill, and it has an answer the game
     * had no way to give: a hide does not become leather by being left. It becomes leather by fleshing,
     * dehairing and tanning, each of which turns on a tool, and the catalogue holds every step of it. The
     * sentence reached nothing, and {@code how far along is the hide} reached MEASURE — "you pace it out and
     * reckon by eye", a progress question answered by pacing out the ground.
     *
     * <p>So this says the true thing and then the useful thing: nothing is happening to it, and here is what
     * the next working of it would be. Read from both input tables, because a bill read from one of the two
     * reads as matter from nothing.
     *
     * <p>Returns null when the sentence names no catalogue item, so the caller can fall through rather than
     * answer about nothing.
     */
    @Transactional(readOnly = true)
    public String[] whatWaitingWillNotDo(UUID chronicle, UUID location, String text) {
        String[] named = itemNamedIn(text);
        if (named == null) return null;
        String word = named[1];
        java.util.List<String> keys = named[0] != null ? java.util.List.of(named[0])
            : jdbc.queryForList("SELECT item_key FROM item_definition WHERE lower(display_name)=? " +
                                "   OR lower(display_name) LIKE ? ORDER BY length(display_name) LIMIT 8",
                                String.class, singular(word), "% " + singular(word));
        if (keys.isEmpty()) return null;

        int have = 0;
        for (String key : keys) have += reachCountAt(chronicle, location, key);

        StringBuilder in = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) in.append(i == 0 ? "?" : ",?");
        java.util.List<java.util.Map<String,Object>> next = jdbc.queryForList(
            "SELECT DISTINCT mp.display_name AS work, COALESCE(o.display_name, mp.output_item_key) AS makes, " +
            "       COALESCE(mp.tool_class,'') AS tool " +
            "FROM material_process mp LEFT JOIN item_definition o ON o.item_key=mp.output_item_key " +
            "WHERE EXISTS (SELECT 1 FROM material_process_input i WHERE i.process_key=mp.process_key " +
            "                AND i.item_key IN (" + in + ")) " +
            "   OR EXISTS (SELECT 1 FROM material_process_input_group g WHERE g.process_key=mp.process_key " +
            "                AND g.item_key IN (" + in + ")) " +
            "ORDER BY work LIMIT 3",
            java.util.stream.Stream.concat(keys.stream(), keys.stream()).toArray());

        StringBuilder b = new StringBuilder();
        if (have == 0) b.append("You have no ").append(word).append(" in reach, so there is none of it to be ready. ");
        // Said without an article, because the asker's word may be a count noun or not: "a leather is not a
        // thing that comes on by waiting" is not English, and echoing the player's own word is the rule here.
        else b.append("Waiting does nothing to ").append(word).append(": nothing happens to it until it is ")
              .append("worked. You have ").append(have).append(" to hand. ");
        if (next.isEmpty()) {
            b.append(have == 0 ? "" : "Nothing in your knowledge works it further; it is as finished as it gets.");
            return new String[]{"SUCCEEDED", b.toString().trim()};
        }
        java.util.List<String> steps = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> row : next) {
            String tool = (String) row.get("tool");
            steps.add(lower((String) row.get("work")) + ", which makes " + lower((String) row.get("makes"))
                + (tool.isBlank() ? "" : " and turns on " + toolSaid(tool)
                    + (hasToolOfClass(chronicle, tool) ? " (you are carrying one)" : " (you have none)")));
        }
        b.append(steps.size() == 1 ? "The working of it is " : "The workings of it are ").append(joinAnd(steps)).append('.');
        return new String[]{"SUCCEEDED", b.toString()};
    }

    private String[] judgeNamedWork(UUID chronicle, UUID location, String process) {
        java.util.Map<String,Object> head = jdbc.queryForMap(
            "SELECT display_name, output_item_key, COALESCE(tool_class,'') AS tool_class, " +
            "       requires_fire, requires_water FROM material_process WHERE process_key=?", process);
        StringBuilder b = new StringBuilder(((String) head.get("display_name")));

        java.util.List<String> wants = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> row : jdbc.queryForList(
                "SELECT i.item_key, i.quantity, COALESCE(d.display_name, i.item_key) AS name " +
                "FROM material_process_input i LEFT JOIN item_definition d ON d.item_key=i.item_key " +
                "WHERE i.process_key=? ORDER BY i.item_key", process)) {
            String key = (String) row.get("item_key");
            int quantity = ((Number) row.get("quantity")).intValue();
            int have = reachCountAt(chronicle, location, key);
            wants.add(quantity + " " + lower((String) row.get("name"))
                + (have >= quantity ? " (you have them)" : have > 0 ? " (you have " + have + ")" : " (you have none)"));
        }
        // AND THE OTHER INPUT TABLE. A bill read from one of the two reads as matter from nothing — tanning
        // looks like two pieces of oak bark and no hide at all. The group is an "any one of these", and saying
        // it that way is the useful half: a keeper wants to know a boar hide will do.
        for (String group : jdbc.queryForList(
                "SELECT DISTINCT group_name FROM material_process_input_group WHERE process_key=? ORDER BY group_name",
                String.class, process)) {
            java.util.List<String> options = new java.util.ArrayList<>();
            int quantity = 1;
            for (java.util.Map<String,Object> row : jdbc.queryForList(
                    "SELECT g.item_key, g.quantity, COALESCE(d.display_name, g.item_key) AS name " +
                    "FROM material_process_input_group g LEFT JOIN item_definition d ON d.item_key=g.item_key " +
                    "WHERE g.process_key=? AND g.group_name=? ORDER BY g.item_key", process, group)) {
                options.add(lower((String) row.get("name")));
                quantity = ((Number) row.get("quantity")).intValue();
            }
            if (!options.isEmpty()) wants.add(quantity + " of any one of " + joinOr(options));
        }

        b.append(wants.isEmpty() ? " takes nothing but the working of it" : " takes " + joinAnd(wants));
        String tool = (String) head.get("tool_class");
        if (!tool.isBlank()) b.append(", and it turns on ").append(toolSaid(tool))
            .append(hasToolOfClass(chronicle, tool) ? " — which you are carrying" : " — which you have not got");
        if (Boolean.TRUE.equals(head.get("requires_fire"))) b.append(". It wants a fire");
        if (Boolean.TRUE.equals(head.get("requires_water"))) b.append(". It wants water at hand");
        b.append('.');
        return new String[]{"SUCCEEDED", b.toString()};
    }

    /**
     * The head word of what is being asked about (#37) — "what do I need for a basket" -> "basket".
     *
     * <p>Only the words after the frame, with articles dropped, because the frame's own words are in every one
     * of these sentences and would match half the catalogue. The LAST word is taken: in this game's names the
     * head noun comes last ("burden basket", "stone axe", "fiber cordage"), which is the same reason the
     * husbandry vocabulary matches on the last word of a species key.
     */
    private static String nameAskedAbout(String v) {
        String after = v;
        for (String frame : new String[]{"what do i need to make", "what do i need for", "what is needed for",
                                         "what can i do with the", "what can i do with", "what goes into",
                                         "what does it take to make", "what would it take to make",
                                         "what does", "what do", "what is", "what are", "what use is"}) {
            int at = after.indexOf(frame);
            if (at >= 0) { after = after.substring(at + frame.length()); break; }
        }
        after = (" " + after + " ").replace("good for", " ").replace(" take ", " ").replace("?", " ")
                     .replace(" for ", " ").replace(" the ", " ").replace(" a ", " ").replace(" an ", " ")
                     .replace(" some ", " ").replace(" my ", " ").trim();
        if (after.isBlank()) return "";
        String[] words = after.split("\\s+");
        String last = words[words.length - 1];
        // A plural reads as its singular in this catalogue's names, and nothing here is named with a trailing
        // s that carries meaning.
        if (last.length() > 3 && last.endsWith("s") && !last.endsWith("ss")) last = last.substring(0, last.length() - 1);
        return last;
    }

    /**
     * A sentence reduced to padded words, so a catalogue name can only match where a word ends (#37).
     *
     * <p>Non-letters become spaces and the whole is padded, which makes {@code LIKE '% name %'} a whole-word
     * test: "fur cap" no longer matches inside "what do I need for a fur cape", and a trailing question mark no
     * longer defeats the last word.
     */
    private static String asWholeWords(String v) {
        return " " + (v == null ? "" : v.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim()) + " ";
    }

    /** A tool class as a person would say it, rather than the enum the row carries. */
    private static String toolSaid(String toolClass) {
        return switch (toolClass) {
            case "CUTTING" -> "a cutting edge";
            case "STRIKING" -> "something to strike with";
            case "AXE" -> "an axe";
            case "DIGGING" -> "something to dig with";
            case "POUNDING" -> "something to pound with";
            default -> toolClass.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
    }

    private static String lower(String s) { return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT); }

    /** "a, b or c" — the group reading wants OR where the bill wants AND. */
    private static String joinOr(java.util.List<String> parts) {
        if (parts.size() == 1) return parts.get(0);
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " or " + parts.get(parts.size() - 1);
    }

    /** Reachable count of a material — carried, in carried containers, or on the ground/store at {@code location}. */
    @Transactional(readOnly = true)
    public int reachCountAt(UUID chronicle, UUID location, String itemKey) { return reachCount(chronicle, location, itemKey); }

    /**
     * Weave a net from processed fibre cordage (#43/#44). A full fishing net is mesh only; a landing net
     * adds a bent-branch hoop. The knotting needs a blade to trim and start the cordage, so a cutting tool
     * is required as with the other primitive crafts. Materials are consumed from reach (carried + on-site
     * store), and the finished net is a persistent object carried or set down if the load is already full.
     */
    @Transactional public ItemView craftFishingNet(boolean landing, Instant at) {
        UUID chronicle = activeChronicle();
        int cordage = landing ? 3 : 6;
        if (!hasCuttingTool(chronicle)) throw new IllegalStateException("Without an edge the cordage only frays where you try to part it, and the net cannot be started.");
        if (!hasAtLeast(chronicle, "fiber_cordage", cordage) || (landing && !hasAtLeast(chronicle, "dry_branch", 2)))
            throw new IllegalStateException("Insufficient physical material.");
        for (int i = 0; i < cordage; i++) if (!consumeOne(chronicle, "fiber_cordage", at)) throw new IllegalStateException("Material changed.");
        if (landing) for (int i = 0; i < 2; i++) if (!consumeOne(chronicle, "dry_branch", at)) throw new IllegalStateException("Material changed.");
        String key = landing ? "landing_net" : "fishing_net";
        String name = landing ? "Hoop landing net" : "Woven fishing net";
        UUID net = UUID.randomUUID();
        createCraftedItem(chronicle, chronicleLocation(chronicle), net, key, name, at, "CRAFTED", QualityGrade.SOUND);
        return new ItemView(net, name, key, withinCarryCapacity(chronicle) ? chronicle : null, null);
    }

    /**
     * Make a primitive utility belt (#35): a fibre strap with tool loops. Catalogued in Phase 0 with a
     * technique but no runnable route, so it never assembled. Cordage for the strap + plant fibre for the
     * loops, and a blade to cut and fit them; the belt equips to the waist (compatibility seeded in V47).
     */
    @Transactional public ItemView craftUtilityBelt(Instant at) {
        UUID chronicle = activeChronicle();
        if (!hasCuttingTool(chronicle)) throw new IllegalStateException("Without an edge the cordage only frays where you try to part it, and the strap cannot be cut to length.");
        if (!hasAtLeast(chronicle, "fiber_cordage", 2) || !hasAtLeast(chronicle, "plant_fiber", 2))
            throw new IllegalStateException("Insufficient physical material.");
        for (int i = 0; i < 2; i++) if (!consumeOne(chronicle, "fiber_cordage", at)) throw new IllegalStateException("Material changed.");
        for (int i = 0; i < 2; i++) if (!consumeOne(chronicle, "plant_fiber", at)) throw new IllegalStateException("Material changed.");
        UUID belt = UUID.randomUUID();
        createCraftedItem(chronicle, chronicleLocation(chronicle), belt, "utility_belt", "Primitive utility belt", at, "CRAFTED", QualityGrade.SOUND);
        return new ItemView(belt, "Primitive utility belt", "utility_belt", withinCarryCapacity(chronicle) ? chronicle : null, null);
    }

    /**
     * Whether the Chronicle can reach a sound tool of this class, read from the tool registry rather than a
     * hand-written list. tool_profile is what the material processes already consult, but the assembly stages and
     * this cutting check each carried their own hardcoded lists, and the lists had fallen behind the registry: ten
     * registered CUTTING tools were invisible to them (bronze, obsidian, chert and flint knives among them), four
     * STRIKING ones, and every metal AXE — so a Chronicle could smelt an iron axe and still be unable to notch a log
     * that a stone axe could. Reading the registry keeps one answer to "can I cut this" everywhere.
     */
    @Transactional(readOnly = true)
    public boolean hasToolOfClass(UUID chronicle, String toolClass) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' " +
            "  UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id " +
            "  JOIN world_object n ON n.id=ic.item_id WHERE n.lifecycle_state='ACTIVE') " +
            "SELECT EXISTS(SELECT 1 FROM reachable x JOIN item_instance i ON i.object_id=x.id " +
            "  JOIN tool_profile t ON t.item_key=i.item_key " +
            "  WHERE t.tool_class=? AND i.condition_state NOT IN ('BROKEN','DESTROYED'))",
            Boolean.class, chronicle, toolClass));
    }

    /** True if the Chronicle can reach any blade capable of cutting or carving — every registered CUTTING tool. */
    @Transactional(readOnly = true)
    public boolean hasCuttingTool(UUID chronicle) {
        return hasToolOfClass(chronicle, "CUTTING");
    }

    /**
     * Light and spend a portable light to work by in the dark (#75): a rushlight or tallow candle burns down to
     * nothing for the task; an oil lamp keeps, but a measure of fish oil is burned. Returns false when the
     * Chronicle has no light to strike — then the fine work cannot be done. A fire in reach is checked by the
     * caller and needs none of these.
     */
    @Transactional
    public boolean consumePortableLight(UUID chronicle, Instant at) {
        // A bare flame will not stand in weather. The stone lantern cover exists for exactly this — the catalogue
        // calls it "a stone cover to hood a flame and control its light" — and nothing read it, so a Chronicle
        // could shape one, wear it, and be no better off in a gale than with a naked candle. Hooded, the flame
        // holds; unhooded, wind and rain take it before it lights anything. An oil lamp is a covered flame by its
        // own construction, so it is not gutted, and a fire in reach is the caller's business.
        if (guttering(chronicle) && !hasAtLeast(chronicle,"stone_lantern_cover",1)) {
            boolean lampInstead = hasAtLeast(chronicle,"oil_lamp",1)
                && (hasAtLeast(chronicle,"fish_oil",1) || hasAtLeast(chronicle,"rendered_tallow",1));
            if (!lampInstead) return false;
        }
        if (hasAtLeast(chronicle,"firebrand",1))     return consumeOne(chronicle,"firebrand",at);   // a burning brand is a light before it is anything else
        if (hasAtLeast(chronicle,"resin_torch",1))   return consumeOne(chronicle,"resin_torch",at); // the primitive bare-hand light (#125)
        if (hasAtLeast(chronicle,"rush_light",1))    return consumeOne(chronicle,"rush_light",at);
        if (hasAtLeast(chronicle,"tallow_candle",1)) return consumeOne(chronicle,"tallow_candle",at);
        if (hasAtLeast(chronicle,"oil_lamp",1) && hasAtLeast(chronicle,"fish_oil",1)) return consumeOne(chronicle,"fish_oil",at);
        // The same lamp burns rendered tallow as readily as fish oil — a fat lamp, the commonest light there was, so
        // working after dark does not hang on having fished. Fish oil is spent first when both are to hand (#182 gives
        // rendered_tallow a use beyond candles).
        if (hasAtLeast(chronicle,"oil_lamp",1) && hasAtLeast(chronicle,"rendered_tallow",1)) return consumeOne(chronicle,"rendered_tallow",at);
        return false;
    }

    /** Weather on the Chronicle's own ground that would take a bare flame: driven rain, snow, or a real wind. */
    public boolean weatherWouldGutterALight(UUID chronicle) { return guttering(chronicle); }

    /**
     * Whether the weather here would take a flame before it caught.
     *
     * <p>Not under rock. A cave mouth already counts as shelter for the body ({@code shelterInReach}) and
     * {@code BiomeClimate} blocks its wind; a cave interior has no weather at all. Anything that keeps the rain
     * off a Chronicle keeps it off the flame in their hand, so neither can gutter a light.
     *
     * <p>This was a real fault, and an intermittent one. The refusal message checks guttering BEFORE it checks
     * the rock, so a Chronicle in a cave during a storm was told the weather was taking their flame — untrue of
     * where they were standing, and it made the cave's own "the daylight gets a few paces into the rock"
     * message unreachable whenever it happened to be raining outside. CI failed on exactly that, in a run whose
     * only other change was narration prose.
     */
    /** Public since #37's light reading asks it, so what a Chronicle is TOLD about the weather taking a bare
     *  flame is the same question that decides whether it does. A second copy of it in the reading is exactly
     *  the drift this project keeps undoing. */
    public boolean guttering(UUID chronicle) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_object body JOIN world_chunk c ON c.id=body.current_location_id " +
            "CROSS JOIN LATERAL local_sky(c.id) ww " +
            "WHERE body.id=? AND c.biome NOT IN ('CAVE_MOUTH','CAVE_INTERIOR') " +
            "  AND (ww.weather_kind IN ('STORM','RAIN','SNOW') OR ww.wind_speed_kph >= 30))",
            Boolean.class, chronicle));
    }
    /** Northern-hemisphere season derived from the simulated instant's month, until a dedicated world-clock season exists. */
    private static String seasonOf(Instant at) {
        int month = at.atZone(java.time.ZoneOffset.UTC).getMonthValue();
        return switch (month) {
            case 3, 4, 5 -> "SPRING";
            case 6, 7, 8 -> "SUMMER";
            case 9, 10, 11 -> "AUTUMN";
            default -> "WINTER";
        };
    }

    /** Carve a hearth board and spindle from a dry branch — the reusable friction-fire kit. Needs a blade. */
    @Transactional
    public boolean craftFireKit(Instant at) {
        UUID chronicle=activeChronicle();
        if(!hasCuttingTool(chronicle) || !hasAtLeast(chronicle,"dry_branch",1)) return false;
        if(capacityHeadroomUnits(chronicle,"hearth_board")<=0 || capacityHeadroomUnits(chronicle,"fire_spindle")<=0) return false;
        if(!consumeOne(chronicle,"dry_branch",at)) return false;
        createCarriedItem(chronicle,"hearth_board","Hearth board",at,"CRAFTED");
        createCarriedItem(chronicle,"fire_spindle","Fire spindle",at,"CRAFTED");
        return true;
    }

    /**
     * Make one piece of ignition kit beyond the basic board and spindle (V49).
     * Each of the nine fire-making methods needs its own gear, and a method whose
     * kit cannot be made is a method that does not exist — the flaw the item
     * reachability invariant now guards against.
     *
     * @return [outcome, narration]
     */
    @Transactional
    public String[] craftFireTool(UUID chronicle, String actionText, Instant at) {
        String v = actionText.toLowerCase(java.util.Locale.ROOT);
        record Kit(String key, String name, String needKey, int needQty, boolean blade, String made) { }
        Kit k =
            v.contains("bow")                                   ? new Kit("fire_bow","Fire bow","dry_branch",1,true,"You bend a springy branch and string it with cord until it draws true. The bow will drive a spindle far faster than palms ever could.")
          : v.contains("socket")||v.contains("bearing")||v.contains("handhold") ? new Kit("fire_socket","Bearing block","field_stone",1,true,"You hollow a socket into the stone, smooth enough that the spindle can spin under your whole weight without binding.")
          : v.contains("plough")||v.contains("plow")            ? new Kit("plough_board","Fire plough board","dry_branch",2,true,"You cut a long straight groove down the face of the board — a track for the point to run and pile its own dust ahead of it.")
          : v.contains("saw")                                   ? new Kit("fire_saw_set","Fire saw set","dry_branch",2,true,"You split the wood and notch it, so one piece can be sawn hard across the other.")
          : v.contains("char")                                  ? new Kit("char_tinder","Charred tinder","plant_fiber",2,false,"You char the fiber slowly and smother it before it burns away. What is left will take a spark that raw fiber would shrug off.")
          : v.contains("ember")||v.contains("bundle")           ? new Kit("ember_bundle","Ember bundle","plant_fiber",3,false,"You pack the fiber into a tight bundle with a hollow at its heart — somewhere an ember can travel and stay alive.")
          :                                                       null;
        // Name the kit this makes rather than a shrug (#1125): "craft a fire poker" was told only that the wood was
        // turned over, which said nothing about why.
        if (k == null) return new String[]{"FAILED","The fire kit shaped this way is a fire bow, a bearing block, a fire plough board, a fire saw set, charred tinder or an ember bundle, and what you named is none of those."};
        if (k.blade() && !hasCuttingTool(chronicle))
            return new String[]{"FAILED","The shaping needs a blade, and you have none."};
        if (!hasAtLeast(chronicle, k.needKey(), k.needQty()))
            return new String[]{"FAILED","You have not got the material to hand for that."};
        // An ember bundle is only worth carrying if there is a live fire to take from.
        if ("ember_bundle".equals(k.key())) {
            Boolean live = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM fire_state fs JOIN world_object w ON w.id=fs.construction_id JOIN world_object body ON body.current_location_id=w.current_location_id WHERE body.id=? AND fs.active=true)", Boolean.class, chronicle);
            if (!Boolean.TRUE.equals(live)) return new String[]{"FAILED","You build the bundle and hold it ready, but there is no live fire here to take an ember from. It stays cold in your hands."};
        }
        for (int i = 0; i < k.needQty(); i++) consumeOne(chronicle, k.needKey(), at);
        createCarriedItem(chronicle, k.key(), k.name(), at, "CRAFTED");
        return new String[]{"SUCCEEDED", k.made()};
    }

    /**
     * Build a piece of furniture and set it down at the chronicle's location — a
     * world object fixed to a place, not carried. Woodworking needs a blade and
     * dry branches lashed with fiber; a stone shelf is built up from slabs. A
     * container piece (a shelf) gains storage. Returns false on missing material.
     */
    @Transactional
    public boolean craftFurniture(UUID chronicle, UUID location, String itemKey, String displayName, int branches, int slabs, boolean container, int capMass, int capVol, Instant at) {
        if (branches > 0 && (!hasCuttingTool(chronicle) || !hasAtLeast(chronicle,"dry_branch",branches) || !hasAtLeast(chronicle,"plant_fiber",1))) return false;
        if (slabs > 0 && !hasAtLeast(chronicle,"stone_slab",slabs)) return false;
        if (branches == 0 && slabs == 0) return false;
        for (int i=0;i<branches;i++) if(!consumeOne(chronicle,"dry_branch",at)) return false;
        for (int i=0;i<slabs;i++) if(!consumeOne(chronicle,"stone_slab",at)) return false;
        if (branches > 0) consumeOne(chronicle,"plant_fiber",at);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ITEM',?,?)", id, displayName, location);
        jdbc.update("INSERT INTO item_instance (object_id,item_key,condition_state) VALUES (?,?,'SOUND')", id, itemKey);
        if (container) jdbc.update("INSERT INTO container_properties (object_id,max_mass_grams,max_volume_ml) VALUES (?,?,?)", id, capMass, capVol);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CRAFTED',jsonb_build_object('recipe',?,'placedAt',?::text))", id, Timestamp.from(at), itemKey, location.toString());
        return true;
    }
    /**
     * The catalogue's own words for these item keys, lower-cased, in the order asked.
     *
     * <p>Code that holds a key and tells the player about it has to name it somehow, and every place that
     * needed one wrote its own query or, worse, a literal. A refusal that names the wrong thing is worse than
     * one that names nothing: #871 is a bow-drill refusal saying the hands could raise no heat "from bare wood
     * alone" to a Chronicle who had the board, the spindle and the bow and was missing only the bearing block.
     *
     * <p>A key the catalogue does not hold is read as itself with its underscores opened out, so a name is
     * never empty.
     */
    @Transactional(readOnly = true)
    public java.util.List<String> plainNamesOf(java.util.List<String> itemKeys) {
        if (itemKeys == null || itemKeys.isEmpty()) return java.util.List.of();
        java.util.Map<String,String> named = new java.util.HashMap<>();
        String places = String.join(",", java.util.Collections.nCopies(itemKeys.size(), "?"));
        for (java.util.Map<String,Object> row : jdbc.queryForList(
                "SELECT item_key, display_name FROM item_definition WHERE item_key IN (" + places + ")",
                itemKeys.toArray()))
            named.put((String) row.get("item_key"), ((String) row.get("display_name")).toLowerCase(java.util.Locale.ROOT));
        return itemKeys.stream().map(k -> named.getOrDefault(k, k.replace('_', ' '))).toList();
    }

    /**
     * Tease a fine, dry nest that can catch an ember — from plant fibre, or from cattail down or tinder
     * fungus, both of which take a spark as well or better (#75 real-world tinders) — and say WHICH (#898).
     *
     * <p>This method accepts eight different tinder stocks and returned a boolean, so the one line that
     * reports it said "You tease plant fiber apart" whichever of them was consumed. A Chronicle who gathered
     * three dry twigs and made a nest from one was taught that plant fibre is what tinder comes from, while
     * two bark fibre bundles sat untouched in the pack. The act was right; the sentence taught the wrong
     * material, and a player learns this world from its sentences.
     *
     * <p>What making a tinder nest came to (#1156): the stock it was made {@code from}, or, when that is null, the
     * stock that was there but could not be carried as a nest ({@code noRoomWith}), or neither when nothing to hand
     * takes a spark at all. Two refusals that are not the same refusal, and a player must be told which.
     */
    public record Tinder(String from, String noRoomWith) { }

    /**
     * Make a tinder nest from the first stock to hand that can be carried once it is one (#1156).
     *
     * <p>Chronicle 60 carried six plant fibre and was told twice that "nothing here is dry and fine enough to catch
     * an ember"; it set a digging stick and a pelt down and the same craft worked. The capacity test ran BEFORE the
     * stock was chosen, and asked for room for a whole new nest as if nothing were used up to make it, and its
     * refusal came back as the same null as having no tinder at all. A nest from fibre is 40 g and 220 ml out of
     * 80 g and 250 ml in: making it LIGHTENS the pack, and it was refused for weight.
     *
     * <p>So each stock is judged by the load AFTER the trade, the stock out and the nest in, which is the only
     * load {@link #createCarriedItem} will hold the Chronicle to.
     */
    @Transactional
    public Tinder makeTinder(Instant at) {
        UUID chronicle=activeChronicle();
        LoadState load = loadState(chronicle);
        int[] nest = unitDimensions("tinder_nest");
        String noRoomWith = null;
        // Bare-hand tinder stock (#192): dry leaf litter, dry twigs, and a tuft of shed fur all take a spark.
        for (String k : new String[]{"cattail_fluff","birch_polypore","fatwood_stick","wood_shaving","plant_fiber","fallen_leaf_litter","dry_twig","shed_fur_tuft"}) {
            if (!hasAtLeast(chronicle, k, 1)) continue;
            // Only a unit taken OUT OF THE PACK lightens it. Stock lying in reach on the ground is consumed too,
            // and then the nest is all gain to the load.
            int[] in = nextConsumedIsCarried(chronicle, k) ? unitDimensions(k) : new int[]{0, 0};
            if (!fitsOnceTraded(load, in, nest)) { if (noRoomWith == null) noRoomWith = k; continue; }
            if (!consumeOne(chronicle, k, at)) continue;
            createCarriedItem(chronicle,"tinder_nest","Tinder nest",at,"CRAFTED");
            return new Tinder(k, null);
        }
        return new Tinder(null, noRoomWith);
    }

    /**
     * Whether the unit {@link #consumeOne} would take next is one the Chronicle CARRIES, in its pack or in something
     * the pack holds, rather than one lying in reach (#1156). Same order consumeFromReach spends in.
     */
    private boolean nextConsumedIsCarried(UUID chronicle, String itemKey) {
        UUID location = chronicleLocation(chronicle);
        UUID next = jdbc.query(REACHABLE_CTE +
            "SELECT r.id FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN world_object w ON w.id=r.id " +
            "WHERE i.item_key=? " + POOREST_FIRST + "LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, chronicle, location, itemKey, chronicle);
        if (next == null) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "WITH RECURSIVE up(id, owner) AS (SELECT id, current_owner_id FROM world_object WHERE id=? " +
            "  UNION ALL SELECT w.id, w.current_owner_id FROM world_object w JOIN up ON w.id=up.owner) " +
            "SELECT EXISTS(SELECT 1 FROM up WHERE owner=?)", Boolean.class, next, chronicle));
    }

    /** An item's unit mass (g) and bulk (ml), zeros when the catalogue has no figure. */
    private int[] unitDimensions(String itemKey) {
        return jdbc.query("SELECT unit_mass_grams,unit_volume_ml FROM item_definition WHERE item_key=?",
            rs -> rs.next() ? new int[]{rs.getInt(1), rs.getInt(2)} : new int[]{0, 0}, itemKey);
    }

    /**
     * Whether a load stays within what can be carried once one unit {@code in} is given up and one unit {@code out}
     * is made from it (#1156): the load after the trade, against the same limits {@link #assertCarryCapacity} holds.
     * Pure.
     */
    static boolean fitsOnceTraded(LoadState load, int[] in, int[] out) {
        return load.massGrams() - in[0] + out[0] <= load.sustainedMassCapacityGrams()
            && load.bulkMl() - in[1] + out[1] <= load.directBulkCapacityMl()
            && out[0] <= load.maximumSingleLiftGrams();
    }

    @Transactional
    public void placeInContainer(UUID item, UUID container) {
        UUID chronicle=activeChronicle(); assertAccessible(item,chronicle); assertAccessible(container,chronicle);
        jdbc.update("DELETE FROM equipment_attachment WHERE item_id=?",item); jdbc.update("DELETE FROM item_containment WHERE item_id=?",item);
        jdbc.update("INSERT INTO item_containment (item_id,container_id) VALUES (?,?)",item,container);
        jdbc.update("UPDATE world_object SET current_owner_id=?,current_location_id=NULL WHERE id=?",container,item);
        assertCarryCapacity(chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,transition_type,to_container_id,payload) VALUES (?,'PLACED_IN_CONTAINER',?, '{}'::jsonb)",item,container);
    }

    @Transactional
    public void equip(UUID item,String position,String layer) {
        UUID chronicle=activeChronicle(); assertAccessible(item,chronicle);
        Integer compatible=jdbc.queryForObject("SELECT COUNT(*) FROM item_instance i JOIN item_equipment_compatibility c ON c.item_key=i.item_key WHERE i.object_id=? AND c.body_position=? AND c.layer=?",Integer.class,item,position,layer);
        if(compatible==null||compatible==0) throw new IllegalArgumentException("This item cannot be attached at that body position and layer.");
        // Whatever already occupies this slot is displaced back to carried — a new tool
        // taken in hand puts the old one away rather than colliding on the unique slot
        // key. Without this, auto-equipping a crafted tool into an occupied hand, or
        // equipping over one, throws a duplicate-key error that poisons the whole action.
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=? AND body_position=? AND layer=? AND item_id<>?",chronicle,position,layer,item);
        jdbc.update("DELETE FROM item_containment WHERE item_id=?",item); jdbc.update("INSERT INTO equipment_attachment (item_id,chronicle_id,body_position,layer) VALUES (?,?,?,?) ON CONFLICT (item_id) DO NOTHING",item,chronicle,position,layer);
        jdbc.update("UPDATE world_object SET current_owner_id=?,current_location_id=NULL WHERE id=?",chronicle,item);
        assertCarryCapacity(chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,transition_type,to_attachment,payload) VALUES (?,'EQUIPPED',?, '{}'::jsonb)",item,position+":"+layer);
    }
    @Transactional
    public boolean unequip(UUID item, Instant occurredAt) {
        UUID chronicle = activeChronicle(); assertAccessible(item, chronicle);
        Integer equipped = jdbc.queryForObject("SELECT COUNT(*) FROM equipment_attachment WHERE item_id=?", Integer.class, item);
        if (equipped == null || equipped == 0) return false;
        jdbc.update("DELETE FROM equipment_attachment WHERE item_id=?", item);
        jdbc.update("UPDATE world_object SET current_owner_id=? WHERE id=?", chronicle, item);
        assertCarryCapacity(chronicle);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'UNEQUIPPED','{}'::jsonb)", item, Timestamp.from(occurredAt));
        return true;
    }
    @Transactional
    public boolean drop(UUID item, UUID location, Instant occurredAt) {
        UUID chronicle = activeChronicle(); assertAccessible(item, chronicle);
        jdbc.update("DELETE FROM equipment_attachment WHERE item_id=?", item);
        jdbc.update("DELETE FROM item_containment WHERE item_id=?", item);
        jdbc.update("UPDATE world_object SET current_owner_id=NULL,current_location_id=? WHERE id=?", location, item);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'DROPPED',jsonb_build_object('locationId',?::text))", item, Timestamp.from(occurredAt), location.toString());
        return true;
    }
    /**
     * Take a named object up into the carried load — from the ground where it was dropped (#29/#41) or out of a
     * reachable container (#40 retrieve). The object keeps its UUID and full history; only its owner changes.
     * Fails specifically (not carried by that name / no room) rather than with generic no-effect narration.
     */
    @Transactional
    /**
     * Take up to {@code wanted} of the named thing from the ground or a reachable store (#1157). Live, Chronicle 60:
     * "pick up 2 dry branches" took one and said "the dry branch", and the second was still lying there. Every one
     * of the same kind is a candidate now, each is checked for its own way out (a shut container, the carry
     * limit), and the sentence says how many came and why not more.
     */
    public String[] pickUp(UUID chronicle, UUID location, String text, int wanted, Instant at) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> cands = jdbc.queryForList(
            "WITH RECURSIVE reach(id) AS (" +
            "SELECT id FROM world_object WHERE lifecycle_state='ACTIVE' AND (current_owner_id=? OR (current_owner_id IS NULL AND current_location_id=?)) " +
            "UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reach r ON r.id=ic.container_id JOIN world_object n ON n.id=ic.item_id WHERE n.lifecycle_state='ACTIVE') " +
            "SELECT w.id, w.display_name, i.item_key, (SELECT c.container_id FROM item_containment c WHERE c.item_id=w.id) AS held_in " +
            "FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.lifecycle_state='ACTIVE' AND (" +
            "  (w.current_owner_id IS NULL AND w.current_location_id=?) " +                                  // on the ground here
            "  OR w.id IN (SELECT c.item_id FROM item_containment c WHERE c.container_id IN (SELECT id FROM reach))) " + // in a reachable store
            "ORDER BY length(w.display_name) DESC",
            chronicle, location, location);
        if (cands.isEmpty()) return new String[]{"FAILED", "There is nothing here on the ground or in your stores to pick up."};
        // THE BASKET IS WHERE, NOT WHAT (#1159). Live: "Take the dry branch from the woven basket" was refused
        // with "You cannot carry the woven basket": the longest name anywhere in the sentence won, and the source
        // outranks the thing. The thing taken is named before "from"; the place it is taken from, after it.
        Said parts = whatAndWhere(lower);
        String fromWhere = parts.from() != null ? parts.from() : parts.into();
        UUID source = fromWhere == null ? null : containerNamedIn(chronicle, location, fromWhere);
        String sourceName = source == null ? null : jdbc.queryForObject("SELECT lower(display_name) FROM world_object WHERE id=?", String.class, source);
        if (source != null)
            cands = cands.stream().filter(c -> source.equals(c.get("held_in"))).toList();
        java.util.Map<String,Object> match = cands.stream()
            .filter(c -> parts.what().contains(((String)c.get("display_name")).toLowerCase(java.util.Locale.ROOT))).findFirst().orElse(null);
        if (match == null && source != null)
            return new String[]{"FAILED", "You look in the " + sourceName + ", but there is nothing by that name in it to take out."};
        if (match == null) return new String[]{"FAILED", "You look about, but nothing here by that name lies within reach to take up."};
        String key = (String) match.get("item_key"); String shown = (String) match.get("display_name");
        String name = shown.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> named = cands;
        java.util.List<UUID> same = named.stream()
            .filter(c -> key.equals(c.get("item_key")) && shown.equals(c.get("display_name")))
            .map(c -> (UUID) c.get("id")).toList();
        int taken = 0; String shut = null; boolean full = false;
        for (UUID id : same) {
            if (taken >= wanted) break;
            // A closed or sealed container must be opened before anything can be taken out of it (#67).
            String contState = jdbc.query("SELECT cp.access_state FROM item_containment ic JOIN container_properties cp ON cp.object_id=ic.container_id WHERE ic.item_id=?",
                rs -> rs.next() ? rs.getString(1) : null, id);
            if (contState != null && !"OPEN".equals(contState)) { if (shut == null) shut = contState.toLowerCase(java.util.Locale.ROOT); continue; }
            if (capacityHeadroomUnits(chronicle, key) < 1) { full = true; break; }
            jdbc.update("DELETE FROM item_containment WHERE item_id=?", id);
            jdbc.update("UPDATE world_object SET current_owner_id=?, current_location_id=NULL WHERE id=?", chronicle, id);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'PICKED_UP',jsonb_build_object('itemKey',?))", id, Timestamp.from(at), key);
            taken++;
        }
        if (taken == 0) {
            if (full) return new String[]{"FAILED", "You cannot carry the " + name + " — your load is already as much as you can bear. Set something down first."};
            return new String[]{"FAILED", "The " + name + " lies inside a " + shut + " container — open it before you can take anything out."};
        }
        if (taken == 1 && wanted <= 1) return new String[]{"SUCCEEDED", "You take up the " + name + " and add it to what you carry."};
        String said = taken == 1 ? "You take up the " + name + " and add it to what you carry."
            : "You take up " + taken + " " + pluralOf(name) + " and add them to what you carry.";
        if (wanted > taken) said += " " + whyNotMore("take", wanted, taken,
            full ? "you cannot carry any more than that" : shut != null ? "the rest are shut inside a " + shut + " container" : null);
        return new String[]{"SUCCEEDED", said};
    }

    /**
     * The shortfall said, so the number in the sentence is the number that moved (#1157, as #1038 did for dropping):
     * "You meant to take 4; you cannot carry any more than that." With no other reason, there were no more.
     */
    static String whyNotMore(String verb, int wanted, int moved, String reason) {
        return "You meant to " + verb + " " + wanted + "; " + (reason != null ? reason : (moved == 1 ? "that was the only one" : "that is all of them there were")) + ".";
    }

    /** Free (mass_grams, volume_ml) left in a container after its full nested contents. */
    private int[] containerFreeSpace(UUID container) {
        return jdbc.query(
            "WITH RECURSIVE contents(id) AS (SELECT item_id FROM item_containment WHERE container_id=? " +
            "UNION ALL SELECT ic.item_id FROM item_containment ic JOIN contents c ON ic.container_id=c.id) " +
            "SELECT cp.max_mass_grams - COALESCE((SELECT SUM(object_mass_grams(ii.object_id)) FROM contents JOIN item_instance ii ON ii.object_id=contents.id),0), " +
            "       cp.max_volume_ml  - COALESCE((SELECT SUM(object_volume_ml(ii.object_id))  FROM contents JOIN item_instance ii ON ii.object_id=contents.id),0) " +
            "FROM container_properties cp WHERE cp.object_id=?",
            rs -> rs.next() ? new int[]{rs.getInt(1), rs.getInt(2)} : new int[]{0, 0}, container, container);
    }

    /**
     * Move a named reachable item into a named reachable container (#40): the same UUID moves into the
     * container's containment, if mass/volume allow. Capacity is pre-checked in Java so a full container fails
     * gracefully rather than tripping the containment trigger into a hard rollback of the whole action.
     */
    /**
     * Store up to {@code wanted} of the named thing (#1157). Live, Chronicle 60: "Store four dry branches in the
     * woven basket" moved one, said "the dry branch", and left seven carried. Each unit is checked against the room
     * the container has left after the ones before it, and the sentence says how many went in and why not more.
     */
    @Transactional
    public String[] storeInContainer(UUID chronicle, UUID location, String text, int wanted, Instant at) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> containers = jdbc.query(REACHABLE_CTE +
            "SELECT w.id, w.display_name FROM reachable r JOIN world_object w ON w.id=r.id JOIN container_properties cp ON cp.object_id=w.id ORDER BY length(w.display_name) DESC",
            (rs,row) -> java.util.Map.of("id", rs.getObject(1,UUID.class), "name", rs.getString(2)), chronicle, location);
        if (containers.isEmpty()) return new String[]{"FAILED", "You have no container within reach to store anything in."};
        // WHERE IT GOES IS SAID AFTER "IN" (#1159). Read from the whole sentence, "store the basket in the backpack"
        // could pick the basket as its own destination; the destination is the phrase after in/into, when there is one.
        Said parts = whatAndWhere(lower);
        String whereTo = parts.into() != null ? parts.into() : lower;
        java.util.Map<String,Object> container = containers.stream()
            .filter(c -> sentenceNamesContainer(whereTo, (String) c.get("name"))).findFirst()
            .orElse(containers.size() == 1 ? containers.get(0) : null);
        if (container == null) return new String[]{"FAILED", "You cannot tell which container you mean — name the one to store it in."};
        UUID containerId = (UUID) container.get("id"); String containerName = ((String) container.get("name")).toLowerCase(java.util.Locale.ROOT);
        String access = jdbc.queryForObject("SELECT access_state FROM container_properties WHERE object_id=?", String.class, containerId);
        if (!"OPEN".equals(access)) return new String[]{"FAILED", "The " + containerName + " is " + access.toLowerCase(java.util.Locale.ROOT) + " — open it before you can put anything in it."};
        UUID storeSource = parts.from() == null ? null : containerNamedIn(chronicle, location, parts.from());
        // Prefer a loosely-carried item over one already nested in some container: an item that is
        // already contained would collide on the item_containment primary key (one home per item), and
        // "put the stone in the sack" plainly means the stone in hand, not one buried in another basket.
        java.util.List<java.util.Map<String,Object>> stock = jdbc.query(REACHABLE_CTE +
            "SELECT w.id, w.display_name, i.item_key FROM reachable r JOIN world_object w ON w.id=r.id JOIN item_instance i ON i.object_id=w.id " +
            "WHERE w.id<>? AND w.id NOT IN (SELECT item_id FROM item_containment WHERE container_id=?) " +
            "  AND (?::uuid IS NULL OR w.id IN (SELECT item_id FROM item_containment WHERE container_id=?::uuid)) " +
            "ORDER BY (w.id IN (SELECT item_id FROM item_containment)) ASC, length(w.display_name) DESC",
            (rs,row) -> java.util.Map.of("id", rs.getObject(1,UUID.class), "name", rs.getString(2), "key", rs.getString(3)),
            chronicle, location, containerId, containerId, storeSource, storeSource);
        java.util.Map<String,Object> item = stock.stream()
            .filter(c -> parts.what().contains(((String)c.get("name")).toLowerCase(java.util.Locale.ROOT))).findFirst().orElse(null);
        if (item == null) return new String[]{"FAILED", "You have nothing by that name within reach to put in the " + containerName + "."};
        String shown = (String) item.get("name"), key = (String) item.get("key");
        String itemName = shown.toLowerCase(java.util.Locale.ROOT);
        // Every one of the same kind, in the order already chosen: loose before nested elsewhere.
        java.util.List<UUID> same = stock.stream()
            .filter(c -> key.equals(c.get("key")) && shown.equals(c.get("name")))
            .map(c -> (UUID) c.get("id")).toList();
        int placed = 0; boolean noRoom = false;
        for (UUID itemId : same) {
            if (placed >= wanted) break;
            // Nesting rule: a container that forbids nested containers rejects another container.
            Boolean isContainer = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM container_properties WHERE object_id=?)", Boolean.class, itemId);
            Boolean allowsNested = jdbc.queryForObject("SELECT allows_nested_containers FROM container_properties WHERE object_id=?", Boolean.class, containerId);
            if (Boolean.TRUE.equals(isContainer) && Boolean.FALSE.equals(allowsNested))
                return new String[]{"FAILED", "The " + containerName + " will not take another container inside it."};
            // The room left AFTER the ones already put in, read fresh each time.
            int[] free = containerFreeSpace(containerId);
            Integer im = jdbc.queryForObject("SELECT object_mass_grams(?)", Integer.class, itemId);
            Integer iv = jdbc.queryForObject("SELECT object_volume_ml(?)", Integer.class, itemId);
            if (im != null && iv != null && (im > free[0] || iv > free[1])) { noRoom = true; break; }
            // Clear any prior home (equipped slot or another container) before re-homing, so re-storing an
            // already-placed item moves it rather than colliding on item_containment's per-item primary key.
            jdbc.update("DELETE FROM equipment_attachment WHERE item_id=?", itemId);
            jdbc.update("DELETE FROM item_containment WHERE item_id=?", itemId);
            jdbc.update("INSERT INTO item_containment (item_id, container_id, placed_at) VALUES (?,?,?)", itemId, containerId, Timestamp.from(at));
            jdbc.update("UPDATE world_object SET current_owner_id=?, current_location_id=NULL WHERE id=?", containerId, itemId);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'STORED',jsonb_build_object('containerId',?::text))", itemId, Timestamp.from(at), containerId.toString());
            placed++;
        }
        if (placed == 0) return new String[]{"FAILED", "The " + containerName + " has no room left for the " + itemName + "."};
        if (placed == 1 && wanted <= 1) return new String[]{"SUCCEEDED", "You place the " + itemName + " into the " + containerName + "."};
        String said = placed == 1 ? "You place the " + itemName + " into the " + containerName + "."
            : "You place " + placed + " " + pluralOf(itemName) + " into the " + containerName + ".";
        if (wanted > placed) said += " " + whyNotMore("store", wanted, placed,
            noRoom ? "the " + containerName + " has no room for more" : null);
        return new String[]{"SUCCEEDED", said};
    }

    /**
     * Open, close, or seal a named reachable container (#67). Storing and retrieving both require it OPEN, so a
     * closed or sealed one must be opened first. The change is recorded in the container's immutable history.
     */
    @Transactional
    public String[] setContainerAccess(UUID chronicle, UUID location, String text, String newState, Instant at) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> containers = jdbc.query(REACHABLE_CTE +
            "SELECT w.id, w.display_name, cp.access_state FROM reachable r JOIN world_object w ON w.id=r.id JOIN container_properties cp ON cp.object_id=w.id ORDER BY length(w.display_name) DESC",
            (rs,row) -> java.util.Map.of("id", rs.getObject(1,UUID.class), "name", rs.getString(2), "state", rs.getString(3)), chronicle, location);
        if (containers.isEmpty()) return new String[]{"FAILED", "There is no container within reach to open or close."};
        java.util.Map<String,Object> container = containers.stream()
            .filter(c -> sentenceNamesContainer(lower, (String) c.get("name"))).findFirst()
            .orElse(containers.size() == 1 ? containers.get(0) : null);
        if (container == null) return new String[]{"FAILED", "You cannot tell which container you mean — name the one to open or close."};
        UUID id = (UUID) container.get("id"); String name = ((String) container.get("name")).toLowerCase(java.util.Locale.ROOT); String cur = (String) container.get("state");
        if (cur.equals(newState)) return new String[]{"SUCCEEDED", "The " + name + " is already " + newState.toLowerCase(java.util.Locale.ROOT) + "."};
        jdbc.update("UPDATE container_properties SET access_state=? WHERE object_id=?", newState, id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'ACCESS_CHANGED',jsonb_build_object('from',?,'to',?))", id, Timestamp.from(at), cur, newState);
        String verb = switch (newState) { case "OPEN" -> "open"; case "SEALED" -> "seal shut"; default -> "close"; };
        return new String[]{"SUCCEEDED", "You " + verb + " the " + name + "."};
    }

    /**
     * Take everything out of a reachable container (#37).
     *
     * <p>The container system could open, close and seal a container, put a named thing in, and take a named
     * thing out — and had no way to <b>empty</b> one. "empty the pot" reached nothing at all, and a Chronicle who
     * could not remember what they had put by had to name each thing in turn to get it back.
     *
     * <p>Honours the rules the single take already honours: a closed or sealed container must be opened first,
     * and what will not fit is left inside and said so, rather than vanishing or overloading the Chronicle.
     *
     * @return [outcome, narration]
     */
    @Transactional
    public String[] emptyContainer(UUID chronicle, UUID location, String text, Instant at) {
        String lower = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> containers = jdbc.query(REACHABLE_CTE +
            "SELECT w.id, w.display_name, cp.access_state FROM reachable r JOIN world_object w ON w.id=r.id " +
            "JOIN container_properties cp ON cp.object_id=w.id ORDER BY length(w.display_name) DESC",
            (rs,row) -> java.util.Map.of("id", rs.getObject(1,UUID.class), "name", rs.getString(2), "state", rs.getString(3)),
            chronicle, location);
        if (containers.isEmpty()) return new String[]{"FAILED", "There is no container within reach to empty."};
        java.util.Map<String,Object> container = containers.stream()
            .filter(c -> sentenceNamesContainer(lower, (String) c.get("name"))).findFirst()
            .orElse(containers.size() == 1 ? containers.get(0) : null);
        if (container == null)
            return new String[]{"FAILED", "You cannot tell which container you mean — name the one to empty."};

        UUID id = (UUID) container.get("id");
        String name = ((String) container.get("name")).toLowerCase(java.util.Locale.ROOT);
        String access = (String) container.get("state");
        if (!"OPEN".equals(access))
            return new String[]{"FAILED", "The " + name + " is " + access.toLowerCase(java.util.Locale.ROOT)
                + " — open it before you can take anything out."};

        java.util.List<java.util.Map<String,Object>> inside = jdbc.queryForList(
            "SELECT ic.item_id, w.display_name, i.item_key FROM item_containment ic " +
            "JOIN world_object w ON w.id=ic.item_id JOIN item_instance i ON i.object_id=ic.item_id " +
            "WHERE ic.container_id=? AND w.lifecycle_state='ACTIVE' ORDER BY w.display_name", id);
        if (inside.isEmpty()) return new String[]{"SUCCEEDED", "The " + name + " is already empty."};

        java.util.List<String> took = new java.util.ArrayList<>();
        java.util.List<String> left = new java.util.ArrayList<>();
        for (java.util.Map<String,Object> row : inside) {
            UUID item = (UUID) row.get("item_id");
            String itemKey = (String) row.get("item_key");
            String itemName = ((String) row.get("display_name")).toLowerCase(java.util.Locale.ROOT);
            // Asked per item and after each take, because the headroom shrinks as the pack fills.
            if (capacityHeadroomUnits(chronicle, itemKey) < 1) { left.add(itemName); continue; }
            jdbc.update("DELETE FROM item_containment WHERE item_id=?", item);
            jdbc.update("UPDATE world_object SET current_owner_id=?, current_location_id=NULL WHERE id=?", chronicle, item);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) " +
                "VALUES (?,?,'PICKED_UP',jsonb_build_object('itemKey',?,'from','CONTAINER'))",
                item, Timestamp.from(at), itemKey);
            took.add(itemName);
        }
        if (took.isEmpty())
            return new String[]{"FAILED", "You cannot carry what is in the " + name
                + " — your load is already as much as you can bear. Set something down first."};
        StringBuilder s = new StringBuilder("You turn the ").append(name).append(" out and take up ")
            .append(joinAnd(took)).append(".");
        // The asymmetry matters: a part-emptied container must not read like an emptied one.
        if (!left.isEmpty()) s.append(" ").append(joinAnd(left))
            .append(left.size() == 1 ? " stays in it — you have no room for it." : " stay in it — you have no room for them.");
        return new String[]{"SUCCEEDED", s.toString()};
    }

    /**
     * Whether a sentence names this container (#37).
     *
     * <p>Every container act — open, close, seal, store in, empty — asked whether the sentence contained the
     * whole display name, so <b>"empty the basket" could not find a "Primitive backpack basket"</b> and
     * "open the pot" could not find a "Fired clay cooking pot". A Chronicle had to say the catalogue's name
     * back to it, which is the plain-family-word defect in its own corner of the game.
     *
     * <p>The head noun is the last word of the name, which is what the thing IS — a basket, a pot, a sack, a
     * creel. Callers order by name length descending, so where two containers answer to the same head word the
     * longer, more specific name is tried first and a sentence naming it in full still wins.
     */
    private static boolean sentenceNamesContainer(String lower, String displayName) {
        return sentenceNamesContainerAt(lower, displayName);
    }

    private static boolean sentenceNamesContainerAt(String lower, String displayName) {
        String name = displayName.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains(name)) return true;
        String[] words = name.split("\\s+");
        String head = words[words.length - 1];
        return head.length() >= 3 && com.devosphere.draugr.narration.Words.word(lower, head);
    }

    /** A sentence taken apart into what it is about, where from, and where to (#1159). Null for a part not said. */
    public record Said(String what, String from, String into) { }

    private static final java.util.regex.Pattern FROM_MARK = java.util.regex.Pattern.compile("\\b(?:from|out of)\\s+");
    private static final java.util.regex.Pattern INTO_MARK = java.util.regex.Pattern.compile("\\b(?:into|inside|in)\\s+");

    /**
     * WHAT, FROM WHERE, AND INTO WHAT (#1159). Pure. "take the dry branch from the woven basket" is about the dry
     * branch, from the woven basket; "store four dry branches in the woven basket" is about four dry branches,
     * into the woven basket. The thing is named before the first of "from", "out of", "into", "inside" or "in";
     * each place runs from its own word to the other's, or to the end.
     */
    public static Said whatAndWhere(String lower) {
        String s = lower == null ? "" : lower;
        java.util.regex.Matcher f = FROM_MARK.matcher(s), i = INTO_MARK.matcher(s);
        int fAt = f.find() ? f.start() : -1, fEnd = fAt < 0 ? -1 : f.end();
        int iAt = i.find() ? i.start() : -1, iEnd = iAt < 0 ? -1 : i.end();
        int cut = fAt < 0 ? iAt : iAt < 0 ? fAt : Math.min(fAt, iAt);
        String what = cut < 0 ? s : s.substring(0, cut);
        String from = fAt < 0 ? null : s.substring(fEnd, iAt > fAt ? iAt : s.length()).trim();
        String into = iAt < 0 ? null : s.substring(iEnd, fAt > iAt ? fAt : s.length()).trim();
        return new Said(what, from == null || from.isEmpty() ? null : from, into == null || into.isEmpty() ? null : into);
    }

    /** The reachable container a phrase names, the longer name tried first, or null (#1159). */
    private UUID containerNamedIn(UUID chronicle, UUID location, String phrase) {
        java.util.List<java.util.Map<String,Object>> containers = jdbc.query(REACHABLE_CTE +
            "SELECT w.id, w.display_name FROM reachable r JOIN world_object w ON w.id=r.id JOIN container_properties cp ON cp.object_id=w.id ORDER BY length(w.display_name) DESC",
            (rs,row) -> java.util.Map.of("id", rs.getObject(1,UUID.class), "name", rs.getString(2)), chronicle, location);
        return containers.stream().filter(c -> sentenceNamesContainer(phrase, (String) c.get("name")))
            .map(c -> (UUID) c.get("id")).findFirst().orElse(null);
    }

    /**
     * Repair a worn or broken reachable item (#69 repair/fix/mend/reinforce/sharpen): binds and reinforces it
     * one condition step better (BROKEN→WORN→SOUND), consuming a length of cordage or fibre. A sound item needs
     * none; a destroyed one is past mending; with no binding material to hand it cannot be done. Keeps the item's
     * UUID and history — repair is a state change on the same object, never a new one.
     */
    @Transactional
    public String[] repairNamedItem(UUID chronicle, UUID location, String text, Instant at) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> items = jdbc.query(REACHABLE_CTE +
            "SELECT w.id, w.display_name, i.condition_state, i.item_key FROM reachable r JOIN world_object w ON w.id=r.id JOIN item_instance i ON i.object_id=w.id ORDER BY length(w.display_name) DESC",
            (rs,row) -> java.util.Map.of("id", rs.getObject(1,UUID.class), "name", rs.getString(2), "cond", rs.getString(3), "key", rs.getString(4)), chronicle, location);
        if (items.isEmpty()) return new String[]{"FAILED", "You have nothing within reach in need of mending."};
        // WHICH THING WAS NAMED is howWellNamed's question, not lower.contains(displayName) (#966). The backwards
        // reading needed the catalogue's whole spelling, so with a WORN Bronze short sword in hand "sharpen my
        // bronze sword" and "hone the sword" both answered "You have nothing by that name within reach to mend" --
        // the same refusal the drop/equip/refine readers gave before #37 moved them. Best-named first; between
        // equally named things, the one that actually needs the work, because "sharpen my sword" with two swords
        // and one of them dull means the dull one.
        java.util.Map<String,Object> item = items.stream()
            .filter(c -> howWellNamed(lower, (String) c.get("name"), (String) c.get("key")) > 0)
            .max(java.util.Comparator.<java.util.Map<String,Object>>comparingInt(c -> howWellNamed(lower, (String) c.get("name"), (String) c.get("key")))
                .thenComparingInt(c -> "SOUND".equals(c.get("cond")) ? 0 : 1))
            .orElse(null);
        if (item == null) return new String[]{"FAILED", "You have nothing by that name within reach to mend."};
        String name = ((String) item.get("name")).toLowerCase(java.util.Locale.ROOT); String cond = (String) item.get("cond");
        if ("SOUND".equals(cond)) return new String[]{"SUCCEEDED", "You look the " + name + " over, but it is sound and whole — it needs no mending yet."};
        if ("DESTROYED".equals(cond)) return new String[]{"FAILED", "The " + name + " is past mending — there is nothing left to work with."};
        // Sharpening (#75) is not mending: a dulled edge is drawn back against a whetstone or grit-stone, not
        // bound with cordage. The stone is reusable, so it is used but not consumed.
        if (lower.contains("sharpen") || lower.contains("whet") || lower.contains("hone") || lower.contains("abrade") || (lower.contains("grind") && lower.contains("edge"))) {
            // A dressed stone_whetstone is a whetstone by any other name — it was craftable but read by
            // nothing, so honing accepts it too (#257), alongside the found whetstone and the grit-stones.
            if (!hasAtLeast(chronicle, "whetstone", 1) && !hasAtLeast(chronicle, "stone_whetstone", 1) && !hasAtLeast(chronicle, "sandstone_piece", 1) && !hasAtLeast(chronicle, "pumice_piece", 1)
                    && !hasAtLeast(chronicle, "sharpening_kit", 1) && !hasAtLeast(chronicle, "weapon_maintenance_roll", 1))
                return new String[]{"FAILED", "You go to put an edge on the " + name + ", but you have no whetstone or grit-stone to draw it against."};
            String honed = "BROKEN".equals(cond) ? "WORN" : "SOUND";
            jdbc.update("UPDATE item_instance SET condition_state=?, use_count=0 WHERE object_id=?", honed, item.get("id"));
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'SHARPENED',jsonb_build_object('from',?,'to',?))", item.get("id"), Timestamp.from(at), cond, honed);
            return new String[]{"SUCCEEDED", "You draw the " + name + " against the stone in long, even strokes until a keen edge comes back to it."};
        }
        String binder = hasAtLeast(chronicle, "fiber_cordage", 1) ? "fiber_cordage"
                       : hasAtLeast(chronicle, "leather_cord", 1) ? "leather_cord"
                       : hasAtLeast(chronicle, "plant_fiber", 1) ? "plant_fiber" : null;
        if (binder == null) return new String[]{"FAILED", "You turn the " + name + " over, but you have no cordage or fibre in reach to bind and reinforce it with."};
        consumeOne(chronicle, binder, at);
        String newCond = "BROKEN".equals(cond) ? "WORN" : "SOUND";
        jdbc.update("UPDATE item_instance SET condition_state=?, use_count=0 WHERE object_id=?", newCond, item.get("id"));
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'REPAIRED',jsonb_build_object('from',?,'to',?))", item.get("id"), Timestamp.from(at), cond, newCond);
        String state = "SOUND".equals(newCond) ? "whole and sound again" : "holding together better, though still worn";
        return new String[]{"SUCCEEDED", "You bind and reinforce the " + name + " with " + binder.replace('_', ' ') + ". It is " + state + "."};
    }

    /** Retires a physical item without deleting its identity or immutable transition history. */
    @Transactional
    public void retire(UUID item, Instant occurredAt, String transitionType, String itemKey) {
        jdbc.update("DELETE FROM equipment_attachment WHERE item_id=?", item);
        jdbc.update("DELETE FROM item_containment WHERE item_id=?", item);
        Timestamp occurred = Timestamp.from(occurredAt);
        // Where the object met its end — resolved from its own location, its owner's,
        // or, for a carried item, the living chronicle's. The row is kept; only its
        // status changes and the place/cause of destruction are recorded on it.
        UUID where = jdbc.query("SELECT COALESCE(item.current_location_id,(SELECT o.current_location_id FROM world_object o WHERE o.id=item.current_owner_id),(SELECT w.current_location_id FROM world_object w JOIN chronicle c ON c.id=w.id WHERE c.life_state='LIVING')) FROM world_object item WHERE item.id=?", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, item);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED',destroyed_at=?,destroyed_location_id=?,destroyed_cause=?,current_owner_id=NULL,current_location_id=NULL WHERE id=?", occurred, where, transitionType, item);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,?,jsonb_build_object('itemKey',?,'destroyedLocationId',?::text))", item, occurred, transitionType, itemKey, where == null ? null : where.toString());
    }
    private UUID activeChronicle(){ UUID id=jdbc.query("SELECT id FROM chronicle WHERE life_state='LIVING'",rs->rs.next()?rs.getObject(1,UUID.class):null); if(id==null) throw new IllegalStateException("No living Chronicle exists."); return id; }
    private void assertAccessible(UUID item,UUID chronicle){ Integer present=jdbc.queryForObject("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') SELECT COUNT(*) FROM reachable WHERE id=?",Integer.class,chronicle,item); if(present==null||present==0) throw new IllegalArgumentException("The item is not physically reachable by the Chronicle."); }
    /**
     * How many additional units of an item the Chronicle can still physically carry,
     * from remaining mass and bulk headroom (0 if a single unit exceeds the lift limit).
     * Lets gathering take only what fits instead of failing the whole attempt.
     */
    private int capacityHeadroomUnits(UUID chronicle, String itemKey) {
        LoadState s = loadState(chronicle);
        int[] dims = jdbc.query("SELECT unit_mass_grams,unit_volume_ml FROM item_definition WHERE item_key=?", rs -> rs.next() ? new int[]{rs.getInt(1), rs.getInt(2)} : new int[]{0, 0}, itemKey);
        int unitMass = dims[0], unitVol = dims[1];
        if (unitMass > 0 && unitMass > s.maximumSingleLiftGrams()) return 0;
        int byMass = unitMass > 0 ? Math.max(0, (s.sustainedMassCapacityGrams() - s.massGrams()) / unitMass) : Integer.MAX_VALUE;
        int byVolume = unitVol > 0 ? Math.max(0, (s.directBulkCapacityMl() - s.bulkMl()) / unitVol) : Integer.MAX_VALUE;
        return Math.max(0, Math.min(byMass, byVolume));
    }
    private void assertCarryCapacity(UUID chronicle) {
        LoadState state=loadState(chronicle); Capacity cap=new Capacity(state.sustainedMassCapacityGrams(),state.directBulkCapacityMl(),state.maximumSingleLiftGrams()); Load load=new Load(state.massGrams(),state.bulkMl(),state.heaviestObjectGrams());
        if(load.mass()>cap.mass()||load.volume()>cap.volume()||load.largest()>cap.singleLift()) throw new IllegalStateException("The Chronicle cannot physically carry that load.");
    }
    /** What the Chronicle is carrying and what they can carry — public so movement can ask before deep water (#156/#157). */
    public LoadState currentLoad(UUID chronicle) { return loadState(chronicle); }

    /**
     * What you are carrying, what state it is in, and how near your limit you are (#37).
     *
     * <p>Act fifteen found the whole of this unaskable. {@code item_instance} has carried
     * {@code condition_state} (SOUND / WORN / BROKEN), {@code use_count} and {@code quality_grade} since the
     * table existed, and the LOAD is computed on every single action — mass, bulk, the single-lift limit, carry
     * aids, a draft team's haul. None of it could be asked for:
     *
     * <pre>
     *   what am I carrying      check my tools        what tools do I have
     *   is anything broken      how worn is the knife how is my axe
     *   am I carrying too much
     * </pre>
     *
     * <p>{@code how heavy is my pack} did reach MEASURE, and answered <i>"You have nothing by that name in hand
     * to weigh"</i> — the load computed on every action, answered as though a pack were an object to put on
     * scales.
     *
     * <p>Read-only and nothing new: the same {@link #loadState} the carry checks are made against, said out
     * loud. Worn and broken things are named FIRST, because a broken tool is the thing a person most needs to
     * know and the condition that decides whether work can be done at all.
     */
    @Transactional(readOnly = true)
    public String gearStocktake(UUID chronicle) { return gearStocktake(chronicle, null); }

    /** As above, and if the sentence NAMES a thing, answer about that thing. */
    @Transactional(readOnly = true)
    public String gearStocktake(UUID chronicle, String actionText) {
        record Held(String name, int count, String condition) { }
        java.util.List<Held> held = jdbc.query(REACHABLE_CTE +
            "SELECT lower(d.display_name), COUNT(*)::int, MIN(i.condition_state) " +
            "FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN item_definition d ON d.item_key=i.item_key " +
            "JOIN world_object w ON w.id=r.id WHERE w.current_owner_id=? " +
            "GROUP BY lower(d.display_name) " +
            // Broken first, then worn, then sound: the order a person would look in.
            "ORDER BY CASE MIN(i.condition_state) WHEN 'BROKEN' THEN 0 WHEN 'WORN' THEN 1 ELSE 2 END, 1",
            (rs, row) -> new Held(rs.getString(1), rs.getInt(2), rs.getString(3)),
            chronicle, chronicleLocation(chronicle), chronicle);

        LoadState load = loadState(chronicle);
        // A sentence that NAMES a thing is a question about that thing. Asked "how is my axe" and answered
        // with a list of your clothes is the approximate answer this project triages above a missing one.
        //
        // BUT NOT THE THING YOU ASK INSIDE (#37/#99). `what is in my pouch` named the pouch by its head noun and
        // answered "The leather pouch is sound" — the condition of the container, asked for its contents. So a
        // phrase opened by in/inside/through/into is cut off before the name is looked for: `how is the knife in
        // my pack` still names the knife, and `what's in my sack` names nothing and is given the whole list,
        // which includes what is in the sack, since the reading follows item_containment all the way down.
        String said0 = actionText == null ? "" : actionText.toLowerCase(java.util.Locale.ROOT)
            .replaceAll("\\b(in|inside|through|into)\\s+(my|the|your)\\b.*$", "");
        if (!said0.isEmpty()) {
            Held named = held.stream().filter(h -> com.devosphere.draugr.narration.Words.word(said0, h.name())
                    || said0.contains(h.name())).findFirst().orElse(null);
            if (named == null) {
                // Or by the LAST word of its name, which is what the thing is: an axe, a knife, a pot.
                named = held.stream().filter(h -> {
                    String[] w = h.name().split("\s+");
                    String head = w[w.length - 1];
                    return head.length() >= 3 && com.devosphere.draugr.narration.Words.word(said0, head);
                }).findFirst().orElse(null);
            }
            if (named != null) return oneThing(named.name(), named.count(), named.condition());
        }
        if (held.isEmpty())
            return "You are carrying nothing at all — not a tool, not a scrap. Whatever you mean to do here, you "
                 + "will be doing it with your hands.";

        java.util.List<String> broken = new java.util.ArrayList<>(), worn = new java.util.ArrayList<>(), sound = new java.util.ArrayList<>();
        for (Held h : held) {
            String named = h.count() > 1 ? h.count() + " " + h.name() : h.name();
            if ("BROKEN".equals(h.condition())) broken.add(named);
            else if ("WORN".equals(h.condition())) worn.add(named);
            else sound.add(named);
        }
        StringBuilder said = new StringBuilder();
        if (!broken.isEmpty()) said.append("Past use until it is mended: ").append(joinAnd(broken)).append(". ");
        if (!worn.isEmpty()) said.append("Worn and wanting attention: ").append(joinAnd(worn)).append(". ");
        if (!sound.isEmpty()) said.append("Sound and to hand: ").append(joinAnd(sound)).append(". ");

        // And how near the limit, which is the other half of the question and was computed all along.
        int massPct = load.sustainedMassCapacityGrams() <= 0 ? 0
                    : (int) Math.round(100.0 * load.massGrams() / load.sustainedMassCapacityGrams());
        int bulkPct = load.directBulkCapacityMl() <= 0 ? 0
                    : (int) Math.round(100.0 * load.bulkMl() / load.directBulkCapacityMl());
        int worst = Math.max(massPct, bulkPct);
        said.append(worst >= 95 ? "You are loaded to the limit of what you can bear, and the next thing you pick up will have to replace something."
                  : worst >= 70 ? "You are carrying a good load — heavy enough to feel on a long walk, with room for a little more."
                  : worst >= 35 ? "The load sits easily enough on you, with room for a good deal more."
                  : "You are travelling light, with room for whatever the day turns up.");
        return said.toString().trim();
    }

    /** What one named thing is worth, by its condition — the answer to "how is my axe" (#37). */
    private static String oneThing(String name, int count, String condition) {
        String many = count > 1 ? " (you have " + count + ")" : "";
        return switch (condition == null ? "SOUND" : condition) {
            case "BROKEN" -> "The " + name + " is broken" + many + " — past use until it is mended.";
            case "WORN" -> "The " + name + " is worn" + many + ": it still serves, but it has had use out of it and will want mending before long.";
            default -> "The " + name + " is sound" + many + ", with no fault in it you can find.";
        };
    }

    /**
     * The biggest load-bed among the sound draft vehicles this keeper owns, in {@code max_mass_grams} or
     * {@code max_volume_ml} — and 0 when they own no vehicle at all, which is what makes a team with nothing to
     * pull add nothing.
     *
     * <p><b>Four vehicles were one vehicle.</b> The haul was gated on {@code EXISTS(... draft_vehicle ...)} — a
     * yes-or-no — and then took the whole of the team's pull, so a travois, a sledge, a cart and a pack-saddle were
     * interchangeable. Two of the tests in this suite said so outright, asserting {@code before + 250000} for a
     * sledge and {@code before + 250000} for a pack-saddle: the same number, because the vehicle never entered the
     * sum. A 2 kg pack-saddle hauled exactly what an 8 kg cart hauled, and the cart cost two turned wheels and
     * two hours more to build for nothing. That is the generic equipment class this ticket's acceptance criterion
     * forbids, in the one place nobody had looked.
     *
     * <p>Nothing here is invented: the world already declares all four beds, and has since V187–V194 —
     * pack-saddle 120 kg, travois 250 kg, sledge 400 kg, cart 600 kg. The code simply never read them. A keeper's
     * team can bring home what the team can pull or what the bed can hold, whichever runs out first, which is why
     * a cart is worth its wheels the moment there is more than one ox in the yoke.
     *
     * <p>Read per OBJECT first ({@code container_properties}, set when the vehicle was made) and only then from
     * the item's declared default, so a particular cart answers for itself. A vehicle with neither limits nothing
     * rather than hauling nothing — an undeclared bed must not silently become a bed of zero.
     */
    private static String bestBed(String column) {
        return "COALESCE((SELECT MAX(COALESCE(cp." + column + ", ccd." + column + ", 2147483647)) " +
               " FROM item_instance ti JOIN world_object tw ON tw.id=ti.object_id " +
               " JOIN draft_vehicle dv ON dv.item_key=ti.item_key " +
               " LEFT JOIN container_properties cp ON cp.object_id=tw.id " +
               " LEFT JOIN container_capacity_default ccd ON ccd.item_key=ti.item_key " +
               " WHERE ti.condition_state <> 'BROKEN' AND tw.current_owner_id=c.chronicle_id AND tw.lifecycle_state='ACTIVE'), 0)";
    }

    /** The layers a garment is WORN in, as against held or hung (#1170): these take no direct bulk. */
    static final String WORN_LAYERS_SQL = "'UNDER','INNER','CLOTHING','OUTER','PROTECTION'";

    private LoadState loadState(UUID chronicle) {
        // A carrying aid (pole/yoke/harness/pack frame) worn or held adds its bonus to sustained mass / bulk
        // capacity while equipped (#57 carry_aid_bonus). The single-object lift limit is unchanged — an aid
        // spreads a load, it does not make one object lighter to heave. A tamed draft animal hitched to a travois
        // (#100) adds its species' haul to sustained mass/bulk — the beast drags the frame, so the handler moves
        // far beyond their own back; it needs BOTH a travois to hand and a TAMED draft-capable beast, and adds 0
        // otherwise. The single-object lift limit is again unchanged — a travois hauls a heap, not one heavier thing.
        Capacity cap=jdbc.query("SELECT c.sustained_mass_grams, c.direct_bulk_ml, c.maximum_single_lift_grams, COALESCE(a.load_conditioning,0), COALESCE(a.recovery_readiness,.5), " +
            "COALESCE((SELECT SUM(b.mass_bonus_grams) FROM equipment_attachment e JOIN item_instance ii ON ii.object_id=e.item_id JOIN carry_aid_bonus b ON b.item_key=ii.item_key WHERE e.chronicle_id=c.chronicle_id),0), " +
            "COALESCE((SELECT SUM(b.bulk_bonus_ml)    FROM equipment_attachment e JOIN item_instance ii ON ii.object_id=e.item_id JOIN carry_aid_bonus b ON b.item_key=ii.item_key WHERE e.chronicle_id=c.chronicle_id),0), " +
            // What the TEAM can pull, capped by what the thing they are pulling can hold (#106). The cap was
            // missing, so a pack-saddle hauled what a cart hauled: see bestBed below.
            "LEAST(COALESCE((SELECT SUM(ds.haul_bonus_grams * (100 - GREATEST(wb.draft_fatigue, wb.draft_hunger, wb.draft_thirst) * (200 - wb.draft_conditioning) / 200) / 100) FROM wildlife_bond wb JOIN wildlife_population wp ON wp.id=wb.population_id JOIN draft_species ds ON ds.species_key=wp.species_key WHERE wb.chronicle_id=c.chronicle_id AND wb.bond_stage='TAMED'),0), " + bestBed("max_mass_grams") + "), " +
            "LEAST(COALESCE((SELECT SUM(ds.bulk_bonus_ml * (100 - GREATEST(wb.draft_fatigue, wb.draft_hunger, wb.draft_thirst) * (200 - wb.draft_conditioning) / 200) / 100)    FROM wildlife_bond wb JOIN wildlife_population wp ON wp.id=wb.population_id JOIN draft_species ds ON ds.species_key=wp.species_key WHERE wb.chronicle_id=c.chronicle_id AND wb.bond_stage='TAMED'),0), " + bestBed("max_volume_ml") + ") " +
            "FROM chronicle_carry_capacity c LEFT JOIN chronicle_capability_adaptation a ON a.chronicle_id=c.chronicle_id WHERE c.chronicle_id=?",rs->rs.next()?new Capacity((int)(rs.getInt(1)*(1+rs.getDouble(4)*.12*rs.getDouble(5)))+rs.getInt(6)+rs.getInt(8),rs.getInt(2)+rs.getInt(7)+rs.getInt(9),(int)(rs.getInt(3)*(1+rs.getDouble(4)*.08*rs.getDouble(5)))):new Capacity(0,0,0),chronicle);
        // A COAT ON YOUR BACK IS NOT IN YOUR ARMS (#1170). Every owned object's volume was charged to DIRECT bulk --
        // what the hands and a bundle can hold -- so a hide coat, once worn, still filled the arms it was meant to
        // free: Chronicle 60 wore one and the next wood trip could take only two branches. A garment WORN (any of the
        // clothing layers) takes no direct bulk; its weight is still carried, so its mass still counts. Held things
        // (CARRIED), things hung from a belt (ATTACHED) and everything inside a worn container are unchanged.
        Load load=jdbc.query("WITH RECURSIVE carried(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN carried c ON ic.container_id=c.id) SELECT COALESCE(SUM(object_mass_grams(i.object_id)),0),"
            + "COALESCE(SUM(CASE WHEN EXISTS(SELECT 1 FROM equipment_attachment e WHERE e.item_id=i.object_id AND e.layer IN (" + WORN_LAYERS_SQL + ")) THEN 0 ELSE object_volume_ml(i.object_id) END),0),"
            + "COALESCE(MAX(object_mass_grams(i.object_id)),0) FROM carried JOIN item_instance i ON i.object_id=carried.id",rs->rs.next()?new Load(rs.getInt(1),rs.getInt(2),rs.getInt(3)):new Load(0,0,0),chronicle);
        return new LoadState(load.mass(),load.volume(),load.largest(),cap.mass(),cap.volume(),cap.singleLift());
    }
    private List<ContainerView> containers(UUID chronicle) {
        return jdbc.query("WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE'), contents(container_id,id) AS (SELECT ic.container_id,ic.item_id FROM item_containment ic UNION ALL SELECT c.container_id,ic.item_id FROM contents c JOIN item_containment ic ON ic.container_id=c.id) SELECT w.id,w.display_name,cp.max_mass_grams,cp.max_volume_ml,COALESCE(SUM(object_mass_grams(i.object_id)),0),COALESCE(SUM(object_volume_ml(i.object_id)),0) FROM reachable r JOIN container_properties cp ON cp.object_id=r.id JOIN world_object w ON w.id=r.id LEFT JOIN contents ct ON ct.container_id=r.id LEFT JOIN item_instance i ON i.object_id=ct.id LEFT JOIN item_definition d ON d.item_key=i.item_key GROUP BY w.id,w.display_name,cp.max_mass_grams,cp.max_volume_ml ORDER BY w.display_name",(rs,row)->new ContainerView(rs.getObject(1,UUID.class),rs.getString(2),rs.getInt(3),rs.getInt(4),rs.getInt(5),rs.getInt(6)),chronicle);
    }
    private record Capacity(int mass,int volume,int singleLift){} private record Load(int mass,int volume,int largest){}
    public record ItemView(UUID id,String displayName,String itemKey,UUID ownerId,UUID containerId){}
    public record EquippedView(UUID id,String displayName,String itemKey,String bodyPosition,String layer){}
    public record LoadState(int massGrams,int bulkMl,int heaviestObjectGrams,int sustainedMassCapacityGrams,int directBulkCapacityMl,int maximumSingleLiftGrams){}
    public record ContainerView(UUID id,String displayName,int maxMassGrams,int maxVolumeMl,int usedMassGrams,int usedVolumeMl){}
    public record ItemState(UUID chronicleId,List<ItemView> carried,List<EquippedView> equipped,LoadState load,List<ContainerView> containers){}
}
