package com.moneylens.backend.smartsnap.hybrid;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.file.StandardOpenOption.*;

/** Isolated QA consent and one-way dispatch fence, containing metadata only. */
final class VisionProductQaConsentStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Object JVM_LOCK = new Object();

    record Grant(long owner, String session, String scope, String notice, String sourceSha256,
                 String payloadSha256, long expiresAt) {}

    private final Path directory;
    private final Clock clock;

    VisionProductQaConsentStore(Path directory, Clock clock) throws IOException {
        Files.createDirectories(directory);
        this.directory = directory.toRealPath();
        this.clock = clock;
    }

    void grant(UUID draft, Grant grant) throws IOException {
        locked(() -> {
            if (grant.expiresAt() <= clock.millis()) throw new IllegalArgumentException("Expired consent");
            if (Files.exists(file(draft, ".revoked")) || Files.exists(file(draft, ".dispatch"))) {
                throw new IllegalStateException("Consent cannot be reopened");
            }
            try (var files = Files.list(directory)) {
                if (files.filter(path -> path.getFileName().toString().endsWith(".consent")).limit(512).count() >= 512) {
                    throw new IllegalStateException("QA consent capacity reached");
                }
            }
            if (!create(file(draft, ".consent"), JSON.writeValueAsBytes(grant))) {
                throw new IllegalStateException("Consent already registered");
            }
            return null;
        });
    }

    boolean approved(UUID draft, Grant expected) throws IOException {
        return locked(() -> matches(draft, expected));
    }

    boolean claim(UUID draft, Grant expected) throws IOException {
        return locked(() -> matches(draft, expected) && create(file(draft, ".dispatch"), new byte[0]));
    }

    void revoke(UUID draft, long owner, String session) throws IOException {
        locked(() -> {
            Grant stored = read(draft);
            if (stored == null || stored.owner() != owner || !stored.session().equals(session)) {
                throw new IllegalArgumentException("Consent not found");
            }
            create(file(draft, ".revoked"), new byte[0]);
            return null;
        });
    }

    private boolean matches(UUID draft, Grant expected) throws IOException {
        if (Files.exists(file(draft, ".revoked"))) return false;
        Grant actual = read(draft);
        return actual != null && actual.expiresAt() > clock.millis()
                && actual.owner() == expected.owner() && actual.session().equals(expected.session())
                && actual.scope().equals(expected.scope()) && actual.notice().equals(expected.notice())
                && actual.sourceSha256().equals(expected.sourceSha256())
                && actual.payloadSha256().equals(expected.payloadSha256());
    }

    private Grant read(UUID draft) throws IOException {
        Path file = file(draft, ".consent");
        if (!Files.exists(file)) return null;
        try (var stream = Files.newInputStream(file)) {
            byte[] contents = stream.readNBytes(2049);
            if (contents.length > 2048) throw new IOException("Invalid QA consent record");
            return JSON.readValue(contents, Grant.class);
        }
    }

    private Path file(UUID draft, String suffix) {
        return directory.resolve(draft + suffix);
    }

    private static boolean create(Path file, byte[] value) throws IOException {
        try (var channel = FileChannel.open(file, CREATE_NEW, WRITE, DSYNC)) {
            var buffer = java.nio.ByteBuffer.wrap(value);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
            return true;
        } catch (FileAlreadyExistsException duplicate) {
            return false;
        }
    }

    private <T> T locked(IoOperation<T> action) throws IOException {
        synchronized (JVM_LOCK) {
            try (var channel = FileChannel.open(directory.resolve("store.lock"), CREATE, WRITE);
                 var ignored = channel.lock()) {
                return action.run();
            }
        }
    }

    private interface IoOperation<T> {
        T run() throws IOException;
    }
}
