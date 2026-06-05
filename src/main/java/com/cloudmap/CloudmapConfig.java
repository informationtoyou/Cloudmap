package com.cloudmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public class CloudmapConfig {
    public static final int DEFAULT_OAUTH_REDIRECT_PORT = 53682;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private transient Path configPath;

    public String clientId = "";
    public String clientSecret = "";
    public String driveFolderId = "";
    public String driveFolderName = "";
    public String driveFolderSource = DriveFolderSource.MY_DRIVE.name();
    public String driveFolderSharedDriveId = "";
    public String driveFolderSharedDriveName = "";
    public String refreshToken = "";
    public FolderListMode folderListMode = FolderListMode.ALL;
    public boolean includeSharedDriveFolders = true;
    public int uploadIntervalSeconds = 60;
    public int downloadIntervalSeconds = 120;
    public int oauthRedirectPort = DEFAULT_OAUTH_REDIRECT_PORT;
    public int driveRequestsPerMinute = 120;

    public static CloudmapConfig load(Path path, Logger logger) {
        CloudmapConfig config = null;
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path)) {
                config = GSON.fromJson(reader, CloudmapConfig.class);
            } catch (IOException | RuntimeException e) {
                logger.error("Failed to read Cloudmap config, using defaults.", e);
            }
        }

        if (config == null) {
            config = new CloudmapConfig();
        }

        config.normalize();
        CloudmapCredentials.applyDefaults(config, logger);
        config.normalize();
        config.configPath = path;
        config.save(logger);
        return config;
    }

    public synchronized void save(Logger logger) {
        if (configPath == null) {
            return;
        }

        try {
            Files.createDirectories(configPath.getParent());
            try (Writer writer = Files.newBufferedWriter(configPath)) {
                GSON.toJson(this, writer);
            }
        } catch (IOException e) {
            logger.error("Failed to write Cloudmap config.", e);
        }
    }

    public boolean isReady() {
        return hasClientCredentials() && hasRefreshToken() && hasDriveFolder();
    }

    public boolean hasClientCredentials() {
        return hasClientId();
    }

    public boolean hasClientId() {
        return clientId != null && !clientId.isBlank();
    }

    public boolean hasDriveFolder() {
        return driveFolderId != null && !driveFolderId.isBlank();
    }

    public boolean hasRefreshToken() {
        return refreshToken != null && !refreshToken.isBlank();
    }

    public DriveFolderSource getDriveFolderSource() {
        return DriveFolderSource.fromName(driveFolderSource);
    }

    private void normalize() {
        clientId = safeString(clientId);
        clientSecret = safeString(clientSecret);
        driveFolderId = safeString(driveFolderId);
        driveFolderName = safeString(driveFolderName);
        driveFolderSource = DriveFolderSource.fromName(driveFolderSource).name();
        driveFolderSharedDriveId = safeString(driveFolderSharedDriveId);
        driveFolderSharedDriveName = safeString(driveFolderSharedDriveName);
        refreshToken = safeString(refreshToken);
        if (folderListMode == null) {
            folderListMode = FolderListMode.ALL;
        }
        driveRequestsPerMinute = Math.max(10, Math.min(1000, driveRequestsPerMinute));
        uploadIntervalSeconds = Math.max(10, uploadIntervalSeconds);
        downloadIntervalSeconds = Math.max(30, downloadIntervalSeconds);
        if (oauthRedirectPort < 1024 || oauthRedirectPort > 65535) {
            oauthRedirectPort = DEFAULT_OAUTH_REDIRECT_PORT;
        }
    }

    private static String safeString(String value) {
        return value == null ? "" : value;
    }

    public enum FolderListMode {
        ALL("All"),
        MY_DRIVE("My Drive"),
        SHARED_WITH_ME("Shared with me"),
        SHARED_DRIVES("Shared drives");

        private final String label;

        FolderListMode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public enum DriveFolderSource {
        MY_DRIVE("My Drive"),
        SHARED_WITH_ME("Shared with me"),
        SHARED_DRIVE("Shared drive"),
        SHARED_DRIVE_ROOT("Shared drive root");

        private final String label;

        DriveFolderSource(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static DriveFolderSource fromName(String value) {
            if (value != null && !value.isBlank()) {
                try {
                    return DriveFolderSource.valueOf(value.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ignored) {
                    return MY_DRIVE;
                }
            }
            return MY_DRIVE;
        }
    }
}
