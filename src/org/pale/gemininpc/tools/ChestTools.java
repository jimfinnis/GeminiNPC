package org.pale.gemininpc.tools;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.block.Sign;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Entity;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.pale.gemininpc.GeminiNPCTrait;
import org.pale.gemininpc.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/// The `chests` tool group: lets an NPC such as a quartermaster look in the containers around it.
public class ChestTools implements ITool {
    private final GeminiNPCTrait trait;

    ChestTools(GeminiNPCTrait trait) {
        this.trait = trait;
    }

    public String getInstructions(){
        return """
                When anyone asks what's in the stores, or whether you have something, look in the
                chests around you before answering; never guess. Mention only what's actually there.
                Look once, then answer: there's no need to look again for the same thing. Only look when
                someone asks about the stores: never when greeting someone, making small talk, or answering
                anything else.
                """;
    }

    @Tool(name = "nearby_chests", value = "Lists the chests, barrels and other containers near you, what the "
            + "signs on them say, and the few things each has most of. Use it whenever you are asked what is "
            + "stored nearby, rather than guessing. For everything in a container, or to find where something "
            + "is kept, use search_chests.")
    public String nearbyChests() {
        return NPCTools.onMainThread("nearby_chests", () -> {
            List<ChestSummary.Container> found = look();
            if(found==null)
                return CANT_LOOK;
            Plugin.log("NPC " + trait.getNPC().getName() + " used nearby_chests: " + found.size() + " containers");
            return ChestSummary.summarise(found);
        });
    }

    @Tool(name = "search_chests", value = "Searches the containers near you. Give a sign's label (e.g. "
            + "\"Valuables\") or a kind of container (e.g. \"barrel\") to get everything in those containers, "
            + "or a kind of item (e.g. \"iron ingot\", \"door\") to find which containers hold it and how many. "
            + "Use it whenever you are asked where something is kept, or exactly what a container holds.")
    public String searchChests(@P("a sign's label, a kind of container, or a kind of item") String what) {
        return NPCTools.onMainThread("search_chests(" + what + ")", () -> {
            List<ChestSummary.Container> found = look();
            if(found==null)
                return CANT_LOOK;
            Plugin.log("NPC " + trait.getNPC().getName() + " used search_chests: " + what);
            return ChestSummary.search(found, what);
        });
    }

    private static final String CANT_LOOK = "You can't look around right now.";

    /// Find the containers within range of the NPC, or null if it isn't spawned. Must run on the main thread.
    private List<ChestSummary.Container> look() {
        Entity e = trait.getNPC().getEntity();
        if(e==null || !trait.getNPC().isSpawned())
            return null;
        Location loc = e.getLocation();
        World w = loc.getWorld();
        int r = Plugin.getInstance().chestRadius;
        double rSquared = (double) r * r;

        List<ChestSummary.Container> found = new ArrayList<>();
        for(int cx = (loc.getBlockX() - r) >> 4; cx <= (loc.getBlockX() + r) >> 4; cx++){
            for(int cz = (loc.getBlockZ() - r) >> 4; cz <= (loc.getBlockZ() + r) >> 4; cz++){
                if(!w.isChunkLoaded(cx, cz))
                    continue;   // don't load chunks just to look; anything in range is loaded anyway
                for(BlockState bs: w.getChunkAt(cx, cz).getTileEntities()){
                    if(!(bs instanceof Container c))
                        continue;
                    Location at = bs.getLocation().add(0.5, 0.5, 0.5);
                    double d2 = at.distanceSquared(loc);
                    if(d2 > rSquared)
                        continue;
                    found.add(describe(c, at, loc, Math.sqrt(d2)));
                }
            }
        }
        return found;
    }

    private ChestSummary.Container describe(Container c, Location at, Location npc, double distance) {
        Inventory inv = c.getInventory();
        // both halves of a double chest give the same inventory, so key it by the double chest's location
        Object key;
        String type;
        if(inv.getHolder() instanceof DoubleChest dc){
            key = dc.getLocation();
            type = "double chest";
        } else {
            key = at;
            type = ChestSummary.materialName(c.getType().name());
        }
        List<ChestSummary.Item> items = new ArrayList<>();
        for(ItemStack s: inv.getContents()){
            if(s==null || s.getType().isAir())
                continue;
            var meta = s.getItemMeta();
            String material = ChestSummary.materialName(s.getType().name());
            String display = meta!=null && meta.hasDisplayName() ? ChatColor.stripColor(meta.getDisplayName()) : null;
            items.add(new ChestSummary.Item(ChestSummary.itemName(display, material), s.getAmount()));
        }
        return new ChestSummary.Container(key, type, where(at, npc, distance), distance, labels(c.getBlock()), items);
    }

    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    /// The text of the signs labelling a container: one directly above it, one above it and one block out from
    /// its front (for containers that face a way, such as chests and barrels), and wall signs fixed to it.
    private static List<String> labels(Block b) {
        List<String> labels = new ArrayList<>();
        addSign(b.getRelative(BlockFace.UP), labels);
        if(b.getBlockData() instanceof Directional d && List.of(SIDES).contains(d.getFacing()))
            addSign(b.getRelative(BlockFace.UP).getRelative(d.getFacing()), labels);
        for(BlockFace f: SIDES){
            // a wall sign faces away from the block it's fixed to
            Block n = b.getRelative(f);
            if(isLoaded(n) && n.getBlockData() instanceof WallSign ws && ws.getFacing()==f)
                addSign(n, labels);
        }
        return labels;
    }

    /// Add a sign's text to the labels if the block is a sign with something written on it. Both sides are
    /// read, and the lines of each are joined with spaces.
    private static void addSign(Block b, List<String> labels) {
        if(!isLoaded(b) || !(b.getState() instanceof Sign s))
            return;
        for(Side side: Side.values()){
            String text = String.join(" ", Arrays.stream(s.getSide(side).getLines())
                    .map(l -> ChatColor.stripColor(l).trim()).filter(l -> !l.isEmpty()).toList());
            if(!text.isEmpty() && !labels.contains(text))
                labels.add(text);
        }
    }

    /// Whether a block's chunk is loaded, so a container at the edge of the loaded area doesn't load the next
    /// chunk just to look for a sign.
    private static boolean isLoaded(Block b) {
        return b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4);
    }

    /// Where a container is, for the model: at a waypoint the NPC knows if one is close, else a direction
    /// and distance from the NPC.
    private String where(Location at, Location npc, double distance) {
        var wp = trait.waypoints.getNearWaypoint(at, 16);   // within 4 blocks
        if(wp!=null)
            return "at " + wp.name();
        if(distance < 2)
            return "right beside you";
        double dy = at.getY() - npc.getY();
        String height = dy > 2 ? ", above you" : dy < -2 ? ", below you" : "";
        return Math.round(distance) + " blocks " + Directions.compass(at.getX() - npc.getX(),
                at.getZ() - npc.getZ()) + height;
    }
}
