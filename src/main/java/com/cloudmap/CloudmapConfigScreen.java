package com.cloudmap;

import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

public final class CloudmapConfigScreen {
    private CloudmapConfigScreen() {
    }

    public static Screen create(Screen parent) {
        CloudmapConfig config = CloudmapMod.getConfig();
        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Text.translatable("title.cloudmap.config"))
                .setDoesConfirmSave(true)
                .setSavingRunnable(() -> {
                    config.driveFolderSource = CloudmapConfig.DriveFolderSource.fromName(config.driveFolderSource).name();
                    if (config.folderListMode == null) {
                        config.folderListMode = CloudmapConfig.FolderListMode.ALL;
                    }
                    config.driveRequestsPerMinute = Math.max(10, Math.min(1000, config.driveRequestsPerMinute));
                    config.uploadIntervalSeconds = Math.max(10, config.uploadIntervalSeconds);
                    config.downloadIntervalSeconds = Math.max(30, config.downloadIntervalSeconds);
                    if (config.oauthRedirectPort < 1024 || config.oauthRedirectPort > 65535) {
                        config.oauthRedirectPort = CloudmapConfig.DEFAULT_OAUTH_REDIRECT_PORT;
                    }
                    CloudmapMod.saveConfig();
                });

        ConfigEntryBuilder entryBuilder = builder.entryBuilder();
        addGoogleEntries(builder, entryBuilder, config);
        addSyncEntries(builder, entryBuilder, config);
        return builder.build();
    }

    private static void addGoogleEntries(ConfigBuilder builder, ConfigEntryBuilder entryBuilder, CloudmapConfig config) {
        ConfigCategory google = builder.getOrCreateCategory(Text.translatable("category.cloudmap.google_drive"));
        google.addEntry(entryBuilder.startTextDescription(authStatus(config))
                .setColor(config.hasRefreshToken() ? 0x55FF55 : 0xFFAA00)
                .build());
        google.addEntry(entryBuilder.startStrField(Text.translatable("option.cloudmap.client_id"), config.clientId)
                .setDefaultValue("")
                .setTooltip(Text.translatable("tooltip.cloudmap.client_id"))
                .setSaveConsumer(value -> config.clientId = value.trim())
                .build());
        google.addEntry(entryBuilder.startStrField(Text.translatable("option.cloudmap.client_secret"), config.clientSecret)
                .setDefaultValue("")
                .setTooltip(Text.translatable("tooltip.cloudmap.client_secret"))
                .setSaveConsumer(value -> config.clientSecret = value.trim())
                .build());
        google.addEntry(entryBuilder.startIntField(Text.translatable("option.cloudmap.oauth_redirect_port"), config.oauthRedirectPort)
                .setDefaultValue(CloudmapConfig.DEFAULT_OAUTH_REDIRECT_PORT)
                .setMin(1024)
                .setMax(65535)
                .setTooltip(Text.translatable("tooltip.cloudmap.oauth_redirect_port"))
                .setSaveConsumer(value -> config.oauthRedirectPort = value)
                .build());
    }

    private static void addSyncEntries(ConfigBuilder builder, ConfigEntryBuilder entryBuilder, CloudmapConfig config) {
        ConfigCategory sync = builder.getOrCreateCategory(Text.translatable("category.cloudmap.sync"));
        sync.addEntry(entryBuilder.startStrField(Text.translatable("option.cloudmap.drive_folder_id"), config.driveFolderId)
                .setDefaultValue("")
                .setTooltip(Text.translatable("tooltip.cloudmap.drive_folder_id"))
                .setSaveConsumer(value -> config.driveFolderId = value.trim())
                .build());
        sync.addEntry(entryBuilder.startStrField(Text.translatable("option.cloudmap.drive_folder_name"), config.driveFolderName)
                .setDefaultValue("")
                .setTooltip(Text.translatable("tooltip.cloudmap.drive_folder_name"))
                .setSaveConsumer(value -> config.driveFolderName = value.trim())
                .build());
        sync.addEntry(entryBuilder.startEnumSelector(
                        Text.translatable("option.cloudmap.drive_folder_source"),
                        CloudmapConfig.DriveFolderSource.class,
                        config.getDriveFolderSource()
                )
                .setDefaultValue(CloudmapConfig.DriveFolderSource.MY_DRIVE)
                .setTooltip(Text.translatable("tooltip.cloudmap.drive_folder_source"))
                .setSaveConsumer(value -> config.driveFolderSource = value.name())
                .build());
        sync.addEntry(entryBuilder.startStrField(Text.translatable("option.cloudmap.drive_folder_shared_drive_id"), config.driveFolderSharedDriveId)
                .setDefaultValue("")
                .setTooltip(Text.translatable("tooltip.cloudmap.drive_folder_shared_drive_id"))
                .setSaveConsumer(value -> config.driveFolderSharedDriveId = value.trim())
                .build());
        sync.addEntry(entryBuilder.startStrField(Text.translatable("option.cloudmap.drive_folder_shared_drive_name"), config.driveFolderSharedDriveName)
                .setDefaultValue("")
                .setTooltip(Text.translatable("tooltip.cloudmap.drive_folder_shared_drive_name"))
                .setSaveConsumer(value -> config.driveFolderSharedDriveName = value.trim())
                .build());
        sync.addEntry(entryBuilder.startEnumSelector(
                        Text.translatable("option.cloudmap.folder_list_mode"),
                        CloudmapConfig.FolderListMode.class,
                        config.folderListMode
                )
                .setDefaultValue(CloudmapConfig.FolderListMode.ALL)
                .setTooltip(Text.translatable("tooltip.cloudmap.folder_list_mode"))
                .setSaveConsumer(value -> config.folderListMode = value)
                .build());
        sync.addEntry(entryBuilder.startBooleanToggle(Text.translatable("option.cloudmap.include_shared_drive_folders"), config.includeSharedDriveFolders)
                .setDefaultValue(true)
                .setTooltip(Text.translatable("tooltip.cloudmap.include_shared_drive_folders"))
                .setSaveConsumer(value -> config.includeSharedDriveFolders = value)
                .build());
        sync.addEntry(entryBuilder.startIntField(Text.translatable("option.cloudmap.drive_requests_per_minute"), config.driveRequestsPerMinute)
                .setDefaultValue(120)
                .setMin(10)
                .setMax(1000)
                .setTooltip(Text.translatable("tooltip.cloudmap.drive_requests_per_minute"))
                .setSaveConsumer(value -> config.driveRequestsPerMinute = value)
                .build());
        sync.addEntry(entryBuilder.startIntField(Text.translatable("option.cloudmap.upload_interval_seconds"), config.uploadIntervalSeconds)
                .setDefaultValue(60)
                .setMin(10)
                .setMax(3600)
                .setTooltip(Text.translatable("tooltip.cloudmap.upload_interval_seconds"))
                .setSaveConsumer(value -> config.uploadIntervalSeconds = value)
                .build());
        sync.addEntry(entryBuilder.startIntField(Text.translatable("option.cloudmap.download_interval_seconds"), config.downloadIntervalSeconds)
                .setDefaultValue(120)
                .setMin(30)
                .setMax(3600)
                .setTooltip(Text.translatable("tooltip.cloudmap.download_interval_seconds"))
                .setSaveConsumer(value -> config.downloadIntervalSeconds = value)
                .build());
    }

    private static Text authStatus(CloudmapConfig config) {
        if (!config.hasClientCredentials()) {
            return Text.translatable("text.cloudmap.auth_missing_credentials");
        }
        if (!config.hasRefreshToken()) {
            return Text.translatable("text.cloudmap.auth_not_signed_in");
        }
        return Text.translatable("text.cloudmap.auth_signed_in");
    }
}
