package dev.restjack.evotweaks.travel;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.restjack.evotweaks.EvoTweaks.LOG;

/**
 * What FTB Essentials doesn't keep, saved as world/evotweaks_travel.json: homes shared between players, why and when
 * each /back spot was left, and each player's last death.
 */
final class TravelStore {
    private static final int MAX_NOTES = 120; // FTB keeps at most 50 spots here; spare room for repeats
    static final int MAX_SHARES = 30;

    static final class Spot {
        String dim;
        int x, y, z;
        Float yaw, pitch;
        Spot() {}
        Spot(String dim, int x, int y, int z) { this.dim = dim; this.x = x; this.y = y; this.z = z; }
        boolean samePlace(Spot o) { return x == o.x && y == o.y && z == o.z && dim.equals(o.dim); }
    }

    /** A home a friend sent you. */
    static final class Share {
        int id;
        String from, name;
        long time;
        Spot spot;
        String photo; // id of the picture that came with it, or null
        boolean told; // the receiver has seen the "waiting for you" message or was online
    }

    /** Someone who has played here, so they can be listed and shared with while offline. */
    static final class Friend {
        String name;
        long lastSeen; // 0 = not seen since we started keeping track
    }

    /** Why a /back spot exists. FTB only stores dimension and position. */
    static final class Note {
        Spot spot;
        String why;
        long time;
        boolean death;
    }

    static final class Data {
        int nextId = 1;
        Map<String, List<Share>> shares = new HashMap<>();
        Map<String, Friend> friends = new HashMap<>();
        Map<String, List<Note>> notes = new HashMap<>();
        Map<String, Note> deaths = new HashMap<>();
    }

    private final Path file;
    final Data data;
    private boolean dirty;

    TravelStore(Path file) {
        this.file = file;
        Data loaded = null;
        if (Files.exists(file)) {
            try {
                loaded = new Gson().fromJson(Files.readString(file), Data.class);
            } catch (Exception e) {
                // Keep the broken file for a look instead of overwriting it with an empty one.
                LOG.error("Could not read {}; moving it aside", file, e);
                try {
                    Files.move(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // nothing else to do
                }
            }
        }
        data = loaded != null ? loaded : new Data();
    }

    List<Share> shares(String player) { return data.shares.computeIfAbsent(player, k -> new ArrayList<>()); }

    void seen(String uuid, String name, long when) {
        Friend f = data.friends.computeIfAbsent(uuid, k -> new Friend());
        f.name = name;
        f.lastSeen = Math.max(f.lastSeen, when);
        changed();
    }

    /** Ids of pictures still waiting with a share. */
    java.util.Set<String> photosInUse() {
        java.util.Set<String> used = new java.util.HashSet<>();
        data.shares.values().forEach(list -> list.forEach(s -> { if (s.photo != null) used.add(s.photo); }));
        return used;
    }

    List<Note> notes(String player) { return data.notes.computeIfAbsent(player, k -> new ArrayList<>()); }

    void addNote(String player, Note note) {
        List<Note> list = notes(player);
        list.add(note);
        while (list.size() > MAX_NOTES) list.removeFirst();
        changed();
    }

    void changed() { dirty = true; }

    void save() {
        if (!dirty) return;
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, new Gson().toJson(data));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            LOG.warn("Could not save {}", file, e);
        }
    }
}
