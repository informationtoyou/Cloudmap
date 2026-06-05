# Contributing

Cloudmap targets Minecraft 1.21.5 on Fabric. Keep changes scoped to that target unless the project explicitly moves to a multi-version build.

## Local setup

1. Install Java 21.
2. Clone the repository.
3. Run `./gradlew build`.

Use `./gradlew runClient` for local client testing. The development runtime includes Mod Menu and Puzzle compatibility dependencies.

OAuth app defaults can be supplied with environment variables:

- `CLOUDMAP_GOOGLE_CLIENT_ID`
- `CLOUDMAP_GOOGLE_CLIENT_SECRET` optional
- `CLOUDMAP_GOOGLE_REDIRECT_PORT` optional

They can also be passed as Gradle properties, for example `-Pcloudmap.google.clientId=...`. Do not commit user refresh tokens.

## Pull requests

- Keep OAuth client IDs, client secrets, refresh tokens, and generated config files out of commits.
- Include a short description of the behavior change.
- Run `./gradlew build` before opening a PR.
- Prefer focused PRs over broad refactors.
- Keep the GitHub Actions build green on Linux, macOS, and Windows.

## Compatibility

Cloudmap is a client mod. Changes should continue to work with:

- Fabric Loader and Fabric API for Minecraft 1.21.5
- Cloth Config API
- Mod Menu
- JourneyMap data stored on disk
- Puzzle installed alongside the mod
