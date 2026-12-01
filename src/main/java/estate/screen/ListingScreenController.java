package estate.screen;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.complex.ComplexQueries;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.ListingService;

/** 매물 조회(contracts `/api/v1/household/listings/{listingId}`). 매물에 단지 이름을 합친다. */
@RestController
class ListingScreenController {

    private final ListingService listings;
    private final ComplexQueries complexes;

    ListingScreenController(ListingService listings, ComplexQueries complexes) {
        this.listings = listings;
        this.complexes = complexes;
    }

    @GetMapping("/api/v1/household/listings/{listingId}")
    @Access({Permission.HOUSEHOLD_READ, Permission.COMPLEX_READ})
    ListingService.ListingDetail find(@PathVariable String listingId, HouseholdMembership membership) {
        ListingService.ListingDetail listing = listings.find(membership.householdId(), PathIds.parse(listingId));
        // 단지는 삭제하지 않으므로 매물의 단지는 늘 있다
        return listing.named(complexes.find(listing.complexId()).orElseThrow().name());
    }
}
