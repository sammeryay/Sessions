package me.sessions;

import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BrewingStartEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.FurnaceStartSmeltEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.regex.Pattern;

public final class Sessions extends JavaPlugin implements Listener {

    private static final List<String> TYPES = List.of("grinding", "building");
    private static final Pattern TIME = Pattern.compile("(\\d{1,5})([smhd])");

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        // Announces when a session runs out. End times are saved, so restarts are fine.
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (String type : TYPES) {
                if (getConfig().contains(type) && !active(type)) end(type);
            }
        }, 20L, 20L);
    }

    private boolean active(String type) {
        return System.currentTimeMillis() < getConfig().getLong(type);
    }

    private void end(String type) {
        getConfig().set(type, null);
        saveConfig();
        Bukkit.broadcastMessage(ChatColor.YELLOW + "The " + type + " session has ended.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 2) return false;
        String first = args[0].toLowerCase(Locale.ROOT);
        String second = args[1].toLowerCase(Locale.ROOT);

        if (first.equals("stop")) {
            if (!TYPES.contains(second)) return false;
            if (active(second)) end(second);
            else sender.sendMessage(ChatColor.RED + "That session isn't running.");
            return true;
        }

        var match = TIME.matcher(second);
        if (!TYPES.contains(first) || !match.matches()) return false;
        long unit = switch (match.group(2)) {
            case "s" -> 1L;
            case "m" -> 60L;
            case "h" -> 3600L;
            default -> 86400L;
        };
        long millis = Long.parseLong(match.group(1)) * unit * 1000L;
        if (millis == 0) return false;

        getConfig().set(first, System.currentTimeMillis() + millis);
        saveConfig();
        Bukkit.broadcastMessage(ChatColor.GREEN + "A " + first + " session has started for " + second + "!");
        if (first.equals("grinding")) speedUpRunning();
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) options.addAll(List.of("grinding", "building", "stop"));
        else if (args.length == 2) {
            options.addAll(args[0].equalsIgnoreCase("stop") ? TYPES : List.of("30m", "1h", "24h"));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.startsWith(typed));
        return options;
    }

    // ---------- grinding ----------

    /** Finishes anything that was already cooking or brewing when the session began. */
    private void speedUpRunning() {
        for (World world : Bukkit.getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                for (BlockState state : chunk.getTileEntities()) {
                    if (state instanceof Furnace furnace && furnace.getCookTime() > 0) {
                        furnace.setCookTime((short) Math.max(0, furnace.getCookTimeTotal() - 1));
                        furnace.update();
                    } else if (state instanceof BrewingStand stand && stand.getBrewingTime() > 1) {
                        stand.setBrewingTime(1);
                        stand.update();
                    }
                }
            }
        }
    }

    @EventHandler
    public void onSmelt(FurnaceStartSmeltEvent e) {
        if (active("grinding")) e.setTotalCookTime(1); // furnace, smoker and blast furnace
    }

    @EventHandler(ignoreCancelled = true)
    public void onBrew(BrewingStartEvent e) {
        if (!active("grinding")) return;
        Block block = e.getBlock();
        Bukkit.getScheduler().runTask(this, () -> {
            if (block.getState() instanceof BrewingStand stand && stand.getBrewingTime() > 1) {
                stand.setBrewingTime(1);
                stand.update();
            }
        });
    }

    // ---------- building (no PvP) ----------

    private boolean protectedFrom(Entity victim, Entity attacker) {
        if (attacker instanceof Tameable pet && pet.getOwner() instanceof Player owner) attacker = owner;
        return active("building") && victim instanceof Player && attacker instanceof Player
                && !victim.equals(attacker);
    }

    // Covers melee, arrows, tridents, TNT, instant damage potions and pets
    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (protectedFrom(e.getEntity(), e.getDamageSource().getCausingEntity())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSplash(PotionSplashEvent e) {
        if (!(e.getPotion().getShooter() instanceof Player thrower)) return;
        for (LivingEntity hit : e.getAffectedEntities()) {
            if (protectedFrom(hit, thrower)) e.setIntensity(hit, 0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCloud(AreaEffectCloudApplyEvent e) {
        if (e.getEntity().getSource() instanceof Player thrower) {
            e.getAffectedEntities().removeIf(hit -> protectedFrom(hit, thrower));
        }
    }
}
