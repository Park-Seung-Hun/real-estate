package estate.listing.application;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가구 삭제 때 이 모듈의 자료를 삭제하고(research R7), 구성원이 나갈 때 기록의 작성자를 비운다. 가구 모듈이 가구 행을 잠근 트랜잭션 안에서
 * 부른다.
 */
@Component
public class HouseholdListings {

    private final JdbcClient jdbc;
    private final VisitPhotoFiles photoFiles;

    HouseholdListings(JdbcClient jdbc, VisitPhotoFiles photoFiles) {
        this.jdbc = jdbc;
        this.photoFiles = photoFiles;
    }

    /** 그 가구의 매물 행을 번호 순서로 잠그고 번호를 돌려준다. 매물을 참조하는 행을 삭제하기 전에 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> lockIds(long householdId) {
        // 커밋하지 않은 호가 삽입은 매물 행에 공유 잠금을 건다. 먼저 잠가 그 트랜잭션이 끝난 뒤에 호가를 삭제해야 외래 키 위반이 없다
        return jdbc.sql("select id from listing where household_id = :householdId order by id for update")
                .param("householdId", householdId).query(Long.class).list();
    }

    /**
     * 그 가구의 임장 기록과 사진, 체크 결과, 호가, 매물, 관심 단지, 체크리스트 항목을 삭제한다. 다른 가구의 행과 complex, trade는 바꾸지 않는다.
     * {@link #lockIds}로 매물 행을 잠근 뒤에 부른다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAllOf(long householdId) {
        photoFiles.deleteOf(jdbc.sql("select v.id from visit_log v join listing l on l.id = v.listing_id"
                + " where l.household_id = :householdId").param("householdId", householdId).query(Long.class).list());
        delete("delete from visit_log_check where visit_log_id in (select v.id from visit_log v"
                + " join listing l on l.id = v.listing_id where l.household_id = :householdId)", householdId);
        delete("delete from visit_log where listing_id in (select id from listing where household_id = :householdId)",
                householdId);
        delete("delete from asking_price where listing_id in (select id from listing where household_id = :householdId)",
                householdId);
        delete("delete from listing where household_id = :householdId", householdId);
        delete("delete from interest_complex where household_id = :householdId", householdId);
        delete("delete from checklist_item where household_id = :householdId", householdId);
    }

    /** 그 가구 매물의 그 사람 기록에서 작성자만 비운다(007 research R9). updated_at은 바꾸지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void clearAuthor(long householdId, long userId) {
        jdbc.sql("update visit_log set author_id = null where author_id = :userId"
                + " and listing_id in (select id from listing where household_id = :householdId)")
                .param("userId", userId)
                .param("householdId", householdId)
                .update();
    }

    private void delete(String sql, long householdId) {
        jdbc.sql(sql).param("householdId", householdId).update();
    }
}
