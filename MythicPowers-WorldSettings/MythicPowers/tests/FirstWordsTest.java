package com.mythicpowers.chat;

import com.mythicpowers.MythicPowers;
import com.mythicpowers.config.ConfigCheck;
import com.mythicpowers.fx.Aura;
import com.mythicpowers.power.Power;
import com.mythicpowers.power.PowerManager;
import com.mythicpowers.power.Rarity;
import com.mythicpowers.test.Fake;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentLike;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** The first words of every power on a small imitation of a server (FakeRegistries), and the upgrade of older config.yml files. */
public final class FirstWordsTest {

    private static int ok, bad;

    private static void check(String what, boolean good) {
        if (good) ok++;
        else {
            bad++;
            System.out.println("  FAIL  " + what);
        }
    }

    // ---------------------------------------------------------------- the server's clock

    private record Job(int id, long[] at, long every, Runnable what) {}

    private static final List<Job> JOBS = new CopyOnWriteArrayList<>();
    private static long tick;
    private static int ids;

    private static BukkitTask later(Runnable what, long in, long every) {
        Job job = new Job(++ids, new long[]{tick + Math.max(1, in)}, every, what);
        JOBS.add(job);
        return Fake.of(BukkitTask.class, Map.of("cancel", a -> JOBS.remove(job), "getTaskId", a -> job.id));
    }

    private static void ticks(int n) {
        for (int i = 0; i < n; i++) {
            tick++;
            for (Job j : JOBS) {
                if (j.at[0] > tick || !JOBS.contains(j)) continue;
                if (j.every > 0) j.at[0] = tick + j.every;
                else JOBS.remove(j);
                j.what.run();
            }
        }
    }

    // ---------------------------------------------------------------- a player who writes down what they see

    private static final List<Player> ONLINE = new CopyOnWriteArrayList<>();
    private static final World WORLD = Fake.of(World.class, Map.of("getName", a -> "world"));

    private static final class Human {
        final List<String> chat = new ArrayList<>();
        final List<String> screen = new ArrayList<>();
        final List<Component> raw = new ArrayList<>();
        final List<Float> voice = new ArrayList<>();
        final UUID id = UUID.randomUUID();
        boolean allowed = true;
        final Player p;

        Human(String name) {
            Map<Object, Object> data = new HashMap<>();
            PersistentDataContainer pdc = Fake.of(PersistentDataContainer.class, Map.of("get", a -> data.get(a[0]), "has", a -> data.containsKey(a[0]),
                    "set", a -> data.put(a[0], a[2]), "remove", a -> data.remove(a[0])));
            Map<String, Fake.Does> does = new HashMap<>();
            Player[] me = new Player[1];
            does.put("getUniqueId", a -> id);
            does.put("getName", a -> name);
            does.put("isOnline", a -> ONLINE.contains(me[0]));
            does.put("getWorld", a -> WORLD);
            does.put("getLocation", a -> new Location(WORLD, 0, 64, 0));
            does.put("getPersistentDataContainer", a -> pdc);
            does.put("hasPermission", a -> allowed && a[0].equals(PowerManager.USE_PERMISSION));
            does.put("sendMessage", a -> {
                Component c = ((ComponentLike) a[a.length - 1]).asComponent();
                raw.add(c);
                chat.add(plain(c));
                return null;
            });
            does.put("showTitle", a -> screen.add(plain(((Title) a[0]).subtitle())));
            does.put("playSound", a -> voice.add((Float) a[a.length - 1]));
            me[0] = p = Fake.of(Player.class, does);
            ONLINE.add(p);
        }

        void clear() {
            chat.clear();
            screen.clear();
            raw.clear();
            voice.clear();
        }
    }

    private static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }

    private static boolean clicks(Component c) { return c.clickEvent() != null || c.children().stream().anyMatch(FirstWordsTest::clicks); }

    /** How many messages from this one on are one of these lines (every part of a line is one message), or -1. */
    private static int line(List<String> chat, int from, List<String> some) {
        for (String l : some) {
            String[] parts = l.split(" // ");
            boolean same = from >= 0 && chat.size() >= from + parts.length;
            for (int i = 0; i < parts.length && same; i++) {
                same = chat.get(from + i).matches(".* » " + Pattern.quote(parts[i]).replaceAll("\\{[a-z]+}", "\\\\E.+\\\\Q"));
            }
            if (same) return parts.length;
        }
        return -1;
    }

    /** True if the power said just what it should: a line of its rarity, one about the old power (if there was one), one of its own. */
    private static boolean right(Lines lines, List<String> chat, Power power, Power before) {
        String rank = power.rarity().label().toLowerCase(Locale.ROOT);
        int first = line(chat, 0, lines.get(rank, "meet")), old = 0;
        if (before != null) {
            int more = Integer.compare(before.rarity().stars(), power.rarity().stars());
            old = line(chat, first, lines.get(rank, more > 0 ? "meetmore" : more < 0 ? "meetless" : "meetequal"));
            if (old < 0) return false;
        }
        int own = line(chat, first + old, lines.get(power.displayName().toLowerCase(Locale.ROOT), "meet"));
        return first > 0 && own > 0 && first + old + own == chat.size();
    }

    private static FirstWords words;
    private static MythicPowers plugin;

    /** What a player hears who gets this power (and had that one before, or none). */
    private static void get(Human h, Power power, Power before) {
        plugin.powers().set(h.p, before);
        if (before == null) words.forget(h.p);
        h.clear();
        plugin.powers().set(h.p, power);
        words.meet(h.p, power);
        ticks(1500);
    }

    public static void main(String[] args) throws Exception {
        Path home = Files.createTempDirectory(Path.of(args[0]), "server");
        Path res = Path.of(args[1]);
        List<String> log = new ArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { log.add(r.getLevel() + " " + r.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        BukkitScheduler clock = Fake.of(BukkitScheduler.class, Map.of("runTask", a -> later((Runnable) a[1], 1, 0),
                "runTaskLater", a -> later((Runnable) a[1], (Long) a[2], 0), "runTaskTimer", a -> later((Runnable) a[1], (Long) a[2], (Long) a[3]),
                "cancelTask", a -> JOBS.removeIf(j -> j.id == (Integer) a[0])));
        Server server = Fake.of(Server.class, Map.of("getScheduler", a -> clock, "getOnlinePlayers", a -> List.copyOf(ONLINE), "getLogger", a -> logger,
                "isPrimaryThread", a -> true));
        Fake.put(Bukkit.class, "server", server);
        Field unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        plugin = (MythicPowers) unsafe.getType().getMethod("allocateInstance", Class.class).invoke(unsafe.get(null), MythicPowers.class);
        PluginDescriptionFile about;
        try (InputStream in = Files.newInputStream(res.resolve("plugin.yml"))) {
            about = new PluginDescriptionFile(in);
        }
        File file = home.resolve("config.yml").toFile();
        for (Map.Entry<String, Object> e : Map.of("description", about, "pluginMeta", about, "classLoader", FirstWordsTest.class.getClassLoader(), "dataFolder",
                home.toFile(), "configFile", file, "logger", logger, "server", server, "isEnabled", true, "configProblems", List.of()).entrySet()) {
            Fake.put(plugin, e.getKey(), e.getValue());
        }
        check("plugin.yml has no /chat and doesn't wait for a voice chat", about.getCommands().keySet().equals(Set.of("power")) && !about.getSoftDepend().contains("voicechat"));

        check("plugin.yml counts the powers right: " + about.getDescription(), about.getDescription().contains("one of " + Power.values().length + " mythic powers"));

        // ------------------------------------------------------------ config.yml: a new one, and the ones that older versions made
        Path fresh = res.resolve("config.yml");
        YamlConfiguration shipped = YamlConfiguration.loadConfiguration(fresh.toFile());
        check("the new config.yml has the four settings, and nothing about talking", shipped.getInt("config-version") == 57 && !shipped.contains("chat")
                && shipped.getConfigurationSection("first-words").getKeys(false).equals(Set.of("enabled", "on-screen", "sound", "orb-speaks")));
        start(fresh, file, false, false);
        FileConfiguration cfg = plugin.getConfig();
        check("a new server: no problems: " + problems(cfg), problems(cfg).isEmpty());
        check("...with the skill bar", "tiles".equals(cfg.getString("hud.style")) && cfg.getBoolean("hud.keys") && "top".equals(cfg.getString("hud.news")));
        check("...and the powers speak", cfg.getBoolean("first-words.enabled") && cfg.getBoolean("first-words.on-screen") && cfg.getBoolean("first-words.sound")
                && cfg.getBoolean("first-words.orb-speaks"));
        // what a new file looks like with the same settings changed: every upgraded one should look exactly like that
        String same = start(fresh, file, true, false);
        for (int i = 2; i < args.length; i++) {
            Path was = Path.of(args[i]);
            YamlConfiguration old = YamlConfiguration.loadConfiguration(was.toFile());
            boolean talks = old.contains("chat");
            for (boolean talkless : talks ? new boolean[]{false, true} : new boolean[]{false}) {
                String from = was.getFileName() + " (" + (talkless ? "before there was a chat section" : "config-version " + old.getInt("config-version")) + "): ";
                // (2.7.0 had the skill bar already, and 2.8.0 the real light)
                boolean bar = old.getInt("config-version") >= 55, light = old.getInt("config-version") >= 56;
                check(from + "is an old one", old.getInt("config-version") < (talks ? 54 : 57) && old.contains("chat.first-words") == talks && old.contains("first-words") != talks
                        && (bar ? "tiles" : "compact").equals(old.getString("hud.style")) && old.contains("hud.keys") == bar && old.contains("hud.news") == bar
                        && old.contains("vfx.real-light") == light && old.contains("vfx.aura-orb-own-view") == light
                        && old.getString("sounds.prompt").endsWith(light ? "(about 5 MB)." : "(about 3 MB).") && old.getInt("rarity-weights.COMMON") == 40);
                String text = start(was, file, true, talkless);
                cfg = plugin.getConfig();
                String general = text.substring(0, text.indexOf("\npowers:"));
                check(from + "upgraded", cfg.getInt("config-version") == 57);
                check(from + "it gets the real light, the orb in its player's view and the pack's new size", cfg.getBoolean("vfx.real-light") && cfg.getBoolean("vfx.aura-orb-own-view")
                        && cfg.getString("sounds.prompt").endsWith("(about 4 MB).") && general.contains("  real-light: true\n") && general.contains("  aura-orb-own-view: true\n"));
                check(from + "it gets the skill bar", "tiles".equals(cfg.getString("hud.style")) && cfg.getBoolean("hud.keys") && "top".equals(cfg.getString("hud.news")));
                check(from + "the owner's settings stay", cfg.getBoolean("first-words.sound") == talkless && cfg.getBoolean("first-words.on-screen") == talkless
                        && cfg.getBoolean("first-words.enabled") && cfg.getBoolean("first-words.orb-speaks") && cfg.getInt("unlock.ultimate-kills") == 33);
                check(from + "nothing about talking or ascending is left", !cfg.contains("chat") && !cfg.contains("ascension")
                        && text.lines().noneMatch(l -> l.toLowerCase(Locale.ROOT).matches(".*(/chat|microphone|ascen|voice chat|talk to|talking).*")));
                check(from + "first-words is above the powers, and explained", general.contains("#  17. FIRST WORDS") && general.contains("\nfirst-words:\n")
                        && general.contains("#    17. first-words"));
                check(from + "the twenty powers of 1.40.0 are gone: " + left(cfg, text), left(cfg, text).isEmpty());
                check(from + "a copy of the old file is kept", Files.exists(home.resolve("config-before-2.9.yml")) && Files.readString(home.resolve("config-before-2.9.yml")).equals(OLD_FILE[0]));
                Files.deleteIfExists(home.resolve("config-before-2.9.yml"));
                check(from + "no problems: " + problems(cfg), problems(cfg).isEmpty());
                String first = difference(text, talkless ? same.replace("  on-screen: false", "  on-screen: true").replace("  sound: false\n  # true = the orb", "  sound: true\n  # true = the orb") : same);
                check(from + "looks like a new file with the same settings: " + first, first == null);
                plugin.reloadConfig();
                plugin.applyDefaults();
                check(from + "the next start changes nothing", Files.readString(file.toPath()).equals(text));
            }
            for (String style : List.of("classic", "full")) {
                old = YamlConfiguration.loadConfiguration(was.toFile());
                old.set("hud.style", style);
                old.save(file);
                plugin.reloadConfig();
                plugin.applyDefaults();
                check(was.getFileName() + ": hud.style: " + style + " was picked by its owner, so it stays", style.equals(plugin.getConfig().getString("hud.style")));
            }
            for (String off : talks ? List.of("chat.enabled", "chat.first-words") : List.<String>of()) {
                old = YamlConfiguration.loadConfiguration(was.toFile());
                old.set(off, false);
                old.save(file);
                plugin.reloadConfig();
                plugin.applyDefaults();
                check(was.getFileName() + ": " + off + " was false, so the powers stay silent", !plugin.getConfig().getBoolean("first-words.enabled", true));
            }
        }
        for (int i = 2; i < args.length; i++) weights(Path.of(args[i]), file);
        start(fresh, file, false, false);

        // ------------------------------------------------------------ the words
        Fake.put(plugin, "powers", new PowerManager(plugin));
        Fake.put(plugin, "aura", new Aura(plugin));
        words = new FirstWords(plugin);
        Fake.put(plugin, "firstWords", words);
        JOBS.clear();
        Lines lines = new Lines();
        lines.read(Files.readString(res.resolve("chat/first-words.js")));
        for (String rank : List.of("common", "rare", "epic", "legendary", "mythic", "voidborn")) {
            check(rank + " has everything", lines.get(rank, "meet").size() >= 6 && lines.get(rank, "meetequal").size() >= 2
                    && (rank.equals("common") || lines.get(rank, "meetless").size() >= 2) && (rank.equals("voidborn") || lines.get(rank, "meetmore").size() >= 2));
        }
        Human mia = new Human("Mia");
        Power[] all = Power.values();
        // (an orb at her side, to see whether it moves)
        Class<?> beside = Class.forName("com.mythicpowers.fx.Aura$Beside");
        Object orb = unsafe.getType().getMethod("allocateInstance", Class.class).invoke(unsafe.get(null), beside);
        @SuppressWarnings("unchecked") Map<UUID, Object> orbs = (Map<UUID, Object>) Fake.get(plugin.aura(), "orbs");
        orbs.put(mia.id, orb);
        double[] deep = new double[8], many = new double[8];
        for (Power power : all) {
            String id = power.displayName().toLowerCase(Locale.ROOT);
            check(id + " has its own words", List.of("meet", "you", "sound", "nature").stream().noneMatch(t -> lines.get(id, t).isEmpty()));
            // often enough to hear every line of it, after every rarity
            for (int i = 0; i < 14; i++) {
                Power before = i == 0 ? null : all[(power.ordinal() * 7 + i * 11) % all.length];
                if (before == power) before = null;
                get(mia, power, before);
                String said = String.join(" / ", mia.chat);
                check(id + " speaks: " + said, mia.chat.size() >= (before == null ? 2 : 3) && mia.chat.stream().allMatch(l -> l.contains(power.displayName() + " » ") && !l.endsWith("» ")));
                check(id + " leaves nothing open: " + said, !said.matches(".*[{}\\[\\]|\\\\].*") && !said.contains("//") && !said.contains("/chat") && !said.contains("null"));
                check(id + " says the right thing after " + before + ": " + said, right(lines, mia.chat, power, before));
                check(id + " on the screen, short enough", mia.screen.size() >= mia.chat.size() && mia.screen.stream().allMatch(l -> !l.isBlank() && l.length() <= 38));
                check(id + " can't be answered", mia.raw.stream().noneMatch(FirstWordsTest::clicks));
                check(id + " has one voice, once for every sentence", mia.voice.size() == mia.chat.size() && new HashSet<>(mia.voice).size() == 1);
            }
            deep[power.rarity().stars()] += mia.voice.get(0);
            many[power.rarity().stars()]++;
        }
        double last = 9;
        for (int i = 0; i < deep.length; i++) {
            if (many[i] == 0) continue;
            check("the rarer, the deeper", deep[i] / many[i] < last);
            last = deep[i] / many[i];
        }
        mia.clear();
        ticks(6000);
        check("and after that nothing more", mia.chat.isEmpty() && mia.screen.isEmpty() && JOBS.isEmpty());

        // ------------------------------------------------------------ interrupted, and turned off
        Power ember = Power.fromId("ember"), eclipse = Power.fromId("eclipse");
        plugin.powers().set(mia.p, ember);
        words.meet(mia.p, ember);
        ticks(60);
        check("it waits until the title is gone", mia.chat.isEmpty());
        ticks(30);
        check("...and then it begins", mia.chat.size() == 1);
        mia.clear();
        plugin.powers().set(mia.p, eclipse);
        words.meet(mia.p, eclipse);
        ticks(1500);
        check("rolled again: only the new one speaks", !mia.chat.isEmpty() && mia.chat.stream().allMatch(l -> l.contains("Eclipse » ")) && String.join(" ", mia.chat).contains("Ember"));
        cfg = plugin.getConfig();
        get(mia, ember, null);
        check("with its voice, and its orb moves", mia.voice.size() == mia.chat.size() && (Long) Fake.get(orb, "talkTo") > 0);
        cfg.set("first-words.sound", false);
        cfg.set("first-words.on-screen", false);
        cfg.set("first-words.orb-speaks", false);
        Fake.put(orb, "talkTo", 0L);
        get(mia, ember, null);
        check("only in the chat", !mia.chat.isEmpty() && mia.screen.isEmpty() && mia.voice.isEmpty() && (Long) Fake.get(orb, "talkTo") == 0);
        get(mia, ember, ember);
        check("the same power again has nothing to say about itself: " + mia.chat, right(lines, mia.chat, ember, null));
        mia.clear();
        words.meet(mia.p, ember);
        ticks(90);
        words.meet(mia.p, ember);
        mia.clear();
        ticks(1500);
        check("given twice: it begins again, and doesn't speak twice at once: " + mia.chat, right(lines, mia.chat, ember, null));
        mia.clear();
        words.meet(mia.p, ember);
        ticks(90);
        plugin.powers().setRolling(mia.p, true);
        ticks(1500);
        check("a new roll begins: it stops", mia.chat.size() == 1);
        plugin.powers().setRolling(mia.p, false);
        mia.clear();
        words.meet(mia.p, ember);
        ticks(90);
        plugin.powers().set(mia.p, null);
        ticks(1500);
        check("its power is taken away (/power reset): it stops", mia.chat.size() == 1 && JOBS.isEmpty());
        plugin.powers().set(mia.p, ember);
        words.forget(mia.p);
        mia.clear();
        words.meet(mia.p, ember);
        ticks(90);
        cfg.set("first-words.enabled", false);
        ticks(1500);
        check("turned off while it speaks: it stops", mia.chat.size() == 1 && JOBS.isEmpty());
        cfg.set("first-words.enabled", true);
        mia.allowed = false;
        get(mia, ember, null);
        check("not for a player who may not have powers", mia.chat.isEmpty());
        mia.allowed = true;
        Human tom = new Human("Tom");
        Power glacier = Power.fromId("glacier");
        Set<String> firsts = new HashSet<>();
        for (int i = 0; i < 6; i++) {
            Power now = i % 2 == 0 ? ember : glacier;
            plugin.powers().set(tom.p, now);
            tom.clear();
            words.meet(tom.p, now);
            ticks(1500);
            firsts.add(tom.chat.get(0).replaceAll(".* » ", "").replaceAll("Ember|Glacier", "").replaceAll("\\*.*\\*", ""));
        }
        check("six Commons in a row, and never the same words: " + firsts, firsts.size() == 6);
        plugin.powers().set(tom.p, glacier);
        words.forget(tom.p);
        tom.clear();
        plugin.powers().set(tom.p, null);
        words.forget(tom.p);
        plugin.powers().set(tom.p, eclipse);
        words.meet(tom.p, eclipse);
        ticks(1500);
        check("somebody who left and came back: the old power is forgotten", right(lines, tom.chat, eclipse, null));
        cfg.set("first-words.enabled", false);
        get(mia, ember, null);
        check("turned off", mia.chat.isEmpty());
        cfg.set("first-words.enabled", true);
        cfg.set("disabled-worlds", List.of("world"));
        get(mia, ember, null);
        check("not in a world without powers", mia.chat.isEmpty());
        cfg.set("disabled-worlds", List.of());
        mia.clear();
        words.meet(mia.p, ember);
        words.forget(mia.p);
        ONLINE.remove(mia.p);
        ticks(1500);
        check("a player who left", mia.chat.isEmpty() && JOBS.isEmpty());

        Set<String> warnings = new HashSet<>(log);
        warnings.removeIf(l -> l.startsWith("INFO") || l.contains("reroll-card.material") || l.contains("1 problem in config.yml"));
        check("no errors: " + warnings, warnings.isEmpty());
        System.out.println("first words: " + ok + " passed, " + bad + " failed. One of every rarity, for example:");
        Human sam = new Human("Sam");
        Set<Object> shown = new HashSet<>();
        for (int i = 0; i < all.length; i++) {
            if (!shown.add(all[i].rarity())) continue;
            get(sam, all[i], null);
            System.out.println("    " + all[i].rarity().label() + ", " + all[i].displayName() + ": "
                    + String.join(" / ", sam.chat.stream().map(l -> l.substring(l.indexOf(" » ") + 3)).toList()));
        }
        System.exit(bad == 0 ? 0 : 1);
    }

    /** The server starts with this config.yml. changed = its owner has changed three settings. talkless = the file is from before 2.3.0. */
    private static String start(Path was, File file, boolean changed, boolean talkless) throws Exception {
        YamlConfiguration old = YamlConfiguration.loadConfiguration(was.toFile());
        if (talkless) {
            old.set("chat", null);
            old.set("config-version", 49);
        }
        if (changed) {
            String section = old.contains("chat") ? "chat.first-words-" : "first-words.";
            if (!talkless) {
                old.set(section + "on-screen", false);
                old.set(old.contains("chat") ? "chat.sound" : "first-words.sound", false);
            }
            old.set("unlock.ultimate-kills", 33);
        }
        // (a server's file has the folders of the powers too, which the plugin wrote)
        if (old.getInt("config-version") < 57) {
            for (String power : TWENTY) {
                old.set("powers." + power + ".enabled", true);
                old.set("powers." + power + ".roll-weight", -1.0);
                old.set("powers." + power + ".abilities.1.name", "Something");
            }
        }
        old.save(file);
        OLD_FILE[0] = Files.readString(file.toPath());
        plugin.reloadConfig();
        plugin.applyDefaults();
        return Files.readString(file.toPath());
    }

    /** The powers that 2.9.0 took out: their folders in config.yml, five for each of the first four rarities. */
    private static final List<String> TWENTY = List.of("spore", "hive", "forge", "reef", "crow", "lodestone", "puppeteer", "sandman", "wisp", "ooze", "valkyrie", "siren", "minotaur",
            "wendigo", "clockwork", "leviathan", "cerberus", "gryphon", "behemoth", "manticore");
    /** What the file looked like before the last start. */
    private static final String[] OLD_FILE = {""};

    /** Where one of the twenty is still named in the settings or in an explanation. */
    private static List<String> left(FileConfiguration cfg, String text) {
        return TWENTY.stream().filter(p -> cfg.contains("powers." + p) || java.util.regex.Pattern.compile("\\b" + p + "\\b", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(text.substring(0, text.indexOf("\npowers:"))).find()).toList();
    }

    /** With fewer powers every rarity is as likely as it was, whatever the owner had changed about the chances (2.9.0). */
    private static void weights(Path was, File file) throws Exception {
        List<Map<String, Object>> owners = List.of(Map.of(),
                Map.of("rarity-weights.MYTHIC", 12, "rarity-weights.COMMON", 20.5),
                Map.of("rarity-weights.LEGENDARY", 0, "rarity-weights.RARE", 3, "rarity-weights.EPIC", 0.7),
                Map.of("rarity-weights.SECRET", 10, "powers.wisp.enabled", false, "powers.ooze.enabled", false, "powers.hive.roll-weight", 5.0, "powers.siren.roll-weight", 0.0),
                Map.of("powers.ember.roll-weight", 1.0, "powers.geode.enabled", false, "powers.spore.roll-weight", 400.0),
                Map.of("powers.cipher.enabled", false, "powers.ashborn.enabled", false, "powers.tengu.enabled", false, "powers.drakon.enabled", false, "powers.reaper.roll-weight", 2.0));
        for (Map<String, Object> changed : owners) {
            YamlConfiguration old = YamlConfiguration.loadConfiguration(was.toFile());
            for (String power : TWENTY) old.set("powers." + power + ".enabled", true);
            changed.forEach(old::set);
            old.save(file);
            // how much of a hundred rolls each rarity got until now
            double[] before = new double[Rarity.values().length], after = new double[before.length];
            for (Power p : Power.values()) before[p.rarity().ordinal()] += weight(old, p.id(), p.rarity());
            for (int i = 0; i < TWENTY.size(); i++) before[i / 5] += weight(old, TWENTY.get(i), Rarity.values()[i / 5]);
            double all = 0, secret = Math.min(100, old.getDouble("rarity-weights.SECRET"));
            for (int i = 0; i < before.length - 1; i++) all += before[i];
            for (int i = 0; i < before.length - 1; i++) before[i] *= (100 - secret) / all;
            before[before.length - 1] = secret;
            plugin.reloadConfig();
            plugin.applyDefaults();
            for (Power p : Power.values()) after[p.rarity().ordinal()] += 100 * PowerManager.chance(plugin.getConfig(), p);
            StringBuilder text = new StringBuilder();
            boolean same = true;
            for (int i = 0; i < before.length; i++) {
                text.append(String.format(Locale.US, " %s %.2f %.2f", Rarity.values()[i], before[i], after[i]));
                if (Math.abs(before[i] - after[i]) > 0.12 + 0.01 * before[i]) same = false;
            }
            // (with only Reaper left, and a weight of his own, nobody can take over what the five others counted for)
            check(was.getFileName() + ", " + changed + ": every rarity is as likely as before:" + text, same || changed.containsKey("powers.reaper.roll-weight"));
            if (changed.isEmpty()) check(was.getFileName() + ": the usual weights are whole numbers", OLD_FILE[0] != null
                    && Files.readString(file.toPath()).contains("  COMMON: 73\n") && Files.readString(file.toPath()).contains("  LEGENDARY: 18\n"));
        }
        // a file from before those powers came keeps its own numbers, and gets the new usual ones instead of the old usual ones
        for (boolean own : new boolean[]{false, true}) {
            YamlConfiguration old = YamlConfiguration.loadConfiguration(was.toFile());
            old.set("config-version", 38);
            if (own) old.set("rarity-weights.RARE", 30);
            old.save(file);
            plugin.reloadConfig();
            plugin.applyDefaults();
            FileConfiguration cfg = plugin.getConfig();
            check(was.getFileName() + " from before 1.40.0, " + (own ? "with weights of its own" : "with the usual weights") + ": " + cfg.getInt("rarity-weights.COMMON") + " " + cfg.getInt("rarity-weights.RARE"),
                    cfg.getInt("rarity-weights.COMMON") == (own ? 40 : 73) && cfg.getInt("rarity-weights.RARE") == (own ? 30 : 56) && cfg.getInt("config-version") == 57);
        }
    }

    private static double weight(YamlConfiguration cfg, String id, Rarity rarity) {
        if (!cfg.getBoolean("powers." + id + ".enabled", true)) return 0;
        double own = cfg.getDouble("powers." + id + ".roll-weight", -1);
        return rarity == Rarity.SECRET ? 0 : own >= 0 ? own : cfg.getDouble("rarity-weights." + rarity.name());
    }

    /** The first line that is different, or null. */
    private static String difference(String a, String b) {
        List<String> x = a.lines().toList(), y = b.lines().toList();
        for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
            String m = i < x.size() ? x.get(i) : "(end)", n = i < y.size() ? y.get(i) : "(end)";
            if (!m.equals(n)) return "line " + (i + 1) + " is \"" + m + "\", not \"" + n + "\"";
        }
        return null;
    }

    /** (only a real server knows that paper is an item) */
    private static List<ConfigCheck.Problem> problems(FileConfiguration cfg) {
        return ConfigCheck.run(cfg).stream().filter(p -> !p.path().equals("reroll-card.material")).toList();
    }
}
