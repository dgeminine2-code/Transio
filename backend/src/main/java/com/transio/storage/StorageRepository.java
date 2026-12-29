package com.transio.storage;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class StorageRepository {
    enum State { PENDING, READY, DELETE_PENDING, DELETED }
    record Entry(UUID id, UUID owner, String bucket, String key, StorageService.Purpose purpose,
            String filename, String type, long size, byte[] checksum, State state, Instant created, Instant expires) {}

    private final JdbcTemplate jdbc;

    StorageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID id, UUID owner, String bucket, String key, StorageService.Purpose purpose,
            UploadInspector.Staged staged, Duration ttl) {
        jdbc.update("""
                INSERT INTO storage.objects (id,user_id,bucket,object_key,purpose,original_filename,
                    content_type,size_bytes,sha256,status,expires_at)
                VALUES (?,?,?,?,?,?,?,?,?,'PENDING',now() + ? * interval '1 millisecond')
                """, id, owner, bucket, key, purpose.name(), staged.filename(), staged.contentType(),
                staged.size(), staged.checksum(), ttl.toMillis());
    }

    Optional<Entry> ready(UUID id, Duration retention) {
        return jdbc.query("""
                UPDATE storage.objects SET status='READY', updated_at=now(),
                    expires_at=now() + ? * interval '1 millisecond'
                WHERE id=? AND status='PENDING' AND expires_at>now() RETURNING *
                """, StorageRepository::map, retention.toMillis(), id).stream().findFirst();
    }

    Optional<Entry> owned(UUID owner, UUID id) {
        return jdbc.query("""
                SELECT * FROM storage.objects WHERE id=? AND user_id=?
                """, StorageRepository::map, id, owner).stream().findFirst();
    }

    Optional<Entry> visible(UUID owner, UUID id) {
        return jdbc.query("""
                SELECT * FROM storage.objects WHERE id=? AND user_id=? AND status='READY'
                    AND (expires_at IS NULL OR expires_at>now())
                """, StorageRepository::map, id, owner).stream().findFirst();
    }

    boolean retain(UUID owner, UUID id, StorageService.Purpose purpose) {
        return jdbc.update("""
                UPDATE storage.objects SET expires_at=NULL, updated_at=now()
                WHERE id=? AND user_id=? AND purpose=? AND status='READY'
                    AND (expires_at IS NULL OR expires_at>now())
                """, id, owner, purpose.name()) == 1;
    }

    void requestDelete(UUID owner, UUID id, boolean includeAttached) {
        jdbc.update("""
                UPDATE storage.objects SET status='DELETE_PENDING', updated_at=now()
                WHERE id=? AND user_id=? AND status='READY' AND (expires_at IS NOT NULL OR ?)
                """, id, owner, includeAttached);
    }

    Optional<Entry> cancelUpload(UUID id) {
        return jdbc.query("""
                UPDATE storage.objects SET status='DELETE_PENDING', updated_at=now()
                WHERE id=? AND status='PENDING' RETURNING *
                """, StorageRepository::map, id).stream().findFirst();
    }

    void expire(int limit) {
        jdbc.update("""
                WITH expired AS (
                    SELECT id FROM storage.objects WHERE status IN ('PENDING', 'READY') AND expires_at<=now()
                    ORDER BY expires_at, id LIMIT ? FOR UPDATE SKIP LOCKED
                )
                UPDATE storage.objects SET status='DELETE_PENDING', updated_at=now()
                WHERE id IN (SELECT id FROM expired)
                """, limit);
    }

    List<Entry> due(Duration retryDelay, int limit) {
        return jdbc.query("""
                WITH due AS (
                    SELECT id FROM storage.objects WHERE status='DELETE_PENDING'
                        AND updated_at<=now() - ? * interval '1 millisecond'
                    ORDER BY updated_at, id LIMIT ? FOR UPDATE SKIP LOCKED
                )
                UPDATE storage.objects SET updated_at=now() WHERE id IN (SELECT id FROM due) RETURNING *
                """, StorageRepository::map, retryDelay.toMillis(), limit);
    }

    void deleted(UUID id) {
        jdbc.update("""
                UPDATE storage.objects SET status='DELETED', deleted_at=now(), updated_at=now()
                WHERE id=? AND status='DELETE_PENDING'
                """, id);
    }

    boolean tracks(String bucket, String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM storage.objects WHERE bucket=? AND object_key=? AND status<>'DELETED')
                """, Boolean.class, bucket, key));
    }

    private static Entry map(ResultSet rs, int row) throws SQLException {
        var expires = rs.getTimestamp("expires_at");
        return new Entry(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getString("bucket"), rs.getString("object_key"), StorageService.Purpose.valueOf(rs.getString("purpose")),
                rs.getString("original_filename"), rs.getString("content_type"), rs.getLong("size_bytes"),
                rs.getBytes("sha256"), State.valueOf(rs.getString("status")), rs.getTimestamp("created_at").toInstant(),
                expires == null ? null : expires.toInstant());
    }
}
