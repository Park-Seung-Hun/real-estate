package estate.screen;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.VisitLogService;
import estate.user.application.UserProfiles;

/** 매물의 임장 기록 목록(contracts `/api/v1/household/listings/{listingId}/visit-logs`). 작성자의 표시 이름만 합친다. */
@RestController
class VisitLogScreenController {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    record VisitLog(long visitLogId, boolean mine, boolean authorLeft, String authorDisplayName, LocalDate visitedOn,
            Integer score, String memo, List<VisitLogService.Check> checks, OffsetDateTime createdAt,
            OffsetDateTime updatedAt, List<Long> visitPhotoIds) {
    }

    record VisitLogs(List<VisitLog> visitLogs) {
    }

    private final VisitLogService service;
    private final UserProfiles profiles;

    VisitLogScreenController(VisitLogService service, UserProfiles profiles) {
        this.service = service;
        this.profiles = profiles;
    }

    @GetMapping("/api/v1/household/listings/{listingId}/visit-logs")
    @Access(Permission.HOUSEHOLD_READ)
    VisitLogs list(@PathVariable String listingId, HouseholdMembership membership) {
        List<VisitLogService.Entry> entries = service.list(membership.householdId(), membership.userId(),
                PathIds.parse(listingId));
        Map<Long, UserProfiles.Profile> authors = profiles.find(entries.stream().map(VisitLogService.Entry::authorId)
                .filter(Objects::nonNull).distinct().toList());
        return new VisitLogs(entries.stream().map(entry -> {
            // 작성자를 비웠거나, 기록을 읽은 뒤 작성자가 나가고 탈퇴까지 마친 것이다
            UserProfiles.Profile author = authors.get(entry.authorId());
            return new VisitLog(entry.visitLogId(), Objects.equals(entry.authorId(), membership.userId()),
                    author == null, author == null ? null : author.displayName(), entry.visitedOn(), entry.score(),
                    entry.memo(), entry.checks(), seoul(entry.createdAt()), seoul(entry.updatedAt()),
                    entry.visitPhotoIds());
        }).toList());
    }

    private static OffsetDateTime seoul(Instant instant) {
        return OffsetDateTime.ofInstant(instant, SEOUL);
    }
}
