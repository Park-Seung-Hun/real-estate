package estate.listing.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.ListingLocationService;

/**
 * 매물 위치(contracts `/api/v1/household/listings/{listingId}/location`, `/api/v1/household/listings/location`).
 */
@RestController
class ListingLocationController {

    private final ListingLocationService locations;

    ListingLocationController(ListingLocationService locations) {
        this.locations = locations;
    }

    @GetMapping("/api/v1/household/listings/{listingId}/location")
    @Access(Permission.HOUSEHOLD_READ)
    ListingLocationService.MapLocation ofListing(@PathVariable String listingId, HouseholdMembership membership) {
        return locations.ofListing(membership.userId(), membership.householdId(), PathIds.parse(listingId));
    }

    @PostMapping("/api/v1/household/listings/location")
    @Access(Permission.LISTING_WRITE)
    ListingLocationService.MapLocation ofAddress(@RequestBody(required = false) String body,
            HouseholdMembership membership) {
        return locations.ofAddress(membership.userId(), body);
    }
}
