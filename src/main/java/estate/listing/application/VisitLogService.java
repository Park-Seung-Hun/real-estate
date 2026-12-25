package estate.listing.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.household.application.Memberships;
import estate.household.domain.HouseholdLocks;
import estate.listing.domain.Listing;
import estate.listing.domain.ListingRepository;
import estate.listing.domain.VisitLog;
import estate.listing.domain.VisitLogRepository;

/** 임장 기록 작성과 목록(007 research R3, R5, R6). 메모는 로그에 쓰지 않는다. */
@Service
public class VisitLogService {

    public record Check(String label, boolean checked) {
    }

    public record Entry(long visitLogId, Long authorId, LocalDate visitedOn, Integer score, String memo,
            List<Check> checks, Instant createdAt, Instant updatedAt) {
    }

    private final HouseholdLocks locks;
    private final Memberships memberships;
    private final ListingService listingService;
    private final ListingBodies bodies;
    private final InterestComplexService interests;
    private final ChecklistService checklists;
    private final ListingRepository listings;
    private final VisitLogRepository logs;
    private final Clock clock;

    VisitLogService(HouseholdLocks locks, Memberships memberships, ListingService listingService, ListingBodies bodies,
            InterestComplexService interests, ChecklistService checklists, ListingRepository listings,
            VisitLogRepository logs, Clock clock) {
        this.locks = locks;
        this.memberships = memberships;
        this.listingService = listingService;
        this.bodies = bodies;
        this.interests = interests;
        this.checklists = checklists;
        this.listings = listings;
        this.logs = logs;
        this.clock = clock;
    }

    /** 방문일이 늦은 것부터, 같은 날이면 내 기록부터, 그다음은 번호가 큰 것부터다. 다른 가구의 매물은 404, 뺀 단지면 409다. */
    @Transactional(readOnly = true)
    public List<Entry> list(long householdId, long userId, long listingId) {
        Listing listing = listings.findByHouseholdIdAndId(householdId, listingId)
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
        listingService.requireInterest(householdId, listing.getComplexId());
        return logs.findByListingId(listingId).stream()
                .sorted(Comparator.comparing(VisitLog::getVisitedOn).reversed()
                        .thenComparing((VisitLog log) -> !Objects.equals(log.getAuthorId(), userId))
                        .thenComparing(VisitLog::getId, Comparator.reverseOrder()))
                .map(VisitLogService::entry)
                .toList();
    }

    /** 가구 행 잠금, 구성원 확인, 매물 행 잠금, 본문 검증, 같은 방문일 순서다. 기록과 관심 단지는 함께 저장되거나 함께 남지 않는다. */
    @Transactional
    public long create(long householdId, long userId, long listingId, String body) {
        // 권한 확인기가 읽은 뒤 가구가 삭제되었거나 구성원이 아니게 되었으면 403 NO_HOUSEHOLD
        if (!locks.share(householdId) || !memberships.isMember(householdId, userId)) {
            throw new ProblemException(ProblemCode.NO_HOUSEHOLD);
        }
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
                clock.instant().truncatedTo(ChronoUnit.MICROS))).getId();
    }

    private static Entry entry(VisitLog log) {
        return new Entry(log.getId(), log.getAuthorId(), log.getVisitedOn(), log.getScore(), log.getMemo(),
                log.getChecks().stream().map(check -> new Check(check.itemLabel(), check.checked())).toList(),
                log.getCreatedAt(), log.getUpdatedAt());
    }
}
