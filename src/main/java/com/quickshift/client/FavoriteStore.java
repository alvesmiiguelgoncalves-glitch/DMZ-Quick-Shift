package com.quickshift.client;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.quickshift.Fav;
import com.quickshift.QSConfig;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Keeps the favorites in config/dmzquickshift_favorites.json (order = the order they were favorited). */
public final class FavoriteStore {
    private static final Gson GSON = new Gson();
    private static final List<Fav> FAVS = new ArrayList<>();
    private static boolean loaded = false;

    private FavoriteStore() {}

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("dmzquickshift_favorites.json");
    }

    public static synchronized List<Fav> get() {
        if (!loaded) {
            loaded = true;
            try {
                Path p = file();
                if (Files.exists(p)) {
                    List<Fav> l = GSON.fromJson(Files.readString(p), new TypeToken<List<Fav>>() {}.getType());
                    if (l != null) FAVS.addAll(l);
                    while (FAVS.size() > QSConfig.maxFavorites()) FAVS.remove(FAVS.size() - 1);
                }
            } catch (Exception ignored) {
            }
        }
        return FAVS;
    }

    public static synchronized void save() {
        try {
            Files.writeString(file(), GSON.toJson(FAVS));
        } catch (IOException ignored) {
        }
    }

    public static int indexOf(String group, String name, boolean stack) {
        return get().indexOf(new Fav(group, name, stack));
    }
}
