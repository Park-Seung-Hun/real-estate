package estate.screen;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.complex.ComplexQueries;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.InterestComplexService;
import estate.listing.application.ListingQueries;
import estate.trade.query.TradeQueries;

/** 관심 단지 목록, 추가, 빼기(contracts `/api/v1/household/interest-complexes`). 목록은 세 모듈의 자료를 화면 API가 합친다. */
@RestController
class InterestComplexScreenController {

    record InterestComplex(long complexId, String name, int listingCount, TradeQueries.LatestTrade latestTrade) {
    }

    record InterestComplexes(List<InterestComplex> interestComplexes) {
    }

    private final ComplexQueries complexes;
    private final ListingQueries listings;
    private final TradeQueries trades;

    private final InterestComplexService interests;

    InterestComplexScreenController(ComplexQueries complexes, ListingQueries listings, TradeQueries trades,
            InterestComplexService interests) {
        this.complexes = complexes;
        this.listings = listings;
        this.trades = trades;
        this.interests = interests;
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

    @PutMapping("/api/v1/household/interest-complexes/{complexId}")
    @Access(Permission.INTEREST_COMPLEX_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void add(@PathVariable String complexId, HouseholdMembership membership) {
        interests.add(membership.householdId(), PathIds.parse(complexId));
    }

    @DeleteMapping("/api/v1/household/interest-complexes/{complexId}")
    @Access(Permission.INTEREST_COMPLEX_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable String complexId, HouseholdMembership membership) {
        interests.remove(membership.householdId(), PathIds.parse(complexId));
    }
}
