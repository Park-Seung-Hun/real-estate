package estate.listing.domain;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VisitLogRepository extends JpaRepository<VisitLog, Long> {

    // 가구 조건이 없다. 매물이 내 가구의 것인지 확인한 뒤 부른다
    @EntityGraph(attributePaths = "checks")
    List<VisitLog> findByListingId(long listingId);

    boolean existsByListingIdAndAuthorIdAndVisitedOn(long listingId, long authorId, LocalDate visitedOn);
}
