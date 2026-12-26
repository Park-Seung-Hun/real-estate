package estate.listing.application;

import java.util.Collection;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import estate.listing.photo.PhotoBucketPair;
import estate.listing.photo.PhotoStore;
import estate.listing.photo.PhotoStore.StoreException;

/** 사진 행을 삭제하고 커밋 뒤에 그 파일을 삭제한다(008 research R6). 오브젝트 키는 로그에 쓰지 않는다. */
@Component
public class VisitPhotoFiles {

    private static final Logger log = LoggerFactory.getLogger(VisitPhotoFiles.class);

    private final JdbcClient jdbc;
    private final PhotoStore store;
    private final PhotoBucketPair pair;

    public VisitPhotoFiles(JdbcClient jdbc, PhotoStore store, PhotoBucketPair pair) {
        this.jdbc = jdbc;
        this.store = store;
        this.pair = pair;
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
                store.deleteAll(keys);
            } else {
                warnKept(keys, "짝 확인 실패");
            }
        } catch (StoreException e) {
            warnKept(keys, e.getMessage());
        } catch (RuntimeException e) {
            // 메시지에 오브젝트 키가 있을 수 있어 종류만 남긴다
            warnKept(keys, e.getClass().getSimpleName());
        }
    }

    private static void warnKept(List<String> keys, String reason) {
        log.warn("사진 파일 {}개를 삭제하지 못했습니다: {}", keys.size(), reason);
    }
}
