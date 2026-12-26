package estate.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import estate.support.Households.Person;

/**
 * 가짜 단지와 거래를 SQL로 넣는 도우미: {@code new Complexes(jdbc).standard(today)}. 이름, 법정동, 지번, 값은 모두 가짜다(공개 저장소).
 * 넣은 번호는 기록해 두고 {@code @LoginIntegrationTest}의 Reset이 매물 테이블 다음에 지운다. 이 애너테이션이 없는 테스트에서는 쓰지 않는다.
 * 관심 단지와 매물 행도 SQL로 넣을 수 있다(Reset이 매물 테이블을 비운다).
 */
public final class Complexes {

    /**
     * 표준 묶음. 거래가 있는 단지는 {@code complexId} 하나다.
     *
     * @param listed84 84.97 면적에서 목록에 나오는 거래 25건(계약일이 늦은 순, 같으면 번호가 큰 순).
     *                 19번째부터 23번째까지 계약일이 같아 20건 경계에 걸린다. {@code canceled}와 {@code countTwo}를 포함한다
     * @param plain5998 전용면적 59.98 거래
     * @param rounded5998 전용면적 59.9832 거래(반올림하면 59.98)
     * @param canceled 해제 거래
     * @param countTwo 건수(same_key_count)가 2인 거래
     * @param countZero 84.97 면적의 건수 0 거래(목록에 나오지 않음)
     * @param old 84.97 면적의 계약일이 오늘에서 5년보다 하루 앞선 거래(목록에 나오지 않음)
     */
    public record Standard(long complexId, long secondComplexId, long thirdComplexId, List<Long> listed84,
            long plain5998, long rounded5998, long canceled, long countTwo, long countZero, long old) {
    }

    private static final String[] STATUSES = {"검토 중", "보류", "포기", "계약"};
    private static final List<Long> COMPLEX_IDS = new ArrayList<>();
    private static final List<Long> TRADE_IDS = new ArrayList<>();

    private final JdbcClient jdbc;

    public Complexes(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 법정동 "예시동", 지번 "123-4"인 가짜 단지 하나. */
    public long complex(String name) {
        long id = jdbc.sql("select nextval('complex_id_seq')").query(Long.class).single();
        jdbc.sql("insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)"
                        + " values (:id, :apt, :name, '99999', '예시동', '123-4')")
                .param("id", id).param("apt", "99999-fake-" + id).param("name", name).update();
        COMPLEX_IDS.add(id);
        return id;
    }

    /** 거래 하나. 식별 키(단지, 계약일, 층, 면적, 금액, 해제 여부)가 같은 거래는 둘 넣을 수 없다. */
    public long trade(long complexId, LocalDate dealDate, int floor, String area, long amount, boolean canceled,
            int sameKeyCount) {
        long id = jdbc.sql("select nextval('trade_id_seq')").query(Long.class).single();
        jdbc.sql("insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled,"
                        + " same_key_count, first_seen_at)"
                        + " values (:id, :c, :date, :floor, cast(:area as numeric), :amount, :canceled, :n, now())")
                .param("id", id).param("c", complexId).param("date", dealDate).param("floor", floor)
                .param("area", area).param("amount", amount).param("canceled", canceled).param("n", sameKeyCount)
                .update();
        TRADE_IDS.add(id);
        return id;
    }

    /** 단지 셋과 첫 단지의 거래. 계약일은 {@code today}에서 거꾸로 센다. */
    public Standard standard(LocalDate today) {
        long first = complex("예시마을 1단지");
        long second = complex("예시마을 2단지");
        long third = complex("예시마을 3단지");

        // 실제 수집은 늦은 신고 때문에 번호 순서가 계약일 순서와 다르다. 번호만으로 정렬하거나 이어 읽는 구현이 통과하지 않게 섞어 넣는다
        record Listed(long id, LocalDate dealDate) {
        }
        List<Listed> rows = new ArrayList<>();
        long canceled = 0;
        long countTwo = 0;
        long countZero = 0;
        long old = 0;
        for (int k = 0; k < 25; k++) {
            if (k == 8) {
                countZero = trade(first, today.minusDays(2), 30, "84.97", 91000, false, 0);
            } else if (k == 16) {
                old = trade(first, today.minusYears(5).minusDays(1), 31, "84.97", 60000, false, 1);
            }
            int i = k * 7 % 25; // 7과 25는 서로소라 0~24가 한 번씩 나온다
            int step = i >= 18 && i <= 22 ? 18 : i;
            LocalDate dealDate = today.minusDays(1 + step * 7L);
            long id = trade(first, dealDate, i + 1, "84.97", 90000, i == 3, i == 5 ? 2 : 1);
            if (i == 3) {
                canceled = id;
            } else if (i == 5) {
                countTwo = id;
            }
            rows.add(new Listed(id, dealDate));
        }
        List<Long> listed = rows.stream()
                .sorted(Comparator.comparing(Listed::dealDate).thenComparing(Listed::id).reversed())
                .map(Listed::id).toList();
        long plain = trade(first, today.minusDays(10), 5, "59.98", 70000, false, 1);
        long rounded = trade(first, today.minusDays(20), 6, "59.9832", 71000, false, 1);
        return new Standard(first, second, third, listed, plain, rounded, canceled, countTwo, countZero,
                old);
    }

    /** 관심 단지 행 하나(added_at은 DB의 now()). */
    public void interest(long householdId, long complexId) {
        jdbc.sql("insert into interest_complex (household_id, complex_id, added_at) values (:h, :c, now())")
                .param("h", householdId).param("c", complexId).update();
    }

    /** 이 가구와 단지의 관심 단지 행의 added_at(없으면 빈 목록). */
    public List<Instant> addedAt(long householdId, long complexId) {
        return jdbc.sql("select added_at from interest_complex where household_id = :h and complex_id = :c")
                .param("h", householdId).param("c", complexId).query(Timestamp.class).list().stream()
                .map(Timestamp::toInstant).toList();
    }

    /** 이 사람이 관심 단지에서 빼는 요청(DELETE)이 204임을 확인한다. */
    public static void removeInterest(MockMvc mvc, Person person, long complexId) throws Exception {
        mvc.perform(Households.write(delete("/api/v1/household/interest-complexes/" + complexId), person)).andExpect(status().isNoContent());
    }

    /** 이 사람이 관심 단지로 추가하는 요청(PUT)이 204임을 확인한다. */
    public static void addInterest(MockMvc mvc, Person person, long complexId) throws Exception {
        mvc.perform(Households.write(put("/api/v1/household/interest-complexes/" + complexId), person)).andExpect(status().isNoContent());
    }

    /** 매물 n건. 네 상태를 돌려 가며 넣는다. 동과 주소는 복호화하지 않는 경로용 가짜 바이트다. */
    public void listings(long householdId, long complexId, int n) {
        for (int i = 0; i < n; i++) {
            jdbc.sql("""
                    insert into listing (id, household_id, complex_id, dong, exclusive_area, address, status)
                    values (nextval('listing_id_seq'), :h, :c, :dong, 84.97, :address, :status)""")
                    .param("h", householdId).param("c", complexId).param("dong", new byte[] {1, 2, 3})
                    .param("address", new byte[] {4, 5, 6}).param("status", STATUSES[i % STATUSES.length]).update();
        }
    }

    /** 기록한 거래와 기록한 단지의 거래, 단지 순서로 지운다. 매물 테이블을 먼저 비운 뒤 부른다. */
    static void deleteRecorded(JdbcClient jdbc) {
        try {
            TRADE_IDS.forEach(id -> jdbc.sql("delete from trade where id = :id").param("id", id).update());
            // 테스트가 도우미 단지에 SQL로 직접 넣은 거래
            COMPLEX_IDS.forEach(id -> jdbc.sql("delete from trade where complex_id = :id").param("id", id).update());
            COMPLEX_IDS.forEach(id -> jdbc.sql("delete from complex where id = :id").param("id", id).update());
        } finally {
            // 삭제가 실패해도 남은 번호가 뒤 테스트의 Reset을 계속 실패시키지 않게 비운다
            TRADE_IDS.clear();
            COMPLEX_IDS.clear();
        }
    }
}
