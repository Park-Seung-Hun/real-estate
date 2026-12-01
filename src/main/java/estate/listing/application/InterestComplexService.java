package estate.listing.application;

import java.sql.Timestamp;
import java.time.Clock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.complex.ComplexQueries;
import estate.household.domain.HouseholdLocks;

/** 관심 단지 추가와 빼기(research R6). */
@Service
public class InterestComplexService {

    private final HouseholdLocks locks;
    private final ComplexQueries complexes;
    private final JdbcClient jdbc;
    private final Clock clock;

    public InterestComplexService(HouseholdLocks locks, ComplexQueries complexes, JdbcClient jdbc, Clock clock) {
        this.locks = locks;
        this.complexes = complexes;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * 단지를 가구의 관심 단지로 만든다. 삭제된 가구면 403 NO_HOUSEHOLD, 없는 단지면 404다.
     * 이미 관심 단지이면 아무것도 바꾸지 않는다(added_at 유지). added_at은 주입한 Clock의 시각이다.
     */
    @Transactional
    public void add(long householdId, long complexId) {
        lockHouseholdAndRequireComplex(householdId, complexId);
        insertIfAbsent(householdId, complexId);
    }

    /** 가구 행 잠금과 단지 확인을 마친 트랜잭션에서 부른다(매물 등록도 씀). */
    void insertIfAbsent(long householdId, long complexId) {
        // 먼저 확인하고 삽입하면 겹친 두 요청 가운데 하나가 기본 키 위반이 된다
        jdbc.sql("""
                insert into interest_complex (household_id, complex_id, added_at)
                values (:householdId, :complexId, :addedAt)
                on conflict do nothing""")
                .param("householdId", householdId)
                .param("complexId", complexId)
                .param("addedAt", Timestamp.from(clock.instant()))
                .update();
    }

    /** 이미 관심 단지가 아니어도 성공한다. 매물과 호가는 남긴다. */
    @Transactional
    public void remove(long householdId, long complexId) {
        lockHouseholdAndRequireComplex(householdId, complexId);
        jdbc.sql("delete from interest_complex where household_id = :householdId and complex_id = :complexId")
                .param("householdId", householdId)
                .param("complexId", complexId)
                .update();
    }

    private void lockHouseholdAndRequireComplex(long householdId, long complexId) {
        // 권한 확인기가 읽은 뒤 가구가 삭제되었으면 403 NO_HOUSEHOLD(research R6)
        if (!locks.share(householdId)) {
            throw new ProblemException(ProblemCode.NO_HOUSEHOLD);
        }
        if (complexes.find(complexId).isEmpty()) {
            throw new ProblemException(ProblemCode.NOT_FOUND);
        }
    }
}
