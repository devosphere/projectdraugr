package com.devosphere.draugr.action;

import com.devosphere.draugr.capability.CapabilityAdaptationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The examination verbs (GitHub #25): INSPECT, ANALYZE, INVESTIGATE. Each reveals a subject — a specific
 * object the chronicle can reach, or the place itself — at a DEPTH set by the relevant mastery: perception
 * (attention), insight (understanding), knowledge (inference). A novice sees the surface; a practiced hand
 * reads deeper. Witness-stance: it states what is perceived and reasoned, never advises. Deterministic;
 * the AI layer can later enrich the deepest tier with open-ended detail, but the facts here are the world's.
 *
 * <p>The three verbs lean on different masteries, which is also which one each grows (mapped in
 * ChronicleActionService): INSPECT → perception, ANALYZE → insight, INVESTIGATE → knowledge.
 */
@Service
public class ExaminationService {

    public enum Mode { INSPECT, ANALYZE, INVESTIGATE }

    private final JdbcTemplate jdbc;
    private final CapabilityAdaptationService capability;

    public ExaminationService(JdbcTemplate jdbc, CapabilityAdaptationService capability) {
        this.jdbc = jdbc;
        this.capability = capability;
    }

    /** Depth tier 1..3 from a mastery level (0..1). Deliberately reachable but earned. */
    private static int tier(double mastery) { return mastery >= 0.05 ? 3 : mastery >= 0.01 ? 2 : 1; }

    @Transactional(readOnly = true)
    public String[] examine(UUID chronicle, UUID location, String actionText, Mode mode) {
        String lower = actionText == null ? "" : actionText.toLowerCase(Locale.ROOT);
        double perception = capability.familiarity(chronicle, "ATTENTION");
        double insight = capability.familiarity(chronicle, "INSIGHT");
        double knowledge = capability.familiarity(chronicle, "KNOWLEDGE");

        // A THING IN THE WORLD, once the pack has been searched and come up empty (#37). Tried before the
        // ground survey below, because a sentence that names something must be answered about that thing — and
        // tried AFTER the pack, so a knife in hand still beats a knife lying in the grass.
        Map<String, Object> item = resolveItem(chronicle, lower);
        // AND WHAT LIES HERE (#1125). The refusal below says "not in the pack, not on this ground", and only the pack
        // was ever searched: `Inspect the animal fat` with the fat lying at the Chronicle's feet was told none was here.
        if (item == null) item = resolveGroundItem(location, lower);
        if (item == null) {
            String seen = resolveSeenThing(chronicle, location, lower);
            if (seen != null) return new String[]{"SUCCEEDED", seen};
            // AND THE PLAIN WORD FOR A KIND OF PLANT, which named nothing at all (#37). Tried after the three
            // readers above have had their exact-name chance, so every sentence they already answer is answered
            // the same way, and before the nowhere guard below, because a thing that IS here beats a message
            // saying something is not.
            String[] byKind = plantOfTheKindSaid(location, lower);
            if (byKind != null) return byKind;
            // AND A NAMED THING THAT IS NOWHERE IS SAID TO BE NOWHERE, rather than answered with a description
            // of the marsh. `examine my bronze sword` was answered "You take a slow look at the ground and what
            // stands on it..." — the same defect as `eat the fish` being answered with a mushroom: a subject
            // that could not be found, quietly replaced by whatever was to hand.
            //
            // Only when the sentence names something the CATALOGUE knows. A bare "examine the ground" or "look
            // around" names no thing and must still get the survey below, which is the right answer to it.
            String named = jdbc.query(
                "SELECT d.display_name FROM item_definition d "
                + " WHERE position(lower(d.display_name) in ?) > 0 OR position(replace(d.item_key,'_',' ') in ?) > 0 "
                + " ORDER BY length(d.display_name) DESC LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null, lower, lower);
            if (named != null)
                return new String[]{"FAILED", "You look for " + named.toLowerCase(Locale.ROOT)
                    + " to look over and there is none here — not in the pack, not on this ground. Describing "
                    + "something else instead would tell you nothing about it."};
        }
        if (item != null) {
            String out = switch (mode) {
                case INSPECT     -> inspectItem(item, tier(perception + insight), chronicle);
                case ANALYZE     -> analyzeItem(item, tier(insight));
                case INVESTIGATE -> investigateItem(item, tier(perception + insight + knowledge), chronicle);
            };
            return new String[]{"SUCCEEDED", out};
        }
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : "unknown", location);
        String out = switch (mode) {
            case INSPECT     -> inspectPlace(biome, tier(perception + insight));
            case ANALYZE     -> analyzePlace(biome, tier(insight));
            case INVESTIGATE -> investigatePlace(biome, tier(perception + insight + knowledge));
        };
        // Deliberate looking reveals what is actually alive here (#33/#37), scaled by mastery: a base acuity
        // for looking on purpose, plus the perception/insight/knowledge the mode leans on.
        double acuity = switch (mode) {
            case INSPECT     -> 0.6 + perception + insight;
            case ANALYZE     -> 0.6 + perception + insight;
            case INVESTIGATE -> 0.6 + perception + insight + knowledge;
        };
        String life = presentLife(location, Math.min(1.0, acuity));
        return new String[]{"SUCCEEDED", life.isEmpty() ? out : out + " " + life};
    }

    /**
     * Witness-stance naming of the life actually present in a chunk — flora, wildlife, fish, insects — scaled
     * by {@code acuity} (0..1, from attention + perception mastery). The world stored these rows all along
     * (#37/#33), but perception never named them, so a Chronicle could not know what was here to hunt, gather,
     * or avoid. A keener eye sees more kinds and reads the shy ones out of their sign. Deterministic and
     * read-only; the AI narrator may later enrich the deepest tier without becoming load-bearing.
     */
    /**
     * The kingdom a search names, or null when it names no particular kind (#37).
     *
     * <p>Keyed on {@code wildlife_species.kingdom_class} rather than on a hand-kept list of creatures, so a
     * species added to the catalogue is searchable the day it lands. Monsters are deliberately unreachable here:
     * MONSTRUM is its own kingdom and no word maps to it, because a search must never hand a player the one hint
     * the sign channel exists to ration.
     */
    static String kindNamed(String text) {
        String v = " " + text.replaceAll("[^a-z]", " ").replaceAll("\\s+", " ").trim() + " ";
        if (v.contains(" bird ") || v.contains(" birds ") || v.contains(" fowl ") || v.contains(" nests ")) return "AVES";
        if (v.contains(" insect ") || v.contains(" insects ") || v.contains(" bug ") || v.contains(" bugs ")
            || v.contains(" grubs ") || v.contains(" beetles ")) return "INSECTA";
        if (v.contains(" fish ") || v.contains(" fishes ")) return "PISCES";
        if (v.contains(" snake ") || v.contains(" snakes ") || v.contains(" lizard ") || v.contains(" lizards ")
            || v.contains(" reptiles ")) return "REPTILIA";
        if (v.contains(" frog ") || v.contains(" frogs ") || v.contains(" toads ") || v.contains(" newts ")) return "AMPHIBIA";
        return null;
    }

    /**
     * What this ground holds of one kingdom, named — or plainly that it holds none (#37).
     *
     * <p>Read from the species registry by <b>biome affinity</b>, exactly as {@link #presentLife} reads it, and
     * NOT from materialised {@code wildlife_population} rows. That distinction is the whole correctness of this
     * method: only a dozen populations exist in a world, and perception has always worked off the registry, so a
     * query over populations would have answered "none here" on ground whose own sweep names a monitor lizard in
     * the next breath. A rule that reads a table nobody fills is a rule that never fires.
     *
     * <p>Monsters cannot be reached: MONSTRUM is excluded here as it is there, and no word in {@link #kindNamed}
     * maps to it. Aquatic life is excluded for the land kingdoms for the same reason presentLife excludes it —
     * the fish line is its own channel — but kept when fish are what was asked for.
     */
    @Transactional(readOnly = true)
    public String lifeOfKind(UUID chunk, String kingdom, double acuity) {
        int cap = acuity >= 0.6 ? 3 : acuity >= 0.3 ? 2 : 1;
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chunk);
        if (biome == null) return "";
        List<String> found = orEmpty(jdbc.query(
            "SELECT species_key FROM wildlife_species " +
            "WHERE kingdom_class=? AND kingdom_class <> 'MONSTRUM' AND biome_affinity ILIKE ? " +
            "  AND (?::boolean OR movement_class <> 'AQUATIC') AND wildlife_abroad(species_key) " +
            "ORDER BY md5(species_key || ?::text) LIMIT " + cap,
            (rs, i) -> humanize(rs.getString(1)), kingdom, "%" + biome + "%", "PISCES".equals(kingdom), chunk.toString()));
        String plural = switch (kingdom) {
            case "AVES" -> "birds"; case "INSECTA" -> "insects"; case "PISCES" -> "fish";
            case "REPTILIA" -> "snakes or lizards"; default -> "frogs or newts"; };
        if (found.isEmpty())
            return "You look for " + plural + ", and this ground offers none that are abroad now. ";
        return "Looking for " + plural + ", you make out " + joinAnd(found) + ". ";
    }

    @Transactional(readOnly = true)
    public String presentLife(UUID chunk, double acuity) {
        if (chunk == null) return "";
        StringBuilder b = new StringBuilder();

        // Flora — plants are in plain sight; a keener eye names more kinds.
        int floraCap = acuity >= 0.6 ? 4 : acuity >= 0.3 ? 3 : 2;
        List<String> flora = orEmpty(jdbc.query(
            "SELECT flora_key FROM chunk_flora WHERE chunk_id=? AND quantity>0 ORDER BY quantity DESC LIMIT " + floraCap,
            (rs, i) -> humanize(rs.getString(1)), chunk));
        if (!flora.isEmpty())
            b.append(capitalize(joinAnd(flora))).append(flora.size() == 1 ? " grows within reach. " : " grow within reach. ");

        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chunk);

        // Wildlife — the conspicuous graze in the open; the shy leave only sign; a keener eye reads more.
        List<Map<String, Object>> animals = orEmpty(jdbc.queryForList(
            "SELECT wp.species_key, wp.ecological_role, COALESCE(ws.size_tier,'SMALL') AS size_tier, wp.activity_cycle " +
            "FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
            "LEFT JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
            // A monster is never reported as ordinary fauna, even standing on its own ground: it belongs to the
            // sign channel below, which is where the rule about not handing the player a hint is enforced. Before
            // lairs held anything this exclusion was moot; now that they do, without it a lair chunk would name
            // its monster twice, once as a grazing animal.
            "WHERE es.chunk_id=? AND wp.population_count>0 AND COALESCE(ws.kingdom_class,'') <> 'MONSTRUM' AND wildlife_abroad(wp.species_key) " +
            "ORDER BY wp.population_count DESC", chunk));
        java.util.Set<String> namedKeys = new java.util.HashSet<>();
        int named = 0, cap = acuity >= 0.6 ? 3 : acuity >= 0.3 ? 2 : 1;
        for (Map<String, Object> a : animals) {
            if (named >= cap) break;
            String key = (String) a.get("species_key");
            double vis = visibility((String) a.get("size_tier"), (String) a.get("ecological_role"), (String) a.get("activity_cycle"));
            String name = humanize(key);
            if (vis >= 1.0 - acuity) { b.append(seenLine(name, (String) a.get("ecological_role"))); named++; namedKeys.add(key); }
            else if (acuity >= 0.5) { b.append("You find the sign of ").append(name).append(" — tracks pressed into the ground. "); named++; namedKeys.add(key); }
        }

        // A sleeper is not seen, but where it sleeps can be found (#161). The query above hides anything out of season
        // through wildlife_abroad, and that is right — a denned bear is not grazing the clearing. Leaving no trace at
        // all would be wrong the other way: a stopped-up den, a burrow mouth packed with leaves, is exactly what a
        // careful eye picks out on winter ground. The sleeper is not named — you see the den, not the animal in it.
        if (acuity >= 0.5 && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
                "LEFT JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
                "WHERE es.chunk_id=? AND wp.population_count>0 AND COALESCE(ws.kingdom_class,'') <> 'MONSTRUM' " +
                "  AND NOT wildlife_abroad(wp.species_key))", Boolean.class, chunk)))
            b.append("Somewhere on this ground a den is dug in and stopped up for the winter. Whatever lies in it will not stir before spring. ");

        // Ambient fauna (#74) — the ordinary small and medium creatures a biome carries even with no seeded herd here.
        // Drawn straight from the species registry by biome affinity (as the fish line does), so every registered
        // land creature is a real, perceivable inhabitant of the ground it belongs to — not a catalogue token. A
        // per-chunk deterministic order gives each place its own cast; the same visibility model gates what's seen.
        if (named < cap && biome != null) {
            List<Map<String, Object>> ambient = orEmpty(jdbc.queryForList(
                "SELECT species_key, ecological_role, size_tier, activity_cycle FROM wildlife_species " +
                "WHERE movement_class <> 'AQUATIC' AND kingdom_class <> 'MONSTRUM' AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) " +
                "ORDER BY md5(species_key || ?::text)", "%" + biome + "%", chunk.toString()));
            for (Map<String, Object> a : ambient) {
                if (named >= cap) break;
                String key = (String) a.get("species_key");
                if (namedKeys.contains(key)) continue;
                double vis = visibility((String) a.get("size_tier"), (String) a.get("ecological_role"), (String) a.get("activity_cycle"));
                String name = humanize(key);
                if (vis >= 1.0 - acuity) { b.append(seenLine(name, (String) a.get("ecological_role"))); named++; namedKeys.add(key); }
                else if (acuity >= 0.6) { b.append("You find the sign of ").append(name).append(" — small tracks and disturbed leaf litter. "); named++; namedKeys.add(key); }
            }
        }

        // Monsters (#86) are NOT ordinary fauna — scarce, territorial, uncanny. They are never casually named in
        // the ambient cast; a keen eye catches only their SIGN.
        //
        // That sign is now anchored to the ground a monster actually holds. It used to be a biome-wide hash: any
        // monster of this biome might leave sign on any chunk of it, with no relation to where its lair was
        // placed, so its territory was a statistical smear rather than a place. And monster_profile.sight_radius
        // — how far a thing ranges and notices — was read by nothing at all, which is why a roc that quarters
        // three chunks of highland marked no more ground than a hyena in its own gully.
        //
        // A lair's range is its sight_radius in chunks. Inside it you may read the sign; outside it there is
        // nothing to read, because there is nothing there. The lair itself is still never named or located —
        // naming one would hand the player a hint instead of something witnessed — only that something keeps
        // this ground.
        //
        // Two of the catalogue's own mechanics decide how easily that sign is read, and neither was ever looked
        // at. CAMOUFLAGE means a thing you will not see until it moves, so its sign wants a far keener eye than
        // an ordinary lair's. TREMOR_WARNING means the opposite: something heavy enough that the ground tells you
        // before anything else does, so it is felt whether or not you were looking carefully at all.
        if (acuity >= 0.5) {
            List<Map<String, Object>> lurking = orEmpty(jdbc.queryForList(
                "SELECT wp.species_key, mp.special_mechanic FROM world_chunk here " +
                "JOIN world_chunk lair ON lair.world_id = here.world_id " +
                "JOIN ecology_site es ON es.chunk_id = lair.id AND es.site_category='MONSTER' " +
                "JOIN wildlife_population wp ON wp.site_id = es.id AND wp.population_count > 0 " +
                "JOIN monster_profile mp ON mp.species_key = wp.species_key " +
                "WHERE here.id = ? " +
                "  AND abs(lair.grid_x - here.grid_x) <= GREATEST(1, mp.sight_radius) " +
                "  AND abs(lair.grid_y - here.grid_y) <= GREATEST(1, mp.sight_radius) " +
                // Nearest ground first. This used to sort TREMOR_WARNING ahead of distance, which read well until
                // two territories overlapped: a thunder lizard three chunks off then drowned out the thing whose
                // ground you were actually standing on, and what you were told about was the further creature. A
                // thing the ground announces still comes before anything at the same remove — that is what being
                // felt through the ground means — but it cannot mask what is underfoot.
                "ORDER BY GREATEST(abs(lair.grid_x - here.grid_x), abs(lair.grid_y - here.grid_y)), " +
                "  (mp.special_mechanic='TREMOR_WARNING') DESC, mp.sight_radius DESC LIMIT 1",
                chunk));
            if (!lurking.isEmpty()) {
                String species = humanize((String) lurking.get(0).get("species_key"));
                String mechanic = String.valueOf(lurking.get(0).get("special_mechanic"));
                if ("TREMOR_WARNING".equals(mechanic))
                    b.append("The ground itself gives it away — a slow shudder through the soles of your feet, ")
                     .append("spaced like a footfall. Something the size of a ").append(species).append(" keeps this ground. ");
                else if (!"CAMOUFLAGE".equals(mechanic) || acuity >= 0.85)
                    // Camouflage is the one thing here you will not read at an ordinary careful glance: it is not
                    // hiding its sign, it is that there is almost none to read until it moves.
                    b.append("Something uncanny keeps this ground — the sign of ").append(species)
                     .append(", and the quiet around it says to give it a wide berth. ");
            }
        }

        // Birds, and the small life underfoot and on the wing (#37). These had no way of ever being perceived.
        // Both were drawn from the SAME budget as deer and boar, and lost it every time: a bird or an insect is
        // outranked by anything larger, and the visibility model puts a TINY creature beyond an ordinary eye
        // outright. So a Chronicle could stand in a summer meadow, look hard, and be told about nothing smaller
        // than a hare — which is exactly the complaint in #37, that aerial species and insects are never returned
        // however intently they are looked for.
        //
        // They get their own budgets here, because noticing a heron overhead is not the same act of attention as
        // spotting a deer in the treeline and should not compete with it. Deterministic per chunk, so a place
        // keeps its own birds and its own insects rather than every wetland reporting the alphabetically first.
        if (biome != null) {
            int birdsNamed = 0;
            for (Map<String, Object> bird : orEmpty(jdbc.queryForList(
                    "SELECT species_key, movement_class, size_tier, activity_cycle FROM wildlife_species " +
                    "WHERE kingdom_class='AVES' AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) ORDER BY md5(species_key || ?::text)",
                    "%" + biome + "%", chunk.toString()))) {
                if (birdsNamed >= 2) break;
                String key = (String) bird.get("species_key");
                if (namedKeys.contains(key)) continue;
                // A bird in the open is easy to see and hard to miss overhead; only the night birds hide from a
                // daytime eye. Small ones want a little more attention than large ones.
                double want = "NOCTURNAL".equals(bird.get("activity_cycle")) ? 0.75
                            : "TINY".equals(bird.get("size_tier")) ? 0.45 : 0.3;
                if (acuity < want) continue;
                String name = humanize(key);
                b.append("AERIAL".equals(bird.get("movement_class"))
                        ? com.devosphere.draugr.narration.Words.startingSentence(name) + " passes overhead, and you follow it a moment. "
                        : com.devosphere.draugr.narration.Words.startingSentence(name) + " works the ground a little way off. ");
                birdsNamed++; namedKeys.add(key);
            }

            int smallNamed = 0;
            for (Map<String, Object> tiny : orEmpty(jdbc.queryForList(
                    "SELECT species_key, movement_class, kingdom_class FROM wildlife_species " +
                    "WHERE kingdom_class IN ('INSECTA','ARACHNIDA','GASTROPODA','ANNELIDA','BIVALVIA') " +
                    "AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) ORDER BY md5(species_key || ?::text)",
                    "%" + biome + "%", chunk.toString()))) {
                if (smallNamed >= 2) break;
                String key = (String) tiny.get("species_key");
                if (namedKeys.contains(key)) continue;
                // Small life is not hard to see. It is easy to overlook — so it wants deliberate attention, not
                // a keener eye than a wolf does.
                if (acuity < 0.45) break;
                String name = humanize(key);
                b.append(switch ((String) tiny.get("movement_class")) {
                    case "AERIAL" -> "You pick out " + name + " working the air above the ground. ";
                    case "AQUATIC", "AMPHIBIOUS" -> "You pick out " + name + " at the water's edge. ";
                    default -> "Down among the leaf litter and stems there is " + name + ". ";
                });
                smallNamed++; namedKeys.add(key);
            }
        }

        // Fish — visible in the water to a moderate eye, where the biome holds them. Named per chunk rather than
        // alphabetically, so one stretch of water is not indistinguishable from every other (#37: "can't even
        // know if there are fishes on the water body you're currently in").
        if (acuity >= 0.4 && biome != null) {
            List<String> fish = orEmpty(jdbc.query(
                "SELECT species_key FROM wildlife_species WHERE movement_class='AQUATIC' AND kingdom_class <> 'MONSTRUM' " +
                "AND biome_affinity ILIKE ? ORDER BY md5(species_key || ?::text) LIMIT " + (acuity >= 0.7 ? 2 : 1),
                (rs, i) -> humanize(rs.getString(1)), "%" + biome + "%", chunk.toString()));
            if (!fish.isEmpty()) b.append("Fish hang in the water — ").append(joinAnd(fish)).append(" among them. ");
        }

        // Insect colonies — a hive or a nest announces itself whether or not anyone is looking for it.
        List<String> colonies = orEmpty(jdbc.query(
            "SELECT colony_kind FROM insect_colony WHERE chunk_id=? ORDER BY colony_kind LIMIT 2",
            (rs, i) -> humanize(rs.getString(1)), chunk));
        for (String c : colonies) b.append("A ").append(c).append(" stirs nearby. ");

        return b.toString().trim();
    }

    /** The non-visual senses (#65): what the ground, air, water, fire, weather, and living things here give to
     *  ears, nose, and hands — or a careful search of the ground. Witness-stance, read-only, bounded by weather
     *  and perception; never a hint at an undiscovered recipe. */
    public enum Sense { SEARCH, LISTEN, SMELL, FEEL }

    @Transactional(readOnly = true)
    public String[] sense(UUID chronicle, UUID location, String actionText, Sense sense) {
        if (location == null) return new String[]{"SUCCEEDED", "Your senses find nothing here to fix on."};
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : "unknown", location);
        // What the sky is doing HERE (#28), not what the world's single weather row says it is doing
        // somewhere. The front that rains in the valley falls as snow on the peak, and a Chronicle standing in
        // that snow was being told rain hissed across the leaf litter — the raw global kind was read straight,
        // while narration and the Body HUD had long since been modulated through BiomeClimate. Found by the new
        // air reading below contradicting the sentence right after it in one breath.
        String weather = localClimate(location).kind();
        boolean fire = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM fire_state fs JOIN world_object w ON w.id=fs.construction_id WHERE w.current_location_id=? AND fs.active=true)", Boolean.class, location));
        boolean water = "WETLAND".equals(biome) || "RIVER_BANK".equals(biome) || Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? AND (" + com.devosphere.draugr.ecology.FreshWater.sites() + "))", Boolean.class, location));
        boolean wet = "RAIN".equals(weather) || "STORM".equals(weather);
        double acuity = Math.min(1.0, 0.55 + capability.familiarity(chronicle, "ATTENTION"));
        StringBuilder b = new StringBuilder();
        switch (sense) {
            case LISTEN -> {
                b.append("You hold still and listen. ");
                if (wet) b.append("Rain hisses across leaf and ground. ");
                else if ("SNOW".equals(weather)) b.append("The snow deadens everything to a hush. ");
                else b.append(switch (biome == null ? "" : biome) {
                    case "TEMPERATE_FOREST" -> "Wind moves in the high branches. ";
                    case "GRASSLAND" -> "Wind combs steadily through the grass. ";
                    case "MOUNTAIN", "HIGHLAND" -> "The wind knocks about the bare rock. ";
                    default -> "The air is mostly still. "; });
                if (fire) b.append("Your fire ticks and settles close by. ");
                if (water) b.append("Somewhere near, water runs over stone. ");
                String life = presentLife(location, acuity);
                if (!life.isEmpty()) b.append(life);
            }
            case SMELL -> {
                b.append("You draw a slow breath through your nose. ");
                if (fire) b.append("Woodsmoke hangs sharp in the air. ");
                if (wet) b.append("The ground gives up a wet, mineral smell. ");
                if (water) b.append("There is the cool, green smell of open water. ");
                b.append(switch (biome == null ? "" : biome) {
                    case "TEMPERATE_FOREST" -> "Leaf mould and resin underlie it all. ";
                    case "GRASSLAND" -> "Crushed grass and sun-dried earth. ";
                    case "WETLAND" -> "Damp rot and standing water. ";
                    case "MOUNTAIN", "HIGHLAND" -> "Cold, thin air with little scent to it. ";
                    default -> "Little reaches you but cold air. "; });
                Integer carc = jdbc.queryForObject("SELECT COUNT(*) FROM world_object WHERE current_location_id=? AND object_type='CARCASS' AND lifecycle_state='ACTIVE'", Integer.class, location);
                if (carc != null && carc > 0) b.append("Under it runs the faint rot of something dead nearby. ");
            }
            case FEEL -> {
                Map<String, Object> item = resolveItem(chronicle, actionText == null ? "" : actionText.toLowerCase(Locale.ROOT));
                if (item != null) { b.append("You run your hands over it. ").append(inspectItem(item, tier(capability.familiarity(chronicle, "ATTENTION")), chronicle)); }
                else {
                    // The air first, then the ground (#37). A Chronicle who asked how cold it was, or what season
                    // it had got to, was told nothing at all: the world computes the felt temperature of the exact
                    // ground they stand on — altitude, latitude, aspect, the wind over it — shows it on the Body
                    // HUD, and never once said it in prose. Standing in weather you cannot read is the whole of
                    // the complaint. Same figure as the HUD, from the same BiomeClimate call, so the two cannot
                    // drift apart.
                    b.append(airReading(location)).append(" ");
                    b.append("You set your hand to the ground. ");
                    b.append(switch (biome == null ? "" : biome) {
                        case "TEMPERATE_FOREST" -> "It is soft with damp leaf litter. ";
                        case "GRASSLAND" -> "Dry grass over firm, warm earth. ";
                        case "MOUNTAIN", "HIGHLAND" -> "Cold, hard, gritted stone. ";
                        case "WETLAND" -> "Wet, yielding mud that clings. ";
                        default -> "Bare, ordinary ground. "; });
                    if (wet) b.append("Everything is slick and cold with rain. ");
                    else if ("SNOW".equals(weather)) b.append("The cold bites at your fingers. ");
                }
            }
            case SEARCH -> {
                // What were they looking FOR (#37)? A search used to ignore its own subject entirely: "look for
                // birds", "look for insects" and "look for clay" all returned the same sentence about whatever
                // happened to be underfoot. The ticket's complaint is exactly this — "aerial species, insects are
                // not returned by the Narrator even if the chronicle intently look for them on sensible
                // locations" — and a player who asks after one thing and is told about another cannot tell an
                // empty place from a deaf one.
                //
                // So a named kind is answered about first, and answered either way: what is here of that kind, or
                // plainly that there is none. The general sweep still follows, because looking for one thing is
                // how a person notices another.
                String looksFor = kindNamed(actionText == null ? "" : actionText.toLowerCase(Locale.ROOT));
                if (looksFor != null) b.append(lifeOfKind(location, looksFor, acuity));
                b.append("You go over the ground with care. ");
                List<String> ground = orEmpty(jdbc.query(
                    "SELECT w.display_name FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
                    "WHERE w.current_location_id=? AND w.current_owner_id IS NULL AND w.lifecycle_state='ACTIVE' ORDER BY w.display_name LIMIT 6",
                    (rs, i) -> rs.getString(1).toLowerCase(Locale.ROOT), location));
                if (!ground.isEmpty()) b.append("On the ground you turn up ").append(joinAnd(ground)).append(". ");
                String life = presentLife(location, acuity);
                if (!life.isEmpty()) b.append(life);
                if (ground.isEmpty() && (life == null || life.isEmpty())) b.append("Nothing here rewards the search. ");
            }
        }
        return new String[]{"SUCCEEDED", b.toString().trim()};
    }

    /**
     * What the air is doing, as a body standing in it would read it: the season it has got to, the felt
     * temperature of THIS ground, the wind on it, and the sky. The temperature comes from
     * {@link com.devosphere.draugr.simulation.BiomeClimate}, the same call the Body HUD makes — a peak is colder
     * than the valley under the one sky, and the prose must not disagree with the HUD about which. The reading
     * itself lives in {@link com.devosphere.draugr.simulation.LocalWeatherService}, so this cannot drift from it.
     */
    com.devosphere.draugr.simulation.BiomeClimate.Local localClimate(UUID location) {
        return com.devosphere.draugr.simulation.LocalWeatherService.at(jdbc, location);
    }

    String airReading(UUID location) {
        com.devosphere.draugr.simulation.BiomeClimate.Local local = localClimate(location);
        java.time.Instant at = jdbc.queryForObject("SELECT simulated_at FROM simulation_clock WHERE id=1", java.sql.Timestamp.class).toInstant();
        int month = at.atZone(java.time.ZoneOffset.UTC).getMonthValue();
        String season = switch (month) {
            case 3, 4, 5 -> "spring"; case 6, 7, 8 -> "summer"; case 9, 10, 11 -> "autumn"; default -> "winter"; };
        // Early/deep/late, so the answer is the year's position and not just its quarter — the difference
        // between early autumn and late autumn is the difference between gathering and being too late to.
        String part = switch (month) {
            case 3, 6, 9, 12 -> "early "; case 5, 8, 11, 2 -> "late "; default -> ""; };
        long c = Math.round(local.temperatureC());
        String felt = c <= -10 ? "cold enough to take skin off metal"
                    : c <= 0   ? "below freezing and biting"
                    : c <= 6   ? "cold enough that standing still costs you"
                    : c <= 14  ? "cool, the kind that works into you slowly"
                    : c <= 22  ? "mild and easy to be out in"
                    : c <= 30  ? "warm enough that the work will find your water"
                    :            "hot enough to be dangerous to labour in";
        int w = local.windKph();
        String wind = w >= 45 ? " The wind is hard enough to lean on."
                    : w >= 25 ? " A steady wind runs over the ground and takes the warmth with it."
                    : w >= 10 ? " There is a light wind." : " The air is nearly still.";
        String sky = switch (local.kind() == null ? "CLEAR" : local.kind()) {
            case "RAIN" -> " Rain is falling."; case "STORM" -> " It is storming.";
            case "SNOW" -> " Snow is coming down."; case "OVERCAST" -> " The sky is shut over with cloud.";
            default -> " The sky is open."; };
        return "It is " + part + season + ", and the air is " + felt + " — about " + c + "\u00B0C." + wind + sky;
    }

    /** Estimation (#65 measure): weigh/heft or count a named reachable item, sound a water depth, or pace out a
     *  rough distance — bounded by having no instrument, so the figure is "near enough to plan by, not build to". */
    @Transactional(readOnly = true)
    public String[] measure(UUID chronicle, UUID location, String text) {
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);

        // How long they have been here (#37). "count the days since I woke" reached the item counter, found no
        // item by that name, and answered "You look over what you carry, but nothing by that name is here to
        // count." — SUCCEEDED, about the wrong question entirely. The world has known the answer since the first
        // second of the game: the Chronicle's own CHRONICLE_AWAKENED event, against the simulation clock. A
        // person keeping no tally still knows roughly how long they have been somewhere.
        if ((lower.contains("day") || lower.contains("long") || lower.contains("week"))
            && (lower.contains("woke") || lower.contains("awoke") || lower.contains("waking") || lower.contains("arrived")
                || lower.contains("been here") || lower.contains("i have been") || lower.contains("ive been")
                || lower.contains("since i") || lower.contains("so far"))) {
            Double hours = jdbc.query(
                "SELECT EXTRACT(EPOCH FROM ((SELECT simulated_at FROM simulation_clock WHERE id=1) - " +
                "  COALESCE((SELECT MIN(ce.occurred_at) FROM chronicle_event ce WHERE ce.chronicle_id=c.id AND ce.event_type='CHRONICLE_AWAKENED'), c.arrived_at))) / 3600.0 " +
                "FROM chronicle c WHERE c.id=?", rs -> rs.next() ? rs.getDouble(1) : null, chronicle);
            if (hours == null) return new String[]{"FAILED", "You try to reckon it up and cannot find the beginning of it."};
            long h = Math.max(0, Math.round(hours));
            long days = h / 24, rest = h % 24;
            String counted = h < 24
                ? "It has not yet been a full day — " + (h <= 1 ? "barely an hour" : h + " hours or so") + " since you came to yourself here."
                : "By your own reckoning it is " + days + (days == 1 ? " day" : " days")
                  + (rest >= 1 ? " and " + rest + (rest == 1 ? " hour" : " hours") : "")
                  + " since you came to yourself here.";
            return new String[]{"SUCCEEDED", counted + " You keep no tally cut anywhere, so it is the count you carry in your head."};
        }

        if (lower.contains("weigh") || lower.contains("heavy") || lower.contains("heft") || lower.contains("how much does") || lower.contains("mass of")) {
            Map<String, Object> item = resolveItem(chronicle, lower);
            if (item == null) return new String[]{"SUCCEEDED", "You have nothing by that name in hand to weigh."};
            int g = ((Number) item.get("unit_mass_grams")).intValue();
            return new String[]{"SUCCEEDED", "You heft the " + ((String) item.get("display_name")).toLowerCase(Locale.ROOT) + " — " + heft(g) + " (about " + g + " g by a careful reckoning)."};
        }
        if (lower.contains("count") || lower.contains("how many") || lower.contains("tally")) {
            Map<String, Object> item = resolveItem(chronicle, lower);
            if (item == null) return new String[]{"SUCCEEDED", "You look over what you carry, but nothing by that name is here to count."};
            String key = (String) item.get("item_key"); String name = ((String) item.get("display_name")).toLowerCase(Locale.ROOT);
            Integer n = jdbc.queryForObject(
                "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' " +
                "UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') " +
                "SELECT COUNT(*) FROM reachable r JOIN item_instance i ON i.object_id=r.id WHERE i.item_key=?", Integer.class, chronicle, key);
            int c = n == null ? 0 : n;
            return new String[]{"SUCCEEDED", "You count " + c + " " + name + (c == 1 ? "" : "s") + " within reach."};
        }
        if (lower.contains("depth") || lower.contains("how deep") || lower.contains("sound the")) {
            String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : "", location);
            boolean water = "WETLAND".equals(biome) || "RIVER_BANK".equals(biome) || Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? AND (" + com.devosphere.draugr.ecology.FreshWater.sites() + "))", Boolean.class, location));
            // Named for the water that is there (#37): a still pond and a fast stream are not sounded alike in words.
            String sounded = com.devosphere.draugr.ecology.FreshWater.name(
                jdbc.queryForList(com.devosphere.draugr.ecology.FreshWater.SITE_KINDS_ON_CHUNK, String.class, location), biome);
            return water ? new String[]{"SUCCEEDED", "You sound " + sounded + " with a stick — it shelves off gradually, past a safe wade before long."}
                         : new String[]{"SUCCEEDED", "There is no standing water here to sound for depth."};
        }
        return new String[]{"SUCCEEDED", "You pace it out and reckon by eye. Without any instrument the figure is rough — near enough to plan by, not to build to."};
    }
    private static String heft(int g) {
        if (g < 100) return "next to nothing in the hand";
        if (g < 500) return "light";
        if (g < 1500) return "a fair, solid weight";
        if (g < 5000) return "heavy — a two-handed lift";
        return "a real burden, awkward to carry far";
    }

    private static <T> List<T> orEmpty(List<T> l) { return l == null ? List.of() : l; }
    private static String humanize(String key) { return key == null ? "" : key.replace('_', ' '); }
    private static String capitalize(String s) { return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
    private static String joinAnd(List<String> xs) {
        if (xs.isEmpty()) return "";
        if (xs.size() == 1) return xs.get(0);
        if (xs.size() == 2) return xs.get(0) + " and " + xs.get(1);
        return String.join(", ", xs.subList(0, xs.size() - 1)) + ", and " + xs.get(xs.size() - 1);
    }
    private static double visibility(String size, String role, String activity) {
        double v = switch (size == null ? "" : size) {
            case "HUGE" -> 1.0; case "LARGE" -> 0.85; case "MEDIUM" -> 0.6; case "SMALL" -> 0.4; case "TINY" -> 0.25; default -> 0.4; };
        if ("CARNIVORE".equals(role)) v -= 0.15; else if ("HERBIVORE".equals(role)) v += 0.1;
        if ("NOCTURNAL".equals(activity)) v -= 0.25; else if ("CREPUSCULAR".equals(activity)) v -= 0.1;
        return Math.max(0, Math.min(1, v));
    }
    private static String seenLine(String name, String role) {
        return switch (role == null ? "" : role) {
            case "HERBIVORE" -> com.devosphere.draugr.narration.Words.startingSentence(name) + " grazes the open ground. ";
            case "CARNIVORE" -> com.devosphere.draugr.narration.Words.startingSentence(name) + " moves along the treeline, watchful. ";
            case "OMNIVORE" -> com.devosphere.draugr.narration.Words.startingSentence(name) + " forages nearby. ";
            default -> com.devosphere.draugr.narration.Words.startingSentence(name) + " is here. ";
        };
    }

    /** A reachable item the text names, or null — then the place is the subject. */
    /**
     * The last noun the sentence names, which is the word a player uses for the KIND of a thing (#37).
     *
     * <p>Only the FINAL noun is considered, and that is the whole guard against collisions. Scanning the
     * sentence for any catalogue head noun would have made {@code examine the grass snake} answer about a grass
     * and {@code examine the tree frog} about a shrub -- the only three collisions the catalogue holds, found by
     * asking it before the rule was written rather than after. A player naming the kind puts it last.
     */
    static String headNounSaid(String lower) {
        String[] words = (lower == null ? "" : lower).replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").trim().split(" ");
        int i = words.length - 1;
        while (i > 0 && TRAILING_FILLER.contains(words[i])) i--;
        return i < 0 ? "" : words[i];
    }
    /** Words that can trail the thing named without being it. */
    private static final java.util.Set<String> TRAILING_FILLER = java.util.Set.of(
        "here", "over", "closely", "carefully", "properly", "again", "now", "too", "first", "please");

    /** The singular of a said noun, for the two plural shapes a head noun takes. */
    private static String singularSaid(String noun) {
        if (noun.endsWith("ies") && noun.length() > 4) return noun.substring(0, noun.length() - 3) + "y";
        if (noun.endsWith("es") && noun.length() > 3) return noun.substring(0, noun.length() - 2);
        if (noun.endsWith("s") && noun.length() > 2) return noun.substring(0, noun.length() - 1);
        return noun;
    }

    /**
     * A plant named by its KIND rather than by its catalogue name (#37).
     *
     * <p>Every reader in this file asked the same question the same way round: is the catalogue's name inside
     * the sentence? That answers {@code examine the oyster mushroom} and cannot answer {@code examine the
     * mushroom}, because the player's word is the catalogue name's LAST word, not the whole of it. Measured on a
     * temperate forest, 37 head nouns of plants growing on that exact ground: <b>20 of them were answered with a
     * description of the ground</b>, and reported SUCCEEDED while doing it.
     *
     * <p>Among the twenty were {@code cap} and {@code agaric}. The reading above has a branch that says of a
     * poisonous plant that it "kills, and no amount of cooking takes that out of it" -- and a Chronicle standing
     * over a death cap could not reach that sentence with the word a person uses for the thing.
     *
     * <p>WHEN SEVERAL KINDS ANSWER IT ASKS, and names them. Five fungi grow in that one forest, so quietly
     * returning the longest-named of them would have answered {@code examine the mushroom} about a chanterelle
     * while a death cap stood in the same clearing. The ask lists what is there, which is both the honest answer
     * and the useful one. It changes nothing while it asks, as #593's ambiguous processes do.
     */
    /** Every plant this ground grows, by the same two-part reach the gathering rule uses. */
    private static final String GROWING_HERE =
        "SELECT fd.flora_key, fd.is_poisonous FROM flora_definition fd "
        + " WHERE ("
        + "   EXISTS (SELECT 1 FROM chunk_flora cf WHERE cf.chunk_id=? AND cf.flora_key=fd.flora_key AND cf.quantity > 0) "
        + "   OR fd.biome_affinity ILIKE '%' || (SELECT biome FROM world_chunk WHERE id=?) || '%') ";

    /**
     * The word standing in front of the kind, when the player named one -- {@code oak} in "the oak tree" (#37).
     *
     * <p>Without this, the kind rule answered {@code examine the oak tree} about a BEECH: the head noun is
     * "tree", the only plants whose name ends in "tree" here are the beech and the rowan, and neither is an oak.
     * A true sentence about the wrong plant, which is this project's worst shape, and I shipped it in #850.
     *
     * <p>Determiners are not qualifiers, so {@code examine the mushroom} still names no particular one and the
     * family rule still answers it.
     */
    static String qualifierBefore(String lower, String noun) {
        String[] w = (lower == null ? "" : lower).replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").trim().split(" ");
        for (int i = 1; i < w.length; i++) {
            if (w[i].equals(noun) && !DETERMINERS.contains(w[i - 1]) && w[i - 1].length() >= 3) return w[i - 1];
        }
        return null;
    }
    private static final java.util.Set<String> DETERMINERS = java.util.Set.of(
        "the", "a", "an", "my", "this", "that", "these", "those", "some", "any", "one", "its", "their",
        "examine", "inspect", "look", "study", "at", "over", "analyze", "analyse", "investigate", "identify");

    private String[] plantOfTheKindSaid(UUID location, String lower) {
        String noun = headNounSaid(lower);
        if (noun.length() < 3) return null;
        // THE WHOLE NAME FIRST, SAID AS WHOLE WORDS. A one-word TREE is reached only here: the reader above
        // excludes `organism_type = 'TREE'` because it was written for "a plant you could pick", so `examine the
        // oak` -- with an oak growing all round -- was answered with leaf litter, exactly like the twenty head
        // nouns #850 was about. Word boundaries, because this project has paid six times for a substring.
        List<Map<String, Object>> whole = jdbc.queryForList(GROWING_HERE
            + " AND ? ~ ('\\m' || replace(fd.flora_key,'_',' ') || '\\M') "
            + " ORDER BY length(fd.flora_key) DESC LIMIT 1", location, location, lower);
        if (!whole.isEmpty()) return theReading(whole.get(0));

        // ...THEN THE KIND, with the qualifier honoured if the player gave one.
        //
        // AND THE KIND IS NOT ALWAYS THE LAST WORD OF THE NAME (#37). Twenty-five of the catalogue's hundred and
        // two plants are keyed with a category noun on the end — plantain_herb, beech_tree, sphagnum_moss,
        // hazel_shrub — and for every one of them the word a person actually says is the word in FRONT of that
        // tail. Measured in a forest with the plants standing in it:
        //
        //   examine the plantain herb   ->  read over properly
        //   examine the plantain        ->  leaf litter, as though nothing of the kind grew there
        //   examine the beech           ->  the same
        //   examine the sphagnum        ->  the same
        //
        // So the name before a CATEGORY tail answers as the kind too. The tail list is deliberately short and
        // holds only words that classify a plant rather than name one: it is what keeps this from becoming the
        // any-word match this reader must never be. `ground_ivy` ends in "ivy", which names a plant, so
        // `examine the ground` still cannot reach it — that hazard is exactly why the rule was last-word to
        // begin with, and it is untouched.
        //
        // `grass`, `berry`, `nut` and `root` are left OUT of the tail list even though keys end in them, because
        // the word in front of those is not a plant's name either: `meadow_grass` would have made
        // `examine the meadow` a question about grass, and a meadow is a place.
        //
        // Both readings are asked in ONE query rather than one after the other, so a word that fits two plants
        // is a tie and gets the ask that already exists here. `examine the elder` was answering about GROUND
        // ELDER while an elder shrub stood in the same wood — a true sentence about the wrong plant, which is
        // this project's worst shape. Now it names both and asks.
        String qualifier = qualifierBefore(lower, noun);
        List<Map<String, Object>> kinds = jdbc.queryForList(GROWING_HERE
            + "   AND ( split_part(replace(fd.flora_key,'_',' '), ' ', -1) IN (?, ?) "
            + "      OR ( split_part(replace(fd.flora_key,'_',' '), ' ', -1) IN "
            + "             ('herb','shrub','moss','tree','bush','vine','fern','flower','lichen','sedge') "
            + "           AND array_length(string_to_array(fd.flora_key,'_'), 1) >= 2 "
            + "           AND split_part(replace(fd.flora_key,'_',' '), ' ', -2) IN (?, ?) ) ) "
            + (qualifier == null ? "" : "   AND replace(fd.flora_key,'_',' ') ~ ('\\m' || ? || '\\M') ")
            + " ORDER BY fd.flora_key",
            qualifier == null
                ? new Object[]{location, location, noun, singularSaid(noun), noun, singularSaid(noun)}
                : new Object[]{location, location, noun, singularSaid(noun), noun, singularSaid(noun), qualifier});
        if (kinds.isEmpty()) return null;
        if (kinds.size() == 1) return theReading(kinds.get(0));
        List<String> named = kinds.stream().map(k -> ((String) k.get("flora_key")).replace('_', ' ')).toList();
        return new String[]{"FAILED", "More than one of that kind grows within reach — " + joinAnd(named)
            + ". Name the one you mean and it will be looked over properly."};
    }

    /** The plant read over, said once so the whole-name and the kind answer in the same words. */
    private static String[] theReading(Map<String, Object> plant) {
        String key = ((String) plant.get("flora_key")).replace('_', ' ');
        return new String[]{"SUCCEEDED", "You look the " + key + " over where it grows. "
            + (Boolean.TRUE.equals(plant.get("is_poisonous"))
               ? "It is poison — not a thing that disagrees with you, but a thing that kills, and no "
                 + "amount of cooking takes that out of it."
               : "There is nothing wrong with it; it is the plain, sound growth of this ground.")};
    }

    /** The same reading as {@link #resolveItem}, of what lies loose on this tile rather than in the pack (#1125). */
    private Map<String, Object> resolveGroundItem(UUID location, String lower) {
        if (location == null) return null;
        List<Map<String, Object>> items = jdbc.queryForList(
            "SELECT i.item_key, d.display_name, d.category, d.unit_mass_grams, i.quality_grade, i.condition_state, i.object_id, " +
            "       i.made_by, (SELECT t.transition_type FROM object_transition t WHERE t.object_id=i.object_id " +
            "                    ORDER BY t.occurred_at LIMIT 1) AS origin " +
            "FROM world_object w JOIN item_instance i ON i.object_id=w.id JOIN item_definition d ON d.item_key=i.item_key " +
            "WHERE w.current_location_id=? AND w.current_owner_id IS NULL AND w.lifecycle_state='ACTIVE' " +
            "ORDER BY length(d.display_name) DESC", location);
        for (Map<String, Object> it : items) {
            String key = ((String) it.get("item_key")).replace('_', ' ');
            String name = ((String) it.get("display_name")).toLowerCase(Locale.ROOT);
            if (lower.contains(key) || lower.contains(name)) return it;
        }
        return null;
    }

    private Map<String, Object> resolveItem(UUID chronicle, String lower) {
        List<Map<String, Object>> items = jdbc.queryForList(
            "WITH RECURSIVE reachable(id) AS (SELECT id FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE' " +
            "UNION ALL SELECT ic.item_id FROM item_containment ic JOIN reachable r ON r.id=ic.container_id JOIN world_object nested ON nested.id=ic.item_id WHERE nested.lifecycle_state='ACTIVE') " +
            // AND WHOSE HANDS MADE IT, AND HOW IT CAME TO BE (#1013, V506). Read here with the rest of the
            // object rather than in a second query per sentence: three narration modes want them, and the
            // maker question is only answerable alongside the origin -- nobody knapped a berry, and a knife
            // with no recorded maker was knapped by SOMEBODY.
            "SELECT DISTINCT i.item_key, d.display_name, d.category, d.unit_mass_grams, i.quality_grade, i.condition_state, i.object_id, " +
            "       i.made_by, (SELECT t.transition_type FROM object_transition t WHERE t.object_id=i.object_id " +
            "                    ORDER BY t.occurred_at LIMIT 1) AS origin " +
            "FROM reachable r JOIN item_instance i ON i.object_id=r.id JOIN item_definition d ON d.item_key=i.item_key ORDER BY d.display_name", chronicle);
        for (Map<String, Object> it : items) {
            String key = ((String) it.get("item_key")).replace('_', ' ');
            String name = ((String) it.get("display_name")).toLowerCase(Locale.ROOT);
            if (lower.contains(key) || lower.contains(name)) return it;
        }
        return null;
    }

    /**
     * Whether the sentence names something the Chronicle can SEE but does not carry (#37).
     *
     * <p>{@link #resolveItem} searches the pack and nothing else, so examining anything in the world fell
     * through to the ground survey. Measured on a booted backend at midday, with a stone knife in hand as the
     * control:
     *
     * <pre>
     *   examine the stone knife -> "You take up the stone knife and look it over. It is whole and sound."
     *   examine the death cap   -> "You take a slow look at the ground and what stands on it..."
     *   examine the nettle      -> the same ground survey
     *   examine the oak         -> the same
     *   examine the goat        -> the same
     *   examine my bronze sword -> the same, for a thing the Chronicle does not own at all
     * </pre>
     *
     * <p>Every one of those is the shape this project calls its worst: the Chronicle asked about ONE thing and
     * was answered about ANOTHER, in the same even voice as every true line. It is the same defect as
     * {@code eat the fish} being answered with a mushroom — a named subject that could not be found, quietly
     * replaced by whatever was to hand.
     *
     * <p>So the subject is looked for in the world as well: the flora growing on this ground, the structures
     * standing on it, and the animals the keeper keeps. Each is asked of the same tables the rest of the game
     * reads — {@code chunk_flora} plus the biome's growth for plants, exactly as the gathering rule does; a
     * completed {@code construction_project} for a structure; a TAMED {@code wildlife_bond} for a beast — so
     * what can be examined is what can be acted on, and the two cannot drift apart.
     *
     * @return a sentence about the named thing, or null if the sentence names nothing findable
     */
    private String resolveSeenThing(UUID chronicle, UUID location, String lower) {
        // A PLANT GROWING HERE. Same two-part reach the gathering rule uses — the recorded stands on this
        // ground plus the biome's general growth — so a plant you could pick is a plant you can look at.
        String plant = jdbc.query(
            "SELECT fd.flora_key, fd.is_poisonous, fd.organism_type FROM flora_definition fd "
            + " WHERE fd.organism_type <> 'TREE' AND ("
            + "   EXISTS (SELECT 1 FROM chunk_flora cf WHERE cf.chunk_id=? AND cf.flora_key=fd.flora_key AND cf.quantity > 0) "
            + "   OR fd.biome_affinity ILIKE '%' || (SELECT biome FROM world_chunk WHERE id=?) || '%') "
            + "   AND position(replace(fd.flora_key,'_',' ') in ?) > 0 "
            // Longest name first, so "death cap" is settled before a bare "cap" could be.
            + " ORDER BY length(fd.flora_key) DESC LIMIT 1",
            rs -> rs.next()
                ? "You look the " + rs.getString(1).replace('_', ' ') + " over where it grows. "
                  + (rs.getBoolean(2)
                     ? "It is poison — not a thing that disagrees with you, but a thing that kills, and no "
                       + "amount of cooking takes that out of it."
                     : "There is nothing wrong with it; it is the plain, sound growth of this ground.")
                : null,
            location, location, lower);
        if (plant != null) return plant;

        // A STRUCTURE STANDING HERE, with the integrity the camp stocktake would report.
        String built = jdbc.query(
            "SELECT ck.project_kind, cp.integrity_percent, cp.state FROM construction_project cp "
            + " JOIN construction_kind ck ON ck.project_kind = cp.project_kind "
            + " JOIN world_object w ON w.id = cp.object_id "
            + " WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' "
            + "   AND position(lower(replace(ck.project_kind,'_',' ')) in ?) > 0 "
            + " ORDER BY length(ck.project_kind) DESC LIMIT 1",
            rs -> rs.next()
                ? "You walk round the " + rs.getString(1).toLowerCase(Locale.ROOT).replace('_', ' ')
                  + " and look it over. " + ("COMPLETED".equals(rs.getString(3))
                      ? "It stands at " + rs.getInt(2) + " of a hundred for soundness."
                      : "It is not finished — the work stands where it was left.")
                : null,
            location, lower);
        if (built != null) return built;

        // AN ANIMAL THE KEEPER KEEPS. Read from the bond, so the thing examined is the thing the husbandry
        // acts work on rather than a second notion of the same beast.
        return jdbc.query(
            "SELECT wp.species_key, wb.bond_stage, wb.sickness, wb.coat_condition FROM wildlife_bond wb "
            + " JOIN wildlife_population wp ON wp.id = wb.population_id "
            + " WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED' "
            + "   AND position(replace(wp.species_key,'_',' ') in ?) > 0 "
            + " ORDER BY length(wp.species_key) DESC LIMIT 1",
            rs -> rs.next()
                ? "You look the " + rs.getString(1).replace('_', ' ') + " over, hand along its flank. "
                  + (rs.getInt(3) > 20 ? "It is off colour and standing wrong."
                     : rs.getInt(4) < 40 ? "The coat is matted and wants the comb."
                     : "It is in good order, and stands quiet for the handling.")
                : null,
            chronicle, lower);
    }

    // ---- item ----------------------------------------------------------------------------------------

    private String inspectItem(Map<String, Object> it, int tier, UUID chronicle) {
        String name = (String) it.get("display_name");
        String cond = condition((String) it.get("condition_state"));
        StringBuilder b = new StringBuilder("You take up the ").append(name.toLowerCase(Locale.ROOT)).append(" and look it over. ").append(cond);
        // AND WHOSE WORK IT IS (#1013). A knife a predecessor knapped read exactly like one knapped this
        // morning, because nothing recorded who made anything. The thing in your hand is the first place a
        // person would know it, so it is the first place the game says it.
        b.append(makerLine(it, chronicle));
        b.append(features(it.get("object_id")));
        // AND WHAT THIS STONE IS, as against what stones are (#916). Every field stone was one item
        // definition, so a player could not look for a bigger one to hollow or an edge to knap. They have
        // their own size, shape, edge and surface now, and a property nobody can see is a property nobody
        // has: this is where looking at the thing in your hand tells you.
        b.append(stoneLine(it.get("object_id")));
        // AND WHAT IT IS AS A WEAPON (#968). The ticket asks that mechanical facts be preserved through
        // narration: V480 gives every weapon a reach, a guard and a hand requirement, and a player who
        // cannot find that out by looking at the thing in their own hand is being kept from it.
        b.append(weaponLine((String) it.get("item_key")));
        // AND WHAT IT IS AS A MEAL (#962). Same reasoning as the weapon line: V482 says what one unit of
        // every food is worth, and a player deciding whether to carry the puffball or the dried meat is
        // entitled to the difference. A handful of leaves and a block of pemmican are not one question.
        b.append(foodLine((String) it.get("item_key"), chronicle));
        if (tier >= 2) b.append(" ").append(heftLine(number(it.get("unit_mass_grams"))));
        if (tier >= 3) b.append(" ").append(gradeLine(it));
        return b.toString();
    }

    private String analyzeItem(Map<String, Object> it, int tier) {
        String name = ((String) it.get("display_name")).toLowerCase(Locale.ROOT);
        String cat = String.valueOf(it.get("category"));
        StringBuilder b = new StringBuilder("You study the ").append(name).append(" closely. ").append(natureOf(cat));
        if (tier >= 2) b.append(" ").append(useOf(cat));
        if (tier >= 3) b.append(" ").append(gradeLine(it));
        return b.toString();
    }

    private String investigateItem(Map<String, Object> it, int tier, UUID chronicle) {
        String name = ((String) it.get("display_name")).toLowerCase(Locale.ROOT);
        // The origin comes with the object now (#1013) rather than from a query of its own here, so the
        // history this reads and the maker the look-over reports cannot come from two different readings.
        String origin = (String) it.get("origin");
        StringBuilder b = new StringBuilder("You turn the ").append(name).append(" over, reading it for its history. ").append(originLine(origin));
        b.append(makerLine(it, chronicle));
        if (tier >= 2) b.append(" ").append(gradeLine(it));
        b.append(modificationHistory(it.get("object_id"))).append(features(it.get("object_id")));
        if (tier >= 3) b.append(" You are as sure of this as of anything you have not seen with your own eyes.");
        return b.toString();
    }

    /** The dated improvements a specific object has taken over its life (V68 object_modification) — its evolving story. */
    private String modificationHistory(Object objectId) {
        List<String> notes = orEmpty(jdbc.query(
            "SELECT note FROM object_modification WHERE object_id=? ORDER BY occurred_at DESC LIMIT 3",
            (rs, i) -> rs.getString(1), objectId));
        return notes.isEmpty() ? "" : " It carries the marks of later work: " + joinAnd(notes) + ".";
    }

    /** The bespoke features a specific object carries (V68 object_attribute) — a handle, a holder, a measured dimension. */
    private String features(Object objectId) {
        List<String> feats = orEmpty(jdbc.query(
            "SELECT attr_key, attr_value FROM object_attribute WHERE object_id=? ORDER BY attr_key",
            (rs, i) -> "true".equalsIgnoreCase(rs.getString(2)) ? humanize(rs.getString(1)) : humanize(rs.getString(1)) + " " + rs.getString(2), objectId));
        return feats.isEmpty() ? "" : " Its making shows " + joinAnd(feats) + ".";
    }

    /**
     * WHAT THIS STONE IS (#916) — said in a person's words, never in numbers.
     *
     * <p>A stone with no row is simply an ordinary stone and gets no sentence at all, which is what keeps
     * every stone gathered before this existed reading exactly as it did.
     *
     * <p>The three things a player is deciding between: is it big enough to hollow, has it an edge to
     * knap, and is it worn smooth or freshly broken. The prose carries the fact — a hand feels a heft and
     * an edge, it does not read 2,840 grams off the side — and {@code NarrationPolicy} would reject the
     * numbers anyway.
     */
    private String stoneLine(Object objectId) {
        return orEmpty(jdbc.query(
            "SELECT mass_grams, shape, sharpness, smoothness FROM stone_properties WHERE object_id=?",
            (rs, i) -> {
                int grams = rs.getInt(1); String shape = rs.getString(2);
                int sharp = rs.getInt(3), smooth = rs.getInt(4);
                String size = grams >= 2600 ? "a good lump of stone, heavy enough to be worth hollowing"
                            : grams >= 1100 ? "a solid two-handed stone"
                            : grams >= 700  ? "an ordinary cobble, one hand's worth"
                                            : "a small stone, little more than a fist";
                String form = switch (shape) {
                    case "ROUNDED"   -> "rounded all over";
                    case "ELONGATED" -> "long for its width";
                    case "FLAT"      -> "flat on two faces";
                    case "BLOCKY"    -> "squared and blocky";
                    default          -> "an awkward, irregular shape";
                };
                String edge = sharp >= 70 ? "One side has come away in a clean edge, keen enough to cut with."
                            : sharp >= 35 ? "There is something of an edge down one side."
                            : sharp >= 12 ? "Its edges are dulled, but not gone."
                                          : "Nothing on it you could call an edge.";
                String face = smooth >= 70 ? "The surface is worn glass-smooth by water."
                            : smooth >= 35 ? "The surface is worn but not polished."
                                           : "It is rough and freshly broken, with grit still on it.";
                return " It is " + size + ", " + form + ". " + edge + " " + face;
            }, objectId)).stream().findFirst().orElse("");
    }

    // ---- place ---------------------------------------------------------------------------------------

    private String inspectPlace(String biome, int tier) {
        StringBuilder b = new StringBuilder("You take a slow look at the ground and what stands on it. ").append(biomeSurface(biome));
        if (tier >= 2) b.append(" ").append(biomeSigns(biome));
        return b.toString();
    }

    private String analyzePlace(String biome, int tier) {
        StringBuilder b = new StringBuilder("You read the country for what it offers. ").append(biomeOffers(biome));
        if (tier >= 2) b.append(" ").append(biomeSigns(biome));
        return b.toString();
    }

    private String investigatePlace(String biome, int tier) {
        StringBuilder b = new StringBuilder("You piece together what this ground has been through. ").append(biomeHistory(biome));
        if (tier >= 2) b.append(" ").append(biomeOffers(biome));
        return b.toString();
    }

    // ---- fact fragments ------------------------------------------------------------------------------

    private static String condition(String c) {
        return switch (c == null ? "" : c) {
            case "SOUND" -> "It is whole and sound.";
            case "WORN" -> "It shows honest wear, but holds.";
            case "DAMAGED" -> "It is damaged — a crack, a looseness, something given way.";
            default -> "It is what it is.";
        };
    }
    private String heftLine(int grams) {
        return grams >= 1500 ? "It has real weight to it — a two-handed thing." : grams >= 400 ? "It sits with a solid, working heft." : "It is light in the hand.";
    }
    /**
     * THE GRADE, SAID OF WHAT THE THING IS (#1164). Raw meat out of a snare was told "The workmanship is sound and
     * honest": nobody worked it. Food is graded as food -- a good piece or a poor one of its kind, which is what the
     * grade does to it when it is eaten (FINE nourishes more, POOR and DEFECTIVE less) -- and workmanship stays the
     * word for things that were made.
     */
    private static String gradeLine(Map<String, Object> it) {
        return "FOOD".equals(String.valueOf(it.get("category")))
            ? foodGradeLine((String) it.get("quality_grade"))
            : gradeLine((String) it.get("quality_grade"));
    }

    static String foodGradeLine(String grade) {
        return switch (grade == null ? "" : grade) {
            case "FINE" -> "It is as good a piece of its kind as you will find, and will do you more good for it.";
            case "SOUND" -> "It is an ordinary piece of its kind, neither poor nor choice.";
            case "POOR" -> "It is a poor piece of its kind, and will do you less good than a better one.";
            case "DEFECTIVE" -> "It is a sorry piece of its kind, and will do you a good deal less good.";
            default -> "You cannot tell much about how good a piece of its kind it is.";
        };
    }

    private static String gradeLine(String grade) {
        return switch (grade == null ? "" : grade) {
            case "FINE" -> "The workmanship is fine — clean lines, no wasted effort.";
            case "SOUND" -> "The workmanship is sound and honest.";
            case "POOR" -> "The workmanship is poor; it will do, but only just.";
            case "DEFECTIVE" -> "There is a real flaw in the making of it.";
            default -> "You cannot read much into how it was made.";
        };
    }
    private static String natureOf(String cat) {
        return switch (cat == null ? "" : cat) {
            case "FOOD" -> "It is food — something the body can take.";
            case "MATERIAL" -> "It is raw stock, meant to be worked into something else.";
            case "TOOL" -> "It is a tool, shaped for a task.";
            case "EQUIPMENT" -> "It is gear, made to be worn or carried into use.";
            case "CONTAINER" -> "It is made to hold other things.";
            default -> "It is a made or found thing, plain enough.";
        };
    }
    private static String useOf(String cat) {
        return switch (cat == null ? "" : cat) {
            case "FOOD" -> "Eaten, it answers hunger; left too long, it turns.";
            case "MATERIAL" -> "Its worth is in what it can become, not what it is.";
            case "TOOL" -> "In the right hands it does the work of many bare ones.";
            case "EQUIPMENT" -> "Worn well, it changes what the body can bear or do.";
            default -> "Its use is whatever a working hand can make of it.";
        };
    }
    /**
     * HOW THIS THING CAME TO BE — all of it, not three kinds of it (#1013).
     *
     * <p>The game writes twenty-one origins and this switch knew three, so an assembled basket, a cooked
     * dish, a fish out of a weir, an egg lifted from a nest, milk off a kept goat and a hide off a carcass
     * were every one of them told <i>"its beginning is not written plainly on it"</i> — about objects whose
     * beginning was written down exactly, in the row this very method reads.
     *
     * <p>That default is kept, and it is now what it always claimed to be: the answer for a thing whose
     * record really says nothing.
     */
    static String originLine(String transition) {
        return switch (transition == null ? "" : transition) {
            // Made by the Chronicle's own hands. makerLine then says whose hands those were.
            case "CRAFTED" -> "It was crafted by hand; the shaping is deliberate.";
            case "PROCESSED" -> "It was worked from something rawer than itself.";
            case "ASSEMBLED" -> "It was put together out of parts, and the joins show where.";
            case "COOKED_AT_FIRE" -> "It has been through the heat of a fire, and changed by it.";
            // Taken from the world. Nobody made these, and nothing is attributed for them.
            case "GATHERED", "FORAGED_FROM_GROUND" -> "It came from the land — gathered, not made.";
            case "COLLECTED" -> "It was picked up as it was found, and nothing has been done to it since.";
            case "COPPICED" -> "It was cut from living growth, and the cut is clean and deliberate.";
            case "HARVESTED_CROP" -> "It was taken off a crop at its season.";
            case "CAUGHT_FROM_WATER" -> "It came out of the water.";
            case "HARVESTED_FROM_CARCASS" -> "It was taken off a carcass, and it shows the knife.";
            case "RECOVERED_FROM_TRAP", "TAKEN_FROM_TRAP", "TAKEN_FROM_SNARE", "TAKEN_FROM_WEIR" ->
                "It came out of a set left waiting for it.";
            case "TAKEN_FROM_A_NEST" -> "It was lifted out of a nest.";
            case "TAKEN_FROM_TAMED_ANIMAL" -> "It came off a beast that is kept, and kept well enough to give it.";
            case "SALVAGED" -> "It was stripped out of something else that had stopped being any use.";
            // Made or held by other people entirely (#109), and the Chronicle knows it: they were handed it.
            case "MADE_BY_COMMUNITY", "MADE_BY_THEIR_OWN_HANDS" ->
                "It was made by hands that were not yours, and made by someone who knew the work.";
            case "SHARED_LABOUR" -> "It came of work shared with others, and the share of it is yours.";
            case "GATHERED_BY_COMMUNITY" -> "It was gathered by other hands than yours.";
            case "PUT_BY_COMMUNITY" -> "It came out of somebody else's store, put by against a hard season.";
            default -> "Its beginning is not written plainly on it.";
        };
    }

    /**
     * WHOSE HANDS MADE IT (#1013) — and nothing claimed beyond what the records say.
     *
     * <p>Four answers, because there are four truths and the old prose could tell none of them apart. The
     * one the ticket insists on is the third: <i>"an unknown maker should be described as unknown ... never
     * asserted to be someone else's work."</i> The fourth is the one that is easiest to get wrong — a stone
     * off a hillside has no maker at all, and a sentence about its maker would be an invention.
     *
     * <p>No Chronicle is NAMED. Accurate provenance in the database is not knowledge in the character's
     * head; a predecessor is "someone who was here before you" and never "Chronicle 55".
     */
    private String makerLine(Map<String, Object> it, UUID chronicle) {
        String origin = (String) it.get("origin");
        UUID maker = (UUID) it.get("made_by");
        if (com.devosphere.draugr.chronicle.WhoseWork.anotherPeopleShapedIt(origin))
            return " It is not your work, and you know whose it is: you were handed it.";
        return switch (com.devosphere.draugr.chronicle.WhoseWork.of(origin, maker, chronicle)) {
            case MINE -> " This is your own work. Your hands shaped it, and you remember doing it.";
            case ANOTHERS -> " This is not your work. Someone was here before you, and this came out of "
                           + "their hands.";
            case UNKNOWN -> " Somebody shaped this, and there is nothing about it to say who.";
            case NOBODYS -> "";
        };
    }
    private static String biomeSurface(String biome) {
        return switch (biome == null ? "" : biome) {
            case "TEMPERATE_FOREST" -> "Leaf litter, deadfall, and close trunks — the floor holds more than it first shows.";
            case "MOUNTAIN" -> "Bare rock and scree, with little soil and less cover.";
            case "HIGHLAND" -> "Thin turf over hard ground, sloping and open.";
            case "GRASSLAND" -> "Grass to the horizon, and the ground firm beneath it.";
            case "WETLAND" -> "Soft, wet ground that gives underfoot, water standing in the low places.";
            default -> "Plain ground, unremarkable at a glance.";
        };
    }
    private static String biomeSigns(String biome) {
        return switch (biome == null ? "" : biome) {
            case "TEMPERATE_FOREST" -> "Where the light breaks through, there is growth worth knowing.";
            case "MOUNTAIN" -> "The stone itself is the resource here, if you can work it.";
            case "WETLAND" -> "Reeds, clay, and standing water each have their uses to a patient hand.";
            case "GRASSLAND" -> "Fibrous growth and open sight-lines — good for some things, exposed for others.";
            case "HIGHLAND" -> "Hardy growth clings where it can, and the wind decides much.";
            default -> "There is little here that declares itself.";
        };
    }
    private static String biomeOffers(String biome) {
        return switch (biome == null ? "" : biome) {
            case "TEMPERATE_FOREST" -> "Wood, fibre, forage, and cover — a forest keeps a person alive if they read it.";
            case "MOUNTAIN" -> "Stone and mineral for those with the tools and the patience to take them.";
            case "WETLAND" -> "Water, clay, reeds, and low forage — rich, if you can bear the wet.";
            case "GRASSLAND" -> "Fibre and open ground; less to build with, more to see coming.";
            case "HIGHLAND" -> "Sparse forage and hard stone, and a long view in every direction.";
            default -> "What it offers is not obvious, and may be little.";
        };
    }
    private static String biomeHistory(String biome) {
        return switch (biome == null ? "" : biome) {
            case "TEMPERATE_FOREST" -> "The stand is old — deadfall on deadfall, ground built up over long seasons.";
            case "MOUNTAIN" -> "This rock was shaped by weather over spans no life measures.";
            case "WETLAND" -> "Water has stood and moved here a long time; the ground remembers it.";
            case "GRASSLAND" -> "Fire and grazing keep this open — it was not always so, and will not always be.";
            case "HIGHLAND" -> "Wind and cold have worn this high ground down to what endures.";
            default -> "The ground gives up little of where it has been.";
        };
    }
    private static int number(Object o) { return o instanceof Number n ? n.intValue() : 0; }

    /**
     * What a thing is as a weapon, in words rather than numbers, or "" for anything that is not one (#968).
     *
     * <p>Reach is said as a comparison a person can act on -- a spear keeps an animal off you and a knife
     * means it is already on you -- and the guard likewise. Neither figure is printed: the facts are
     * mechanical and the telling is not.
     */
    /**
     * What a thing is as a meal, in words rather than numbers, or "" for anything that is not food (#962, #1164).
     *
     * <p>Said as the two decisions a person actually makes about food: how much of me will it fill, and how far
     * will it carry me. Bulk is read from the unit's own volume. How far it carries is the physiology's own sum
     * ({@link com.devosphere.draugr.chronicle.ChroniclePhysiologyService#daysOfLivingIn}), not a copy of it: this
     * read a hard-coded 2,244 kcal day long after basal upkeep was recalibrated to 1,716 (#1164), and called a
     * third of a day "most of a day's strength". It is said for the body doing the looking -- what its gut takes
     * up and what its fever costs -- and said to be at rest, because cold and work are spent on top of it. No
     * figure is printed.
     */
    private String foodLine(String itemKey, UUID chronicle) {
        if (itemKey == null) return "";
        double[] f = jdbc.query(
            "SELECT d.unit_volume_ml, d.unit_mass_grams * fn.kcal_per_100g / 100.0, " +
            "       d.unit_mass_grams * fn.water_percent / 100.0, fn.digestion_ml_per_hour, fn.settles_the_nerves, " +
            "       (SELECT count(*) FROM fire_cooking fc WHERE fc.raw_item_key = d.item_key) " +
            "  FROM item_definition d JOIN food_nourishment fn ON fn.item_key = d.item_key " +
            " WHERE d.item_key = ?",
            rs -> rs.next() ? new double[]{ rs.getDouble(1), rs.getDouble(2), rs.getDouble(3),
                                            rs.getDouble(4), rs.getDouble(5), rs.getDouble(6) } : null,
            itemKey);
        if (f == null) return "";
        int[] body = chronicle == null ? null : jdbc.query(
            "SELECT nutrition, illness_severity, core_temperature_c FROM chronicle_physiology WHERE chronicle_id = ?",
            rs -> rs.next() ? new int[]{ rs.getInt(1), rs.getInt(2), (int) Math.round(rs.getDouble(3) * 10) } : null,
            chronicle);
        int nutrition = body == null ? 100 : body[0], illness = body == null ? 0 : body[1];
        boolean chilled = body != null && body[2] > 0 && body[2] < 360;
        double days = com.devosphere.draugr.chronicle.ChroniclePhysiologyService.daysOfLivingIn(f[1], nutrition, illness);
        double shareOfStomach = f[0] / (double) com.devosphere.draugr.chronicle.ChroniclePhysiologyService.STOMACH_CAPACITY_ML;
        StringBuilder s = new StringBuilder();
        s.append(shareOfStomach >= 0.55 ? " It is a stomachful on its own."
               : shareOfStomach >= 0.22 ? " It would make a fair helping."
               : shareOfStomach >= 0.06 ? " It is a mouthful or two, no more."
                                        : " It is barely a bite.");
        s.append(" ").append(howFarItCarries(days));
        s.append(qualified(days, illness, nutrition, chilled));
        // The thing that catches a forager out: bulk without substance. Say so plainly -- but not of a
        // DRINK, which never claimed to be a meal. Said of a hot infusion it read as a rebuke for
        // brewing one, and the infusion is worth having for its warmth and its water.
        boolean mostlyWater = f[0] > 0 && f[2] / f[0] >= 0.85;
        if (shareOfStomach >= 0.22 && days < 0.12 && !mostlyWater)
            s.append(" It would fill the stomach and leave the body no better for it.");
        if (f[2] >= 250) s.append(" There is enough water in it to take the edge off thirst.");
        if (f[3] <= 70) s.append(" It is heavy going, and would sit in you a long while.");
        else if (f[3] >= 250) s.append(" It would pass through you almost at once.");
        if (f[4] >= 3) s.append(" Taken slowly, it would settle the mind as much as the stomach.");
        // RAW IS SAID (#1164). The catalogue knows which foods a fire turns into something better (fire_cooking);
        // the look-over never said so. Fresh is not said to be safe: the look cannot see that.
        if (f[5] > 0) s.append(" It is raw. It wants a fire before it is good eating, and raw it will not keep long; "
            + "that it looks fresh does not tell you it is safe.");
        return s.toString();
    }

    /**
     * HOW FAR A MEAL CARRIES, IN BANDS THAT MEAN WHAT THEY SAY (#1164). Pure. A share of a day at rest:
     * "most of a day" is past six tenths of one, not a third.
     */
    static String howFarItCarries(double daysOfLiving) {
        return daysOfLiving >= 0.9  ? "There is a full day of living in it, at rest."
             : daysOfLiving >= 0.6  ? "There is most of a day of living in it, at rest."
             : daysOfLiving >= 0.35 ? "There is a good part of a day of living in it, at rest, but not most of one."
             : daysOfLiving >= 0.12 ? "It carries you a few hours."
             : daysOfLiving >= 0.02 ? "There is little in it to live on."
                                    : "There is next to nothing in it to live on.";
    }

    /**
     * WHAT THE BODY DOING THE LOOKING CHANGES (#1164). Pure. The band is already said for this body; this says
     * why it is less than a well body would get, so a sick player is not told a baseline as if it were theirs.
     */
    static String qualified(double days, int illness, int nutrition, boolean chilled) {
        if (days < 0.02) return "";
        StringBuilder q = new StringBuilder();
        if (com.devosphere.draugr.chronicle.ChroniclePhysiologyService.daysOfLivingIn(1000, nutrition, illness)
                < 0.9 * com.devosphere.draugr.chronicle.ChroniclePhysiologyService.daysOfLivingIn(1000, 100, 0)) {
            boolean fever = illness > 35, wasted = nutrition < 70;
            q.append(fever && wasted ? " With the fever on you and your body poorly fed, it goes less far than it would in a well one."
                   : fever ? " With the fever on you, it goes less far than it would in a well body."
                   : " Your body is poorly fed and takes less from what it eats, so it goes less far than it would.");
        }
        if (chilled) q.append(" The cold will take its share of it before you do.");
        return q.toString();
    }

    private String weaponLine(String itemKey) {
        if (itemKey == null) return "";
        java.util.Map<String, Object> w = jdbc.query(
            "SELECT reach_cm, parry, hands_required, fights_per_wear_step, combat_role " +
            "  FROM weapon_profile WHERE item_key = ?",
            rs -> rs.next() ? java.util.Map.of("reach", rs.getObject(1) == null ? -1 : rs.getInt(1),
                                               "parry", rs.getObject(2) == null ? -1 : rs.getInt(2),
                                               "hands", rs.getInt(3),
                                               "span",  rs.getObject(4) == null ? -1 : rs.getInt(4),
                                               "role",  rs.getString(5)) : null,
            itemKey);
        if (w == null) return "";

        StringBuilder s = new StringBuilder();
        int hands = ((Number) w.get("hands")).intValue();
        int reach = ((Number) w.get("reach")).intValue();
        int parry = ((Number) w.get("parry")).intValue();
        int span  = ((Number) w.get("span")).intValue();

        s.append(hands == 2 ? " It wants both hands." : " It can be used in one hand, leaving the other free.");
        if (reach < 0) return s.toString();            // a ranged weapon: the rest are facts about close work

        s.append(reach >= 150 ? " Its length would keep an animal off you before it closed."
               : reach >= 70  ? " It has enough length to strike with before a thing is on top of you."
               : reach >= 35  ? " You would have to be close to use it."
                              : " You would have to be close enough to touch.");
        s.append(parry >= 7 ? " It is balanced well enough to turn a blow aside as well as land one."
               : parry >= 4 ? " It would answer a blow, after a fashion."
                            : " It is no guard at all; it only strikes.");
        // "Nothing on it to blunt" is true of a club and false of a steel sword, and the steel sword reaches
        // this band too (22 fights a step). Said of the USE rather than the thing, it is true of both.
        s.append(span >= 18 ? " It would take a great deal of hard use before it wanted any attention."
               : span >= 12 ? " An edge like that will stand a great deal of use."
               : span >= 6  ? " The edge will want seeing to before long, used hard."
                            : " The edge is keen and will not stay that way for many fights.");
        return s.toString();
    }
}
