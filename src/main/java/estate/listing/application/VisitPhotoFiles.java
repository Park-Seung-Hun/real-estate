package estate.listing.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import estate.listing.photo.PhotoBucketPair;
import estate.listing.photo.PhotoProperties;
import estate.listing.photo.PhotoStore;
import estate.listing.photo.PhotoStore.StoreException;

/**
 * 사진 행을 삭제하고 커밋 뒤에 그 파일을 삭제한다(008 research R6). 하루 한 번 행이 없는 파일을 정리한다(R7). 오브젝트 키는 로그에 쓰지
 * 않는다.
 */
@Component
public class VisitPhotoFiles {

    private static final Logger log = LoggerFactory.getLogger(VisitPhotoFiles.class);

    /** 저장했지만 행을 아직 커밋하지 않은 업로드의 파일을 남기는 유예. */
    private static final Duration GRACE = Duration.ofHours(24);
    /** {@link PhotoStore#deleteAll}은 묶음 하나가 실패하면 멈추므로 그 묶음의 크기로 나눠 부른다. */
    private static final int DELETE_BATCH = 1000;
    private static final String THUMBNAIL_SUFFIX = "-thumbnail";

    private final JdbcClient jdbc;
    private final PhotoStore store;
    private final PhotoBucketPair pair;
    private final PhotoProperties properties;
    private final Clock clock;

    public VisitPhotoFiles(JdbcClient jdbc, PhotoStore store, PhotoBucketPair pair, PhotoProperties properties,
            Clock clock) {
        this.jdbc = jdbc;
        this.store = store;
        this.pair = pair;
        this.properties = properties;
        this.clock = clock;
    }

    /** 사진의 축소본이 있을 오브젝트 키. 축소본이 있는지는 행에 기록하지 않는다(011 research R5). */
    static String thumbnailKey(String storageKey) {
        return storageKey + THUMBNAIL_SUFFIX;
    }

    // 사진의 키는 그대로, 축소본의 키는 그 사진의 키로 바꾼다
    private static String photoKey(String key) {
        return key.endsWith(THUMBNAIL_SUFFIX) ? key.substring(0, key.length() - THUMBNAIL_SUFFIX.length()) : key;
    }

    /** 행이 없는 채 하루가 지난 파일을 삭제한다. 대상을 모두 모아 수를 확인한 뒤에 삭제를 시작하고, 예외를 던지지 않는다. */
    @Scheduled(cron = "${estate.photos.cleanup-cron}", zone = "Asia/Seoul")
    public void cleanUp() {
        try {
            pair.requirePaired();
        } catch (RuntimeException e) {
            // 짝이 다르면 PhotoBucketPair가 이미 WARN을 남겼다
            log.info("사진 파일 정리를 하지 않았습니다: {}", reason(e));
            return;
        }
        List<String> targets;
        try {
            targets = findFilesWithoutRow();
        } catch (RuntimeException e) {
            log.warn("사진 파일 정리를 하지 못했습니다: {}", reason(e));
            return;
        }
        if (targets.size() > properties.cleanupMaxDelete()) {
            log.warn("삭제할 사진 파일이 {}개라 정리하지 않았습니다", targets.size());
            return;
        }
        if (!targets.isEmpty()) {
            deleteInBatches(targets);
        }
    }

    private List<String> findFilesWithoutRow() {
        Instant cutoff = clock.instant().minus(GRACE);
        List<String> targets = new ArrayList<>();
        store.list(page -> {
            List<String> old = page.stream()
                    .filter(item -> !item.key().equals(PhotoBucketPair.KEY) && !item.uploadedAt().isAfter(cutoff))
                    .map(PhotoStore.Item::key).toList();
            if (old.isEmpty()) {
                return;
            }
            Set<String> saved = new HashSet<>(
                    jdbc.sql("select storage_key from visit_photo where storage_key = any(:keys)")
                            .param("keys", old.stream().map(VisitPhotoFiles::photoKey).toArray(String[]::new))
                            .query(String.class).list());
            old.stream().filter(key -> !saved.contains(photoKey(key))).forEach(targets::add);
        });
        return targets;
    }

    // 실패한 묶음은 통째로 실패로 센다. 실제 저장소에서는 그 가운데 일부가 이미 삭제됐을 수 있다
    private void deleteInBatches(List<String> targets) {
        int failed = 0;
        for (int from = 0; from < targets.size(); from += DELETE_BATCH) {
            List<String> batch = targets.subList(from, Math.min(from + DELETE_BATCH, targets.size()));
            try {
                store.deleteAll(batch);
            } catch (RuntimeException e) {
                failed += batch.size();
            }
        }
        log.info("사진 파일 정리: 삭제 {}개, 실패 {}개", targets.size() - failed, failed);
    }

    /** 기록들의 사진 행을 삭제하고, 커밋 뒤 짝이 맞으면 파일을 삭제한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteOf(Collection<Long> visitLogIds) {
        if (visitLogIds.isEmpty()) {
            return;
        }
        deleteFilesAfterCommit(
                jdbc.sql("delete from visit_photo where visit_log_id = any(:ids) returning storage_key")
                        .param("ids", visitLogIds.toArray(Long[]::new)).query(String.class).list());
    }

    /** 사진 하나의 행을 삭제하고, 커밋 뒤 짝이 맞으면 파일을 삭제한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteOne(long visitPhotoId) {
        deleteFilesAfterCommit(jdbc.sql("delete from visit_photo where id = :id returning storage_key")
                .param("id", visitPhotoId).query(String.class).list());
    }

    private void deleteFilesAfterCommit(List<String> keys) {
        if (keys.isEmpty()) {
            return;
        }
        // 읽지 못하면 예외가 나가 삭제 전체가 롤백된다
        String fingerprint = pair.fingerprint();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deleteFiles(keys, fingerprint);
            }
        });
    }

    // 이미 커밋된 삭제라 여기서 나간 예외는 성공한 요청을 500으로 만든다. 남은 파일은 하루 한 번 정리가 다룬다
    private void deleteFiles(List<String> keys, String fingerprint) {
        try {
            if (pair.matches(fingerprint)) {
                // 축소본이 있었는지 모르므로 늘 두 키를 요청한다. 없는 키가 섞여도 삭제는 성공한다
                store.deleteAll(keys.stream().flatMap(key -> Stream.of(key, thumbnailKey(key))).toList());
            } else {
                warnKept(keys, "짝 확인 실패");
            }
        } catch (RuntimeException e) {
            warnKept(keys, reason(e));
        }
    }

    // StoreException이 아니면 메시지에 오브젝트 키나 SQL이 있을 수 있어 종류만 남긴다
    private static String reason(RuntimeException e) {
        return e instanceof StoreException ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static void warnKept(List<String> keys, String reason) {
        log.warn("사진 파일 {}개를 삭제하지 못했습니다: {}", keys.size(), reason);
    }
}
