package com.transio.storage;

import static com.transio.storage.StorageFailure.Code.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StorageService {
    static final String PREFIX = "transio-files/v1/";

    public enum Purpose { SOURCE, EXPORT }
    public enum Deletion { DELETED, PENDING }
    public record FileMetadata(UUID id, String filename, String contentType, long sizeBytes, String sha256,
            Instant createdAt, Instant expiresAt) {}
    public record Download(FileMetadata metadata, InputStream data) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            data.close();
        }
    }

    private final StorageRepository repository;
    private final ObjectStore objects;
    private final UploadInspector inspector;
    private final StorageProperties settings;

    StorageService(StorageRepository repository, ObjectStore objects, UploadInspector inspector, StorageProperties settings) {
        this.repository = repository;
        this.objects = objects;
        this.inspector = inspector;
        this.settings = settings;
    }

    /** The caller closes source. Metadata and object writes use separate commits. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public FileMetadata upload(UUID owner, Purpose purpose, String filename, InputStream source) {
        try (var staged = inspector.inspect(filename, source)) {
            UUID id = UUID.randomUUID();
            String bucket = settings.bucket();
            String key = PREFIX + id;
            repository.insert(id, owner, bucket, key, purpose, staged, settings.pendingTtl());
            try {
                try (var data = Files.newInputStream(staged.path())) {
                    objects.put(bucket, key, data, staged.size(), staged.contentType());
                }
                var uploaded = objects.stat(bucket, key).orElseThrow(() -> new StorageFailure(UNAVAILABLE));
                if (uploaded.size() != staged.size() || !staged.contentType().equals(uploaded.contentType())) {
                    throw new StorageFailure(UNAVAILABLE);
                }
                return dto(repository.ready(id, settings.retention())
                        .orElseThrow(() -> new StorageFailure(UNAVAILABLE)));
            } catch (IOException | StorageFailure | DataAccessException ex) {
                compensate(id);
                throw new StorageFailure(UNAVAILABLE);
            }
        } catch (DataAccessException ex) {
            throw new StorageFailure(UNAVAILABLE);
        }
    }

    public FileMetadata metadata(UUID owner, UUID id) {
        return dto(visible(owner, id));
    }

    public boolean exists(UUID owner, UUID id) {
        try {
            return repository.visible(owner, id)
                    .map(entry -> objects.stat(entry.bucket(), entry.key()).isPresent()).orElse(false);
        } catch (DataAccessException ex) {
            throw new StorageFailure(UNAVAILABLE);
        }
    }

    public Download download(UUID owner, UUID id) {
        var entry = visible(owner, id);
        try {
            return new Download(dto(entry), objects.open(entry.bucket(), entry.key()));
        } catch (StorageFailure ex) {
            if (ex.code() == NOT_FOUND) {
                throw new StorageFailure(UNAVAILABLE);
            }
            throw ex;
        }
    }

    /** Joins the caller's transaction when attaching a file to a resource owned by the same user. */
    public void retain(UUID owner, UUID id, Purpose purpose) {
        if (!repository.retain(owner, id, purpose)) {
            throw new StorageFailure(NOT_FOUND);
        }
    }

    /** Queue removal in the same database transaction that detaches a retained file. */
    public void retire(UUID owner, UUID id) {
        repository.requestDelete(owner, id, true);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Deletion delete(UUID owner, UUID id) {
        try {
            repository.requestDelete(owner, id, false);
            var entry = repository.owned(owner, id).orElseThrow(() -> new StorageFailure(NOT_FOUND));
            return switch (entry.state()) {
                case PENDING -> throw new StorageFailure(NOT_FOUND);
                case READY -> throw new StorageFailure(ATTACHED);
                case DELETED -> Deletion.DELETED;
                case DELETE_PENDING -> completeDelete(entry);
            };
        } catch (DataAccessException ex) {
            throw new StorageFailure(UNAVAILABLE);
        }
    }

    void cleanup() {
        repository.expire(50);
        for (var entry : repository.due(settings.retryDelay(), 50)) {
            completeDelete(entry);
        }
    }

    private StorageRepository.Entry visible(UUID owner, UUID id) {
        try {
            return repository.visible(owner, id).orElseThrow(() -> new StorageFailure(NOT_FOUND));
        } catch (DataAccessException ex) {
            throw new StorageFailure(UNAVAILABLE);
        }
    }

    private void compensate(UUID id) {
        try {
            repository.cancelUpload(id).ifPresent(this::completeDelete);
        } catch (DataAccessException ex) {
            LoggerFactory.getLogger(StorageService.class).warn("Storage upload recovery deferred");
        }
    }

    private Deletion completeDelete(StorageRepository.Entry entry) {
        try {
            objects.remove(entry.bucket(), entry.key());
        } catch (StorageFailure ex) {
            return Deletion.PENDING;
        }
        try {
            repository.deleted(entry.id());
            return Deletion.DELETED;
        } catch (DataAccessException ex) {
            return Deletion.PENDING;
        }
    }

    private static FileMetadata dto(StorageRepository.Entry entry) {
        return new FileMetadata(entry.id(), entry.filename(), entry.type(), entry.size(),
                HexFormat.of().formatHex(entry.checksum()), entry.created(), entry.expires());
    }
}
