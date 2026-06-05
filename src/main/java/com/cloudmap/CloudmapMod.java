package com.cloudmap;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CloudmapMod implements ClientModInitializer {
    public static final String MOD_ID = "cloudmap";
    public static final Logger LOGGER = LoggerFactory.getLogger("Cloudmap");

    private static CloudmapConfig config;
    private static DriveAuth driveAuth;
    private static DriveApiClient driveClient;
    private static KeyBinding openSettingsKey;
    private static final ExecutorService AUTH_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Cloudmap-Auth");
        thread.setDaemon(true);
        return thread;
    });

    @Override
    public void onInitializeClient() {
        Path configDir = FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);
        config = CloudmapConfig.load(configDir.resolve("cloudmap.json"), LOGGER);
        SyncManifest manifest = SyncManifest.load(configDir.resolve("manifest.json"), LOGGER);

        Path dataDir = FabricLoader.getInstance().getGameDir()
                .resolve("journeymap")
                .resolve("data");

        driveAuth = new DriveAuth(config, LOGGER);
        driveClient = new DriveApiClient(driveAuth, config);
        FileSyncManager syncManager = new FileSyncManager(config, manifest, driveClient, dataDir, LOGGER);
        syncManager.start();

        openSettingsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.cloudmap.open_folder_selector",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_O,
                "category.cloudmap"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openSettingsKey.wasPressed()) {
                openFolderSelector(client);
            }
        });
    }

    public static void openFolderSelector(MinecraftClient client) {
        if (client == null) {
            return;
        }
        client.setScreen(new DriveFolderSelectionScreen(client.currentScreen, config, driveClient, LOGGER));
    }

    public static CloudmapConfig getConfig() {
        if (config == null) {
            throw new IllegalStateException("Cloudmap config has not been loaded.");
        }
        return config;
    }

    public static void saveConfig() {
        getConfig().save(LOGGER);
    }

    public static CompletableFuture<Void> signInAsync() {
        if (driveAuth == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Cloudmap auth has not been initialized."));
        }
        return CompletableFuture.runAsync(() -> {
            try {
                driveAuth.signIn();
            } catch (IOException | InterruptedException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                throw new CompletionException(e);
            }
        }, AUTH_EXECUTOR);
    }

    public static void signOut() {
        if (driveAuth != null) {
            driveAuth.signOut();
        }
    }
}
