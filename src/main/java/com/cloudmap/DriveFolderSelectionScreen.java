package com.cloudmap;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public class DriveFolderSelectionScreen extends Screen {
    private final Screen parent;
    private final CloudmapConfig config;
    private final DriveApiClient driveClient;
    private final org.slf4j.Logger logger;

    private List<DriveApiClient.DriveFolder> folders = List.of();
    private int page;
    private boolean loading;
    private boolean signingIn;
    private String status = "";
    private String selectedFolderId;
    private String selectedFolderName;
    private CloudmapConfig.DriveFolderSource selectedFolderSource;
    private String selectedSharedDriveId;
    private String selectedSharedDriveName;

    protected DriveFolderSelectionScreen(Screen parent, CloudmapConfig config, DriveApiClient driveClient, org.slf4j.Logger logger) {
        super(Text.literal("Cloudmap Drive Folder"));
        this.parent = parent;
        this.config = config;
        this.driveClient = driveClient;
        this.logger = logger;
        this.selectedFolderId = config.driveFolderId;
        this.selectedFolderName = config.driveFolderName;
        this.selectedFolderSource = config.getDriveFolderSource();
        this.selectedSharedDriveId = config.driveFolderSharedDriveId;
        this.selectedSharedDriveName = config.driveFolderSharedDriveName;
    }

    @Override
    protected void init() {
        refreshButtons();
        if (canLoadFolders() && folders.isEmpty() && !loading) {
            loadFolders();
        }
    }

    @Override
    public void close() {
        if (client != null) {
            client.setScreen(parent);
        }
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        renderBackground(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 18, 0xFFFFFF);

        String subtitle = subtitle();
        context.drawCenteredTextWithShadow(textRenderer, Text.literal(subtitle), width / 2, 34, 0xA0A0A0);

        if (config.hasDriveFolder()) {
            String current = config.driveFolderName == null || config.driveFolderName.isBlank()
                    ? config.driveFolderId
                    : config.driveFolderName + " (" + shortId(config.driveFolderId) + ")";
            context.drawTextWithShadow(textRenderer, "Current: " + current, 20, 50, 0xC0C0C0);
            context.drawTextWithShadow(textRenderer, "Source: " + selectedTargetSource(), 20, 62, 0xA0A0A0);
        }

        if (!status.isBlank()) {
            context.drawTextWithShadow(textRenderer, status, 20, Math.max(54, height - 76), 0xE0E0E0);
        }

        super.render(context, mouseX, mouseY, delta);
    }

    private void loadFolders() {
        if (!canLoadFolders()) {
            status = config.hasClientCredentials()
                    ? "Sign in before loading Drive folders."
                    : "Add an OAuth client ID in Cloudmap settings first.";
            refreshButtons();
            return;
        }

        loading = true;
        status = "Fetching " + config.folderListMode.label().toLowerCase() + " folders...";
        refreshButtons();

        MinecraftClient minecraftClient = MinecraftClient.getInstance();
        CompletableFuture
                .supplyAsync(() -> {
                    try {
                        return driveClient.listFolders(config.folderListMode, config.includeSharedDriveFolders);
                    } catch (Exception e) {
                        throw new CompletionException(e);
                    }
                })
                .whenComplete((result, error) -> minecraftClient.execute(() -> {
                    loading = false;
                    if (error != null) {
                        Throwable cause = error.getCause() != null ? error.getCause() : error;
                        status = "Failed to load folders: " + cause.getMessage();
                        logger.error("Failed to load Drive folders.", error);
                        folders = List.of();
                    } else {
                        folders = result;
                        page = 0;
                        status = folders.isEmpty() ? "No folders found in Drive." : "Select a folder.";
                    }
                    refreshButtons();
                }));
    }

    private void refreshButtons() {
        clearChildren();
        List<ButtonWidget> widgets = new ArrayList<>();

        addModeButtons(widgets);

        int startY = 100;
        int rowHeight = 22;
        int pageSize = visiblePageSize(startY, rowHeight);
        if (!folders.isEmpty() && page * pageSize >= folders.size()) {
            page = Math.max(0, (folders.size() - 1) / pageSize);
        }

        int visibleStart = page * pageSize;
        int visibleEnd = Math.min(visibleStart + pageSize, folders.size());
        int listWidth = width - 40;

        for (int i = visibleStart; i < visibleEnd; i++) {
            DriveApiClient.DriveFolder folder = folders.get(i);
            int row = i - visibleStart;
            int y = startY + row * rowHeight;
            String label = folderLabel(folder);
            if (folder.id().equals(selectedFolderId)) {
                label += "  (selected)";
            }
            if (!folder.canAddChildren()) {
                label += "  (read only)";
            }

            ButtonWidget button = ButtonWidget.builder(Text.literal(label), b -> {
                selectedFolderId = folder.id();
                selectedFolderName = folder.name();
                selectedFolderSource = folder.source();
                selectedSharedDriveId = folder.sharedDriveId() == null ? "" : folder.sharedDriveId();
                selectedSharedDriveName = folder.sharedDriveName() == null ? "" : folder.sharedDriveName();
                status = "Selected " + folder.name() + " from " + sourceLabel(folder);
                refreshButtons();
            }).dimensions(20, y, listWidth, 20).build();
            button.active = folder.canAddChildren();
            widgets.add(button);
        }

        int actionY = height - 52;
        int bottom = height - 28;
        ButtonWidget signInButton = ButtonWidget.builder(Text.literal(signingIn ? "Signing in..." : "Sign in"), b -> startSignIn())
                .dimensions(20, actionY, 95, 20)
                .build();
        signInButton.active = config.hasClientCredentials() && !signingIn && !loading;
        widgets.add(signInButton);

        ButtonWidget reloadButton = ButtonWidget.builder(Text.literal("Reload"), b -> loadFolders())
                .dimensions(120, actionY, 75, 20)
                .build();
        reloadButton.active = canLoadFolders() && !loading;
        widgets.add(reloadButton);

        ButtonWidget previousButton = ButtonWidget.builder(Text.literal("Previous"), b -> {
            if (page > 0) {
                page--;
                refreshButtons();
            }
        }).dimensions(20, bottom, 80, 20).build();
        previousButton.active = page > 0;
        widgets.add(previousButton);

        ButtonWidget nextButton = ButtonWidget.builder(Text.literal("Next"), b -> {
            if ((page + 1) * pageSize < folders.size()) {
                page++;
                refreshButtons();
            }
        }).dimensions(105, bottom, 60, 20).build();
        nextButton.active = (page + 1) * pageSize < folders.size();
        widgets.add(nextButton);

        ButtonWidget saveButton = ButtonWidget.builder(Text.literal("Save"), b -> saveSelection())
                .dimensions(width - 150, bottom, 60, 20)
                .build();
        saveButton.active = selectedFolderId != null && !selectedFolderId.isBlank();
        widgets.add(saveButton);

        widgets.add(ButtonWidget.builder(Text.literal("Close"), b -> close()).dimensions(width - 85, bottom, 65, 20).build());

        if (loading) {
            ButtonWidget loadingButton = ButtonWidget.builder(Text.literal("Loading..."), b -> {}).dimensions(20, startY, listWidth, 20).build();
            loadingButton.active = false;
            widgets.add(loadingButton);
        } else if (folders.isEmpty()) {
            String label = canLoadFolders() ? "No folders available in " + config.folderListMode.label() : "Sign in to load Drive folders";
            ButtonWidget emptyButton = ButtonWidget.builder(Text.literal(label), b -> {}).dimensions(20, startY, listWidth, 20).build();
            emptyButton.active = false;
            widgets.add(emptyButton);
        }

        for (ButtonWidget widget : widgets) {
            addDrawableChild(widget);
        }
    }

    private void startSignIn() {
        if (!config.hasClientCredentials()) {
            status = "Add an OAuth client ID in Cloudmap settings first.";
            refreshButtons();
            return;
        }

        signingIn = true;
        status = "Opening browser for Google sign-in...";
        refreshButtons();

        MinecraftClient minecraftClient = MinecraftClient.getInstance();
        CloudmapMod.signInAsync().whenComplete((ignored, error) -> minecraftClient.execute(() -> {
            signingIn = false;
            if (error != null) {
                Throwable cause = unwrap(error);
                status = "Sign-in failed: " + message(cause);
                logger.error("Cloudmap sign-in failed.", cause);
            } else {
                folders = List.of();
                page = 0;
                status = "Signed in. Fetching Drive folders...";
                refreshButtons();
                loadFolders();
                return;
            }
            refreshButtons();
        }));
    }

    private void saveSelection() {
        if (selectedFolderId == null || selectedFolderId.isBlank()) {
            status = "Select a Drive folder first.";
            return;
        }

        config.driveFolderId = selectedFolderId;
        config.driveFolderName = selectedFolderName == null ? "" : selectedFolderName;
        config.driveFolderSource = selectedFolderSource == null
                ? CloudmapConfig.DriveFolderSource.MY_DRIVE.name()
                : selectedFolderSource.name();
        config.driveFolderSharedDriveId = selectedSharedDriveId == null ? "" : selectedSharedDriveId;
        config.driveFolderSharedDriveName = selectedSharedDriveName == null ? "" : selectedSharedDriveName;
        config.save(logger);
        status = "Saved backup folder: " + config.driveFolderName;
    }

    private boolean canLoadFolders() {
        return config.hasClientCredentials() && config.hasRefreshToken() && !signingIn;
    }

    private int visiblePageSize(int startY, int rowHeight) {
        int availableHeight = height - startY - 82;
        return Math.max(1, availableHeight / rowHeight);
    }

    private void addModeButtons(List<ButtonWidget> widgets) {
        int y = config.hasDriveFolder() ? 76 : 58;
        int x = 20;
        for (CloudmapConfig.FolderListMode mode : CloudmapConfig.FolderListMode.values()) {
            int width = switch (mode) {
                case ALL -> 45;
                case MY_DRIVE -> 80;
                case SHARED_WITH_ME -> 105;
                case SHARED_DRIVES -> 100;
            };
            ButtonWidget button = ButtonWidget.builder(Text.literal(mode.label()), b -> changeMode(mode))
                    .dimensions(x, y, width, 20)
                    .build();
            button.active = !loading && !signingIn && config.folderListMode != mode;
            widgets.add(button);
            x += width + 5;
        }
    }

    private void changeMode(CloudmapConfig.FolderListMode mode) {
        if (mode == config.folderListMode) {
            return;
        }
        config.folderListMode = mode;
        config.save(logger);
        folders = List.of();
        page = 0;
        status = "Loading " + mode.label().toLowerCase() + " folders...";
        refreshButtons();
        if (canLoadFolders()) {
            loadFolders();
        }
    }

    private String folderLabel(DriveApiClient.DriveFolder folder) {
        return sourceLabel(folder) + ": " + folder.name() + "  [" + shortId(folder.id()) + "]";
    }

    private String sourceLabel(DriveApiClient.DriveFolder folder) {
        if (folder.source() == CloudmapConfig.DriveFolderSource.SHARED_DRIVE && folder.sharedDriveName() != null && !folder.sharedDriveName().isBlank()) {
            return "Shared drive/" + folder.sharedDriveName();
        }
        if (folder.source() == CloudmapConfig.DriveFolderSource.SHARED_DRIVE_ROOT) {
            return "Shared drive root";
        }
        return folder.source().label();
    }

    private String selectedTargetSource() {
        CloudmapConfig.DriveFolderSource source = selectedFolderSource == null
                ? config.getDriveFolderSource()
                : selectedFolderSource;
        if ((source == CloudmapConfig.DriveFolderSource.SHARED_DRIVE || source == CloudmapConfig.DriveFolderSource.SHARED_DRIVE_ROOT)
                && selectedSharedDriveName != null
                && !selectedSharedDriveName.isBlank()) {
            return source.label() + " / " + selectedSharedDriveName;
        }
        return source.label();
    }

    private String subtitle() {
        if (signingIn) {
            return "Waiting for Google sign-in...";
        }
        if (loading) {
            return "Loading folders...";
        }
        if (!config.hasClientCredentials()) {
            return "Add an OAuth client ID in Cloudmap settings.";
        }
        if (!config.hasRefreshToken()) {
            return "Sign in to Google Drive.";
        }
        return "Choose a Drive folder for shared JourneyMap data.";
    }

    private static Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static String message(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? throwable.getClass().getSimpleName() : message;
    }

    private static String shortId(String id) {
        if (id == null || id.length() <= 10) {
            return id == null ? "" : id;
        }
        return id.substring(0, 4) + "…" + id.substring(id.length() - 4);
    }
}
