package com.cloudmap;

import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public final class CloudmapCredentials {
    private static final String RESOURCE = "/cloudmap-oauth.properties";
    private static final String ENV_CLIENT_ID = "CLOUDMAP_GOOGLE_CLIENT_ID";
    private static final String ENV_CLIENT_SECRET = "CLOUDMAP_GOOGLE_CLIENT_SECRET";
    private static final String ENV_REDIRECT_PORT = "CLOUDMAP_GOOGLE_REDIRECT_PORT";
    private static final String PROP_CLIENT_ID = "cloudmap.google.clientId";
    private static final String PROP_CLIENT_SECRET = "cloudmap.google.clientSecret";
    private static final String PROP_REDIRECT_PORT = "cloudmap.google.redirectPort";

    private CloudmapCredentials() {
    }

    public static void applyDefaults(CloudmapConfig config, Logger logger) {
        Defaults defaults = loadDefaults(logger);
        if (!config.hasClientId() && !defaults.clientId().isBlank()) {
            config.clientId = defaults.clientId();
        }
        if ((config.clientSecret == null || config.clientSecret.isBlank()) && !defaults.clientSecret().isBlank()) {
            config.clientSecret = defaults.clientSecret();
        }
        if (config.oauthRedirectPort == CloudmapConfig.DEFAULT_OAUTH_REDIRECT_PORT && defaults.redirectPort() != 0) {
            config.oauthRedirectPort = defaults.redirectPort();
        }
    }

    private static Defaults loadDefaults(Logger logger) {
        Properties properties = new Properties();
        try (InputStream stream = CloudmapCredentials.class.getResourceAsStream(RESOURCE)) {
            if (stream != null) {
                properties.load(stream);
            }
        } catch (IOException e) {
            logger.warn("Failed to read bundled Cloudmap OAuth defaults.", e);
        }

        String clientId = firstNonBlank(
                System.getProperty(PROP_CLIENT_ID),
                System.getenv(ENV_CLIENT_ID),
                properties.getProperty("clientId")
        );
        String clientSecret = firstNonBlank(
                System.getProperty(PROP_CLIENT_SECRET),
                System.getenv(ENV_CLIENT_SECRET),
                properties.getProperty("clientSecret")
        );
        int redirectPort = parsePort(firstNonBlank(
                System.getProperty(PROP_REDIRECT_PORT),
                System.getenv(ENV_REDIRECT_PORT),
                properties.getProperty("redirectPort")
        ));
        return new Defaults(clientId, clientSecret, redirectPort);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private static int parsePort(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            int port = Integer.parseInt(value.trim());
            if (port >= 1024 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException ignored) {
            return 0;
        }
        return 0;
    }

    private record Defaults(String clientId, String clientSecret, int redirectPort) {
    }
}
