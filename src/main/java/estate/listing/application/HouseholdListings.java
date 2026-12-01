package estate.listing.application;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 가구 삭제 때 이 모듈의 자료를 삭제한다(research R7). 가구 모듈이 가구 행을 잠근 트랜잭션 안에서 부른다. */
@Component
public class HouseholdListings {

    private final JdbcClient jdbc;

    HouseholdListings(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 그 가구의 호가, 매물, 관심 단지를 삭제한다. 다른 가구의 행과 complex, trade는 바꾸지 않는다.
     * 010이 방문 알림 발송 기록을 연쇄에 추가할 때 "매물 번호 받기(잠금)"와 "삭제"로 나눈다(C4 컴포넌트의 삭제 연쇄).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAllOf(long householdId) {
        // 커밋하지 않은 호가 삽입은 매물 행에 공유 잠금을 건다. 먼저 잠가 그 트랜잭션이 끝난 뒤에 호가를 삭제해야 외래 키 위반이 없다
        jdbc.sql("select id from listing where household_id = :householdId order by id for update")
                .param("householdId", householdId).query(Long.class).list();
        delete("delete from asking_price where listing_id in (select id from listing where household_id = :householdId)",
                householdId);
        delete("delete from listing where household_id = :householdId", householdId);
        delete("delete from interest_complex where household_id = :householdId", householdId);
    }

    private void delete(String sql, long householdId) {
        jdbc.sql(sql).param("householdId", householdId).update();
    }
}
