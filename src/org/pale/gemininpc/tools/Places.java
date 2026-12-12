package org.pale.gemininpc.tools;

import java.util.*;

/// The places (JCFUtils regions) an NPC can tell players about, and the text the `list_places` and
/// `directions_to_place` tools give the model. Kept apart from Bukkit so it can be tested; `RegionTools`
/// reads the regions.
public class Places {
    /// At most this many places are listed, nearest first.
    static final int MAX_LISTED = 40;

    /// One box of a place, in block coordinates.
    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        boolean contains(double x, double y, double z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        /// The point in the box nearest to (x, y, z).
        double[] nearest(double x, double y, double z) {
            return new double[]{clamp(x, minX, maxX), clamp(y, minY, maxY), clamp(z, minZ, maxZ)};
        }
    }

    /// A place: a named region, made of one or more boxes (a JCFUtils region and those linked to it).
    public record Place(String name, String desc, List<Box> boxes) {}

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /// The point of a place nearest to (x, y, z), over all its boxes.
    static double[] nearest(Place p, double x, double y, double z) {
        double[] best = null;
        double bestD = Double.MAX_VALUE;
        for(Box b: p.boxes()){
            double[] n = b.nearest(x, y, z);
            double d = sq(n[0] - x) + sq(n[1] - y) + sq(n[2] - z);
            if(d < bestD){
                bestD = d;
                best = n;
            }
        }
        return best;
    }

    /// The middle of a place: the middle of the box around all its boxes.
    static double[] middle(Place p) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for(Box b: p.boxes()){
            minX = Math.min(minX, b.minX()); minY = Math.min(minY, b.minY()); minZ = Math.min(minZ, b.minZ());
            maxX = Math.max(maxX, b.maxX()); maxY = Math.max(maxY, b.maxY()); maxZ = Math.max(maxZ, b.maxZ());
        }
        return new double[]{(minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2};
    }

    static boolean contains(Place p, double x, double y, double z) {
        return p.boxes().stream().anyMatch(b -> b.contains(x, y, z));
    }

    private static double sq(double v) {
        return v * v;
    }

    private static double distance(Place p, double x, double y, double z) {
        double[] n = nearest(p, x, y, z);
        return Math.sqrt(sq(n[0] - x) + sq(n[1] - y) + sq(n[2] - z));
    }

    /// The text for `list_places`: the places, nearest first, each with its rough direction from (x, y, z).
    public static String list(List<Place> places, double x, double y, double z) {
        if(places.isEmpty())
            return "You don't know of any named places.";
        List<Place> sorted = new ArrayList<>(places);
        sorted.sort(Comparator.comparingDouble(p -> distance(p, x, y, z)));
        StringBuilder sb = new StringBuilder("Places you know, nearest first:\n");
        for(Place p: sorted.subList(0, Math.min(sorted.size(), MAX_LISTED))){
            sb.append(p.name()).append(": ");
            if(contains(p, x, y, z))
                sb.append("you are in it");
            else {
                double[] n = nearest(p, x, y, z);
                sb.append(Directions.describe(n[0] - x, n[1] - y, n[2] - z));
            }
            sb.append('\n');
        }
        if(sorted.size() > MAX_LISTED)
            sb.append("(and ").append(sorted.size() - MAX_LISTED).append(" more further away)\n");
        return sb.toString().trim();
    }

    /// The text for `directions_to_place`: the place's description, and where it is from (x, y, z).
    public static String directions(List<Place> places, String query, double x, double y, double z) {
        List<Place> found = find(places, query);
        if(found.isEmpty())
            return "There's no place called \"" + query + "\" that you know of. Use list_places to see the places you know.";
        if(found.size() > 1)
            return "\"" + query + "\" could be any of: " + String.join(", ", found.stream().map(Place::name).toList())
                    + ". Ask again with one of those names.";
        Place p = found.getFirst();
        StringBuilder sb = new StringBuilder(p.name());
        if(p.desc()!=null && !p.desc().isBlank())
            sb.append(": ").append(p.desc().trim());
        else    // otherwise the model tends to make up what the place is like
            sb.append("\nYou know nothing more about it than its name and where it is.");
        sb.append('\n');
        if(contains(p, x, y, z))
            return sb.append("You are in it now.").toString();
        double[] n = nearest(p, x, y, z);
        sb.append("Its nearest edge is ").append(Directions.describe(n[0] - x, n[1] - y, n[2] - z)).append(".\n");
        double[] m = middle(p);
        sb.append("Its middle is ").append(Directions.describe(m[0] - x, m[1] - y, m[2] - z)).append('.');
        return sb.toString();
    }

    /// The places a name means: those with that name (ignoring case, and a leading "the"), or failing that,
    /// those whose names contain it.
    static List<Place> find(List<Place> places, String query) {
        String q = normalise(query);
        List<Place> exact = places.stream().filter(p -> normalise(p.name()).equals(q)).toList();
        if(!exact.isEmpty() || q.isEmpty())
            return exact;
        return places.stream().filter(p -> normalise(p.name()).contains(q)).toList();
    }

    private static String normalise(String s) {
        String n = s.trim().toLowerCase(Locale.ROOT);
        return n.startsWith("the ") ? n.substring(4).trim() : n;
    }
}
