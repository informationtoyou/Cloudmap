# Security Policy

## Supported versions

Cloudmap is currently developed for Minecraft 1.21.5 on Fabric.

## Reporting a vulnerability

When the GitHub repository is published, use the repository security advisory flow if it is enabled. Otherwise, contact the maintainer listed on the repository.

Do not publish OAuth client secrets, refresh tokens, crash logs containing tokens, or full `config/cloudmap/cloudmap.json` contents in public issues.

## OAuth data

Cloudmap stores its Google OAuth refresh token in the Fabric config directory. Keep that file private and delete the token from the config if you need to revoke local access.
