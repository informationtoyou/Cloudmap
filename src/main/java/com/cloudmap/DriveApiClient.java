package com.cloudmap;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class DriveApiClient {
    private static final String DRIVE_API = "https://www.googleapis.com/drive/v3";
    private static final String DRIVE_UPLOAD = "https://www.googleapis.com/upload/drive/v3";
    private static final int MAX_RETRIES = 5;
    private static final long MAX_BACKOFF_MILLIS = 32_000L;

    private final DriveAuth auth;
    private final HttpClient httpClient;
    private final Gson gson = new Gson();
    private final DriveRateLimiter rateLimiter;

    public DriveApiClient(DriveAuth auth) {
        this(auth, new CloudmapConfig());
    }

    public DriveApiClient(DriveAuth auth, CloudmapConfig config) {
        this.auth = auth;
        this.httpClient = HttpClient.newBuilder().build();
        this.rateLimiter = new DriveRateLimiter(() -> config.driveRequestsPerMinute);
    }

    public List<DriveFile> listFilesInFolder(String folderId) throws IOException, InterruptedException {
        return listFilesInFolder(folderId, "");
    }

    public List<DriveFile> listFilesInFolder(String folderId, String sharedDriveId) throws IOException, InterruptedException {
        List<DriveFile> results = new ArrayList<>();
        String pageToken = null;

        do {
            String query = "'" + folderId + "' in parents and trashed=false";
            String fields = "nextPageToken,files(id,name,modifiedTime,appProperties)";
            StringBuilder url = new StringBuilder(DRIVE_API)
                    .append("/files?q=").append(urlEncode(query))
                    .append("&fields=").append(urlEncode(fields))
                    .append("&pageSize=100")
                    .append("&supportsAllDrives=true")
                    .append("&includeItemsFromAllDrives=true");
            if (sharedDriveId != null && !sharedDriveId.isBlank()) {
                url.append("&corpora=drive")
                        .append("&driveId=").append(urlEncode(sharedDriveId));
            } else {
                url.append("&corpora=user");
            }
            if (pageToken != null && !pageToken.isBlank()) {
                url.append("&pageToken=").append(urlEncode(pageToken));
            }

            HttpRequest request = authedRequest(URI.create(url.toString()))
                    .GET()
                    .build();
            HttpResponse<String> response = sendString(request);
            ensureSuccess(response);

            JsonObject root = gson.fromJson(response.body(), JsonObject.class);
            JsonArray files = root.getAsJsonArray("files");
            if (files != null) {
                for (JsonElement element : files) {
                    JsonObject obj = element.getAsJsonObject();
                    String id = obj.get("id").getAsString();
                    String name = obj.get("name").getAsString();
                    Instant modifiedTime = Instant.parse(obj.get("modifiedTime").getAsString());
                    Map<String, String> appProperties = new HashMap<>();
                    JsonObject props = obj.getAsJsonObject("appProperties");
                    if (props != null) {
                        for (Map.Entry<String, JsonElement> entry : props.entrySet()) {
                            appProperties.put(entry.getKey(), entry.getValue().getAsString());
                        }
                    }
                    results.add(new DriveFile(id, name, modifiedTime, appProperties));
                }
            }

            pageToken = root.has("nextPageToken") ? root.get("nextPageToken").getAsString() : null;
        } while (pageToken != null && !pageToken.isBlank());

        return results;
    }

    public List<DriveFolder> listFolders() throws IOException, InterruptedException {
        return listFolders(CloudmapConfig.FolderListMode.ALL, true);
    }

    public List<DriveFolder> listFolders(CloudmapConfig.FolderListMode mode, boolean includeSharedDriveFolders)
            throws IOException, InterruptedException {
        Map<String, DriveFolder> results = new LinkedHashMap<>();
        CloudmapConfig.FolderListMode effectiveMode = mode == null ? CloudmapConfig.FolderListMode.ALL : mode;

        if (effectiveMode == CloudmapConfig.FolderListMode.ALL || effectiveMode == CloudmapConfig.FolderListMode.MY_DRIVE) {
            for (DriveFolder folder : listFolderFiles("mimeType='application/vnd.google-apps.folder' and trashed=false", "user", "", "")) {
                if (effectiveMode == CloudmapConfig.FolderListMode.ALL
                        && !includeSharedDriveFolders
                        && folder.source() == CloudmapConfig.DriveFolderSource.SHARED_DRIVE) {
                    continue;
                }
                if (effectiveMode == CloudmapConfig.FolderListMode.ALL || folder.source() == CloudmapConfig.DriveFolderSource.MY_DRIVE) {
                    results.putIfAbsent(folder.uniqueKey(), folder);
                }
            }
        }

        if (effectiveMode == CloudmapConfig.FolderListMode.ALL || effectiveMode == CloudmapConfig.FolderListMode.SHARED_WITH_ME) {
            for (DriveFolder folder : listFolderFiles("sharedWithMe and mimeType='application/vnd.google-apps.folder' and trashed=false", "user", "", "")) {
                results.putIfAbsent(folder.uniqueKey(), folder);
            }
        }

        if (effectiveMode == CloudmapConfig.FolderListMode.ALL || effectiveMode == CloudmapConfig.FolderListMode.SHARED_DRIVES) {
            List<SharedDrive> drives = listSharedDrives();
            for (SharedDrive drive : drives) {
                DriveFolder root = new DriveFolder(
                        drive.id(),
                        drive.name(),
                        Instant.EPOCH,
                        CloudmapConfig.DriveFolderSource.SHARED_DRIVE_ROOT,
                        drive.id(),
                        drive.name(),
                        true
                );
                results.putIfAbsent(root.uniqueKey(), root);

                if (includeSharedDriveFolders) {
                    for (DriveFolder folder : listFolderFiles("mimeType='application/vnd.google-apps.folder' and trashed=false", "drive", drive.id(), drive.name())) {
                        results.put(folder.uniqueKey(), folder);
                    }
                }
            }
        }

        return new ArrayList<>(results.values());
    }

    private List<DriveFolder> listFolderFiles(String query, String corpora, String sharedDriveId, String sharedDriveName)
            throws IOException, InterruptedException {
        List<DriveFolder> results = new ArrayList<>();
        String pageToken = null;

        do {
            String fields = "nextPageToken,files(id,name,modifiedTime,driveId,ownedByMe,shared,capabilities/canAddChildren)";
            StringBuilder url = new StringBuilder(DRIVE_API)
                    .append("/files?q=").append(urlEncode(query))
                    .append("&fields=").append(urlEncode(fields))
                    .append("&pageSize=100")
                    .append("&supportsAllDrives=true")
                    .append("&includeItemsFromAllDrives=true")
                    .append("&corpora=").append(urlEncode(corpora));
            if (sharedDriveId != null && !sharedDriveId.isBlank()) {
                url.append("&driveId=").append(urlEncode(sharedDriveId));
            }
            if (pageToken != null && !pageToken.isBlank()) {
                url.append("&pageToken=").append(urlEncode(pageToken));
            }

            HttpRequest request = authedRequest(URI.create(url.toString()))
                    .GET()
                    .build();
            HttpResponse<String> response = sendString(request);
            ensureSuccess(response);

            JsonObject root = gson.fromJson(response.body(), JsonObject.class);
            JsonArray files = root.getAsJsonArray("files");
            if (files != null) {
                for (JsonElement element : files) {
                    JsonObject obj = element.getAsJsonObject();
                    String id = obj.get("id").getAsString();
                    String name = obj.get("name").getAsString();
                    Instant modifiedTime = obj.has("modifiedTime")
                            ? Instant.parse(obj.get("modifiedTime").getAsString())
                            : Instant.EPOCH;
                    String driveId = getString(obj, "driveId");
                    CloudmapConfig.DriveFolderSource source = classifyFolder(obj, driveId);
                    String driveName = "";
                    if (source == CloudmapConfig.DriveFolderSource.SHARED_DRIVE) {
                        driveName = sharedDriveName == null || sharedDriveName.isBlank() ? driveId : sharedDriveName;
                    }
                    boolean canAddChildren = canAddChildren(obj);
                    results.add(new DriveFolder(id, name, modifiedTime, source, driveId, driveName, canAddChildren));
                }
            }

            pageToken = root.has("nextPageToken") ? root.get("nextPageToken").getAsString() : null;
        } while (pageToken != null && !pageToken.isBlank());

        return results;
    }

    public List<SharedDrive> listSharedDrives() throws IOException, InterruptedException {
        List<SharedDrive> results = new ArrayList<>();
        String pageToken = null;

        do {
            StringBuilder url = new StringBuilder(DRIVE_API)
                    .append("/drives?pageSize=100")
                    .append("&fields=").append(urlEncode("nextPageToken,drives(id,name)"));
            if (pageToken != null && !pageToken.isBlank()) {
                url.append("&pageToken=").append(urlEncode(pageToken));
            }

            HttpRequest request = authedRequest(URI.create(url.toString()))
                    .GET()
                    .build();
            HttpResponse<String> response = sendString(request);
            ensureSuccess(response);

            JsonObject root = gson.fromJson(response.body(), JsonObject.class);
            JsonArray drives = root.getAsJsonArray("drives");
            if (drives != null) {
                for (JsonElement element : drives) {
                    JsonObject obj = element.getAsJsonObject();
                    results.add(new SharedDrive(obj.get("id").getAsString(), obj.get("name").getAsString()));
                }
            }
            pageToken = root.has("nextPageToken") ? root.get("nextPageToken").getAsString() : null;
        } while (pageToken != null && !pageToken.isBlank());

        return results;
    }

    public DriveFile uploadFile(Path file, String relativePath, String folderId, String existingFileId)
            throws IOException, InterruptedException {
        String encodedName = PathCodec.encode(relativePath);
        JsonObject metadata = new JsonObject();
        metadata.addProperty("name", encodedName);
        JsonArray parents = new JsonArray();
        parents.add(folderId);
        metadata.add("parents", parents);
        JsonObject appProps = new JsonObject();
        appProps.addProperty("cloudmapPath", relativePath);
        metadata.add("appProperties", appProps);

        String boundary = "cloudmap_" + UUID.randomUUID();
        byte[] body = buildMultipartBody(boundary, metadata, file);

        boolean isUpdate = existingFileId != null && !existingFileId.isBlank();
        String url = (isUpdate ? DRIVE_UPLOAD + "/files/" + existingFileId : DRIVE_UPLOAD + "/files")
                + "?uploadType=multipart&supportsAllDrives=true";

        HttpRequest request = authedRequest(URI.create(url))
                .header("Content-Type", "multipart/related; boundary=" + boundary)
                .method(isUpdate ? "PATCH" : "POST", HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

        HttpResponse<String> response = sendString(request);
        ensureSuccess(response);
        JsonObject json = gson.fromJson(response.body(), JsonObject.class);
        String id = json.get("id").getAsString();
        String name = json.has("name") ? json.get("name").getAsString() : encodedName;
        Instant modifiedTime = json.has("modifiedTime")
                ? Instant.parse(json.get("modifiedTime").getAsString())
                : Instant.now();
        return new DriveFile(id, name, modifiedTime, appPropsToMap(appProps));
    }

    public void downloadFile(String fileId, Path destination) throws IOException, InterruptedException {
        String url = DRIVE_API + "/files/" + fileId + "?alt=media&supportsAllDrives=true";
        HttpRequest request = authedRequest(URI.create(url))
                .GET()
                .build();

        HttpResponse<byte[]> response = sendBytes(request);
        ensureSuccess(response);

        Files.createDirectories(destination.getParent());
        Files.write(destination, response.body());
    }

    private HttpRequest.Builder authedRequest(URI uri) throws IOException, InterruptedException {
        String token = auth.getAccessToken();
        return HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json");
    }

    private HttpResponse<String> sendString(HttpRequest request) throws IOException, InterruptedException {
        return sendWithRetry(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> sendBytes(HttpRequest request) throws IOException, InterruptedException {
        return sendWithRetry(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private <T> HttpResponse<T> sendWithRetry(HttpRequest request, BodyHandler<T> bodyHandler)
            throws IOException, InterruptedException {
        for (int attempt = 0; ; attempt++) {
            rateLimiter.acquire();
            HttpResponse<T> response = httpClient.send(request, bodyHandler);
            if (!shouldRetry(response) || attempt >= MAX_RETRIES) {
                return response;
            }
            Thread.sleep(backoffMillis(response, attempt));
        }
    }

    private boolean shouldRetry(HttpResponse<?> response) {
        int statusCode = response.statusCode();
        if (statusCode == 429 || statusCode == 500 || statusCode == 502 || statusCode == 503 || statusCode == 504) {
            return true;
        }
        if (statusCode == 403) {
            String body = bodyText(response).toLowerCase();
            return body.contains("ratelimitexceeded")
                    || body.contains("userratelimitexceeded")
                    || body.contains("quotaexceeded");
        }
        return false;
    }

    private long backoffMillis(HttpResponse<?> response, int attempt) {
        long retryAfterMillis = response.headers()
                .firstValue("Retry-After")
                .flatMap(value -> {
                    try {
                        return java.util.Optional.of(Long.parseLong(value.trim()) * 1000L);
                    } catch (NumberFormatException e) {
                        return java.util.Optional.empty();
                    }
                })
                .orElse(0L);
        if (retryAfterMillis > 0L) {
            return Math.min(MAX_BACKOFF_MILLIS, Math.max(1_000L, retryAfterMillis));
        }

        long exponential = Math.min(MAX_BACKOFF_MILLIS, 1_000L << Math.min(attempt, 5));
        return exponential + ThreadLocalRandom.current().nextLong(1_000L);
    }

    private void ensureSuccess(HttpResponse<?> response) throws IOException {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Drive API error: " + response.statusCode() + " " + bodyText(response));
        }
    }

    private String bodyText(HttpResponse<?> response) {
        Object body = response.body();
        if (body instanceof String text) {
            return text;
        }
        if (body instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        if (body instanceof InputStream) {
            return "";
        }
        return body == null ? "" : body.toString();
    }

    private byte[] buildMultipartBody(String boundary, JsonObject metadata, Path file) throws IOException {
        String mimeType = Files.probeContentType(file);
        if (mimeType == null || mimeType.isBlank()) {
            mimeType = "application/octet-stream";
        }

        String jsonPart = "--" + boundary + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + gson.toJson(metadata) + "\r\n";

        String fileHeader = "--" + boundary + "\r\n"
                + "Content-Type: " + mimeType + "\r\n\r\n";

        String footer = "\r\n--" + boundary + "--\r\n";

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jsonPart.getBytes(StandardCharsets.UTF_8));
        out.write(fileHeader.getBytes(StandardCharsets.UTF_8));
        out.write(Files.readAllBytes(file));
        out.write(footer.getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private Map<String, String> appPropsToMap(JsonObject props) {
        Map<String, String> map = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : props.entrySet()) {
            map.put(entry.getKey(), entry.getValue().getAsString());
        }
        return map;
    }

    private CloudmapConfig.DriveFolderSource classifyFolder(JsonObject obj, String sharedDriveId) {
        if (sharedDriveId != null && !sharedDriveId.isBlank()) {
            return CloudmapConfig.DriveFolderSource.SHARED_DRIVE;
        }
        boolean shared = getBoolean(obj, "shared", false);
        boolean ownedByMe = getBoolean(obj, "ownedByMe", true);
        if (shared && !ownedByMe) {
            return CloudmapConfig.DriveFolderSource.SHARED_WITH_ME;
        }
        return CloudmapConfig.DriveFolderSource.MY_DRIVE;
    }

    private boolean canAddChildren(JsonObject obj) {
        JsonObject capabilities = obj.getAsJsonObject("capabilities");
        if (capabilities == null) {
            return true;
        }
        return getBoolean(capabilities, "canAddChildren", true);
    }

    private static String getString(JsonObject obj, String key) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return "";
        }
        return obj.get(key).getAsString();
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean defaultValue) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return defaultValue;
        }
        return obj.get(key).getAsBoolean();
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    public record DriveFile(String id, String name, Instant modifiedTime, Map<String, String> appProperties) {
    }

    public record DriveFolder(
            String id,
            String name,
            Instant modifiedTime,
            CloudmapConfig.DriveFolderSource source,
            String sharedDriveId,
            String sharedDriveName,
            boolean canAddChildren
    ) {
        private String uniqueKey() {
            return source.name() + ":" + id;
        }
    }

    public record SharedDrive(String id, String name) {
    }
}
