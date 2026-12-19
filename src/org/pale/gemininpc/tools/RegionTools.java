package org.pale.gemininpc.tools;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.util.BoundingBox;
import org.pale.gemininpc.GeminiNPCTrait;
import org.pale.gemininpc.Plugin;
import org.pale.jcfutils.region.Region;
import org.pale.jcfutils.region.RegionManager;

import java.util.*;

/// The `regions` tool group: lets an NPC tell players about the named places (JCFUtils regions) in its world,
/// and give directions to them from where it stands.
public class RegionTools implements ITool {
    private final GeminiNPCTrait trait;

    RegionTools(GeminiNPCTrait trait) {
        this.trait = trait;
    }

    public String getInstructions(){
        return """
                When asked where somewhere is or how to get there, look it up before answering, and give
                directions from where you're both standing: which way to go, roughly how far, and whether
                it's up or down. Never invent places or directions. If you don't know the place, say so,
                and offer some you do know. Only look places up when someone asks about a place or the way
                somewhere: never when greeting someone, making small talk, or answering anything else.
                """;
    }

    @Tool(name = "list_places", value = "Lists the named places you know, nearest first, with roughly which way "
            + "each is from you. Use it when asked what places there are, or to find the name of a place to "
            + "give directions to. Only use it when someone has asked about places; never for a greeting or "
            + "small talk.")
    public String listPlaces() {
        return NPCTools.onMainThread("list_places", () -> {
            Location loc = trait.getNPC().getStoredLocation();
            List<Places.Place> places = places(loc);
            Plugin.log("NPC " + trait.getNPC().getName() + " used list_places: " + places.size() + " places");
            return Places.list(places, loc.getX(), loc.getY(), loc.getZ());
        });
    }

    @Tool(name = "directions_to_place", value = "Describes a named place and tells you which way it is from you "
            + "and how far, so you can give directions to it. Use it whenever you're asked where a place is or "
            + "how to get there, rather than guessing. Only use it when someone has asked.")
    public String directionsToPlace(@P("the name of the place, as list_places gives it") String place) {
        return NPCTools.onMainThread("directions_to_place(" + place + ")", () -> {
            Location loc = trait.getNPC().getStoredLocation();
            Plugin.log("NPC " + trait.getNPC().getName() + " used directions_to_place: " + place);
            return Places.directions(places(loc), place, loc.getX(), loc.getY(), loc.getZ());
        });
    }

    /// The named places in a location's world. Each JCFUtils region linked to another is part of the place
    /// at the head of its links; regions with the same name are taken to be one place; unnamed ones are left
    /// out. Must run on the main thread.
    private static List<Places.Place> places(Location loc) {
        RegionManager rm = loc==null ? null : RegionManager.getManager(loc.getWorld());
        if(rm==null)
            return List.of();
        // the boxes of each head region, by name ignoring case
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, String> descs = new HashMap<>();
        Map<String, List<Places.Box>> boxes = new HashMap<>();
        for(Region r: rm.getAllRegions()){
            Region head = head(r);
            if(head.name==null || head.name.isBlank())
                continue;
            String name = ChatColor.stripColor(head.name).trim();
            String key = name.toLowerCase(Locale.ROOT);
            names.putIfAbsent(key, name);
            if(head.desc!=null && !head.desc.isBlank())
                descs.putIfAbsent(key, head.desc);
            BoundingBox b = box(r);
            if(b!=null)
                boxes.computeIfAbsent(key, k -> new ArrayList<>()).add(new Places.Box(
                        b.getMinX(), b.getMinY(), b.getMinZ(), b.getMaxX(), b.getMaxY(), b.getMaxZ()));
        }
        List<Places.Place> places = new ArrayList<>();
        for(var e: names.entrySet()){
            List<Places.Box> bs = boxes.get(e.getKey());
            if(bs!=null)
                places.add(new Places.Place(e.getValue(), descs.get(e.getKey()), bs));
        }
        return places;
    }

    /// The region at the head of a region's links: the one a linked region is part of.
    private static Region head(Region r) {
        Set<Region> seen = new HashSet<>();
        while(r.link!=null && seen.add(r))     // stop if the links go round in a circle
            r = r.link;
        return r;
    }

    /// A region's box. JCFUtils doesn't expose it directly, but serialising a region gives it.
    private static BoundingBox box(Region r) {
        return r.serialize().get("aabb") instanceof BoundingBox b ? b : null;
    }
}
