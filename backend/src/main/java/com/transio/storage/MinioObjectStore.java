package com.transio.storage;

import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class MinioObjectStore implements ObjectStore {
    private final MinioClient client;

    MinioObjectStore(MinioClient client) {
        this.client = client;
    }

    @Override
    public void put(String bucket, String key, InputStream data, long size, String contentType) {
        call(() -> client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                .stream(data, size, -1).contentType(contentType).build()));
    }

    @Override
    public InputStream open(String bucket, String key) {
        return call(() -> client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build()));
    }

    @Override
    public Optional<Stat> stat(String bucket, String key) {
        try {
            var result = call(() -> client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build()));
            return Optional.of(new Stat(result.size(), result.contentType()));
        } catch (StorageFailure ex) {
            if (ex.code() == StorageFailure.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw ex;
        }
    }

    @Override
    public void remove(String bucket, String key) {
        try {
            call(() -> {
                client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
                return null;
            });
        } catch (StorageFailure ex) {
            if (ex.code() != StorageFailure.Code.NOT_FOUND) {
                throw ex;
            }
        }
    }

    @Override
    public Iterable<String> keys(String bucket, String prefix) {
        var items = client.listObjects(ListObjectsArgs.builder().bucket(bucket).prefix(prefix).recursive(true).build());
        return () -> {
            var iterator = items.iterator();
            return new Iterator<String>() {
                public boolean hasNext() {
                    return call(iterator::hasNext);
                }

                public String next() {
                    return call(() -> iterator.next().get().objectName());
                }
            };
        };
    }

    private static <T> T call(Checked<T> operation) {
        try {
            return operation.run();
        } catch (ErrorResponseException ex) {
            String code = ex.errorResponse().code();
            if ("NoSuchKey".equals(code) || "NoSuchObject".equals(code)) {
                throw new StorageFailure(StorageFailure.Code.NOT_FOUND);
            }
            throw new StorageFailure(StorageFailure.Code.UNAVAILABLE);
        } catch (Exception ex) {
            throw new StorageFailure(StorageFailure.Code.UNAVAILABLE);
        }
    }

    private interface Checked<T> {
        T run() throws Exception;
    }
}
