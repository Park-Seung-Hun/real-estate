package estate.listing.domain;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface VisitPhotoRepository extends JpaRepository<VisitPhoto, Long> {

    int countByVisitLogId(long visitLogId);

    // 가구 조건이 없다. 기록이 내 가구의 것인지 확인한 뒤 부른다
    @Query(value = "select * from visit_photo where visit_log_id = any(?1) order by id", nativeQuery = true)
    List<VisitPhoto> findByVisitLogIds(Long[] visitLogIds);

    // 사진의 매물 행만 잠그고 단지 번호를 돌려준다. 다른 가구의 사진과 없는 사진은 비어 있다
    @Query(value = """
            select l.complex_id from visit_photo p join visit_log v on v.id = p.visit_log_id
            join listing l on l.id = v.listing_id
            where p.id = ?2 and l.household_id = ?1 for update of l""", nativeQuery = true)
    Optional<Long> lockListing(long householdId, long visitPhotoId);
}
