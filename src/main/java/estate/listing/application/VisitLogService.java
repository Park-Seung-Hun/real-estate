package estate.listing.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.listing.domain.Listing;
import estate.listing.domain.ListingRepository;
import estate.listing.domain.VisitLog;
import estate.listing.domain.VisitLogRepository;
import estate.listing.domain.VisitPhoto;
import estate.listing.domain.VisitPhotoRepository;

/** 임장 기록 작성, 목록, 수정, 삭제(007 research R3, R5, R6). 메모는 로그에 쓰지 않는다. */
@Service
public class VisitLogService {

    public record Check(String label, boolean checked) {
    }

    public record Entry(long visitLogId, Long authorId, LocalDate visitedOn, Integer score, String memo,
            List<Check> checks, Instant createdAt, Instant updatedAt, List<Long> visitPhotoIds) {
    }

    record Own(long complexId, VisitLog log) {
    }

    private final ListingService listingService;
    private final ListingBodies bodies;
    private final InterestComplexService interests;
    private final ChecklistService checklists;
    private final ListingRepository listings;
    private final VisitLogRepository logs;
    private final VisitPhotoRepository photos;
    private final VisitPhotoFiles photoFiles;
    private final Clock clock;

    VisitLogService(ListingService listingService, ListingBodies bodies, InterestComplexService interests,
            ChecklistService checklists, ListingRepository listings, VisitLogRepository logs,
            VisitPhotoRepository photos, VisitPhotoFiles photoFiles, Clock clock) {
        this.listingService = listingService;
        this.bodies = bodies;
        this.interests = interests;
        this.checklists = checklists;
        this.listings = listings;
        this.logs = logs;
        this.photos = photos;
        this.photoFiles = photoFiles;
        this.clock = clock;
    }

    /** 방문일이 늦은 것부터, 같은 날이면 내 기록부터, 그다음은 번호가 큰 것부터다. 다른 가구의 매물은 404, 뺀 단지면 409다. */
    @Transactional(readOnly = true)
    public List<Entry> list(long householdId, long userId, long listingId) {
        Listing listing = listings.findByHouseholdIdAndId(householdId, listingId)
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        listingService.requireInterest(householdId, listing.getComplexId());
        List<VisitLog> found = logs.findByListingId(listingId);
        Map<Long, List<Long>> photoIds = photoIds(found);
        return found.stream()
                .sorted(Comparator.comparing(VisitLog::getVisitedOn).reversed()
                        .thenComparing((VisitLog log) -> !Objects.equals(log.getAuthorId(), userId))
                        .thenComparing(VisitLog::getId, Comparator.reverseOrder()))
                .map(log -> entry(log, photoIds.getOrDefault(log.getId(), List.of())))
                .toList();
    }

    /** 가구 행 잠금, 구성원 확인, 매물 행 잠금, 본문 검증, 같은 방문일 순서다. 기록과 관심 단지는 함께 저장되거나 함께 남지 않는다. */
    @Transactional
    public long create(long householdId, long userId, long listingId, String body) {
        listingService.shareHousehold(householdId, userId);
        long complexId = listingService.lock(householdId, listingId);
        ListingBodies.CreateVisitLog request = bodies.createVisitLog(body);
        // 같은 매물의 작성은 매물 행에서 줄을 서므로 조회 한 번이면 된다
        if (logs.existsByListingIdAndAuthorIdAndVisitedOn(listingId, userId, request.visitedOn())) {
            throw new ProblemException(ProblemCode.VISIT_LOG_EXISTS);
        }
        interests.insertIfAbsent(householdId, complexId);
        // 가구의 항목이 아닌 번호는 버려진다
        List<VisitLog.Check> checks = checklists.rows(householdId).stream()
                .map(item -> new VisitLog.Check(item.label(), item.sortOrder(),
                        request.checkedItemIds().contains(item.id())))
                .toList();
        return logs.save(new VisitLog(listingId, userId, request.visitedOn(), request.score(), request.memo(), checks,
                now())).getId();
    }

    /** 작성자 확인, 본문 검증, 관심 단지, 같은 방문일의 다른 내 기록 순서다(007 research R6). */
    @Transactional
    public void update(long householdId, long userId, long visitLogId, String body) {
        Own own = lockOwn(householdId, userId, visitLogId);
        VisitLog log = own.log();
        ListingBodies.UpdateVisitLog request = bodies.updateVisitLog(body,
                log.getChecks().stream().map(VisitLog.Check::itemLabel).toList());
        listingService.requireInterest(householdId, own.complexId());
        if (logs.existsByListingIdAndAuthorIdAndVisitedOnAndIdNot(log.getListingId(), userId, request.visitedOn(),
                visitLogId)) {
            throw new ProblemException(ProblemCode.VISIT_LOG_EXISTS);
        }
        log.update(request.visitedOn(), request.score(), request.memo(), request.checkedLabels(), now());
    }

    @Transactional
    public void delete(long householdId, long userId, long visitLogId) {
        Own own = lockOwn(householdId, userId, visitLogId);
        listingService.requireInterest(householdId, own.complexId());
        photoFiles.deleteOf(List.of(visitLogId));
        logs.delete(own.log());
    }

    /** 가구 행 잠금, 구성원 확인, 매물 행 잠금 뒤에 기록을 읽는다. 내가 작성한 기록이 아니면 403이다. */
    Own lockOwn(long householdId, long userId, long visitLogId) {
        listingService.shareHousehold(householdId, userId);
        long complexId = logs.lockListing(householdId, visitLogId)
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        // 잠금을 기다리는 동안 삭제되었을 수 있어 잠근 뒤에 처음 읽는다
        VisitLog log = logs.findById(visitLogId).orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        // 작성자가 비워진 기록은 누구의 것도 아니다
        if (!Objects.equals(log.getAuthorId(), userId)) {
            throw new ProblemException(ProblemCode.PERMISSION_DENIED);
        }
        return new Own(complexId, log);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** 기록 번호마다 사진 번호를 오름차순으로 담는다. 사진이 없는 기록은 들어 있지 않다. */
    private Map<Long, List<Long>> photoIds(List<VisitLog> found) {
        if (found.isEmpty()) {
            return Map.of();
        }
        return photos.findByVisitLogIds(found.stream().map(VisitLog::getId).toArray(Long[]::new)).stream()
                .collect(Collectors.groupingBy(VisitPhoto::getVisitLogId,
                        Collectors.mapping(VisitPhoto::getId, Collectors.toList())));
    }

    private static Entry entry(VisitLog log, List<Long> visitPhotoIds) {
        return new Entry(log.getId(), log.getAuthorId(), log.getVisitedOn(), log.getScore(), log.getMemo(),
                log.getChecks().stream().map(check -> new Check(check.itemLabel(), check.checked())).toList(),
                log.getCreatedAt(), log.getUpdatedAt(), visitPhotoIds);
    }
}
