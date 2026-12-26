package estate.listing.domain;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface VisitPhotoRepository extends JpaRepository<VisitPhoto, Long> {

    int countByVisitLogId(long visitLogId);

    // 가구 조건이 없다. 기록이 내 가구의 것인지 확인한 뒤 부른다
    @Query(value = "select * from visit_photo where visit_log_id = any(?1) order by id", nativeQuery = true)
    List<VisitPhoto> findByVisitLogIds(Long[] visitLogIds);
}
