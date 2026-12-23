package com.mythicpowers.test;

import com.mythicpowers.MythicPowers;
import com.mythicpowers.power.AbilitySpec;
import com.mythicpowers.power.Archetype;
import com.mythicpowers.power.Power;
import com.mythicpowers.power.PowerManager;
import com.mythicpowers.test.MiniServer.Human;
import com.mythicpowers.test.MiniServer.Thing;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import org.joml.Vector3f;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Plays with the whole plugin on the pretend server (MiniServer): every ability of every power, rolls, the Reverse Card, every
 * menu and command, and the mistakes that were found and fixed, each with a check of its own.
 * PlayTest <an empty folder> <src/main/resources> [abilities|looks|places|trouble|rolls|menus|commands]
 */
public final class PlayTest {

    private static int ok, bad;

    private static void check(String what, boolean good) {
        if (good) ok++;
        else {
            bad++;
            System.out.println("  FAIL  " + what);
        }
    }

    private static MiniServer s;
    private static MythicPowers plugin;
    private static PowerManager pm;

    /** Somebody with this power who can use all of it right away. */
    private static Human mage(String name, double x, double z, Power power) {
        Human h = s.join(name, x, z);
        s.ticks(6);
        give(h, power);
        return h;
    }

    private static void give(Human h, Power power) {
        pm.set(h.p, power);
        pm.setKills(h.p, 50);
        settle(h);
        pm.resetCooldowns(h.p);
        h.health = 20;
        h.v.zero();
    }

    /** Casts and says whether the cooldown began. */
    private static boolean cast(Human h, int slot) {
        pm.resetCooldowns(h.p);
        pm.cast(h.p, slot);
        return pm.remaining(h.p, slot) > 0;
    }

    /** An ability that a power only has while players choose theirs, and that everybody with this power has chosen now (2.9.0). */
    private record Pick(Power power, int slot, int number) {}

    private static Pick pick;

    /**
     * The first power and slot with an ability of this kind. Some kinds no power has by itself (a meteor, a field, a barrier): for them
     * players choose their abilities until the next question.
     */
    private static Map.Entry<Power, Integer> having(Archetype type) {
        choose(null);
        for (Power p : Power.values()) {
            for (int slot = 1; slot <= 3; slot++) if (p.ability(p.defaultAbility(slot)).type() == type) return Map.entry(p, slot);
        }
        for (Power p : Power.values()) {
            for (int n = 1; n <= p.poolSize(); n++) {
                if (p.ability(n).type() != type) continue;
                choose(new Pick(p, p.isUltimate(n) ? 3 : 1, n));
                return Map.entry(p, pick.slot());
            }
        }
        throw new IllegalStateException("no power has a " + type);
    }

    /** Players choose their abilities now, and this is what everybody with that power has (null = nobody chooses anything). */
    private static void choose(Pick what) {
        pick = what;
        plugin.getConfig().set("choices.enabled", what != null);
        for (Thing t : List.copyOf(s.things)) if (t instanceof Human h) settle(h);
    }

    /** While players choose, everybody has the usual three, except for the ability that is asked for. */
    private static void settle(Human h) {
        Power power = pm.get(h.p);
        if (pick == null || power == null) return;
        for (int slot = 1; slot <= 3; slot++) if (pick.power() != power || pick.slot() != slot) pm.choose(h.p, slot, power.defaultAbility(slot));
        if (pick.power() == power) pm.choose(h.p, pick.slot(), pick.number());
    }

    /** The ability in this slot. */
    private static AbilitySpec spec(Map.Entry<Power, Integer> who) {
        boolean chosen = pick != null && pick.power() == who.getKey() && pick.slot() == who.getValue();
        return pm.spec(who.getKey(), chosen ? pick.number() : who.getKey().defaultAbility(who.getValue()));
    }

    /** Seconds pass in no time here, so what a rewind goes back to gets the times it would have on a real server. */
    @SuppressWarnings("unchecked")
    private static void age(Human h) {
        try {
            Map<UUID, java.util.Deque<PowerManager.Snapshot>> all = (Map<UUID, java.util.Deque<PowerManager.Snapshot>>) Fake.get(pm, "history");
            java.util.Deque<PowerManager.Snapshot> was = all.get(h.p.getUniqueId());
            if (was == null) return;
            java.util.Deque<PowerManager.Snapshot> now = new java.util.ArrayDeque<>();
            long at = System.currentTimeMillis() - was.size() * 200L;
            for (PowerManager.Snapshot x : was) now.addLast(new PowerManager.Snapshot(x.loc(), x.health(), at += 200));
            all.put(h.p.getUniqueId(), now);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory(Path.of(args[0]), "server");
        s = new MiniServer(home, Path.of(args[1]));
        plugin = s.plugin;
        pm = plugin.powers();
        plugin.getConfig().set("roll.on-first-join", false);
        // (the sparks that always float around players would be counted as what an ability left behind)
        plugin.getConfig().set("vfx.ambient-particles", false);
        s.ticks(5);
        check("the server starts: " + s.problems(), s.problems().isEmpty());

        String part = args.length > 2 ? args[2] : "all";
        long began = System.currentTimeMillis();
        boolean all = part.equals("all");
        if (all || part.equals("abilities")) abilities(false);
        if (all || part.equals("choices")) abilities(true);
        if (all || part.equals("looks")) looks();
        if (all || part.equals("places")) {
            walls();
            safePlaces();
            floating();
            lightOnTheGround();
            steps();
            withSomebody();
            tightPlaces();
            orb();
        }
        if (all || part.equals("trouble")) trouble();
        if (all || part.equals("rolls")) {
            card();
            gone();
            rolls();
            silence();
            keys();
            pressing();
            kills();
            trust();
        }
        if (all || part.equals("menus")) {
            powerScreen();
            menus();
        }
        if (all || part.equals("commands")) commands();
        stop(home);

        System.out.println("playing (" + part + "): " + ok + " passed, " + bad + " failed, " + (System.currentTimeMillis() - began) / 1000 + " seconds.");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static void quiet(String when) {
        check(when + ": no errors " + s.problems(), s.problems().isEmpty());
        s.errors.clear();
    }

    /**
     * Every ability of every power, at a player and a mob in front of the caster, until nothing of it is left.
     * @param others false = the three that every power has, true = all the others, which are only there while players choose theirs
     */
    private static void abilities(boolean others) {
        Human a = mage("Ann", 0, 0, Power.EMBER);
        Human b = mage("Bob", 0, 7, Power.GLACIER);
        Thing zombie = s.mob(1.5, 8);
        Map<Archetype, Integer> hurt = new TreeMap<>();
        Set<Archetype> tried = new HashSet<>();
        for (Power power : Power.values()) {
            for (int n = 1; n <= power.poolSize(); n++) {
                int slot = 0;
                for (int k = 1; k <= 3; k++) if (power.defaultAbility(k) == n) slot = k;
                if (slot == 0 != others) continue;
                if (others) choose(new Pick(power, slot = power.isUltimate(n) ? 3 : 1, n));
                give(a, power);
                AbilitySpec spec = pm.spec(power, n);
                tried.add(spec.type());
                check(power.displayName() + "'s ability " + n + " is in slot " + slot, pm.chosen(a.p, slot) == n);
                String what = power.displayName() + "'s " + spec.name() + " (" + spec.type() + ")";
                // (some reach only a few blocks, a rewind needs a while to go back to)
                double away = spec.type() == Archetype.WALL ? Math.max(1.5, spec.range()) : spec.type() == Archetype.DASH ? 3
                        : Math.max(2, Math.min(7, spec.range() > 0 ? spec.range() * 0.7 : spec.radius() * 0.7));
                float down = (float) Math.toDegrees(Math.atan2(1.5, away));
                a.put(new Location(s.world, 0, 64, 0, 0, down));
                s.respawn(b, 0, away);
                b.v.zero();
                if (spec.type() == Archetype.REWIND) {
                    s.ticks(120);
                    age(a);
                    a.p.teleport(new Location(s.world, 0, 64, 0, 0, down));
                }
                check(what + " can be cast", cast(a, slot));
                double worst = 20;
                for (int i = 0; i < 320; i++) {
                    s.ticks(1);
                    worst = Math.min(worst, b.health);
                    if (b.health <= 0) s.respawn(b, 0, away);
                }
                if (worst < 20) hurt.merge(spec.type(), 1, Integer::sum);
                check(what + " leaves nothing behind: " + s.effects(), s.effects() <= 4);
                check(what + " takes at most 7 hearts: " + (20 - worst) / 2, 20 - worst <= 14.01);
                quiet(what);
                if (zombie.health < 20) zombie.health = 20;
            }
        }
        for (Archetype type : tried) check("a " + type + " hurts whom it is cast at", hurt.getOrDefault(type, 0) > 0);
        choose(null);
        s.things.remove(zombie);
        a.quit();
        b.quit();
        s.ticks(20);
        quiet("everybody leaves");
    }

    /** In the middle of every ability somebody dies, leaves or walks through a portal, or the ability is taken away. */
    /** What a display shows is one of the pictures that only the resource pack has. */
    private static boolean picture(Thing t) {
        return t.set.get("Text") instanceof Component c && c.font() != null && c.font().asString().equals("mythicpowers:light");
    }

    /**
     * Two pictures that lie or float in exactly the same place in somebody's game: it can't tell which is in front, and flickers.
     * @param since how many ticks each pair has been like that
     * @return the ones that have been for so long that somebody notices: their letters, how big they are, and where
     */
    private static List<String> fights(Eyes eyes, Map<Set<Thing>, Integer> since) {
        List<double[]> all = new ArrayList<>();
        List<Thing> who = new ArrayList<>();
        Set<Set<Thing>> now = new HashSet<>();
        for (Map.Entry<Thing, Eyes.Seen> e : eyes.all.entrySet()) {
            Thing t = e.getKey();
            Eyes.Seen seen = e.getValue();
            // (what has faded isn't drawn anymore, and nobody sees it in something small)
            if (!picture(t) || seen.shape == null || seen.opacity < 26 || Math.min(seen.shape.getScale().x, seen.shape.getScale().y) < 5) continue;
            org.joml.Vector3f front = new org.joml.Quaternionf(seen.shape.getLeftRotation()).transform(new org.joml.Vector3f(0, 0, 1)), at = seen.shape.getTranslation();
            boolean faces = t.set.get("Billboard") == org.bukkit.entity.Display.Billboard.CENTER;
            if (!faces && Math.abs(front.y) <= 0.98) continue;
            who.add(t);
            all.add(new double[]{faces ? 2 : 1, seen.x, seen.y, seen.z, at.x, at.y, at.z, Math.min(seen.shape.getScale().x, seen.shape.getScale().y) * 0.1, front.x, front.y, front.z});
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                double[] p = all.get(i), q = all.get(j);
                if (p[0] != q[0]) continue;
                // (what lies: in the very same plane, and over each other. Two bolts that slant differently only cross: 2.9.0)
                double x = p[1] + p[4] - q[1] - q[4], y = p[2] + p[5] - q[2] - q[5], z = p[3] + p[6] - q[3] - q[6];
                if (p[0] == 2 ? Math.abs(p[1] - q[1]) + Math.abs(p[2] - q[2]) + Math.abs(p[3] - q[3]) + Math.abs(p[6] - q[6]) < 1e-4
                        : p[8] * q[8] + p[9] * q[9] + p[10] * q[10] > 0.99999 && Math.abs(x * p[8] + y * p[9] + z * p[10]) < 1e-4 && Math.hypot(x, z) < (p[7] + q[7]) * 0.7) {
                    Set<Thing> pair = Set.of(who.get(i), who.get(j));
                    now.add(pair);
                    if (since.merge(pair, 1, Integer::sum) == 4) out.add(letter(who.get(i)) + " and " + letter(who.get(j)) + String.format(Locale.US, ", %.1f and %.1f blocks wide at %.4f", p[7] * 2, q[7] * 2, p[2] + p[5]));
                }
            }
        }
        since.keySet().retainAll(now);
        return out;
    }

    private static String letter(Thing t) {
        StringBuilder all = new StringBuilder();
        text((Component) t.set.get("Text"), all);
        return Integer.toHexString(all.isEmpty() ? 0 : all.charAt(0)).toUpperCase(Locale.ROOT);
    }

    private static void text(Component c, StringBuilder to) {
        if (c instanceof net.kyori.adventure.text.TextComponent t) to.append(t.content());
        for (Component k : c.children()) text(k, to);
    }

    /**
     * What effects are made of (2.8.0): pictures for whoever has the resource pack and dust for whoever hasn't, or with
     * vfx.real-light off flat panels for everybody. Whatever it is, it does the same and nothing of it stays behind.
     */
    @SuppressWarnings("unchecked")
    private static void looks() throws Exception {
        Human a = mage("Ann", 0, 0, Power.GLACIER), b = mage("Bob", 0, 6, Power.EMBER), c = s.join("Cam", 5, 3);
        c.takesPacks = false;
        s.ticks(80);
        check("Ann has the pack, Cam hasn't", plugin.sounds().skillBar(a.p) && !plugin.sounds().skillBar(c.p));
        for (boolean real : new boolean[]{true, false}) {
            plugin.getConfig().set("vfx.real-light", real);
            s.ticks(5);
            check("effects are made of " + (real ? "light" : "panels"), plugin.displays().real() == real);
            int most = 0, all = 0;
            for (Archetype type : Archetype.values()) {
                Map.Entry<Power, Integer> one = having(type);
                String what = type + (real ? " in real light" : " in panels");
                give(a, one.getKey());
                a.put(new Location(s.world, 0, 64, 0));
                b.put(new Location(s.world, 0, 64, 6, 180, 0));
                b.health = 20;
                s.ticks(type == Archetype.REWIND ? 100 : 10);
                age(a);
                long before = s.effects();
                a.dust = c.dust = 0;
                Set<Thing> seen = new HashSet<>(s.things);
                check(what + ": the cooldown began", cast(a, one.getValue()));
                int pictures = 0, wrong = 0;
                List<String> fights = new ArrayList<>();
                Eyes eyes = new Eyes(a);
                Map<Set<Thing>, Integer> since = new HashMap<>();
                for (int tick = 0; tick < 420; tick++) {
                    s.ticks(1);
                    if (b.health < 8) b.health = 20;
                    if (real && tick < 200) {
                        eyes.tick(s);
                        fights.addAll(fights(eyes, since));
                    }
                    for (Thing t : List.copyOf(s.things)) {
                        if (t.living() || !seen.add(t)) continue;
                        all++;
                        boolean picture = picture(t);
                        if (picture) pictures++;
                        if (tick > 60) continue;
                        // whoever hasn't the pack never gets a picture, and whoever has gets everything
                        boolean toAnn = !s.call(new io.papermc.paper.event.player.PlayerTrackEntityEvent(a.p, t.entity)).isCancelled();
                        boolean toCam = !s.call(new io.papermc.paper.event.player.PlayerTrackEntityEvent(c.p, t.entity)).isCancelled();
                        if (!toAnn || toCam == picture) wrong++;
                    }
                    most = Math.max(most, (int) (s.effects() - before));
                }
                check(what + ": " + pictures + " pictures", real == pictures > 0);
                check(what + ": " + wrong + " displays that somebody shouldn't get, or doesn't", wrong == 0);
                check(what + ": no two pictures in exactly the same place " + fights, fights.isEmpty());
                check(what + ": Cam sees dust instead of the pictures: " + c.dust, real == c.dust > 0);
                check(what + ": nobody else gets dust", a.dust == 0);
                s.ticks(60);
                check(what + ": " + (s.effects() - before) + " effects stay behind", s.effects() <= before);
            }
            System.out.println("  " + (real ? "light" : "panels") + ": " + all + " displays in all, at most " + most + " at once");
        }
        plugin.getConfig().set("vfx.real-light", true);
        // whoever has no pack isn't left without any effect where vfx.other-versions-particles is off (2.8.1)
        plugin.getConfig().set("vfx.other-versions-particles", false);
        plugin.particleView().reload();
        s.ticks(5);
        a.dust = c.dust = 0;
        cast(a, 1);
        s.ticks(20);
        check("without the pack there is dust, whatever other versions get: " + c.dust, c.dust > 0 && a.dust == 0);
        plugin.getConfig().set("vfx.other-versions-particles", true);
        plugin.particleView().reload();
        s.ticks(100);
        // where players get an old pack through the owner's link, effects are made of panels: they would be dust for everybody (2.8.1)
        List<Object> ways = (List<Object>) Fake.get(plugin.sounds(), "ways"), were = new ArrayList<>(ways);
        for (Object way : were.get(0).getClass().getEnumConstants()) {
            ways.clear();
            ways.add(way);
            s.ticks(2);
            boolean link = way.toString().equals("LINK") || way.toString().equals("GITHUB");
            check("a pack without the pictures, by " + way + ": effects are made of " + (plugin.displays().real() ? "light" : "panels"), plugin.displays().real() != link);
        }
        ways.clear();
        ways.addAll(were);
        s.ticks(5);
        check("and of light again", plugin.displays().real());
        quiet("after looking at every kind of ability");
        for (Human h : List.of(a, b, c)) h.quit();
    }

    private static void trouble() {
        String[] what = {"the caster dies", "the caster leaves", "the caster is in the nether", "the target dies", "the target leaves", "the target is in the nether",
                "powers are turned off", "the caster gets another power", "both are in the nether"};
        Map<String, Integer> left = new TreeMap<>();
        for (int k = 0; k < what.length; k++) {
            for (int when : new int[]{3, 24}) {
                for (Power power : Power.values()) {
                    for (int slot = 1; slot <= 3; slot++) {
                        Human a = mage("Ann", 0, 0, power);
                        Human b = mage("Bob", 0, 4, Power.GLACIER);
                        a.put(new Location(s.world, 0, 64, 0, 0, 10));
                        b.put(new Location(s.world, 0, 64, 4, 180, 0));
                        AbilitySpec spec = pm.spec(power, power.defaultAbility(slot));
                        String name = power.displayName() + "'s " + spec.name() + " (" + spec.type() + "), " + what[k] + " after " + when + " ticks";
                        pm.cast(a.p, slot);
                        s.ticks(when);
                        a.health = b.health = 20;
                        switch (k) {
                            case 0 -> a.kill();
                            case 1 -> a.quit();
                            case 2 -> a.p.teleport(new Location(s.other, 0, 64, 0));
                            case 3 -> b.kill();
                            case 4 -> b.quit();
                            case 5 -> b.p.teleport(new Location(s.other, 0, 64, 0));
                            case 6 -> plugin.getConfig().set("plugin.enabled", false);
                            case 7 -> pm.set(a.p, power == Power.EMBER ? Power.VOLT : Power.EMBER);
                            default -> {
                                a.p.teleport(new Location(s.other, 0, 64, 0));
                                b.p.teleport(new Location(s.other, 0, 64, 4));
                            }
                        }
                        s.ticks(6);
                        if (k == 0) s.respawn(a, 60, 60);
                        if (k == 3) s.respawn(b, 60, 60);
                        s.ticks(30);
                        Location was = a.at();
                        s.ticks(270);
                        // somebody who was somewhere else by then isn't moved by what is left of the ability
                        if (k == 0 || k == 2) check(name + ": the caster isn't moved anymore: " + was.toVector() + " " + a.at().toVector(), a.at().getWorld() == was.getWorld() && a.at().distance(was) < 0.5);
                        if (s.effects() > 6) left.merge(spec.type() + ", " + what[k], 1, Integer::sum);
                        check(name + ": nothing is left: " + s.effects(), s.effects() <= 6);
                        quiet(name);
                        plugin.getConfig().set("plugin.enabled", true);
                        a.quit();
                        b.quit();
                        s.ticks(3);
                    }
                }
            }
        }
        if (!left.isEmpty()) System.out.println("  left behind: " + left);
    }

    /** Nothing that flies goes through a wall, however thin (2.7.0). */
    private static void walls() {
        for (Archetype type : new Archetype[]{Archetype.VOLLEY, Archetype.ORB, Archetype.BOOMERANG, Archetype.WAVE}) {
            Map.Entry<Power, Integer> who = having(type);
            Human a = mage("Ann", 0.5, 0, who.getKey());
            AbilitySpec spec = spec(who);
            int through = 0;
            for (int k = 0; k < 14; k++) {
                s.clear();
                int at = 4;
                for (int x = -12; x <= 12; x++) for (int y = 64; y < 70; y++) s.block(x, y, at, Material.STONE);
                // from everywhere, so that the steps of the flight fall differently each time
                a.put(new Location(s.world, 0.5, 64, -k * 0.1, 0, 0));
                Human b = s.join("Bob", 0.5, at + 2.6 + spec.radius());
                b.health = 20;
                cast(a, who.getValue());
                s.ticks(60);
                if (b.health < 20) through++;
                b.health = 20;
                b.quit();
            }
            s.clear();
            check(type + ": " + through + " of 14 went through a wall one block thick", through == 0);
            Human b = s.join("Bob", 0.5, 5);
            a.put(new Location(s.world, 0.5, 64, 0, 0, 2));
            cast(a, who.getValue());
            s.ticks(60);
            check(type + " still hurts somebody without a wall", b.health < 20);
            b.quit();
            a.quit();
            quiet(type + " at a wall");
        }
    }

    /** Nobody is dragged out of a place where another plugin keeps them safe (2.7.0). */
    private static void safePlaces() {
        boolean[] safe = {true};
        Listener spawn = new Listener() {
            @EventHandler
            public void onHit(EntityDamageByEntityEvent e) {
                if (safe[0] && e.getEntity().getName().equals("Bob")) e.setCancelled(true);
            }
        };
        s.listen(spawn);
        for (Archetype type : new Archetype[]{Archetype.SINGULARITY, Archetype.TORNADO, Archetype.PRISON, Archetype.WALL, Archetype.BARRIER, Archetype.OBLIVION, Archetype.JUDGEMENT,
                Archetype.TETHER, Archetype.HOOK, Archetype.TRAP, Archetype.SWAP}) {
            Map.Entry<Power, Integer> who = having(type);
            AbilitySpec spec = spec(who);
            double[] moved = new double[2];
            for (int round = 0; round < 2; round++) {
                safe[0] = round == 0;
                Human a = mage("Ann", 0, 0, who.getKey());
                a.look(0, 12);
                double z = type == Archetype.BARRIER ? 1.4 : type == Archetype.WALL ? Math.max(1.5, spec.range()) : type == Archetype.OBLIVION || type == Archetype.JUDGEMENT ? 6 : 5;
                Human b = s.join("Bob", type == Archetype.SINGULARITY || type == Archetype.TORNADO ? 2 : 0.4, z);
                Location was = b.at();
                cast(a, who.getValue());
                double far = 0;
                for (int i = 0; i < 140; i++) {
                    s.ticks(1);
                    if (b.health > 0) far = Math.max(far, b.at().distance(was));
                    if (b.health < 6) b.health = 20;
                }
                moved[round] = far;
                b.health = 20;
                b.quit();
                a.quit();
                s.ticks(80);
            }
            check(type + " moves somebody who is safe there by " + Math.round(moved[0] * 10) / 10.0 + " blocks (not safe: " + Math.round(moved[1] * 10) / 10.0 + ")", moved[0] < 1.3);
            quiet(type + " at a safe place");
        }
        safe[0] = false;
    }

    /** Floating down in an ultimate a player can steer, and lands softly (2.7.0). */
    private static void floating() {
        Map.Entry<Power, Integer> who = having(Archetype.CATACLYSM);
        Human a = mage("Ann", 0, 0, who.getKey());
        a.put(new Location(s.world, 0, 80, 0));
        cast(a, who.getValue());
        s.ticks(20);
        double from = a.x;
        double top = a.y;
        double fastest = 0;
        for (int i = 0; i < 60; i++) {
            // their game moves them sideways while they hold a key
            a.v.setX(Math.min(0.2, a.v.getX() + 0.03));
            double y = a.y;
            s.ticks(1);
            fastest = Math.max(fastest, y - a.y);
        }
        check("steering while floating: " + (a.x - from) + " blocks in 3 seconds", a.x - from > 5);
        check("floating down slowly: " + fastest + " blocks a tick, " + (top - a.y) + " in all", fastest < 0.32 && top - a.y > 1);
        a.quit();
        quiet("floating");
    }

    /** Wings, shields, blades and the signs over somebody stay with them while they run, as everybody else sees them (2.8.1). */
    private static void withSomebody() {
        Map<String, Archetype> all = new TreeMap<>(Map.of("a target on somebody", Archetype.MARK, "an eye over somebody", Archetype.HEX, "a leash on somebody", Archetype.TETHER, "a shield", Archetype.BARRIER, "wings", Archetype.BEAM));
        // (their letters in the font of light: TARGET, EYE, SHELL and ARCS, WING; a rune over somebody is a letter of Minecraft's)
        Map<String, String> letters = Map.of("a target on somebody", "\uE030", "an eye over somebody", "\uE02F", "a shield", "\uE02D\uE042", "wings", "\uE04B\uE04C");
        for (Map.Entry<String, Archetype> e : all.entrySet()) {
            boolean wings = e.getKey().equals("wings"), theirs = wings || e.getValue() == Archetype.BARRIER;
            Map.Entry<Power, Integer> who = wings ? Map.entry(Power.SERAPH, 1) : having(e.getValue());
            Human a = mage("Ann", 0, 0, who.getKey()), b = mage("Bob", 0, 5, Power.GLACIER);
            a.look(0, 5);
            Human runs = theirs ? a : b, watches = theirs ? b : a;
            Eyes eyes = new Eyes(watches);
            Set<Thing> before = new HashSet<>(s.things);
            boolean cast = cast(a, who.getValue());
            double off = 0, most = 0;
            int seen = 0;
            for (int tick = 0; tick < 26; tick++) {
                // (they run to the side, faster and faster)
                runs.v.setX(Math.min(0.36, tick * 0.05));
                eyes.beat = tick / 13;
                s.ticks(1);
                eyes.tick(s);
                Eyes.Seen there = eyes.people.get(runs);
                if (tick < 8 || there == null) continue;
                for (Thing t : s.things) {
                    if (before.contains(t) || t.living() || !(t.set.get("TeleportDuration") instanceof Integer n) || n != com.mythicpowers.fx.Displays.WITH_THEM || !eyes.all.containsKey(t)) continue;
                    String text = t.set.get("Text") instanceof Component c ? MiniServer.plain(c) : "";
                    String want = letters.get(e.getKey());
                    if (want == null ? picture(t) || text.length() != 1 : text.chars().noneMatch(c -> want.indexOf(c) >= 0)) continue;
                    double far = Math.abs(eyes.all.get(t).x - there.x);
                    off += far;
                    most = Math.max(most, far);
                    seen++;
                }
            }
            check(e.getKey() + " (" + who.getKey() + " " + who.getValue() + "): " + seen + " times, " + Math.round(off / Math.max(1, seen) * 100) + " cm off, at most " + Math.round(most * 100), cast && seen >= 10 && off / seen < 0.05 && most < 0.15);
            a.quit();
            b.quit();
            s.ticks(300);
        }
        choose(null);
        quiet("what stays with somebody");
    }

    /** What comes out of the ground around somebody who casts an ultimate stands on it, also where there is a step (2.8.1). */
    private static void steps() {
        for (Power power : new Power[]{Power.GLACIER, Power.BRAMBLE, Power.EMBER}) {
            Human a = mage("Ann", 0, 0, power);
            s.clear();
            for (int x = 1; x <= 12; x++) for (int z = -12; z <= 12; z++) s.block(x, 64, z, Material.STONE);
            a.put(new Location(s.world, 0, 64, 0, 0, 5));
            cast(a, 3);
            s.ticks(6);
            int grown = 0, wrong = 0;
            for (Thing t : s.things) {
                if (t.living() || !picture(t) || t.x > 12) continue;
                char what = MiniServer.plain((Component) t.set.get("Text")).charAt(0);
                // (spikes, hands and flames: LightFont's figures)
                if (what < '\uE073' || what > '\uE078' || t.set.get("Billboard") != org.bukkit.entity.Display.Billboard.VERTICAL) continue;
                grown++;
                double top = t.x >= 1 && Math.abs(t.z) < 12 ? 65 : 64;
                if (Math.abs(t.y - top) > 0.15) wrong++;
            }
            check(power + ": " + wrong + " of " + grown + " things that come out of the ground don't stand on it", grown >= 7 && wrong == 0);
            a.quit();
            s.ticks(260);
        }
        s.clear();
        quiet("where the ground has a step");
    }

    /** Light on the ground lies on what is there, slabs, carpets and snow too (2.7.0). */
    private static void lightOnTheGround() {
        Map.Entry<Power, Integer> who = having(Archetype.RAIN);
        Map<Material, Double> tops = Map.of(Material.STONE, 65.0, Material.STONE_SLAB, 64.5, Material.WHITE_CARPET, 64.0625, Material.SNOW, 64.125, Material.AIR, 64.0);
        for (Map.Entry<Material, Double> e : tops.entrySet()) {
            Human a = mage("Ann", 0, 0, who.getKey());
            s.clear();
            for (int x = -9; x <= 9; x++) for (int z = 2; z <= 20; z++) s.block(x, 64, z, e.getKey());
            a.look(0, 14);
            cast(a, who.getValue());
            s.ticks(2);
            // (what lies flat doesn't turn to face anybody)
            double lowest = s.things.stream().filter(t -> !t.living() && t.z > 2.1 && t.set.get("Billboard") == org.bukkit.entity.Display.Billboard.FIXED).mapToDouble(t -> t.y).min().orElse(0);
            check("light on " + e.getKey() + " is at " + lowest, Math.abs(lowest - e.getValue() - 0.05) < 0.06);
            // (and the magic circle lies right on it, not in the air above it)
            double circle = s.things.stream().filter(t -> !t.living() && t.z > 2.1 && picture(t) && MiniServer.plain((Component) t.set.get("Text")).charAt(0) >= '\uE050'
                    && MiniServer.plain((Component) t.set.get("Text")).charAt(0) <= '\uE05F').mapToDouble(t -> t.y).max().orElse(0);
            check("the magic circle on " + e.getKey() + " is at " + circle, circle > e.getValue() + 0.03 && circle < e.getValue() + 0.14);
            a.quit();
            s.ticks(120);
        }
        s.clear();
        quiet("light on the ground");
    }

    /** A blink never ends half inside a wall, and a rewind never in one (2.7.0). */
    private static void tightPlaces() throws Exception {
        Map.Entry<Power, Integer> who = having(Archetype.BLINK);
        Human a = mage("Ann", 0, 0, who.getKey());
        int stuck = 0, went = 0;
        for (int k = 0; k < 40; k++) {
            s.clear();
            // a long wall right beside the way
            for (int z = -2; z <= 30; z++) for (int y = 64; y < 68; y++) s.block(1, y, z, Material.STONE);
            a.put(new Location(s.world, 0.69 - k * 0.01, 64, 0, -(k % 5) * 0.8f, k % 7 - 3));
            Location from = a.at();
            cast(a, who.getValue());
            if (a.at().distance(from) > 1) went++;
            if (s.world.hasCollisionsIn(a.box())) stuck++;
            s.ticks(20);
        }
        check("a blink along a wall: " + went + " of 40 went somewhere, " + stuck + " ended in the wall", went >= 35 && stuck == 0);
        s.clear();
        a.quit();

        who = having(Archetype.REWIND);
        a = mage("Ann", 0, 0, who.getKey());
        a.put(new Location(s.world, 0.5, 64, 0.5));
        s.ticks(140);
        // she walks away, and somebody fills the place she stood in
        for (int i = 0; i < 40; i++) {
            a.x += 0.2;
            s.ticks(1);
        }
        for (int y = 64; y < 67; y++) for (int x = 0; x <= 1; x++) s.block(x, y, 0, Material.STONE);
        age(a);
        boolean back = cast(a, who.getValue());
        check("a rewind goes back: " + back + ", " + a.x, back && a.x < 7);
        check("a rewind into a place that was filled in: she is at " + a.at().getX() + ", free: " + !s.world.hasCollisionsIn(a.box()), !s.world.hasCollisionsIn(a.box()));
        s.clear();
        a.quit();
        quiet("tight places");
    }

    /** The player's own orb and the one others see (nothing else of the plugin stays at a player for good). */
    private static List<Thing> orbsOf(Eyes eyes) {
        return eyes.all.keySet().stream().filter(t -> t.entity instanceof org.bukkit.entity.ItemDisplay).toList();
    }

    /**
     * The orb at a player's side (2.8.0): whatever they do it is always there, at the same spot in the corner of their view, never in
     * a wall, and everybody else sees one at their shoulder.
     */
    private static void orb() {
        Human a = mage("Ann", 0, 0, Power.EMBER), b = mage("Bob", 3, 6, Power.GLACIER);
        b.quit();
        s.ticks(5);
        b = s.join("Bob", 3, 6);
        Eyes own = new Eyes(a), other = new Eyes(b);
        Runnable tick = () -> {
            s.ticks(1);
            own.tick(s);
            other.tick(s);
        };
        for (int i = 0; i < 60; i++) tick.run();
        List<Thing> seen = orbsOf(own).stream().filter(t -> !t.entity.isVisibleByDefault()).toList();
        check("they see one orb of theirs: " + seen.size(), seen.size() == 1 && own.rides(seen.get(0)));
        Vector3f home = own.seen(seen.get(0));
        double side = Math.toDegrees(Math.atan2(home.x, home.z)), up = Math.toDegrees(Math.atan2(home.y, home.z));
        check("in the upper left corner of their view, also in first person: " + Math.round(side) + " and " + Math.round(up) + " degrees", side > 30 && side < 46 && up > 14 && up < 26);
        // they run, turn, jump, stop and fly for a while: where is it in their view, every tick?
        double worst = 0, wobble = 0, away = 0, most = 0;
        int missing = 0, nameless = 0;
        Random r = new Random(5);
        float turn = 0;
        for (int i = 0; i < 900; i++) {
            if (i % 40 == 0) turn = i < 450 ? 0 : (r.nextFloat() - 0.5f) * 8;
            a.yaw += turn;
            double way = Math.toRadians(a.yaw) + (i / 60 % 3 - 1) * 0.8, speed = i / 100 % 4 == 3 ? 0 : i / 100 % 4 == 2 ? 1.6 : 0.28;
            a.v.setX(-Math.sin(way) * speed).setZ(Math.cos(way) * speed);
            if (i % 25 == 0 && a.ground()) a.v.setY(0.42);
            other.beat = i / 450;
            tick.run();
            // somebody else watches: the orb stays at their shoulder, and their name over their head (2.8.1)
            Human watched = a;
            double off = orbsOf(other).stream().filter(t -> t.entity.isVisibleByDefault()).mapToDouble(t -> other.beside(watched, t).distance(0.85f, 1.45f, -0.1f)).min().orElse(99);
            away += off / 900;
            // (no real player gets from 0 to 32 blocks a second at once, or turns around in full flight)
            if (i % 100 > 5 && i % 60 > 5) most = Math.max(most, off);
            if (!other.shows(a)) nameless++;
            Thing it = orbsOf(own).stream().filter(t -> !t.entity.isVisibleByDefault()).findFirst().orElse(null);
            if (it == null) {
                missing++;
                continue;
            }
            Vector3f at = own.seen(it);
            double now = Math.toDegrees(Math.atan2(at.x, at.z));
            if (i < 450) worst = Math.max(worst, Math.max(Math.abs(now - side), Math.abs(Math.toDegrees(Math.atan2(at.y, at.z)) - up)));
            else wobble = Math.max(wobble, Math.abs(now - side));
        }
        check("running, jumping and flying straight on it stays at that spot: at most " + Math.round(worst * 10) / 10.0 + " degrees off", worst < 3);
        check("while they turn it swings along: at most " + Math.round(wobble) + " degrees behind", wobble < 40);
        check("it was gone for " + missing + " of 900 ticks", missing == 0);
        check("for everybody else it is at their shoulder all the time: " + Math.round(away * 100) + " cm off, at most " + Math.round(most * 100), away < 0.08 && most < 0.2);
        check("everybody else saw no name over them for " + nameless + " of 900 ticks", nameless == 0);

        // teleports near and far, other worlds, a death: it is back at once
        a.yaw = 0;
        String[] what = {"ender pearl", "/home", "the nether", "back", "/power hud", "invisible"};
        Location[] to = {new Location(s.world, a.x + 20, 64, a.z), new Location(s.world, 5000, 64, 5000), new Location(s.other, 10, 64, 10), new Location(s.world, 0, 64, 0)};
        for (int k = 0; k < what.length; k++) {
            if (k < to.length) a.p.teleport(to[k]);
            if (k == 5) a.p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY, 9999, 0));
            int gone = 0;
            for (int i = 0; i < 40; i++) {
                tick.run();
                if (orbsOf(own).stream().noneMatch(t -> !t.entity.isVisibleByDefault() && own.seen(t).length() < 4 && own.all.get(t).shape.getScale().x > 0.1)) gone++;
            }
            check(what[k] + ": the orb was gone for " + gone + " ticks", gone <= 4);
        }
        b.put(new Location(s.world, 2, 64, 5));
        for (int i = 0; i < 20; i++) tick.run();
        check("somebody else doesn't see the orb of an invisible player", orbsOf(other).stream().noneMatch(t -> other.middle(t).distance((float) a.x, (float) a.y + 1, (float) a.z) < 3));
        a.p.removePotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY);
        for (int i = 0; i < 30; i++) tick.run();
        List<Thing> theirs = orbsOf(other).stream().filter(t -> other.middle(t).distance((float) a.x, (float) a.y + 1, (float) a.z) < 3).toList();
        check("...and then they see one again, at the shoulder: " + theirs.size(), theirs.size() == 1 && !other.rides(theirs.get(0)) && other.shows(a) && Math.abs(other.middle(theirs.get(0)).x - a.x - 0.85) < 0.1);

        // in a tunnel one block wide, along walls and in corners: never in a block, and it looks the same to them
        int inside = 0;
        double off = 0, size = 0;
        for (int k = 0; k < 30; k++) {
            s.clear();
            for (int z = -3; z <= 12; z++) for (int y = 64; y < 67; y++) {
                s.block(k % 3 == 0 ? 1 : k % 3 == 1 ? 2 : 1, y, z, Material.STONE);
                s.block(k % 3 == 2 ? 0 : -1, y, z, k % 3 == 2 ? Material.AIR : Material.STONE);
            }
            if (k % 2 == 0) for (int x = -2; x <= 3; x++) for (int y = 64; y < 67; y++) s.block(x, y, 2, Material.STONE);
            a.put(new Location(s.world, 0.5, 64, 0.5, k * 11 % 60 - 30, k * 7 % 50 - 25));
            for (int i = 0; i < 24; i++) tick.run();
            Thing it = orbsOf(own).stream().filter(t -> !t.entity.isVisibleByDefault()).findFirst().orElseThrow();
            Vector3f at = own.middle(it), view = own.seen(it);
            if (!s.world.getBlockAt((int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z)).isPassable()) inside++;
            off = Math.max(off, Math.abs(Math.toDegrees(Math.atan2(view.x, view.z)) - side));
            size = Math.max(size, Math.abs(own.all.get(it).shape.getScale().x / view.length() - 0.65 * 0.62 / home.length()) / (0.65 * 0.62 / home.length()));
        }
        s.clear();
        check("in tunnels and corners it was in a wall " + inside + " of 30 times", inside == 0);
        check("...and looks the same to them: at most " + Math.round(off) + " degrees and " + Math.round(size * 100) + "% of its size off", off < 6 && size < 0.1);
        // without it in their view
        pm.setOrbView(a.p, false);
        for (int i = 0; i < 20; i++) tick.run();
        List<Thing> one = orbsOf(own).stream().filter(t -> own.middle(t).distance((float) a.x, (float) a.y + 1, (float) a.z) < 3).toList();
        check("/power orb: only the one at the shoulder: " + one.size(), one.size() == 1 && own.seen(one.get(0)).z < 0.2 && own.rides(one.get(0)) && !other.rides(one.get(0)));
        pm.setOrbView(a.p, true);
        // a server without orbs at players' sides says so, and changes nothing (2.8.1)
        for (Object[] none : new Object[][]{{"vfx.aura-shards", false}, {"vfx.aura-orb-style", "circle"}}) {
            Object was = plugin.getConfig().get((String) none[0]);
            plugin.getConfig().set((String) none[0], none[1]);
            a.forget();
            s.run(a, "orb");
            check("/power orb with " + none[0] + ": " + none[1] + ": " + a.chat, a.sees("no orbs") && pm.orbView(a.p));
            plugin.getConfig().set((String) none[0], was);
        }
        a.quit();
        b.quit();
        s.ticks(20);
        quiet("the orb");
    }

    private static void click(Human h, Action action, Material block, EquipmentSlot hand) {
        ItemStack held = h.p.getInventory().getItem(hand);
        if (block != null) s.block(3, 64, 3, block);
        s.call(new PlayerInteractEvent(h.p, action, held, block == null ? null : s.world.getBlockAt(3, 64, 3), BlockFace.UP, hand));
        s.clear();
    }

    /** The Reverse Card: never lost, and only used up when it is meant (2.7.0). */
    private static void card() throws Exception {
        Human a = mage("Ann", 0, 0, Power.EMBER);
        Material paper = plugin.rerollCard().create(1).getType();
        Runnable fresh = () -> {
            java.util.Arrays.fill(a.bag.slots(), null);
            a.bag.slots()[0] = plugin.rerollCard().create(2);
            plugin.rerollCard().giveBack(a.p);
        };
        fresh.run();
        for (Material m : new Material[]{Material.CHEST, Material.OAK_DOOR, Material.CRAFTING_TABLE, Material.STONE_BUTTON}) {
            click(a, Action.RIGHT_CLICK_BLOCK, m, EquipmentSlot.HAND);
            s.ticks(30);
            check("opening a " + m + " with the card in hand uses nothing up", a.bag.count(paper) == 2 && pm.get(a.p) == Power.EMBER && !pm.isRolling(a.p));
        }
        // on the ground, in the air, on stairs: that is what it is for
        click(a, Action.RIGHT_CLICK_BLOCK, Material.OAK_STAIRS, EquipmentSlot.HAND);
        check("the card is used up", a.bag.count(paper) == 1);
        s.ticks(26);
        check("...and the roll begins", pm.isRolling(a.p) && pm.get(a.p) != Power.EMBER);
        a.forget();
        for (int i = 0; i < 400 && pm.isRolling(a.p); i++) {
            // (a card only listens once a second, and here a second takes no time)
            ((Map<?, ?>) Fake.get(plugin.rerollCard(), "lastUse")).clear();
            click(a, Action.RIGHT_CLICK_AIR, null, EquipmentSlot.HAND);
            s.ticks(1);
        }
        check("clicking on the roll with a card in hand says nothing: " + a.chat.stream().filter(l -> l.contains("already")).count(), !a.sees("already rolling"));
        check("...and doesn't use it", a.bag.count(paper) == 1 && !pm.isRolling(a.p));

        fresh.run();
        give(a, Power.EMBER);
        click(a, Action.RIGHT_CLICK_AIR, null, EquipmentSlot.HAND);
        s.ticks(8);
        a.quit();
        s.ticks(40);
        Human back = s.join("Ann", 0, 0);
        s.ticks(10);
        check("leaving right after using a card: it is back: " + back.bag.count(paper) + ", and nothing was rolled: " + pm.get(back.p), back.bag.count(paper) == 2 && pm.get(back.p) == Power.EMBER);

        click(back, Action.RIGHT_CLICK_AIR, null, EquipmentSlot.HAND);
        s.ticks(5);
        back.health = 0;
        s.dropped.clear();
        s.ticks(30);
        check("dying right after using a card: it lies on the ground", s.dropped.size() == 1 && !pm.isRolling(back.p));
        s.respawn(back, 0, 0);
        back.quit();
        quiet("the Reverse Card");
    }

    /** Somebody whose power was taken out of the plugin (2.9.0) gets a new one for free when they come back, and keeps their kills. */
    private static void gone() throws Exception {
        org.bukkit.NamespacedKey key = (org.bukkit.NamespacedKey) Fake.get(pm, "powerKey");
        for (String power : List.of("SPORE", "MANTICORE", "WISP", "Kitsune")) {
            String name = power.charAt(0) + power.substring(1).toLowerCase();
            Human a = s.join("Old" + name, 0, 0);
            a.p.getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.STRING, power);
            pm.setKills(a.p, 33);
            check(name + " is gone", pm.get(a.p) == null && name.equals(pm.removedPower(a.p)));
            // (nothing breaks while they have none)
            for (int slot = 1; slot <= 3; slot++) pm.cast(a.p, slot);
            plugin.gui().openCodex(a.p);
            s.ticks(10);
            a.quit();
            s.ticks(5);
            quiet(name + " before the new roll");
            a = s.join("Old" + name, 0, 0);
            int waited = 0;
            while (!pm.isRolling(a.p) && waited++ < 400) s.ticks(1);
            check(name + ": a new roll begins by itself after " + waited + " ticks, also where first rolls are off", pm.isRolling(a.p) && !plugin.getConfig().getBoolean("roll.on-first-join"));
            check(name + ": and they know why", a.sees("Your power, " + name + ", isn't in MythicPowers anymore. You get a new one for free, and you keep all your kills!"));
            for (int i = 0; i < 1500 && pm.isRolling(a.p); i++) s.ticks(1);
            Power now = pm.get(a.p);
            check(name + ": they have a new power (" + now + ") and all their kills (" + pm.kills(a.p) + ")", now != null && pm.kills(a.p) == 33 && pm.removedPower(a.p) == null);
            check(name + ": everything they had unlocked is unlocked", now != null && pm.unlocked(a.p, 2) && pm.unlocked(a.p, 3));
            a.quit();
            s.ticks(5);
            a = s.join("Old" + name, 0, 0);
            s.ticks(400);
            check(name + ": it happens once", !pm.isRolling(a.p) && pm.get(a.p) == now);
            a.quit();
            s.ticks(50);
            quiet(name + " is replaced");
        }
    }

    /** Rolls of every kind, with people who do silly things. */
    private static void rolls() {
        for (String style : List.of("cards", "reel", "awakening", "wheel")) {
            plugin.getConfig().set("roll.style", style);
            for (int k = 0; k < 6; k++) {
                Human a = s.join("Roller" + k, 0, 0);
                s.ticks(5);
                boolean began = plugin.rolls().start(a.p, k == 0 ? Power.EREBUS : k == 1 ? Power.STARFALL : k == 2 ? Power.UMBRA : null);
                check(style + ": the roll begins", began && pm.isRolling(a.p));
                a.health = 20;
                int most = 0;
                for (int i = 0; i < 1500 && pm.isRolling(a.p); i++) {
                    if (k == 3 && i % 7 == 0) plugin.rolls().press(a.p);
                    if (k == 4 && i == 60) plugin.rolls().skip(a.p);
                    if (k == 5 && i == 50) a.p.teleport(new Location(s.world, 500, 64, 500));
                    if (i == 30) a.p.damage(5, (org.bukkit.damage.DamageSource) null);
                    s.ticks(1);
                    most = i;
                }
                check(style + ": nothing hurts somebody who rolls", a.health == 20);
                check(style + ": it is over after " + most + " ticks (" + (k == 5 ? "teleported away" : k == 4 ? "skipped" : "") + ")", !pm.isRolling(a.p) && (k != 5 || most < 55));
                check(style + ": and they know what they have", a.sees(pm.get(a.p).displayName()) || a.sees(pm.get(a.p).displayName().toUpperCase()));
                s.ticks(150);
                check(style + ": nothing is left: " + s.effects() + ", " + a.bars.size() + " bars", s.effects() <= 2 && a.bars.isEmpty());
                a.quit();
                quiet("rolling " + style);
            }
        }
        // in the middle of a roll they walk through a portal, die, leave, or something about the server changes
        String[] what = {"into the nether", "dies", "leaves", "becomes a spectator", "powers are turned off", "powers are turned off in this world", "effects get the other look", "the resource pack is gone"};
        for (String style : List.of("cards", "reel", "awakening", "wheel")) {
            plugin.getConfig().set("roll.style", style);
            for (int k = 0; k < what.length; k++) {
                for (int when : new int[]{2, 40, 110, 190}) {
                    Human a = s.join("Trouble", 0, 0);
                    s.ticks(35);
                    a.health = 20;
                    if (pm.isRolling(a.p) || !plugin.rolls().start(a.p, when == 190 ? Power.EREBUS : null)) check(style + ": the roll begins", false);
                    Power got = pm.get(a.p);
                    s.ticks(when);
                    boolean still = pm.isRolling(a.p);
                    switch (k) {
                        case 0 -> a.p.teleport(new Location(s.other, 0, 64, 0));
                        case 1 -> a.kill();
                        case 2 -> a.quit();
                        case 3 -> a.set.put("GameMode", GameMode.SPECTATOR);
                        case 4 -> plugin.getConfig().set("plugin.enabled", false);
                        case 5 -> plugin.getConfig().set("disabled-worlds", List.of("world"));
                        case 6 -> plugin.getConfig().set("vfx.real-light", false);
                        default -> s.call(new org.bukkit.event.player.PlayerResourcePackStatusEvent(a.p, UUID.nameUUIDFromBytes("mythicpowers:sounds".getBytes()), org.bukkit.event.player.PlayerResourcePackStatusEvent.Status.DISCARDED));
                    }
                    s.ticks(20);
                    if (k == 1) s.respawn(a, 9, 9);
                    s.ticks(1200);
                    String name = style + ", " + what[k] + " after " + when + " ticks" + (still ? "" : " (it was over)");
                    check(name + ": it is over", !pm.isRolling(a.p));
                    plugin.getConfig().set("plugin.enabled", true);
                    plugin.getConfig().set("disabled-worlds", List.of());
                    plugin.getConfig().set("vfx.real-light", true);
                    s.ticks(150);
                    check(name + ": nothing is left: " + s.effects() + ", " + a.bars.size() + " bars", s.effects() <= 2 && (k == 2 || a.bars.isEmpty()));
                    check(name + ": they have the power it was for: " + pm.get(a.p) + ", " + got, pm.get(a.p) == got);
                    quiet(name);
                    if (k != 2) a.quit();
                    a.set.clear();
                    s.ticks(5);
                }
            }
        }
        plugin.getConfig().set("roll.style", "cards");
        // a villager, a horse, an item frame next to somebody who rolls
        Human a = s.join("Roller", 0, 0);
        s.ticks(5);
        Thing horse = s.mob(1, 1);
        plugin.rolls().start(a.p, null);
        s.ticks(5);
        PlayerInteractEntityEvent on = s.call(new PlayerInteractEntityEvent(a.p, horse.entity, EquipmentSlot.HAND));
        check("somebody who rolls can't get on a horse", on.isCancelled());
        s.things.remove(horse);
        a.quit();
        s.ticks(5);
        // somebody who joins while they look at the "You died!" screen
        plugin.getConfig().set("roll.on-first-join", true);
        Human d = s.join("Ghost", 0, 0);
        d.health = 0;
        s.ticks(200);
        check("a first roll waits for somebody who is dead", !pm.isRolling(d.p) && !pm.has(d.p));
        s.respawn(d, 0, 0);
        s.ticks(60);
        check("...and begins when they are back", pm.isRolling(d.p));
        d.quit();
        plugin.getConfig().set("roll.on-first-join", false);
        s.ticks(5);
        quiet("rolls");
    }

    /** Leaving and coming back doesn't end a silence (2.7.0). */
    private static void silence() {
        Human a = mage("Silent", 0, 0, Power.EMBER);
        pm.silence(a.p, 200);
        a.quit();
        a = s.join("Silent", 0, 0);
        check("still silenced after coming back: " + pm.silenceRemaining(a.p), pm.silenceRemaining(a.p) > 8);
        check("...so nothing can be cast", !cast(a, 1));
        a.quit();
        quiet("silence");
    }

    /** A key that can't cast says why, and the bar stays. */
    private static void keys() {
        Human a = mage("Ann", 0, 0, Power.EMBER);
        s.ticks(10);
        cast(a, 1);
        s.ticks(4);
        a.forget();
        pm.cast(a.p, 1);
        s.ticks(20);
        check("too early: the bar is still there: " + a.hotbar.get(0), a.hotbar.stream().noneMatch(l -> l.contains("cooldown")) && !a.hotbar.isEmpty());
        a.forget();
        pm.setHud(a.p, false);
        pm.cast(a.p, 1);
        s.ticks(4);
        check("too early without the bar: in words " + a.hotbar, a.sees("is on cooldown"));
        pm.setHud(a.p, true);
        s.slowly(24);
        a.set.put("GameMode", GameMode.SPECTATOR);
        a.forget();
        s.ticks(60);
        check("no bar for a spectator", a.hotbar.isEmpty());
        a.set.put("GameMode", GameMode.SURVIVAL);
        // a kill is news at the top of the screen
        pm.setKills(a.p, 1);
        Human b = mage("Bob", 0, 3, Power.GLACIER);
        b.health = 0.5;
        b.p.damage(5, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.MAGIC).withCausingEntity(a.p).withDirectEntity(a.p).build());
        s.ticks(2);
        check("a kill: " + a.bars.stream().map(x -> MiniServer.plain(x.name()) + " " + x.progress()).toList(), a.bars.size() == 1 && MiniServer.plain(a.bars.get(0).name()).contains("2/5")
                && Math.abs(a.bars.get(0).progress() - 0.4) < 0.01);
        s.ticks(120);
        check("...which goes by itself", a.bars.isEmpty());
        s.respawn(b, 0, 3);
        b.quit();
        a.quit();
        s.ticks(5);
        quiet("keys");
    }

    /** Presses F this often, with or without sneaking. @return true if one of them swapped what they hold, like in Minecraft */
    private static boolean tapF(Human h, int times, boolean sneak) {
        boolean swapped = false;
        if (sneak) {
            h.set.put("Sneaking", true);
            s.call(new org.bukkit.event.player.PlayerToggleSneakEvent(h.p, true));
        }
        for (int i = 0; i < times; i++) {
            s.slowly(2);
            swapped |= !s.call(new org.bukkit.event.player.PlayerSwapHandItemsEvent(h.p, new ItemStack(Material.DIAMOND_SWORD), new ItemStack(Material.SHIELD))).isCancelled();
        }
        s.slowly(12);
        if (sneak) {
            h.set.put("Sneaking", false);
            s.call(new org.bukkit.event.player.PlayerToggleSneakEvent(h.p, false));
        }
        return swapped;
    }

    /** Hold Shift and tap F one, two or three times. */
    private static void pressing() {
        Human a = mage("Ann", 0, 0, Power.EMBER);
        a.look(0, 20);
        for (int taps = 1; taps <= 3; taps++) {
            pm.resetCooldowns(a.p);
            boolean swapped = tapF(a, taps, true);
            for (int slot = 1; slot <= 3; slot++) check(taps + " taps: ability " + slot + " is " + (slot == taps ? "cast" : "not cast"), pm.remaining(a.p, slot) > 0 == (slot == taps));
            check(taps + " taps: the hands stay as they are", !swapped);
            s.ticks(200);
        }
        pm.resetCooldowns(a.p);
        check("F alone swaps hands, like in Minecraft", tapF(a, 1, false) && pm.remaining(a.p, 1) == 0);
        // somebody without a power, and where powers are off
        plugin.getConfig().set("disabled-worlds", List.of("world"));
        check("Shift + F swaps hands where powers are off", tapF(a, 1, true) && pm.remaining(a.p, 1) == 0);
        plugin.getConfig().set("disabled-worlds", List.of());
        a.quit();
        s.ticks(300);
        quiet("pressing keys");
    }

    private static void slay(Human killer, Human victim) {
        victim.health = 0.5;
        victim.p.damage(5, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.MAGIC).withCausingEntity(killer.p).withDirectEntity(killer.p).build());
        s.respawn(victim, 0, 3);
    }

    /** Player kills unlock the second ability and the ultimate, each player only once in a while. */
    private static void kills() {
        Human a = mage("Slayer", 0, 0, Power.EMBER);
        pm.setKills(a.p, 0);
        List<Human> others = new ArrayList<>();
        for (int i = 0; i < 20; i++) others.add(mage("Victim" + i, 0, 3, Power.GLACIER));
        check("at first only ability 1", cast(a, 1) && !cast(a, 2) && !cast(a, 3));
        for (int i = 0; i < 20; i++) {
            if (i == 5) check("5 kills: ability 2", cast(a, 2) && !cast(a, 3));
            a.forget();
            slay(a, others.get(i));
            if (i == 4) check("...and it says so: " + a.titles + a.chat, a.sees("Firebreath"));
            if (i == 2) {
                slay(a, others.get(i));
                check("the same player again doesn't count: " + pm.kills(a.p), pm.kills(a.p) == 3 && a.sees("too recently"));
            }
        }
        check("20 kills: " + pm.kills(a.p) + ", the ultimate", pm.kills(a.p) == 20 && cast(a, 3));
        check("a streak of 20 on the bar", plugin.stats().streak(a.p) == 20);
        a.kill();
        check("...which ends when they die", plugin.stats().streak(a.p) == 0 && pm.kills(a.p) == 20);
        s.respawn(a, 0, 0);
        for (Human o : others) o.quit();
        a.quit();
        s.ticks(300);
        quiet("kills");
    }

    /** Whom you trust your abilities never hurt or move. */
    private static void trust() {
        Human a = mage("Ann", 0, 0, Power.EMBER), b = s.join("Bob", 0, 5);
        a.look(0, 12);
        s.run(a, "trust", "Bob");
        int hurt = 0, moved = 0;
        for (Power power : Power.values()) {
            for (int slot = 1; slot <= 3; slot++) {
                give(a, power);
                a.put(new Location(s.world, 0, 64, 0, 0, 12));
                s.respawn(b, 0, 5);
                b.v.zero();
                cast(a, slot);
                s.ticks(110);
                if (b.health < 20) hurt++;
                if (b.at().distance(new Location(s.world, 0, 64, 5)) > 0.6) moved++;
            }
        }
        check("every ability at somebody who is trusted: " + hurt + " hurt them, " + moved + " moved them", hurt == 0 && moved == 0);
        s.run(a, "untrust", "Bob");
        give(a, Power.EMBER);
        a.put(new Location(s.world, 0, 64, 0, 0, 12));
        s.respawn(b, 0, 5);
        cast(a, 1);
        s.ticks(30);
        check("and after /power untrust they are hurt again", b.health < 20);
        a.quit();
        b.quit();
        s.ticks(300);
        quiet("trust");
    }

    /** The /power screen (2.8.0): every button is on its place, does what it says, and the same without the resource pack. */
    private static void powerScreen() {
        for (boolean dark : new boolean[]{true, false}) {
            String look = dark ? "the /power screen" : "the grey /power menu";
            plugin.getConfig().set("hud.menus", dark);
            Human a = mage("Screen", 0, 0, Power.EREBUS);
            s.ticks(80);
            s.run(a);
            s.ticks(2);
            ItemStack[] slots = MiniServer.menu(a).slots();
            Map<Integer, String> want = Map.of(4, "Void", 2, "Passive", 6, "Controls", 19, pm.spec(Power.EREBUS, pm.chosen(a.p, 1)).name(), 22, pm.spec(Power.EREBUS, pm.chosen(a.p, 2)).name(),
                    25, pm.spec(Power.EREBUS, pm.chosen(a.p, 3)).name(), 45, "Skill bar", 47, "Trusted Players", 49, "Power Codex", 53, "Close");
            for (Map.Entry<Integer, String> e : want.entrySet()) {
                ItemStack it = slots[e.getKey()];
                check(look + ": button " + e.getKey() + " is " + e.getValue() + ", not " + (it == null ? "nothing" : MiniServer.name(it)), it != null && MiniServer.name(it).toLowerCase(java.util.Locale.ROOT).contains(e.getValue().toLowerCase(java.util.Locale.ROOT)));
            }
            if (dark) for (int i = 0; i < 54; i++) check(look + " has nothing at " + i, want.containsKey(i) || slots[i] == null);
            String title = MiniServer.title(a);
            check(look + ": its title: " + title, title.contains("Void Power") && title.contains("KILLS") == dark && title.contains("DEVOURER") == dark);
            boolean view = pm.orbView(a.p);
            press(a, 4, ClickType.LEFT);
            s.ticks(2);
            check(look + ": a click on the orb hides it from its own player", pm.orbView(a.p) != view && MiniServer.title(a).contains("Void Power"));
            press(a, 4, ClickType.LEFT);
            s.ticks(2);
            check(look + ": and another one shows it again", pm.orbView(a.p) == view);
            press(a, 6, ClickType.LEFT);
            s.ticks(2);
            check(look + ": the mouse opens the keys: " + MiniServer.title(a), MiniServer.title(a).contains("Keybinds"));
            s.run(a);
            s.ticks(2);
            press(a, 49, ClickType.LEFT);
            s.ticks(2);
            check(look + ": the book opens the codex: " + MiniServer.title(a), MiniServer.title(a).contains("Codex"));
            // while an ability recharges its button says so, on the same place, and it stays up to date by itself
            s.run(a);
            s.ticks(2);
            pm.cast(a.p, 1);
            s.ticks(30);
            check(look + " is still open and up to date", MiniServer.menu(a) != null && MiniServer.menu(a).slots()[19] != null);
            // who still has to choose an ability: a click on its card opens the choice
            a.p.closeInventory();
            plugin.getConfig().set("choices.enabled", true);
            pm.clearChoices(a.p);
            s.run(a);
            s.ticks(2);
            if (dark) check(look + " says that they can choose: " + MiniServer.title(a), MiniServer.title(a).contains("CHOOSE"));
            check(look + ": every ability there is", MiniServer.menu(a).slots()[46] != null);
            press(a, 19, ClickType.LEFT);
            s.ticks(2);
            check(look + ": a click on an empty card opens the choice: " + MiniServer.title(a), !MiniServer.title(a).contains("Void Power") && MiniServer.menu(a) != null);
            plugin.getConfig().set("choices.enabled", false);
            // and a locked one says how many kills it takes
            a.p.closeInventory();
            pm.setKills(a.p, 1);
            s.run(a);
            s.ticks(2);
            if (dark) check(look + ": locked abilities say how many kills: " + MiniServer.title(a), MiniServer.title(a).contains("1/" + pm.requiredKills(Power.EREBUS, 3)));
            quiet(look);
            a.p.closeInventory();
            a.quit();
            s.ticks(10);
        }
        plugin.getConfig().set("hud.menus", true);
    }

    private static void press(Human h, int slot, ClickType click) {
        s.call(new InventoryClickEvent(h.view, InventoryType.SlotType.CONTAINER, slot, click, InventoryAction.PICKUP_ALL));
    }

    /** Clicks on everything in every menu, for long, and nothing can ever be taken out. */
    private static void menus() {
        Random random = new Random(7);
        ClickType[] clicks = {ClickType.LEFT, ClickType.LEFT, ClickType.LEFT, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.NUMBER_KEY, ClickType.DROP, ClickType.DOUBLE_CLICK};
        Map<String, Integer> seen = new TreeMap<>();
        for (int round = 0; round < 2; round++) {
            Human a = mage("Menu" + round, 0, 0, Power.EREBUS);
            a.op = round == 1;
            Human b = mage("Bob", 0, 3, Power.EMBER);
            boolean taken = false, put = false;
            // (in the first round without the dark look of 2.7.0, like for players without the resource pack)
            plugin.getConfig().set("hud.menus", round == 1);
            int empty = 0;
            List<String[]> doors = List.of(new String[]{}, new String[]{"keybinds"}, new String[]{"trust"}, new String[]{"recipe"}, new String[]{"config"}, new String[]{"settings"},
                    new String[]{"config", "power", "erebus"}, new String[]{"config", "search", "damage"}, new String[]{"config", "changes"}, new String[]{"config", "problems"}, new String[]{"config", "hud"});
            for (int i = 0; i < (round == 0 ? 500 : 1800); i++) {
                if (MiniServer.menu(a) == null) {
                    if (pm.isRolling(a.p)) s.ticks(400);
                    if (!pm.has(a.p)) give(a, Power.EREBUS);
                    s.run(a, doors.get(random.nextInt(doors.size())));
                    s.ticks(2);
                    continue;
                }
                seen.merge(MiniServer.title(a).replaceAll("[\\uE000-\\uF8FF]", "").replaceAll("[0-9/]+", "#").trim(), 1, Integer::sum);
                for (ItemStack x : MiniServer.menu(a).slots()) if (x == null) empty++;
                // nothing of theirs can be put into a menu either: with shift from their own things, with a number key, or by drawing
                ClickType with = clicks[random.nextInt(clicks.length)];
                InventoryClickEvent own = new InventoryClickEvent(a.view, InventoryType.SlotType.CONTAINER, 54 + random.nextInt(36), with, InventoryAction.MOVE_TO_OTHER_INVENTORY);
                InventoryDragEvent drag = new InventoryDragEvent(a.view, null, new ItemStack(Material.DIRT), false, Map.of(random.nextInt(54), new ItemStack(Material.DIRT)));
                String was = MiniServer.title(a);
                s.call(own);
                s.call(drag);
                if (!own.isCancelled() || !drag.isCancelled()) {
                    if (!put) System.out.println("  something can be put into \"" + was + "\" (" + own.isCancelled() + ", " + drag.isCancelled() + ")");
                    put = true;
                }
                if (MiniServer.menu(a) == null) continue;
                int slot = random.nextInt(MiniServer.menu(a).slots().length);
                ItemStack it = MiniServer.menu(a).slots()[slot];
                if (it == null || MiniServer.name(it).isBlank()) continue;
                InventoryClickEvent e = new InventoryClickEvent(a.view, InventoryType.SlotType.CONTAINER, slot, clicks[random.nextInt(clicks.length)], InventoryAction.PICKUP_ALL);
                s.call(e);
                if (!e.isCancelled()) taken = true;
                s.ticks(2);
                if (!s.problems().isEmpty()) System.out.println("  after a click on \"" + MiniServer.name(it) + "\"");
                quiet("a click in a menu");
            }
            check("nothing can be taken out of a menu", !taken);
            check("nothing can be put into one", !put);
            check(round == 0 ? "the old look has glass between the buttons" : "the dark look has nothing between the buttons", (empty > 0) == (round == 1 && plugin.sounds().skillBar(a.p)));
            b.quit();
            a.quit();
            s.ticks(10);
        }
        check("the menus were all open: " + seen.keySet(), seen.size() > 25);
        System.out.println("  " + seen.size() + " different menus were open");
    }

    /** Every command, right and wrong, by players and admins. */
    private static void commands() {
        Random random = new Random(3);
        plugin.reloadAll();
        Human a = mage("Ann", 0, 0, Power.EMBER);
        Human b = mage("Bob", 0, 3, Power.GLACIER);
        List<String> first = List.of("help", "info", "list", "cast", "choose", "keybinds", "trust", "untrust", "trusted", "hud", "orb", "roll", "recipe", "pack", "version", "stats", "top", "reroll", "set",
                "reset", "resetcd", "resetpicks", "kills", "reload", "settings", "givecard", "config", "plugin", "nonsense", "keys", "sounds");
        List<String> more = List.of("Bob", "Ann", "Nobody", "1", "2", "3", "99", "-5", "x", "erebus", "ember", "set", "on", "off", "toggle", "list", "enable", "disable", "world", "keys", "kills", "streak",
                "damage", "hud", "power", "search", "status", "");
        for (int round = 0; round < 2; round++) {
            a.op = round == 1;
            for (int i = 0; i < 700; i++) {
                List<String> words = new ArrayList<>(List.of(first.get(random.nextInt(first.size()))));
                for (int k = random.nextInt(4); k > 0; k--) words.add(more.get(random.nextInt(more.size())));
                String[] line = words.toArray(String[]::new);
                s.run(a, line);
                try {
                    s.power.getTabCompleter().onTabComplete(a.p, s.power, "power", line);
                } catch (RuntimeException ex) {
                    s.errors.add(ex);
                }
                if (i % 9 == 0) s.ticks(3);
                quiet("/power " + String.join(" ", words));
            }
        }
        a.op = true;
        s.run(a, "plugin", "on");
        s.run(a, "settings", "enable", "world");
        s.ticks(900);
        a.forget();
        pm.setHudKeys(a.p, true);
        s.run(a, "hud", "keys");
        check("/power hud keys: " + a.chat, a.sees("keys") && !pm.hudKeys(a.p));
        a.forget();
        s.run(a, "stats", "bOB");
        check("/power stats knows how a name is written: " + a.chat.get(0), a.sees("Statistics of Bob"));
        b.health = 0;
        a.forget();
        s.run(a, "reroll", "Bob");
        check("/power reroll for somebody who is dead: " + a.chat, a.sees("is dead right now") && !pm.isRolling(b.p));
        s.respawn(b, 0, 3);
        b.quit();
        quiet("commands");
    }

    /** The server stops or reloads: no menu stays open, no effect stays, a used card comes back (2.7.0). */
    private static void stop(Path home) throws Exception {
        Human a = s.join("Ann", 0, 0);
        give(a, Power.EREBUS);
        s.run(a);
        s.ticks(2);
        check("a menu is open: " + MiniServer.title(a), MiniServer.menu(a) != null);
        Human c = mage("Card", 5, 5, Power.EMBER);
        c.bag.slots()[0] = plugin.rerollCard().create(1);
        click(c, Action.RIGHT_CLICK_AIR, null, EquipmentSlot.HAND);
        s.ticks(3);
        Human r = s.join("Roller", 9, 9);
        plugin.rolls().start(r.p, null);
        s.ticks(20);
        s.stop();
        check("the menu is closed", MiniServer.menu(a) == null);
        check("the card is back", c.bag.count(plugin.rerollCard().create(1).getType()) == 1);
        check("no effect stays: " + s.effects(), s.effects() == 0);
        check("no bar stays", r.bars.isEmpty() && a.bars.isEmpty());
        check("the statistics are saved", Files.exists(home.resolve("stats.yml")));
        quiet("stopping");
    }
}
