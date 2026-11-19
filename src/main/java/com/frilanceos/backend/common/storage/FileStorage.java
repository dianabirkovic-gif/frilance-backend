package com.frilanceos.backend.common.storage;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * Where uploaded bytes live: a directory on the server's disk, one flat file
 * per upload, named by a random key.
 *
 * <p>The key is the only thing that ever reaches the file system. What the user
 * called the file is stored in the database and handed back in the download's
 * headers, but it is never part of a path — so a name like {@code ../../etc/x}
 * has nothing to traverse. {@link #resolve} refuses anything that is not a
 * canonical UUID as a second line of defence.
 *
 * <p>Local disk is a deliberate first step: one server, one volume (see the
 * compose file). Moving to object storage means re-implementing this class;
 * nothing else knows where the bytes are.
 */
@Component
public class FileStorage {

    private static final Pattern KEY = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final Path root;

    public FileStorage(@Value("${app.storage.dir}") String dir) {
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    @PostConstruct
    void createRoot() throws IOException {
        Files.createDirectories(root);
    }

    /** Streams {@code content} to a new file and returns its key. */
    public String store(InputStream content) {
        String key = UUID.randomUUID().toString();
        try {
            Files.copy(content, resolve(key), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not store upload", e);
        }
        return key;
    }

    public Resource load(String key) {
        return new FileSystemResource(resolve(key));
    }

    /** Best-effort: a missing file is already the state the caller wanted. */
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete stored file", e);
        }
    }

    private Path resolve(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return path;
    }
}
