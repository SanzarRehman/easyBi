package com.easybi.ingest;

import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.connection.ConnectionDeleted;
import com.easybi.connector.ConnectorFields;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * Uploaded files waiting to be imported. Each lives in the temp directory only until it is imported, replaced,
 * or {@code uploadTtlMinutes} old; leftovers from an earlier run are deleted at startup. Originals are never kept.
 * An upload belongs to one connection and the user who sent it.
 */
@Component
public class UploadStore implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(UploadStore.class);
    static final String SUFFIX = ".upload";
    private static final byte[] ZIP = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] OLE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};

    private final Path dir;
    private final long maxBytes;
    private final Duration ttl;
    private final AppClock clock;
    private final Map<String, Upload> uploads = new ConcurrentHashMap<>();

    public UploadStore(IngestProperties properties, AppClock clock) {
        this.dir = Path.of(properties.files().tempDir()).toAbsolutePath().normalize();
        this.maxBytes = properties.files().maxUploadMb() * 1024L * 1024L;
        this.ttl = Duration.ofMinutes(properties.files().uploadTtlMinutes());
        this.clock = clock;
        try {
            Files.createDirectories(dir);
            deleteLeftovers();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot use the upload directory " + dir, e);
        }
    }

    /** A stored upload. {@code fileName} is the client's file name (shown only, never used as a path). */
    public record Upload(String id, long connectionId, long userId, Path path, String fileName, long sizeBytes,
                         Instant createdAt) {
    }

    /** Stores the file; {@code excel} checks it is an .xlsx workbook (an old .xls gets a clear message). */
    public Upload save(long connectionId, long userId, MultipartFile file, boolean excel) {
        if (file == null || file.isEmpty()) {
            throw ConnectorFields.bad("The file is empty");
        }
        if (file.getSize() > maxBytes) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "The file is larger than the upload limit of "
                    + maxBytes / (1024 * 1024) + " MB");
        }
        String id = UUID.randomUUID().toString();
        Path path = dir.resolve(id + SUFFIX);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, path, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            delete(path);
            throw new ApiException(HttpStatus.BAD_REQUEST, "The file could not be received");
        }
        if (excel) {
            checkWorkbook(path);
        }
        Upload upload = new Upload(id, connectionId, userId, path, displayName(file.getOriginalFilename()),
                file.getSize(), clock.now());
        uploads.put(id, upload);
        return upload;
    }

    /** The upload, if it exists and belongs to this connection and user (404 otherwise: no probing). */
    public Upload require(String id, long connectionId, long userId) {
        return find(id).filter(u -> u.connectionId() == connectionId && u.userId() == userId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "The upload no longer exists; upload "
                        + "the file again"));
    }

    Optional<Upload> find(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(uploads.get(id));
    }

    public void remove(String id) {
        Upload upload = id == null ? null : uploads.remove(id);
        if (upload != null) {
            delete(upload.path());
        }
    }

    @EventListener
    public void connectionDeleted(ConnectionDeleted event) {
        removeConnection(event.connectionId());
    }

    /** Uploads of a deleted connection. */
    public void removeConnection(long connectionId) {
        List.copyOf(uploads.values()).stream().filter(u -> u.connectionId() == connectionId)
                .forEach(u -> remove(u.id()));
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    public void expire() {
        Instant cutoff = clock.now().minus(ttl);
        List.copyOf(uploads.values()).stream().filter(u -> u.createdAt().isBefore(cutoff))
                .forEach(u -> remove(u.id()));
    }

    int size() {
        return uploads.size();
    }

    @Override
    public void destroy() {
        List.copyOf(uploads.keySet()).forEach(this::remove);
    }

    private void deleteLeftovers() throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*" + SUFFIX)) {
            for (Path f : files) {
                delete(f);
            }
        }
    }

    private void checkWorkbook(Path path) {
        byte[] head = new byte[4];
        try (InputStream in = Files.newInputStream(path)) {
            int n = in.readNBytes(head, 0, 4);
            if (n == 4 && java.util.Arrays.equals(head, ZIP)) {
                return;
            }
        } catch (IOException e) {
            // reported below
        }
        delete(path);
        if (java.util.Arrays.equals(head, OLE)) {
            throw ConnectorFields.bad("Old .xls workbooks are not supported; save the file as .xlsx (Excel "
                    + "2007 or later) or .csv and upload it again");
        }
        throw ConnectorFields.bad("The file is not an .xlsx workbook");
    }

    static String displayName(String original) {
        if (original == null || original.isBlank()) {
            return "upload";
        }
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "").strip();
        return name.isEmpty() ? "upload" : name.length() > 200 ? name.substring(0, 200) : name;
    }

    private static void delete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Could not delete the upload file {}: {}", path.getFileName(), e.getMessage());
        }
    }
}
