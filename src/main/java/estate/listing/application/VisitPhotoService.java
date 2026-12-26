package estate.listing.application;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import estate.common.crypto.ColumnCipher;
import estate.common.web.Problem;
import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.listing.domain.ListingRepository;
import estate.listing.domain.VisitLog;
import estate.listing.domain.VisitLogRepository;
import estate.listing.domain.VisitPhoto;
import estate.listing.domain.VisitPhotoRepository;
import estate.listing.photo.JpegMetadata;
import estate.listing.photo.PhotoBucketPair;
import estate.listing.photo.PhotoProperties;
import estate.listing.photo.PhotoStore;

/**
 * 임장 기록의 사진 업로드와 보기(008 research R3, R5). 파일 저장소를 호출하는 동안에는 트랜잭션도 행 잠금도 없다.
 * 사진의 내용과 메타데이터와 오브젝트 키는 로그에 쓰지 않는다.
 */
@Service
public class VisitPhotoService {

    private static final Logger log = LoggerFactory.getLogger(VisitPhotoService.class);

    private static final int MAX_PHOTOS = 10;

    private final VisitLogService visitLogs;
    private final ListingService listingService;
    private final ListingRepository listings;
    private final VisitLogRepository logs;
    private final VisitPhotoRepository photos;
    private final PhotoStore store;
    private final PhotoBucketPair pair;
    private final ColumnCipher cipher;
    private final TransactionTemplate transaction;
    private final int maxUploadBytes;

    VisitPhotoService(VisitLogService visitLogs, ListingService listingService, ListingRepository listings,
            VisitLogRepository logs, VisitPhotoRepository photos, PhotoStore store, PhotoBucketPair pair,
            ColumnCipher cipher, PlatformTransactionManager transactionManager, PhotoProperties properties) {
        this.visitLogs = visitLogs;
        this.listingService = listingService;
        this.listings = listings;
        this.logs = logs;
        this.photos = photos;
        this.store = store;
        this.pair = pair;
        this.cipher = cipher;
        this.transaction = new TransactionTemplate(transactionManager);
        this.maxUploadBytes = Math.toIntExact(properties.maxUploadSize().toBytes());
    }

    /** 사진 한 장을 저장하고 번호를 돌려준다. 본문은 기록과 작성자를 확인한 뒤에 읽는다. */
    public long upload(long householdId, long userId, long visitLogId, InputStream body) throws IOException {
        // 잠그기 전의 확인은 거절할 요청의 파일을 저장하지 않으려는 것이고, 결과는 저장한 뒤의 트랜잭션이 정한다
        VisitLog visitLog = findLog(visitLogId);
        long complexId = complexId(householdId, visitLog);
        if (!Objects.equals(visitLog.getAuthorId(), userId)) {
            throw new ProblemException(ProblemCode.PERMISSION_DENIED);
        }
        byte[] jpeg = readPhoto(body);
        requireAcceptable(householdId, complexId, visitLogId);

        pair.requirePaired();
        String key = keyPrefix(householdId) + UUID.randomUUID();
        store.save(key, cipher.encrypt(jpeg, key));

        // 여기서 거절되거나 실패하면 파일이 남는다. 커밋 여부를 모르는 실패가 있어 바로 삭제하지 않고 하루 한 번 정리에 맡긴다
        return transaction.execute(status -> {
            VisitLogService.Own own = visitLogs.lockOwn(householdId, userId, visitLogId);
            requireAcceptable(householdId, own.complexId(), visitLogId);
            return photos.save(new VisitPhoto(visitLogId, key)).getId();
        });
    }

    /** 메타데이터가 없는 JPEG. */
    public byte[] read(long householdId, long visitPhotoId) {
        VisitPhoto photo = photos.findById(visitPhotoId).orElseThrow(VisitPhotoService::notFound);
        long complexId = complexId(householdId, findLog(photo.getVisitLogId()));
        String key = photo.getStorageKey();
        // 데이터베이스에서 다른 가구의 행으로 옮긴 키를 막는다. 저장소 안에서 옮긴 파일은 복호화가 막는다
        if (!key.startsWith(keyPrefix(householdId))) {
            log.warn("사진 {}의 파일 위치가 그 가구의 것이 아닙니다", visitPhotoId);
            throw notFound();
        }
        listingService.requireInterest(householdId, complexId);
        byte[] stored = store.read(key).orElseThrow(() -> {
            log.warn("사진 {}의 파일이 없습니다", visitPhotoId);
            return notFound();
        });
        return cipher.decryptBytes(stored, key);
    }

    private VisitLog findLog(long visitLogId) {
        return logs.findById(visitLogId).orElseThrow(VisitPhotoService::notFound);
    }

    /** 기록의 매물이 내 가구의 것이 아니면 404다. */
    private long complexId(long householdId, VisitLog visitLog) {
        return listings.findByHouseholdIdAndId(householdId, visitLog.getListingId())
                .orElseThrow(VisitPhotoService::notFound).getComplexId();
    }

    private byte[] readPhoto(InputStream body) throws IOException {
        byte[] uploaded = body.readNBytes(maxUploadBytes + 1);
        if (uploaded.length > maxUploadBytes) {
            throw invalidPhoto();
        }
        return JpegMetadata.strip(uploaded).orElseThrow(VisitPhotoService::invalidPhoto);
    }

    private void requireAcceptable(long householdId, long complexId, long visitLogId) {
        listingService.requireInterest(householdId, complexId);
        if (photos.countByVisitLogId(visitLogId) >= MAX_PHOTOS) {
            throw new ProblemException(ProblemCode.VISIT_PHOTO_LIMIT);
        }
    }

    // 가구 1과 11이 섞이지 않게 `/`까지 비교한다
    private static String keyPrefix(long householdId) {
        return householdId + "/";
    }

    private static ProblemException notFound() {
        return new ProblemException(ProblemCode.NOT_FOUND);
    }

    private static ProblemException invalidPhoto() {
        return new ProblemException(ProblemCode.VALIDATION_FAILED,
                List.of(new Problem.FieldError("#", "사용할 수 없는 사진입니다. 다른 사진을 골라 주세요.")));
    }
}
