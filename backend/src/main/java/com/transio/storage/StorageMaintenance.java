package com.transio.storage;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
class StorageMaintenance {
    private final StorageService files;
    private final ObjectStore objects;
    private final StorageRepository repository;
    private final StorageProperties settings;

    StorageMaintenance(StorageService files, ObjectStore objects, StorageRepository repository, StorageProperties settings) {
        this.files = files;
        this.objects = objects;
        this.repository = repository;
        this.settings = settings;
    }

    @Scheduled(fixedDelayString = "${transio.storage.retry-delay:PT1M}", initialDelayString = "PT1M")
    void cleanup() {
        try {
            files.cleanup();
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(StorageMaintenance.class).warn("Storage cleanup deferred");
        }
    }

    @Scheduled(cron = "${transio.storage.orphan-scan-cron:0 0 3 * * *}", zone = "UTC")
    void reportOrphans() {
        try {
            int count = findOrphans(100).size();
            if (count > 0) {
                LoggerFactory.getLogger(StorageMaintenance.class).warn("Detected {} untracked storage objects (max 100)", count);
            }
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(StorageMaintenance.class).warn("Storage orphan inventory unavailable");
        }
    }

    List<String> findOrphans(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Orphan limit must be positive");
        }
        var untracked = new ArrayList<String>();
        for (String key : objects.keys(settings.bucket(), StorageService.PREFIX)) {
            if (!repository.tracks(settings.bucket(), key)) {
                untracked.add(key);
                if (untracked.size() == limit) {
                    break;
                }
            }
        }
        return List.copyOf(untracked);
    }
}
