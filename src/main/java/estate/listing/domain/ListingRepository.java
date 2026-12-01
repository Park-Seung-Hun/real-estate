package estate.listing.domain;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ListingRepository extends JpaRepository<Listing, Long> {

    // 번호만으로 찾지 않는다. 다른 가구의 매물은 없는 매물과 같다(research R3)
    Optional<Listing> findByHouseholdIdAndId(long householdId, long id);
}
