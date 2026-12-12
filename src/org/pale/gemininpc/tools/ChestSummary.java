package org.pale.gemininpc.tools;

import java.util.*;

/// Turns what `ChestTools` finds in the containers near an NPC into the text the LLM gets back from the
/// `nearby_chests` tool. Kept apart from Bukkit so it can be tested.
public class ChestSummary {
    /// At most this many containers are described, nearest first.
    static final int MAX_CONTAINERS = 20;

    /// A stack of items in a container.
    /// @param name what it's called: its display name if it has one, else its material, e.g. "iron ingot"
    public record Item(String name, int amount) {}

    /// A container near the NPC.
    /// @param key identifies the container's inventory; the two halves of a double chest have the same key,
    ///            so it's only described once
    /// @param type what it is, e.g. "chest", "double chest" or "barrel"
    /// @param where where it is, e.g. "at the storeroom" or "5 blocks north-east"
    /// @param distance how far it is from the NPC, for sorting
    /// @param labels the text of the signs labelling it, if any
    public record Container(Object key, String type, String where, double distance, List<String> labels,
                            List<Item> items) {}

    /// The text for the LLM: one line per container, nearest first, with its labels and the total of each
    /// kind of item, most first.
    public static String summarise(List<Container> found) {
        // one per inventory: for a double chest, the nearer half's position, with both halves' labels
        Map<Object, Container> unique = new LinkedHashMap<>();
        for(Container c: found)
            unique.merge(c.key(), c, ChestSummary::mergeHalves);
        List<Container> sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparingDouble(Container::distance));
        if(sorted.isEmpty())
            return "There are no chests, barrels or other containers near you.";

        StringBuilder sb = new StringBuilder();
        for(Container c: sorted.subList(0, Math.min(sorted.size(), MAX_CONTAINERS))){
            sb.append(c.type()).append(' ').append(c.where());
            if(!c.labels().isEmpty())
                sb.append(", labelled ").append(String.join(" and ",
                        c.labels().stream().map(l -> "\"" + l + "\"").toList()));
            sb.append(": ").append(contents(c.items())).append('\n');
        }
        if(sorted.size() > MAX_CONTAINERS)
            sb.append("(and ").append(sorted.size() - MAX_CONTAINERS).append(" more further away)\n");
        return sb.toString().trim();
    }

    /// Combine the two halves of a double chest: the nearer half's position, and the labels of both.
    private static Container mergeHalves(Container a, Container b) {
        Container near = a.distance() <= b.distance() ? a : b;
        Container far = near==a ? b : a;
        Set<String> labels = new LinkedHashSet<>(near.labels());
        labels.addAll(far.labels());
        return new Container(near.key(), near.type(), near.where(), near.distance(), List.copyOf(labels), near.items());
    }

    /// The items in a container as e.g. "64 bread, 12 iron ingot", with stacks of the same kind added up.
    static String contents(List<Item> items) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        for(Item i: items)
            totals.merge(i.name(), i.amount(), Integer::sum);
        if(totals.isEmpty())
            return "empty";
        return String.join(", ", totals.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(e -> e.getValue() + " " + e.getKey()).toList());
    }

    /// A material's name as a person would say it, e.g. IRON_INGOT -> "iron ingot".
    public static String materialName(String material) {
        return material.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static final String[] DIRECTIONS =
            {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};

    /// The compass direction of an offset in Minecraft's coordinates, where north is -z and east is +x.
    public static String direction(double dx, double dz) {
        // the angle from south (+z), turning towards west (-x), as Minecraft measures yaw
        double angle = Math.toDegrees(Math.atan2(-dx, dz));
        int i = (int) Math.round(((angle % 360) + 360) % 360 / 45.0) % 8;
        return DIRECTIONS[i];
    }
}
