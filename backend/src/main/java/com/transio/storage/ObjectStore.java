package com.transio.storage;

import java.io.InputStream;
import java.util.Optional;

/** Private storage port. Callers use StorageService so ownership and state are enforced. */
interface ObjectStore {
    record Stat(long size, String contentType) {}

    void put(String bucket, String key, InputStream data, long size, String contentType);

    InputStream open(String bucket, String key);

    Optional<Stat> stat(String bucket, String key);

    void remove(String bucket, String key);

    Iterable<String> keys(String bucket, String prefix);
}
