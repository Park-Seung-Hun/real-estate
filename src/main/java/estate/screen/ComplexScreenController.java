package estate.screen;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import estate.complex.ComplexQueries;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.ListingQueries;

/** 단지 추가 시트의 단지 목록(contracts `/api/v1/complexes`). */
@RestController
class ComplexScreenController {

    record Candidate(long complexId, String name, int remainingListingCount) {
    }

    record Candidates(List<Candidate> complexes) {
    }

    private final ComplexQueries complexes;
    private final ListingQueries listings;

    ComplexScreenController(ComplexQueries complexes, ListingQueries listings) {
        this.complexes = complexes;
        this.listings = listings;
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
}
