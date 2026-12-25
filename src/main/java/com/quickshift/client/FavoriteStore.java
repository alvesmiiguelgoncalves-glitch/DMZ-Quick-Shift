package com.quickshift.client;

import com.dragonminez.common.stats.StatsCapability;
import com.dragonminez.common.stats.StatsData;
import com.dragonminez.common.stats.StatsProvider;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.quickshift.Fav;
import com.quickshift.FavRules;
import com.quickshift.QSConfig;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps the favorites in config/dmzquickshift_favorites.json (order = the order they were favorited).
 *
 * There is one list per context = world (singleplayer save name or server address) + the character's race, so
 * favorites from another world or another race never leak into the current one. Favorites whose form no longer
 * exists in the DMZ configuration are removed automatically.
 */
public final class FavoriteStore {
    private static final Gson GSON = new Gson();
    private static final Map<String, List<Fav>> ALL = new LinkedHashMap<>();
    private static final List<Fav> NO_CONTEXT = new ArrayList<>();
    private static List<Fav> legacy = null;     // old single-list file (before per-context lists)
    private static boolean loaded = false;
    private static String activeKey = null;
    private static List<Fav> active = NO_CONTEXT;

    private FavoriteStore() {}

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("dmzquickshift_favorites.json");
    }

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        try {
            Path p = file();
            if (!Files.exists(p)) return;
            String json = Files.readString(p).trim();
            if (json.startsWith("[")) {
                legacy = GSON.fromJson(json, new TypeToken<List<Fav>>() {}.getType());
            } else {
                Map<String, List<Fav>> m = GSON.fromJson(json, new TypeToken<Map<String, List<Fav>>>() {}.getType());
                if (m != null) ALL.putAll(m);
            }
        } catch (Exception ignored) {
        }
    }

    /** world + race of the current character; null when there is no player yet. */
    private static String contextKey(StatsData stats) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        String world;
        if (mc.getSingleplayerServer() != null) {
            world = "sp:" + mc.getSingleplayerServer().getWorldData().getLevelName();
        } else if (mc.getCurrentServer() != null) {
            world = "mp:" + mc.getCurrentServer().ip;
        } else {
            world = "unknown";
        }
        String race = "";
        if (stats != null && stats.getCharacter().getRaceName() != null) race = stats.getCharacter().getRaceName();
        return world + "|" + race;
    }

    /** Favorites of the current world + race (removes the ones that no longer exist). */
    public static synchronized List<Fav> get() {
        ensureLoaded();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return NO_CONTEXT;
        StatsData stats = StatsProvider.get(StatsCapability.INSTANCE, mc.player).orElse(null);
        String key = contextKey(stats);
        if (key == null) return NO_CONTEXT;

        if (!key.equals(activeKey)) {
            activeKey = key;
            List<Fav> list = ALL.get(key);
            if (list == null) {
                list = new ArrayList<>();
                if (legacy != null) {          // migrate the old global list into the first context seen
                    list.addAll(legacy);
                    legacy = null;
                }
                ALL.put(key, list);
            }
            active = list;
            if (stats != null && prune(stats, active)) save();
            while (active.size() > QSConfig.maxFavorites()) active.remove(active.size() - 1);
        }
        return active;
    }

    /** Removes favorites whose form no longer exists. Returns true if anything was removed. */
    private static boolean prune(StatsData stats, List<Fav> list) {
        boolean changed = false;
        for (Iterator<Fav> it = list.iterator(); it.hasNext(); ) {
            if (!FavRules.stillExists(stats, it.next())) {
                it.remove();
                changed = true;
            }
        }
        return changed;
    }

    public static synchronized void save() {
        try {
            ALL.values().removeIf(List::isEmpty);
            Files.writeString(file(), GSON.toJson(ALL));
        } catch (IOException ignored) {
        }
    }

    public static int indexOf(String group, String name, boolean stack) {
        return get().indexOf(new Fav(group, name, stack));
    }
}
