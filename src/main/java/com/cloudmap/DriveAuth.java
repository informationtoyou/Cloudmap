package com.cloudmap;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;

import java.awt.Desktop;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class DriveAuth {
    private static final String AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String SCOPE = "https://www.googleapis.com/auth/drive";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final CloudmapConfig config;
    private final Logger logger;
    private final HttpClient httpClient;
    private final Gson gson = new Gson();

    private AccessToken accessToken;

    public DriveAuth(CloudmapConfig config, Logger logger) {
        this.config = config;
        this.logger = logger;
        this.httpClient = HttpClient.newBuilder().build();
    }

    public synchronized String getAccessToken() throws IOException, InterruptedException {
        if (accessToken != null && !accessToken.isExpired()) {
            return accessToken.value;
        }

        ensureRefreshToken();
        refreshAccessToken();
        return accessToken.value;
    }

    public synchronized void signIn() throws IOException, InterruptedException {
        if (!config.hasClientCredentials()) {
            throw new IOException("Cloudmap config is missing an OAuth client ID.");
        }

        int port = config.oauthRedirectPort;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        ExecutorService serverExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Cloudmap-OAuth");
            thread.setDaemon(true);
            return thread;
        });
        CompletableFuture<String> codeFuture = new CompletableFuture<>();
        AuthRequest authRequest = buildAuthRequest(port);
        server.setExecutor(serverExecutor);

        server.createContext("/oauth2callback", exchange -> {
            Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
            String code = params.get("code");
            String error = params.get("error");
            String state = params.get("state");
            String responseText;
            int statusCode;
            if (error != null && !error.isBlank()) {
                codeFuture.completeExceptionally(new IllegalStateException("OAuth error: " + error));
                responseText = "<html><body>Cloudmap authorization failed. Check the game log.</body></html>";
                statusCode = 400;
            } else if (!authRequest.state().equals(state)) {
                codeFuture.completeExceptionally(new IllegalStateException("OAuth state mismatch."));
                responseText = "<html><body>Cloudmap authorization failed. Check the game log.</body></html>";
                statusCode = 400;
            } else if (code != null && !code.isBlank()) {
                codeFuture.complete(code);
                responseText = "<html><body>Cloudmap authorization complete. You can close this tab.</body></html>";
                statusCode = 200;
            } else {
                codeFuture.completeExceptionally(new IllegalStateException("OAuth response did not include a code."));
                responseText = "<html><body>Cloudmap authorization failed. Check the game log.</body></html>";
                statusCode = 400;
            }

            byte[] bytes = responseText.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(statusCode, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });

        server.start();
        openBrowser(authRequest.url());

        String code;
        try {
            code = codeFuture.get(3, TimeUnit.MINUTES);
        } catch (TimeoutException e) {
            throw new IOException("Timed out waiting for OAuth consent.", e);
        } catch (Exception e) {
            throw new IOException("OAuth consent failed.", e);
        } finally {
            server.stop(0);
            serverExecutor.shutdownNow();
        }

        exchangeCodeForTokens(code, port, authRequest.codeVerifier());
    }

    public synchronized void signOut() {
        accessToken = null;
        config.refreshToken = "";
        config.save(logger);
    }

    private void ensureRefreshToken() throws IOException {
        if (!config.hasRefreshToken()) {
            throw new IOException("Cloudmap is not signed in. Open the Cloudmap folder selector and sign in first.");
        }
        if (!config.hasClientCredentials()) {
            throw new IOException("Cloudmap config is missing an OAuth client ID.");
        }
    }

    private void exchangeCodeForTokens(String code, int port, String codeVerifier) throws IOException, InterruptedException {
        String redirectUri = "http://127.0.0.1:" + port + "/oauth2callback";
        String body = "code=" + urlEncode(code)
                + "&client_id=" + urlEncode(config.clientId)
                + "&redirect_uri=" + urlEncode(redirectUri)
                + "&grant_type=authorization_code"
                + "&code_verifier=" + urlEncode(codeVerifier);
        if (config.clientSecret != null && !config.clientSecret.isBlank()) {
            body += "&client_secret=" + urlEncode(config.clientSecret);
        }

        HttpRequest request = HttpRequest.newBuilder(URI.create(TOKEN_URL))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("OAuth token exchange failed: " + response.body());
        }

        JsonObject json = gson.fromJson(response.body(), JsonObject.class);
        String refreshToken = json.has("refresh_token") ? json.get("refresh_token").getAsString() : null;
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new IOException("OAuth token response did not include a refresh token.");
        }

        config.refreshToken = refreshToken;
        config.save(logger);
        updateAccessToken(json);
    }

    private void refreshAccessToken() throws IOException, InterruptedException {
        String body = "client_id=" + urlEncode(config.clientId)
                + "&refresh_token=" + urlEncode(config.refreshToken)
                + "&grant_type=refresh_token";
        if (config.clientSecret != null && !config.clientSecret.isBlank()) {
            body += "&client_secret=" + urlEncode(config.clientSecret);
        }

        HttpRequest request = HttpRequest.newBuilder(URI.create(TOKEN_URL))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("OAuth refresh failed: " + response.body());
        }

        JsonObject json = gson.fromJson(response.body(), JsonObject.class);
        updateAccessToken(json);
    }

    private void updateAccessToken(JsonObject json) throws IOException {
        if (!json.has("access_token")) {
            throw new IOException("OAuth response missing access_token.");
        }

        String token = json.get("access_token").getAsString();
        long expiresIn = json.has("expires_in") ? json.get("expires_in").getAsLong() : 3600;
        accessToken = new AccessToken(token, Instant.now().plusSeconds(expiresIn));
    }

    private AuthRequest buildAuthRequest(int port) throws IOException {
        String redirectUri = "http://127.0.0.1:" + port + "/oauth2callback";
        String state = UUID.randomUUID().toString();
        String codeVerifier = createCodeVerifier();
        String url = AUTH_URL
                + "?response_type=code"
                + "&client_id=" + urlEncode(config.clientId)
                + "&redirect_uri=" + urlEncode(redirectUri)
                + "&scope=" + urlEncode(SCOPE)
                + "&access_type=offline"
                + "&prompt=consent"
                + "&code_challenge=" + urlEncode(createCodeChallenge(codeVerifier))
                + "&code_challenge_method=S256"
                + "&state=" + urlEncode(state);
        return new AuthRequest(url, state, codeVerifier);
    }

    private static String createCodeVerifier() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String createCodeChallenge(String codeVerifier) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is not available for OAuth PKCE.", e);
        }
    }

    private void openBrowser(String url) {
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI.create(url));
            } else {
                logger.info("Open this URL to authorize Cloudmap: {}", url);
            }
        } catch (IOException e) {
            logger.info("Open this URL to authorize Cloudmap: {}", url);
        }
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> params = new HashMap<>();
        if (query == null || query.isBlank()) {
            return params;
        }

        for (String pair : query.split("&")) {
            int idx = pair.indexOf('=');
            if (idx <= 0) {
                continue;
            }
            String key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
            params.put(key, value);
        }
        return params;
    }

    private static class AccessToken {
        private final String value;
        private final Instant expiresAt;

        private AccessToken(String value, Instant expiresAt) {
            this.value = value;
            this.expiresAt = expiresAt;
        }

        private boolean isExpired() {
            return Instant.now().isAfter(expiresAt.minusSeconds(30));
        }
    }

    private record AuthRequest(String url, String state, String codeVerifier) {
    }
}
