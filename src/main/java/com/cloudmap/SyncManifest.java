package com.cloudmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public class SyncManifest {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private transient Path manifestPath;
    private final Map<String, Entry> entries = new HashMap<>();

    public static class Entry {
        public long lastModified;
        public String driveFileId;
    }

    public static SyncManifest load(Path path, Logger logger) {
        SyncManifest manifest = null;
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path)) {
                manifest = GSON.fromJson(reader, SyncManifest.class);
            } catch (IOException e) {
                logger.error("Failed to read Cloudmap manifest, using defaults.", e);
            }
        }

        if (manifest == null) {
            manifest = new SyncManifest();
        }

        manifest.manifestPath = path;
        manifest.save(logger);
        return manifest;
    }

    public synchronized void save(Logger logger) {
        if (manifestPath == null) {
            return;
        }

        try {
            Files.createDirectories(manifestPath.getParent());
            try (Writer writer = Files.newBufferedWriter(manifestPath)) {
                GSON.toJson(this, writer);
            }
        } catch (IOException e) {
            logger.error("Failed to write Cloudmap manifest.", e);
        }
    }

    public synchronized Entry get(String path) {
        return entries.get(path);
    }

    public synchronized void update(String path, long lastModified, String driveFileId) {
        Entry entry = entries.computeIfAbsent(path, key -> new Entry());
        entry.lastModified = lastModified;
        entry.driveFileId = driveFileId;
    }
}
