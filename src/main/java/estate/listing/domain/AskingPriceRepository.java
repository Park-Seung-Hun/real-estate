package estate.listing.domain;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AskingPriceRepository extends JpaRepository<AskingPrice, Long> {

    /** 현재 호가: 확인 날짜가 가장 늦은 것, 같은 날이면 나중에 저장한 것. */
    Optional<AskingPrice> findFirstByListingIdOrderByCheckedOnDescIdDesc(long listingId);
}
