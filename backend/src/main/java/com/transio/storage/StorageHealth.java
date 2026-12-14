package com.transio.storage;

import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.errors.ErrorResponseException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component("minio")
class StorageHealth implements HealthIndicator {
    private final MinioClient client;
    private final String bucket;
    private final boolean initializeBucket;

    StorageHealth(MinioClient client, @Value("${transio.storage.bucket}") String bucket,
            @Value("${transio.storage.initialize-bucket}") boolean initializeBucket) {
        this.client = client;
        this.bucket = bucket;
        this.initializeBucket = initializeBucket;
    }

    @EventListener(ApplicationReadyEvent.class)
    void initialize() throws Exception {
        if (initializeBucket && !bucketExists()) {
            try {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            } catch (ErrorResponseException ex) {
                if (!"BucketAlreadyOwnedByYou".equals(ex.errorResponse().code()) || !bucketExists()) {
                    throw ex;
                }
            }
        }
    }

    @Override
    public Health health() {
        try {
            return bucketExists() ? Health.up().build() : Health.down().build();
        } catch (Exception ex) {
            return Health.down().build();
        }
    }

    private boolean bucketExists() throws Exception {
        return client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
    }
}
