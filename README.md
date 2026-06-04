# Cloudmap

Cloudmap is a Fabric client mod for Minecraft 1.21.5 that syncs JourneyMap data through a shared Google Drive folder.

## Features

- Watches `journeymap/data/` for map tile and waypoint changes.
- Uploads local changes to Google Drive.
- Pulls shared files from Google Drive into the local JourneyMap data folder.
- Provides a Drive folder selector opened with the `O` key.
- Starts Google sign-in from inside the folder selector.
- Lets you choose a backup target from My Drive, folders shared with you, or shared drives.
- Exposes settings through Mod Menu using Cloth Config API.

## Requirements

- Minecraft 1.21.5
- Java 21
- Fabric Loader 0.19.2 or newer
- Fabric API 0.128.2+1.21.5 or newer
- Cloth Config API 18.0.145 or newer
- Mod Menu 14.0.2 or newer for the in-game settings screen

JourneyMap and Puzzle are optional compatibility targets. Cloudmap does not use the JourneyMap API; it syncs the files JourneyMap writes to disk.

## Setup

1. Install Fabric, Fabric API, Cloth Config API, and Mod Menu for Minecraft 1.21.5.
2. Create a Google OAuth 2.0 Desktop app in Google Cloud Console.
3. Launch Minecraft once so Cloudmap creates `config/cloudmap/cloudmap.json`.
4. Open Mod Menu, choose Cloudmap, and enter the OAuth client ID and client secret.
5. Press `O` in-game to open the Drive folder selector.
6. Click `Sign in`, complete the Google browser flow, then select and save the shared Drive folder.

If Google asks for a loopback redirect URI, use `http://localhost:53682/oauth2callback` unless you changed the redirect port in Cloudmap settings.

## Backup folders

The Drive folder selector has four source modes:

- `All` loads accessible folders from My Drive, folders shared with you, and shared drives.
- `My Drive` loads folders owned by your account.
- `Shared with me` loads folders another account shared directly with you.
- `Shared drives` loads shared-drive roots and, when enabled in settings, folders inside each shared drive.

Cloudmap stores the selected folder ID and, for shared drives, the shared-drive ID. That lets uploads, downloads, and folder scans use Google Drive's shared-drive support instead of only the default My Drive scope.

Read-only folders are shown but cannot be selected as a backup target. The selected folder must allow adding children because Cloudmap uploads JourneyMap files into it.

## Configuration

Cloudmap stores config in:

```text
config/cloudmap/cloudmap.json
```

The config file contains the OAuth refresh token after sign-in. Do not commit it or share it publicly.

Relevant backup-target fields:

- `driveFolderId`: the Google Drive folder or shared-drive root used for sync.
- `driveFolderSource`: whether the target came from My Drive, a directly shared folder, or a shared drive.
- `driveFolderSharedDriveId`: set automatically for shared-drive targets.
- `folderListMode`: default source mode opened by the in-game selector.
- `includeSharedDriveFolders`: whether shared-drive mode lists every folder inside shared drives.

## Build

```bash
./gradlew build
```

The remapped release jar is written to `build/libs/`.

## Development

```bash
./gradlew runClient
```

The development runtime includes Mod Menu and Puzzle compatibility dependencies. Use `./gradlew build` before opening a pull request.

## License

Cloudmap is licensed under the MIT License. See [LICENSE](LICENSE).
