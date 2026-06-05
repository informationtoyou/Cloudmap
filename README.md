# Cloudmap

Cloudmap is a Fabric client mod for Minecraft 1.21.5 that syncs JourneyMap data through a shared Google Drive folder.

## Features

- Watches `journeymap/data/` for map tile and waypoint changes.
- Uploads local changes to Google Drive.
- Pulls shared files from Google Drive into the local JourneyMap data folder.
- Provides a Drive folder selector opened with the `O` key.
- Starts Google sign-in from inside the folder selector.
- Lets you choose a backup target from My Drive, folders shared with you, or shared drives.
- Supports release-build OAuth defaults so end users do not need to edit JSON before signing in.
- Applies local Drive API request limiting plus quota backoff.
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
2. Launch Minecraft once so Cloudmap creates `config/cloudmap/cloudmap.json`.
3. Press `O` in-game to open the Drive folder selector.
4. Click `Sign in`, complete the Google browser flow, then select and save the shared Drive folder.

If you are using a development build that was not built with OAuth defaults, create a Google OAuth 2.0 Desktop app in Google Cloud Console and add its client ID in Mod Menu. The client secret is optional because Cloudmap uses PKCE for the installed-app flow.

If Google asks for a loopback redirect URI, use `http://127.0.0.1:53682/oauth2callback` unless you changed the redirect port in Cloudmap settings.

## Maintainer OAuth defaults

Release builds can embed OAuth app metadata at build time so players do not need to configure a client ID manually. Do not embed user refresh tokens.

For GitHub Actions, add these repository secrets:

- `CLOUDMAP_GOOGLE_CLIENT_ID`
- `CLOUDMAP_GOOGLE_CLIENT_SECRET` optional
- `CLOUDMAP_GOOGLE_REDIRECT_PORT` optional, defaults to `53682`

For local builds, export the same environment variables or pass Gradle properties:

```bash
./gradlew build \
  -Pcloudmap.google.clientId="your-client-id" \
  -Pcloudmap.google.clientSecret="optional-client-secret"
```

Java does not have a built-in `.env` convention. This repo includes `.env.example` for documentation only; export the variables in your shell or configure them as GitHub Secrets.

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
- `driveRequestsPerMinute`: local Drive request cap. Quota responses from Google Drive are retried with truncated exponential backoff.

## Multiplatform builds

Cloudmap is currently a Fabric mod, but CI builds and validates the jar on Linux, macOS, and Windows with Java 21. The same remapped jar is used across desktop operating systems.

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
