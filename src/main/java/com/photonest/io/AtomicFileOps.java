package com.photonest.io;

import com.photonest.core.CancelToken;
import com.photonest.core.PhotonestException;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.concurrent.CancellationException;

/**
 * Shared atomic temporary-file write and replacement helper for {@code com.photonest.io}.
 */
final class AtomicFileOps {

    private static final Logger LOGGER = System.getLogger(AtomicFileOps.class.getName());

    @FunctionalInterface
    interface TempFileWriter {
        void write(Path tempFile) throws IOException;
    }

    private AtomicFileOps() {}

    static void writeAtomically(
            Path target,
            String tempPrefix,
            boolean createParentDirs,
            String errorContext,
            CancelToken token,
            TempFileWriter writer) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(writer, "writer");
        CancelToken effectiveToken = token != null ? token : CancelToken.none();
        effectiveToken.throwIfCancelled();

        Path absoluteTarget = target.toAbsolutePath();
        Path parent = absoluteTarget.getParent();
        if (parent == null) {
            throw new PhotonestException(errorContext + " \"" + target + "\": invalid destination path.");
        }
        if (createParentDirs) {
            try {
                Files.createDirectories(parent);
            } catch (IOException e) {
                throw new PhotonestException(
                        errorContext + " \"" + target + "\": could not create destination folder.", e);
            }
        }
        if (!Files.isDirectory(parent)) {
            throw new PhotonestException(
                    errorContext + " \"" + target + "\": destination folder does not exist.");
        }
        if (Files.isDirectory(absoluteTarget)) {
            throw new PhotonestException(
                    errorContext + " \"" + target + "\": destination is a directory.");
        }

        Path tempFile = null;
        try {
            tempFile = Files.createTempFile(parent, tempPrefix, ".tmp");
            writer.write(tempFile);
            effectiveToken.throwIfCancelled();
            moveReplacingTarget(tempFile, absoluteTarget);
            tempFile = null;
        } catch (CancellationException | PhotonestException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (effectiveToken.isCancelled()) {
                effectiveToken.throwIfCancelled();
            }
            throw new PhotonestException(errorContext + " \"" + target + "\".", e);
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException cleanupEx) {
                    LOGGER.log(Level.WARNING, "Failed to clean up temporary file: " + tempFile, cleanupEx);
                }
            }
        }
    }

    private static void moveReplacingTarget(Path tempFile, Path target) throws IOException {
        try {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
