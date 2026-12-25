package estate.listing.domain;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AskingPriceRepository extends JpaRepository<AskingPrice, Long> {

    /** 호가 이력: 확인 날짜가 늦은 것부터, 같은 날이면 나중에 저장한 것부터. 첫 항목이 현재 호가다. */
    List<AskingPrice> findByListingIdOrderByCheckedOnDescIdDesc(long listingId);
}
