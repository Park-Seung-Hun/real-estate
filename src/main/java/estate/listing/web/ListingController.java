package estate.listing.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.ListingService;

/** 매물 쓰기(contracts `/api/v1/household/listings`). 조회는 단지 이름을 합치는 화면 API가 맡는다. */
@RestController
class ListingController {

    private final ListingService listings;

    ListingController(ListingService listings) {
        this.listings = listings;
    }

    // 본문은 서비스가 읽는다(research R3, R8)
    @PostMapping("/api/v1/household/listings")
    @Access(Permission.LISTING_WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    ListingService.ListingDetail register(HouseholdMembership membership, @RequestBody(required = false) String body) {
        return listings.register(membership.householdId(), body);
    }

    @PutMapping("/api/v1/household/listings/{listingId}")
    @Access(Permission.LISTING_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@PathVariable String listingId, HouseholdMembership membership,
            @RequestBody(required = false) String body) {
        listings.update(membership.householdId(), PathIds.parse(listingId), body);
    }

    @PutMapping("/api/v1/household/listings/{listingId}/status")
    @Access(Permission.LISTING_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeStatus(@PathVariable String listingId, HouseholdMembership membership,
            @RequestBody(required = false) String body) {
        listings.changeStatus(membership.householdId(), PathIds.parse(listingId), body);
    }

    @PostMapping("/api/v1/household/listings/{listingId}/asking-prices")
    @Access(Permission.LISTING_WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    ListingService.AskingPriceItem addAskingPrice(@PathVariable String listingId, HouseholdMembership membership,
            @RequestBody(required = false) String body) {
        return listings.addAskingPrice(membership.householdId(), PathIds.parse(listingId), body);
    }

    @DeleteMapping("/api/v1/household/listings/{listingId}")
    @Access(Permission.LISTING_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String listingId, HouseholdMembership membership) {
        listings.delete(membership.householdId(), membership.userId(), PathIds.parse(listingId));
    }
}
