package estate.screen;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import estate.complex.ComplexQueries;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.ListingQueries;
import estate.trade.query.TradeQueries;

/** 관심 단지 목록(contracts `/api/v1/household/interest-complexes`). 세 모듈의 자료를 화면 API가 합친다. */
@RestController
class InterestComplexScreenController {

    record InterestComplex(long complexId, String name, int listingCount, TradeQueries.LatestTrade latestTrade) {
    }

    record InterestComplexes(List<InterestComplex> interestComplexes) {
    }

    private final ComplexQueries complexes;
    private final ListingQueries listings;
    private final TradeQueries trades;

    InterestComplexScreenController(ComplexQueries complexes, ListingQueries listings, TradeQueries trades) {
        this.complexes = complexes;
        this.listings = listings;
        this.trades = trades;
    }

    @GetMapping("/api/v1/household/interest-complexes")
    @Access({Permission.HOUSEHOLD_READ, Permission.COMPLEX_READ})
    InterestComplexes list(HouseholdMembership membership) {
        Map<Long, Integer> counts = listings.interestListingCounts(membership.householdId());
        Map<Long, TradeQueries.LatestTrade> latest = trades.latestByComplex(counts.keySet());
        return new InterestComplexes(complexes.list().stream()
                .filter(c -> counts.containsKey(c.id()))
                .map(c -> new InterestComplex(c.id(), c.name(), counts.get(c.id()), latest.get(c.id())))
                .toList());
    }
}
