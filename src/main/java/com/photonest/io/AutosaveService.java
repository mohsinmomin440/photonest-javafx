package com.photonest.io;

import com.photonest.core.CancelToken;
import com.photonest.core.Document;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import com.photonest.filter.FilterRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Manages periodic crash-recovery snapshots ({@code <sessionId>.pnest} + {@code <sessionId>.meta.json})
 * in a recovery directory. Callers pass an isolated {@link Document#snapshot()} taken on the FX thread.
 */
public final class AutosaveService {

    private static final Logger LOGGER = System.getLogger(AutosaveService.class.getName());
    private static final String PNEST_SUFFIX = ".pnest";
    private static final String META_SUFFIX = ".meta.json";
    private static final long MAX_META_BYTES = 1024L * 1024L;

    public record RecoveryEntry(
            UUID sessionId,
            String title,
            Path originalPath,
            Path recoveryFile,
            long savedEpochMillis) {}

    private record RecoveryMeta(
            String sessionId,
            String title,
            String originalPath,
            long savedEpochMillis) {}

    private final Path recoveryDir;

    public AutosaveService() {
        this(Path.of(System.getProperty("user.home"), ".photonest", "recovery"));
    }

    public AutosaveService(Path recoveryDir) {
        this.recoveryDir = Objects.requireNonNull(recoveryDir, "recoveryDir").toAbsolutePath();
    }

    public Path recoveryDir() {
        return recoveryDir;
    }

    /**
     * Atomically writes {@code <sessionId>.pnest} and {@code <sessionId>.meta.json} for {@code docSnapshot}.
     */
    public void saveRecovery(
            UUID sessionId,
            String title,
            Path originalPath,
            Document docSnapshot,
            PixelImage preview,
            CancelToken token) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(docSnapshot, "docSnapshot");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        Path pnestPath = recoveryDir.resolve(sessionId + PNEST_SUFFIX);
        Path metaPath = recoveryDir.resolve(sessionId + META_SUFFIX);
        String effectiveTitle = (title == null || title.isBlank()) ? "Untitled" : title;

        ProjectWriter.write(docSnapshot, preview, pnestPath, effectiveToken);

        RecoveryMeta meta = new RecoveryMeta(
                sessionId.toString(),
                effectiveTitle,
                originalPath != null ? originalPath.toAbsolutePath().toString() : null,
                System.currentTimeMillis());

        AtomicFileOps.writeAtomically(
                metaPath,
                ".photonest-meta-",
                true,
                "Could not write recovery metadata to",
                effectiveToken,
                tempFile -> {
                    byte[] json = ProjectManifest.MAPPER.writeValueAsBytes(meta);
                    Files.write(tempFile, json);
                });
    }

    /**
     * Removes both {@code <sessionId>.pnest} and {@code <sessionId>.meta.json} if present.
     */
    public void removeRecovery(UUID sessionId) {
        Objects.requireNonNull(sessionId, "sessionId");
        Path pnestPath = recoveryDir.resolve(sessionId + PNEST_SUFFIX);
        Path metaPath = recoveryDir.resolve(sessionId + META_SUFFIX);
        try {
            Files.deleteIfExists(metaPath);
            Files.deleteIfExists(pnestPath);
        } catch (IOException e) {
            throw new PhotonestException(
                    "Could not remove recovery files for session " + sessionId + ".", e);
        }
    }

    /**
     * Scans {@link #recoveryDir()} for valid {@code .meta.json} + {@code .pnest} pairs, sorted newest first.
     * Corrupt or orphaned metadata files are logged and skipped.
     */
    public List<RecoveryEntry> listRecoverable() {
        if (!Files.isDirectory(recoveryDir)) {
            return List.of();
        }
        List<RecoveryEntry> entries = new ArrayList<>();
        try (Stream<Path> stream = Files.list(recoveryDir)) {
            List<Path> metaFiles = stream
                    .filter(p -> Files.isRegularFile(p)
                            && p.getFileName().toString().endsWith(META_SUFFIX))
                    .toList();
            for (Path metaFile : metaFiles) {
                readValidEntry(metaFile).ifPresent(entries::add);
            }
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to scan recovery directory: " + recoveryDir, e);
            return List.of();
        }
        entries.sort(Comparator.comparingLong(RecoveryEntry::savedEpochMillis).reversed());
        return List.copyOf(entries);
    }

    /**
     * Loads the recovered {@link Document} from {@code entry}.
     */
    public Document readRecovery(
            RecoveryEntry entry, FilterRegistry registry, CancelToken token) {
        Objects.requireNonNull(entry, "entry");
        return ProjectReader.read(entry.recoveryFile(), registry, token);
    }

    private Optional<RecoveryEntry> readValidEntry(Path metaFile) {
        try {
            if (!Files.isReadable(metaFile) || Files.size(metaFile) > MAX_META_BYTES) {
                return Optional.empty();
            }
            byte[] jsonBytes;
            try (InputStream raw = Files.newInputStream(metaFile);
                    InputStream bounded = ProjectPngCodec.boundedStream(
                            raw, MAX_META_BYTES, metaFile.getFileName().toString())) {
                jsonBytes = bounded.readAllBytes();
            }
            RecoveryMeta meta = ProjectManifest.MAPPER.readValue(jsonBytes, RecoveryMeta.class);
            if (meta == null || meta.sessionId() == null || meta.sessionId().isBlank()) {
                return Optional.empty();
            }
            UUID sessionId = UUID.fromString(meta.sessionId());
            Path recoveryFile = recoveryDir.resolve(sessionId + PNEST_SUFFIX);
            if (!Files.isRegularFile(recoveryFile) || !Files.isReadable(recoveryFile)) {
                return Optional.empty();
            }
            Path originalPath = meta.originalPath() != null && !meta.originalPath().isBlank()
                    ? Path.of(meta.originalPath())
                    : null;
            String title = (meta.title() == null || meta.title().isBlank()) ? "Untitled" : meta.title();
            return Optional.of(new RecoveryEntry(
                    sessionId, title, originalPath, recoveryFile, meta.savedEpochMillis()));
        } catch (IOException | IllegalArgumentException | PhotonestException e) {
            LOGGER.log(Level.WARNING, "Ignoring corrupt or orphaned recovery metadata: " + metaFile, e);
            return Optional.empty();
        }
    }
}
