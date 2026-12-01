package estate.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import estate.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** V4__interest_listings.sql의 제약(기본 키, 체크, 외래 키)을 SQL로 직접 검사한다. 실패한 제약은 이름으로 확인한다. */
@IntegrationTest
class ListingSchemaTest {

    private static final String APT = "99999-listing-schema";

    @Autowired
    JdbcClient jdbc;

    private final List<Long> households = new ArrayList<>();

    @BeforeEach
    @AfterEach
    void cleanUp() {
        String ofComplex = " where complex_id in (select id from complex where apt_seq = :apt)";
        jdbc.sql("delete from asking_price where listing_id in (select id from listing" + ofComplex + ")")
                .param("apt", APT).update();
        jdbc.sql("delete from listing" + ofComplex).param("apt", APT).update();
        jdbc.sql("delete from interest_complex" + ofComplex).param("apt", APT).update();
        jdbc.sql("delete from complex where apt_seq = :apt").param("apt", APT).update();
        households.forEach(id -> jdbc.sql("delete from household where id = :id").param("id", id).update());
        households.clear();
    }

    @Test
    void rejectsDuplicateInterestComplex() {
        long household = insertHousehold();
        long complex = insertComplex();
        insertInterest(household, complex);
        // 가구가 다르면 같은 단지도 들어간다
        insertInterest(insertHousehold(), complex);

        assertThatThrownBy(() -> insertInterest(household, complex))
                .satisfies(e -> assertConstraint(e, "interest_complex_pk"));
    }

    @Test
    void rejectsStatusOutsideList() {
        long household = insertHousehold();
        long complex = insertComplex();
        for (String status : List.of("검토 중", "보류", "포기", "계약")) {
            insertListing(household, complex, "84.97", status, 0);
        }

        assertThatThrownBy(() -> insertListing(household, complex, "84.97", "완료", 0))
                .satisfies(e -> assertConstraint(e, "listing_status_check"));
    }

    @Test
    void rejectsAreaOutsideRange() {
        long household = insertHousehold();
        long complex = insertComplex();
        insertListing(household, complex, "1.00", "검토 중", 0);
        insertListing(household, complex, "999.99", "검토 중", 0);

        assertThatThrownBy(() -> insertListing(household, complex, "0.99", "검토 중", 0))
                .satisfies(e -> assertConstraint(e, "listing_exclusive_area_range"));
        // numeric(5, 2)는 1000.00을 담지 못해 체크 제약보다 타입에서 먼저 실패한다(제약 이름 없음, 22003)
        assertThatThrownBy(() -> insertListing(household, complex, "1000.00", "검토 중", 0))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(PSQLException.class,
                        e -> assertThat(e.getSQLState()).isEqualTo("22003"));
    }

    @Test
    void rejectsNegativeVersion() {
        long household = insertHousehold();
        long complex = insertComplex();
        insertListing(household, complex, "84.97", "검토 중", 0);

        assertThatThrownBy(() -> insertListing(household, complex, "84.97", "검토 중", -1))
                .satisfies(e -> assertConstraint(e, "listing_version_check"));
    }

    @Test
    void defaultsVersionToZero() {
        long household = insertHousehold();
        long complex = insertComplex();
        long id = jdbc.sql("select nextval('listing_id_seq')").query(Long.class).single();
        jdbc.sql("insert into listing (id, household_id, complex_id, dong, exclusive_area, address, status)"
                        + " values (:id, :h, :c, :bytes, 84.97, :bytes, '검토 중')")
                .param("id", id).param("h", household).param("c", complex).param("bytes", new byte[] {1}).update();

        assertThat(jdbc.sql("select version from listing where id = :id").param("id", id).query(Integer.class).single())
                .isZero();
    }

    @Test
    void rejectsAmountOutsideRange() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        insertPrice(listing, 1, "기타");
        insertPrice(listing, 9_999_999, "기타");

        assertThatThrownBy(() -> insertPrice(listing, 0, "기타"))
                .satisfies(e -> assertConstraint(e, "asking_price_amount_range"));
        assertThatThrownBy(() -> insertPrice(listing, 10_000_000, "기타"))
                .satisfies(e -> assertConstraint(e, "asking_price_amount_range"));
    }

    @Test
    void rejectsSourceOutsideList() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        for (String source : List.of("네이버 부동산", "호갱노노", "KB부동산", "직방", "중개사무소", "기타")) {
            insertPrice(listing, 92000, source);
        }

        assertThatThrownBy(() -> insertPrice(listing, 92000, "블로그"))
                .satisfies(e -> assertConstraint(e, "asking_price_source_check"));
    }

    @Test
    void keepsHouseholdWithListing() {
        long household = insertHousehold();
        insertListing(household, insertComplex(), "84.97", "검토 중", 0);

        assertThatThrownBy(() -> delete("household", household))
                .satisfies(e -> assertConstraint(e, "listing_household_id_fkey"));

        jdbc.sql("delete from listing where household_id = :id").param("id", household).update();
        assertThat(delete("household", household)).isEqualTo(1);
    }

    @Test
    void keepsComplexWithListing() {
        long complex = insertComplex();
        long listing = insertListing(insertHousehold(), complex, "84.97", "검토 중", 0);

        assertThatThrownBy(() -> delete("complex", complex))
                .satisfies(e -> assertConstraint(e, "listing_complex_id_fkey"));

        delete("listing", listing);
        assertThat(delete("complex", complex)).isEqualTo(1);
    }

    @Test
    void keepsListingWithPrice() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        insertPrice(listing, 92000, "기타");

        assertThatThrownBy(() -> delete("listing", listing))
                .satisfies(e -> assertConstraint(e, "asking_price_listing_id_fkey"));

        jdbc.sql("delete from asking_price where listing_id = :id").param("id", listing).update();
        assertThat(delete("listing", listing)).isEqualTo(1);
    }

    @Test
    void keepsHouseholdWithInterest() {
        long household = insertHousehold();
        insertInterest(household, insertComplex());

        assertThatThrownBy(() -> delete("household", household))
                .satisfies(e -> assertConstraint(e, "interest_complex_household_id_fkey"));

        jdbc.sql("delete from interest_complex where household_id = :id").param("id", household).update();
        assertThat(delete("household", household)).isEqualTo(1);
    }

    @Test
    void keepsComplexWithInterest() {
        long household = insertHousehold();
        long complex = insertComplex();
        insertInterest(household, complex);

        assertThatThrownBy(() -> delete("complex", complex))
                .satisfies(e -> assertConstraint(e, "interest_complex_complex_id_fkey"));

        jdbc.sql("delete from interest_complex where complex_id = :id").param("id", complex).update();
        assertThat(delete("complex", complex)).isEqualTo(1);
    }

    private long insertHousehold() {
        long id = jdbc.sql("select nextval('household_id_seq')").query(Long.class).single();
        jdbc.sql("insert into household (id) values (:id)").param("id", id).update();
        households.add(id);
        return id;
    }

    private long insertComplex() {
        long id = jdbc.sql("select nextval('complex_id_seq')").query(Long.class).single();
        jdbc.sql("insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)"
                        + " values (:id, :apt, '예시마을 1단지', '99999', '예시동', '123-4')")
                .param("id", id).param("apt", APT).update();
        return id;
    }

    private void insertInterest(long household, long complex) {
        jdbc.sql("insert into interest_complex (household_id, complex_id, added_at) values (:h, :c, now())")
                .param("h", household).param("c", complex).update();
    }

    private long insertListing(long household, long complex, String area, String status, int version) {
        long id = jdbc.sql("select nextval('listing_id_seq')").query(Long.class).single();
        jdbc.sql("insert into listing (id, household_id, complex_id, dong, exclusive_area, address, status, version)"
                        + " values (:id, :h, :c, :bytes, cast(:area as numeric), :bytes, :status, :version)")
                .param("id", id).param("h", household).param("c", complex).param("bytes", new byte[] {1})
                .param("area", area).param("status", status).param("version", version).update();
        return id;
    }

    private void insertPrice(long listing, long amount, String source) {
        jdbc.sql("insert into asking_price (id, listing_id, amount, source, checked_on)"
                        + " values (nextval('asking_price_id_seq'), :l, :amount, :source, date '2026-11-01')")
                .param("l", listing).param("amount", amount).param("source", source).update();
    }

    private int delete(String table, long id) {
        return jdbc.sql("delete from " + table + " where id = :id").param("id", id).update();
    }

    private static void assertConstraint(Throwable e, String name) {
        assertThat(e).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(constraintName(e)).contains(name);
    }

    /** Hibernate가 아니라 드라이버가 서버에서 받은 제약 이름 필드를 읽는다(메시지 언어와 무관). */
    private static Optional<String> constraintName(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PSQLException psql && psql.getServerErrorMessage() != null) {
                return Optional.ofNullable(psql.getServerErrorMessage().getConstraint());
            }
        }
        return Optional.empty();
    }
}
