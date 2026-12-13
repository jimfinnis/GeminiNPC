package org.pale.gemininpc.tools;

import java.util.*;

/// Turns what `ChestTools` finds in the containers near an NPC into the text the LLM gets back from the
/// `nearby_chests` and `search_chests` tools. Kept apart from Bukkit so it can be tested.
///
/// Tool results are sent back to the model with the whole conversation, and stay in the conversation's
/// memory, so they're kept short: `nearby_chests` gives an overview (each container's labels and the few
/// items it has most of), and `search_chests` gives the detail of just the containers or items asked for.
public class ChestSummary {
    /// At most this many containers are described, nearest first.
    static final int MAX_CONTAINERS = 20;
    /// The overview names this many of a container's kinds of item, those it has most of.
    static final int OVERVIEW_ITEMS = 3;

    /// A stack of items in a container.
    /// @param name what it's called, e.g. "iron ingot", or "Silky (diamond axe)" if it has been given a name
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

    static final String NOTHING = "There are no chests, barrels or other containers near you.";

    /// The text for `nearby_chests`: one line per container, nearest first, with its labels and the few
    /// kinds of item it has most of.
    public static String summarise(List<Container> found) {
        List<Container> sorted = unique(found);
        if(sorted.isEmpty())
            return NOTHING;
        StringBuilder sb = new StringBuilder();
        boolean shortened = false;
        for(Container c: sorted.subList(0, Math.min(sorted.size(), MAX_CONTAINERS))){
            List<Map.Entry<String, Integer>> totals = totals(c.items());
            sb.append(heading(c)).append(": ").append(contents(totals, OVERVIEW_ITEMS)).append('\n');
            shortened |= totals.size() > OVERVIEW_ITEMS;
        }
        if(sorted.size() > MAX_CONTAINERS)
            sb.append("(and ").append(sorted.size() - MAX_CONTAINERS).append(" more further away)\n");
        if(shortened || sorted.size() > MAX_CONTAINERS)
            sb.append("To see everything in a container, or find where something is kept, use search_chests.");
        return sb.toString().trim();
    }

    /// The text for `search_chests`: the containers whose labels or type match the search, with everything
    /// in them, and the items in other containers that match it, nearest first. Every word of the search
    /// must appear, ignoring case and a plural "s", so "iron ingots" finds "iron ingot".
    public static String search(List<Container> found, String query) {
        List<String> words = words(query);
        if(words.isEmpty())
            return "Say what you're looking for: a sign's label, or a kind of item.";
        List<Container> sorted = unique(found);
        if(sorted.isEmpty())
            return NOTHING;
        // The best matches are those with the most of the search's words: all of them if anything has, else
        // as many as anything has, so "Silky pickaxe" still finds an axe called Silky (and the pickaxes).
        int best = 0;
        for(Container c: sorted){
            best = Math.max(best, wholeScore(c, words));
            for(Item i: c.items())
                best = Math.max(best, score(i.name(), words));
        }
        if(best==0)
            return "Nothing in the containers near you matches \"" + query.trim() + "\".";
        List<String> lines = new ArrayList<>();
        for(Container c: sorted){
            final int b = best;
            List<Map.Entry<String, Integer>> totals = totals(c.items());
            boolean whole = wholeScore(c, words)==best;
            if(!whole)
                totals = totals.stream().filter(e -> score(e.getKey(), words)==b).toList();
            if(whole || !totals.isEmpty())
                lines.add(heading(c) + ": " + contents(totals, Integer.MAX_VALUE));
        }
        StringBuilder sb = new StringBuilder();
        if(best < words.size())
            sb.append("Nothing matches all of \"").append(query.trim()).append("\"; these match part of it:\n");
        for(String l: lines.subList(0, Math.min(lines.size(), MAX_CONTAINERS)))
            sb.append(l).append('\n');
        if(lines.size() > MAX_CONTAINERS)
            sb.append("(and ").append(lines.size() - MAX_CONTAINERS).append(" more further away)\n");
        return sb.toString().trim();
    }

    /// One container per inventory, nearest first: for a double chest, the nearer half's position, with
    /// both halves' labels.
    private static List<Container> unique(List<Container> found) {
        Map<Object, Container> unique = new LinkedHashMap<>();
        for(Container c: found)
            unique.merge(c.key(), c, ChestSummary::mergeHalves);
        List<Container> sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparingDouble(Container::distance));
        return sorted;
    }

    /// Combine the two halves of a double chest: the nearer half's position, and the labels of both.
    private static Container mergeHalves(Container a, Container b) {
        Container near = a.distance() <= b.distance() ? a : b;
        Container far = near==a ? b : a;
        Set<String> labels = new LinkedHashSet<>(near.labels());
        labels.addAll(far.labels());
        return new Container(near.key(), near.type(), near.where(), near.distance(), List.copyOf(labels), near.items());
    }

    /// e.g. `barrel 2 blocks east, labelled "Food"`
    private static String heading(Container c) {
        String s = c.type() + " " + c.where();
        if(!c.labels().isEmpty())
            s += ", labelled " + String.join(" and ", c.labels().stream().map(l -> "\"" + l + "\"").toList());
        return s;
    }

    /// The total of each kind of item, most first.
    private static List<Map.Entry<String, Integer>> totals(List<Item> items) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        for(Item i: items)
            totals.merge(i.name(), i.amount(), Integer::sum);
        return totals.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).toList();
    }

    /// Item totals as e.g. "64 bread, 12 iron ingot", naming at most `max` kinds and saying how many more
    /// there are.
    private static String contents(List<Map.Entry<String, Integer>> totals, int max) {
        if(totals.isEmpty())
            return "empty";
        String s = String.join(", ", totals.stream().limit(max).map(e -> e.getValue() + " " + e.getKey()).toList());
        int more = totals.size() - max;
        if(more > 0)
            s += " and " + more + " other kind" + (more==1 ? "" : "s") + " of item";
        return s;
    }

    /// Little words left out of a search, so "my pickaxe" looks for "pickaxe".
    private static final Set<String> IGNORED = Set.of("a", "an", "the", "my", "your", "some", "of", "for", "and", "with", "in");

    /// The words of a search, lower case, without a plural "s" or little words such as "the" (unless
    /// they're all there is).
    private static List<String> words(String s) {
        List<String> words = new ArrayList<>();
        for(String w: s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")){
            if(w.length() > 3 && w.endsWith("s") && !w.endsWith("ss"))
                w = w.substring(0, w.length() - 1);
            if(!w.isEmpty())
                words.add(w);
        }
        List<String> meaningful = words.stream().filter(w -> !IGNORED.contains(w)).toList();
        return meaningful.isEmpty() ? words : meaningful;
    }

    /// How many of a search's words appear in some text.
    private static int score(String text, List<String> words) {
        String t = text.toLowerCase(Locale.ROOT);
        return (int) words.stream().filter(t::contains).count();
    }

    /// How well a container's type or labels match a search: the best of them.
    private static int wholeScore(Container c, List<String> words) {
        int s = score(c.type(), words);
        for(String l: c.labels())
            s = Math.max(s, score(l, words));
        return s;
    }

    /// An item's name: its material, or if it has been given a name, that and its material, e.g.
    /// "Silky (diamond axe)", so it can be found either way.
    public static String itemName(String displayName, String material) {
        if(displayName==null || displayName.isBlank() || displayName.trim().equalsIgnoreCase(material))
            return material;
        return displayName.trim() + " (" + material + ")";
    }

    /// A material's name as a person would say it, e.g. IRON_INGOT -> "iron ingot".
    public static String materialName(String material) {
        return material.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
