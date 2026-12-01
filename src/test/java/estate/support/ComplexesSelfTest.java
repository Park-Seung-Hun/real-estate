package estate.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 두 번째 테스트는 첫 번째가 남긴 행을 Reset이 지웠는지 보므로 순서를 고정한다. */
@LoginIntegrationTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ComplexesSelfTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private static Complexes.Standard inserted;
    private static long householdId;

    @Autowired
    JdbcClient jdbc;
    @Autowired
    DataSource dataSource;

    @Test
    @Order(1)
    void 표준_묶음의_건수와_조건이_데이터베이스에_있다() {
        inserted = new Complexes(jdbc).standard(TODAY);
        long complex = inserted.complexId();

        assertThat(jdbc.sql("select count(*) from complex where id in (:ids) and umd_nm = '예시동' and jibun = '123-4'")
                .param("ids", complexIds()).query(Integer.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("select distinct round(exclusive_area, 2)::text from trade where complex_id = :c order by 1")
                .param("c", complex).query(String.class).list()).containsExactly("59.98", "84.97");
        assertThat(ids("exclusive_area = 59.98")).containsExactly(inserted.plain5998());
        assertThat(ids("exclusive_area = 59.9832")).containsExactly(inserted.rounded5998());

        List<Long> listed = jdbc.sql("select id from trade where complex_id = :c and exclusive_area = 84.97"
                        + " and same_key_count > 0 and deal_date >= :from order by deal_date desc, id desc")
                .param("c", complex).param("from", TODAY.minusYears(5)).query(Long.class).list();
        assertThat(listed).hasSize(25).containsExactlyElementsOf(inserted.listed84());
        assertThat(inserted.listed84()).isNotEqualTo(
                inserted.listed84().stream().sorted(Comparator.reverseOrder()).toList());
        List<LocalDate> dates = listed.stream().map(this::dealDate).toList();
        assertThat(dates.subList(18, 23)).containsOnly(dates.get(19));
        assertThat(dates.get(17)).isAfter(dates.get(19));
        assertThat(dates.get(23)).isBefore(dates.get(19));

        assertThat(ids("canceled")).containsExactly(inserted.canceled());
        assertThat(ids("same_key_count = 2")).containsExactly(inserted.countTwo());
        assertThat(ids("same_key_count = 0")).containsExactly(inserted.countZero());
        assertThat(jdbc.sql("select id from trade where complex_id = :c and deal_date < :from")
                .param("c", complex).param("from", TODAY.minusYears(5)).query(Long.class).list())
                .containsExactly(inserted.old());
        assertThat(inserted.listed84()).contains(inserted.canceled(), inserted.countTwo())
                .doesNotContain(inserted.countZero(), inserted.old());

        // 매물을 남긴 채 끝내 Reset의 삭제 순서를 확인한다
        householdId = jdbc.sql("select nextval('household_id_seq')").query(Long.class).single();
        jdbc.sql("insert into household (id) values (:id)").param("id", householdId).update();
        jdbc.sql("insert into interest_complex (household_id, complex_id, added_at) values (:h, :c, now())")
                .param("h", householdId).param("c", complex).update();
        long listing = insertListing(householdId, complex);
        jdbc.sql("insert into asking_price (id, listing_id, amount, source, checked_on)"
                        + " values (nextval('asking_price_id_seq'), :l, 92000, '기타', :on)")
                .param("l", listing).param("on", TODAY).update();
    }

    @Test
    @Order(2)
    void 앞_테스트의_행은_Reset이_지웠다() {
        assertThat(inserted).as("앞 테스트가 먼저 실행되어야 한다").isNotNull();

        assertThat(count("asking_price")).isZero();
        assertThat(count("listing")).isZero();
        assertThat(count("interest_complex")).isZero();
        assertThat(jdbc.sql("select count(*) from trade where complex_id in (:ids)")
                .param("ids", complexIds()).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from complex where id in (:ids)")
                .param("ids", complexIds()).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from household where id = :id")
                .param("id", householdId).query(Integer.class).single()).isZero();
    }

    @Test
    @Order(3)
    void 매물_잠금은_같은_행의_잠금을_막고_해제하면_풀린다() throws Exception {
        long household = jdbc.sql("select nextval('household_id_seq')").query(Long.class).single();
        jdbc.sql("insert into household (id) values (:id)").param("id", household).update();
        long listing = insertListing(household, new Complexes(jdbc).complex("예시마을 1단지"));

        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            assertThatThrownBy(() -> lock.awaitWaiting(1, Duration.ofMillis(300))).isInstanceOf(IllegalStateException.class);

            var waiter = CompletableFuture.runAsync(() -> jdbc.sql("select id from listing where id = :id for update")
                    .param("id", listing).query(Long.class).single());
            lock.awaitWaiting(1);
            assertThat(waiter).isNotDone();

            lock.rollback();
            waiter.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    @Order(4)
    void 매물_행이_없으면_잠금_도우미가_예외를_던진다() {
        assertThatThrownBy(() -> HouseholdLock.holdingListing(dataSource, -1))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("잠글 매물 행이 없다");
    }

    private long insertListing(long household, long complex) {
        long id = jdbc.sql("select nextval('listing_id_seq')").query(Long.class).single();
        jdbc.sql("insert into listing (id, household_id, complex_id, dong, exclusive_area, address, status)"
                        + " values (:id, :h, :c, :bytes, 84.97, :bytes, '검토 중')")
                .param("id", id).param("h", household).param("c", complex).param("bytes", new byte[] {1}).update();
        return id;
    }

    private List<Long> complexIds() {
        return List.of(inserted.complexId(), inserted.secondComplexId(), inserted.thirdComplexId());
    }

    private List<Long> ids(String condition) {
        return jdbc.sql("select id from trade where complex_id = :c and " + condition)
                .param("c", inserted.complexId()).query(Long.class).list();
    }

    private LocalDate dealDate(long tradeId) {
        return jdbc.sql("select deal_date from trade where id = :id").param("id", tradeId).query(LocalDate.class).single();
    }

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }
}
