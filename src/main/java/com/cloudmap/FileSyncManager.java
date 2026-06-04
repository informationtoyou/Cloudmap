package com.cloudmap;

import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.FileVisitor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class FileSyncManager {
    private final CloudmapConfig config;
    private final SyncManifest manifest;
    private final DriveApiClient drive;
    private final Path dataDir;
    private final Logger logger;

    private final ScheduledExecutorService scheduler;
    private final ExecutorService watcherExecutor;
    private final Set<String> pendingUploads = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean fullScanRequested = new AtomicBoolean(true);
    private final Map<WatchKey, Path> watchKeys = new ConcurrentHashMap<>();

    private WatchService watchService;

    public FileSyncManager(CloudmapConfig config, SyncManifest manifest, DriveApiClient drive, Path dataDir, Logger logger) {
        this.config = config;
        this.manifest = manifest;
        this.drive = drive;
        this.dataDir = dataDir;
        this.logger = logger;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Cloudmap-Sync");
            thread.setDaemon(true);
            return thread;
        });
        this.watcherExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Cloudmap-Watcher");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void start() {
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            logger.error("Failed to create JourneyMap data folder at {}", dataDir, e);
            return;
        }

        try {
            startWatcher();
        } catch (IOException e) {
            logger.error("Failed to start JourneyMap watcher.", e);
        }

        int uploadInterval = Math.max(10, config.uploadIntervalSeconds);
        int downloadInterval = Math.max(30, config.downloadIntervalSeconds);
        scheduler.scheduleAtFixedRate(this::uploadTick, 5, uploadInterval, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(this::downloadTick, 10, downloadInterval, TimeUnit.SECONDS);
    }

    private void startWatcher() throws IOException {
        watchService = FileSystems.getDefault().newWatchService();
        registerAllDirs(dataDir);
        watcherExecutor.execute(this::watchLoop);
    }

    private void registerAllDirs(Path start) throws IOException {
        Files.walkFileTree(start, new FileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                registerDir(dir);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void registerDir(Path dir) throws IOException {
        WatchKey key = dir.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_DELETE
        );
        watchKeys.put(key, dir);
    }

    private void watchLoop() {
        while (true) {
            WatchKey key;
            try {
                key = watchService.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }

            Path dir = watchKeys.get(key);
            if (dir == null) {
                key.reset();
                continue;
            }

            for (WatchEvent<?> event : key.pollEvents()) {
                WatchEvent.Kind<?> kind = event.kind();
                if (kind == StandardWatchEventKinds.OVERFLOW) {
                    fullScanRequested.set(true);
                    continue;
                }

                Path name = (Path) event.context();
                Path child = dir.resolve(name);

                if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                    if (Files.isDirectory(child)) {
                        try {
                            registerAllDirs(child);
                        } catch (IOException e) {
                            logger.error("Failed to register JourneyMap subdirectory {}", child, e);
                        }
                    }
                }

                if (isRelevantFile(child)) {
                    pendingUploads.add(toRelativePath(child));
                }
            }

            boolean valid = key.reset();
            if (!valid) {
                watchKeys.remove(key);
                if (watchKeys.isEmpty()) {
                    return;
                }
            }
        }
    }

    private void uploadTick() {
        if (!config.isReady()) {
            return;
        }

        try {
            if (fullScanRequested.getAndSet(false)) {
                scanAll();
            }

            List<String> batch = drainPendingUploads();
            if (batch.isEmpty()) {
                return;
            }

            boolean updated = false;
            for (String relativePath : batch) {
                Path file = toLocalPath(relativePath);
                if (!Files.exists(file)) {
                    continue;
                }

                long localModified = Files.getLastModifiedTime(file).toMillis();
                SyncManifest.Entry entry = manifest.get(relativePath);
                if (entry != null && entry.driveFileId != null && localModified <= entry.lastModified) {
                    continue;
                }

                DriveApiClient.DriveFile driveFile = drive.uploadFile(
                        file,
                        relativePath,
                        config.driveFolderId,
                        entry == null ? null : entry.driveFileId
                );
                manifest.update(relativePath, localModified, driveFile.id());
                updated = true;
            }

            if (updated) {
                manifest.save(logger);
            }
        } catch (IOException | InterruptedException e) {
            logger.error("Cloudmap upload cycle failed.", e);
        }
    }

    private void downloadTick() {
        if (!config.isReady()) {
            return;
        }

        try {
            List<DriveApiClient.DriveFile> files = drive.listFilesInFolder(config.driveFolderId, config.driveFolderSharedDriveId);
            boolean updated = false;
            for (DriveApiClient.DriveFile driveFile : files) {
                String relativePath = resolveRelativePath(driveFile);
                if (relativePath == null || !isRelevantPath(relativePath)) {
                    continue;
                }

                long remoteModified = driveFile.modifiedTime().toEpochMilli();
                SyncManifest.Entry entry = manifest.get(relativePath);
                if (entry != null && remoteModified <= entry.lastModified) {
                    continue;
                }

                Path localFile = toLocalPath(relativePath);
                if (Files.exists(localFile)) {
                    long localModified = Files.getLastModifiedTime(localFile).toMillis();
                    if (localModified > remoteModified) {
                        pendingUploads.add(relativePath);
                        continue;
                    }
                }

                drive.downloadFile(driveFile.id(), localFile);
                Files.setLastModifiedTime(localFile, FileTime.fromMillis(remoteModified));
                manifest.update(relativePath, remoteModified, driveFile.id());
                updated = true;
            }

            if (updated) {
                manifest.save(logger);
            }
        } catch (IOException | InterruptedException e) {
            logger.error("Cloudmap download cycle failed.", e);
        }
    }

    private void scanAll() throws IOException {
        Files.walkFileTree(dataDir, new FileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (isRelevantFile(file)) {
                    pendingUploads.add(toRelativePath(file));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private List<String> drainPendingUploads() {
        List<String> batch = new ArrayList<>();
        for (String path : pendingUploads) {
            batch.add(path);
            pendingUploads.remove(path);
        }
        return batch;
    }

    private String toRelativePath(Path file) {
        String raw = dataDir.relativize(file).toString();
        return raw.replace('\\', '/');
    }

    private boolean isRelevantFile(Path file) {
        if (Files.isDirectory(file)) {
            return false;
        }
        String path = file.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        if (path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".webp")) {
            return true;
        }
        return path.contains("/waypoints/") && path.endsWith(".json");
    }

    private boolean isRelevantPath(String relativePath) {
        String path = relativePath.toLowerCase(Locale.ROOT);
        if (path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".webp")) {
            return true;
        }
        return path.contains("/waypoints/") && path.endsWith(".json");
    }

    private String resolveRelativePath(DriveApiClient.DriveFile driveFile) {
        String fromProps = driveFile.appProperties().get("cloudmapPath");
        if (fromProps != null && !fromProps.isBlank()) {
            return sanitizeRemotePath(fromProps);
        }
        try {
            return sanitizeRemotePath(PathCodec.decode(driveFile.name()));
        } catch (IllegalArgumentException e) {
            logger.warn("Skipping Drive file with invalid path encoding: {}", driveFile.name());
            return null;
        }
    }

    private String sanitizeRemotePath(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return null;
        }
        if (relativePath.startsWith("/") || relativePath.contains("\\") || relativePath.contains("\0")) {
            logger.warn("Skipping Drive file with unsafe path: {}", relativePath);
            return null;
        }
        for (String segment : relativePath.split("/")) {
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) {
                logger.warn("Skipping Drive file with unsafe path: {}", relativePath);
                return null;
            }
        }
        return relativePath;
    }

    private Path toLocalPath(String relativePath) throws IOException {
        Path normalizedDataDir = dataDir.toAbsolutePath().normalize();
        Path localPath = normalizedDataDir
                .resolve(relativePath.replace("/", FileSystems.getDefault().getSeparator()))
                .normalize();
        if (!localPath.startsWith(normalizedDataDir)) {
            throw new IOException("Cloudmap path escapes JourneyMap data folder: " + relativePath);
        }
        return localPath;
    }
}
