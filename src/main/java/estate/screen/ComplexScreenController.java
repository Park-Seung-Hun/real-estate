package estate.screen;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.complex.ComplexQueries;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.ListingQueries;
import estate.trade.query.TradeQueries;

/** 단지 추가 시트의 단지 목록, 단지 상세, 실거래 목록, 실거래 추이(contracts `/api/v1/complexes`). */
@RestController
class ComplexScreenController {

    record Candidate(long complexId, String name, int remainingListingCount) {
    }

    record Candidates(List<Candidate> complexes) {
    }

    /** listings는 관심 단지가 아니면 null이고, 남은 매물 수와 기록 수는 관심 단지이면 0이다. */
    record Detail(long complexId, String name, String address, List<BigDecimal> areas, boolean interest,
            List<ListingQueries.ListingSummary> listings, int remainingListingCount, int remainingVisitLogCount) {
    }

    private final ComplexQueries complexes;
    private final ListingQueries listings;
    private final TradeQueries trades;

    ComplexScreenController(ComplexQueries complexes, ListingQueries listings, TradeQueries trades) {
        this.complexes = complexes;
        this.listings = listings;
        this.trades = trades;
    }

    @GetMapping("/api/v1/complexes")
    @Access({Permission.COMPLEX_READ, Permission.HOUSEHOLD_READ})
    Candidates candidates(HouseholdMembership membership) {
        Set<Long> interest = listings.interestListingCounts(membership.householdId()).keySet();
        Map<Long, Integer> remaining = listings.remainingListingCounts(membership.householdId());
        return new Candidates(complexes.list().stream()
                .filter(c -> !interest.contains(c.id()))
                .map(c -> new Candidate(c.id(), c.name(), remaining.getOrDefault(c.id(), 0)))
                .toList());
    }

    @GetMapping("/api/v1/complexes/{complexId}")
    @Access({Permission.COMPLEX_READ, Permission.HOUSEHOLD_READ})
    Detail detail(@PathVariable String complexId, HouseholdMembership membership) {
        ComplexQueries.ComplexInfo complex = find(complexId);
        boolean interest = listings.interestListingCounts(membership.householdId()).containsKey(complex.id());
        int remaining = interest ? 0
                : listings.remainingListingCounts(membership.householdId()).getOrDefault(complex.id(), 0);
        int remainingVisitLogs = interest ? 0 : listings.visitLogCount(membership.householdId(), complex.id());
        return new Detail(complex.id(), complex.name(), complex.address(), trades.areas(complex.id()), interest,
                interest ? listings.summaries(membership.householdId(), complex.id()) : null, remaining,
                remainingVisitLogs);
    }

    @GetMapping("/api/v1/complexes/{complexId}/trades")
    @Access(Permission.COMPLEX_READ)
    TradeQueries.Page trades(@PathVariable String complexId, @RequestParam(required = false) String area,
            @RequestParam(required = false) String limit, @RequestParam(required = false) String cursor) {
        // 없는 단지의 404가 질의 값의 400보다 먼저다(research R3)
        return trades.page(find(complexId).id(), area, limit, cursor);
    }

    @GetMapping("/api/v1/complexes/{complexId}/trade-trend")
    @Access(Permission.COMPLEX_READ)
    TradeQueries.Trend tradeTrend(@PathVariable String complexId, @RequestParam(required = false) String area) {
        return trades.trend(find(complexId).id(), area);
    }

    private ComplexQueries.ComplexInfo find(String complexId) {
        return complexes.find(PathIds.parse(complexId))
                .orElseThrow(() -> new ProblemException(ProblemCode.NOT_FOUND));
    }
}
