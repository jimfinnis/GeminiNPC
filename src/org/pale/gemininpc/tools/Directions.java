package org.pale.gemininpc.tools;

/// Directions as a person would give them, for tools that tell the model where things are. Uses Minecraft's
/// coordinates, where north is -z and east is +x.
public class Directions {
    private static final String[] COMPASS =
            {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};

    /// The compass direction of a horizontal offset.
    public static String compass(double dx, double dz) {
        // the angle from south (+z), turning towards west (-x), as Minecraft measures yaw
        double angle = Math.toDegrees(Math.atan2(-dx, dz));
        int i = (int) Math.round(((angle % 360) + 360) % 360 / 45.0) % 8;
        return COMPASS[i];
    }

    /// An offset as e.g. "40 blocks north-east, 12 blocks below you". The height is left out if it's small.
    public static String describe(double dx, double dy, double dz) {
        long d = Math.round(Math.hypot(dx, dz));
        long h = Math.round(Math.abs(dy));
        String upDown = h + " blocks " + (dy > 0 ? "above" : "below") + " you";
        if(d < 2)
            return h > 2 ? upDown.replace(" blocks ", " blocks directly ") : "right here";
        return d + " blocks " + compass(dx, dz) + (h > 2 ? ", " + upDown : "");
    }
}
