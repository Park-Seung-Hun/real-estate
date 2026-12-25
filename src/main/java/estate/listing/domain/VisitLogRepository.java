package estate.listing.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface VisitLogRepository extends JpaRepository<VisitLog, Long> {

    // 가구 조건이 없다. 매물이 내 가구의 것인지 확인한 뒤 부른다
    @EntityGraph(attributePaths = "checks")
    List<VisitLog> findByListingId(long listingId);

    boolean existsByListingIdAndAuthorIdAndVisitedOn(long listingId, long authorId, LocalDate visitedOn);

    boolean existsByListingIdAndAuthorIdAndVisitedOnAndIdNot(long listingId, long authorId, LocalDate visitedOn,
            long id);

    // 기록의 매물 행만 잠그고 단지 번호를 돌려준다. 다른 가구의 기록과 없는 기록은 비어 있다
    @Query(value = """
            select l.complex_id from visit_log v join listing l on l.id = v.listing_id
            where v.id = ?2 and l.household_id = ?1 for update of l""", nativeQuery = true)
    Optional<Long> lockListing(long householdId, long visitLogId);
}
