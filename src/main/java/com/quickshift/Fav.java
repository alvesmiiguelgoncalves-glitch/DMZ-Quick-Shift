package com.quickshift;

import java.util.Objects;

/** Uma forma favoritada: grupo + nome da forma + se e uma stack (Kaio-ken etc). */
public final class Fav {
    public final String group;
    public final String name;
    public final boolean stack;

    public Fav(String group, String name, boolean stack) {
        this.group = group;
        this.name = name;
        this.stack = stack;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Fav f)) return false;
        return stack == f.stack && Objects.equals(group, f.group) && Objects.equals(name, f.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(group, name, stack);
    }
}
