package estate.schema;

import static estate.support.Constraints.assertConstraint;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import estate.support.IntegrationTest;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** V4__interest_listings.sql, V7__visit_logs.sql, V8__visit_photos.sql의 제약(기본 키, 유니크, 체크, 외래 키)을 SQL로 직접 검사한다. 실패한 제약은 이름으로 확인한다. */
@IntegrationTest
class ListingSchemaTest {

    private static final String APT = "99999-listing-schema";
    private static final String AUTHOR_PREFIX = "listing-schema-author-";
    private static final String PHOTO_KEY = "1/00000000-0000-4000-8000-0000000000a1";
    private static final String OTHER_PHOTO_KEY = "1/00000000-0000-4000-8000-0000000000a2";

    @Autowired
    JdbcClient jdbc;

    private final List<Long> households = new ArrayList<>();

    @BeforeEach
    @AfterEach
    void cleanUp() {
        String ofComplex = " where complex_id in (select id from complex where apt_seq = :apt)";
        String visitLogs = " from visit_log where listing_id in (select id from listing" + ofComplex + ")";
        jdbc.sql("delete from visit_photo where visit_log_id in (select id" + visitLogs + ")")
                .param("apt", APT).update();
        jdbc.sql("delete from visit_log_check where visit_log_id in (select id" + visitLogs + ")")
                .param("apt", APT).update();
        jdbc.sql("delete" + visitLogs).param("apt", APT).update();
        jdbc.sql("delete from \"user\" where provider_subject like :prefix || '%'")
                .param("prefix", AUTHOR_PREFIX).update();
        jdbc.sql("delete from asking_price where listing_id in (select id from listing" + ofComplex + ")")
                .param("apt", APT).update();
        jdbc.sql("delete from listing" + ofComplex).param("apt", APT).update();
        jdbc.sql("delete from interest_complex" + ofComplex).param("apt", APT).update();
        jdbc.sql("delete from complex where apt_seq = :apt").param("apt", APT).update();
        households.forEach(id -> {
            jdbc.sql("delete from checklist_item where household_id = :id").param("id", id).update();
            jdbc.sql("delete from household where id = :id").param("id", id).update();
        });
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

    @Test
    @DisplayName("007/FR-014: 체크리스트 항목 이름은 한 가구에서 겹치지 못하고 다른 가구에는 같은 이름이 들어간다")
    void rejectsDuplicateChecklistLabel() {
        long household = insertHousehold();
        insertChecklistItem(household, "예시 항목", 1);
        insertChecklistItem(household, "다른 예시 항목", 2);
        insertChecklistItem(insertHousehold(), "예시 항목", 1);

        assertThatThrownBy(() -> insertChecklistItem(household, "예시 항목", 3))
                .satisfies(e -> assertConstraint(e, "checklist_item_household_label_key"));
    }

    @Test
    @DisplayName("007/FR-004: 같은 매물, 작성자, 방문일의 기록은 하나만 들어가고 셋 가운데 하나라도 다르거나 작성자가 비었으면 들어간다")
    void rejectsSecondVisitLogOfSameAuthorAndDate() {
        long household = insertHousehold();
        long complex = insertComplex();
        long listing = insertListing(household, complex, "84.97", "검토 중", 0);
        long author = insertAuthor("a");
        insertVisitLog(listing, author, "2026-11-01", null);
        insertVisitLog(listing, author, "2026-11-02", null);
        insertVisitLog(listing, insertAuthor("b"), "2026-11-01", null);
        insertVisitLog(insertListing(household, complex, "84.97", "검토 중", 0), author, "2026-11-01", null);
        insertVisitLog(listing, null, "2026-11-01", null);
        insertVisitLog(listing, null, "2026-11-01", null);

        assertThatThrownBy(() -> insertVisitLog(listing, author, "2026-11-01", null))
                .satisfies(e -> assertConstraint(e, "visit_log_listing_author_date_key"));
    }

    @Test
    @DisplayName("007/FR-003: 기록의 점수는 1과 5와 빈 값이 들어가고 0과 6은 거절된다")
    void rejectsScoreOutsideRange() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        insertVisitLog(listing, null, "2026-11-01", 1);
        insertVisitLog(listing, null, "2026-11-01", 5);
        insertVisitLog(listing, null, "2026-11-01", null);

        assertThatThrownBy(() -> insertVisitLog(listing, null, "2026-11-01", 0))
                .satisfies(e -> assertConstraint(e, "visit_log_score_range"));
        assertThatThrownBy(() -> insertVisitLog(listing, null, "2026-11-01", 6))
                .satisfies(e -> assertConstraint(e, "visit_log_score_range"));
    }

    @Test
    @DisplayName("007/FR-017: 기록이 있는 매물은 외래 키로 삭제가 거절되고 기록을 지우면 삭제된다")
    void keepsListingWithVisitLog() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        long visitLog = insertVisitLog(listing, insertAuthor("a"), "2026-11-01", null);

        assertThatThrownBy(() -> delete("listing", listing))
                .satisfies(e -> assertConstraint(e, "visit_log_listing_id_fkey"));

        delete("visit_log", visitLog);
        assertThat(delete("listing", listing)).isEqualTo(1);
    }

    @Test
    @DisplayName("007/FR-010: 체크 결과가 있는 기록은 외래 키로 삭제가 거절되고 체크 결과를 지우면 삭제된다")
    void keepsVisitLogWithCheck() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        long visitLog = insertVisitLog(listing, null, "2026-11-01", null);
        jdbc.sql("insert into visit_log_check (visit_log_id, item_label, sort_order, checked)"
                + " values (:id, '예시 항목', 1, true)").param("id", visitLog).update();

        assertThatThrownBy(() -> delete("visit_log", visitLog))
                .satisfies(e -> assertConstraint(e, "visit_log_check_visit_log_id_fkey"));

        jdbc.sql("delete from visit_log_check where visit_log_id = :id").param("id", visitLog).update();
        assertThat(delete("visit_log", visitLog)).isEqualTo(1);
    }

    @Test
    @DisplayName("007/FR-021: 체크리스트 항목이 있는 가구는 외래 키로 삭제가 거절되고 항목을 지우면 삭제된다")
    void keepsHouseholdWithChecklistItem() {
        long household = insertHousehold();
        insertChecklistItem(household, "예시 항목", 1);

        assertThatThrownBy(() -> delete("household", household))
                .satisfies(e -> assertConstraint(e, "checklist_item_household_id_fkey"));

        jdbc.sql("delete from checklist_item where household_id = :id").param("id", household).update();
        assertThat(delete("household", household)).isEqualTo(1);
    }

    @Test
    @DisplayName("008/FR-015: 사진의 파일 위치는 겹치지 못하고, 한 기록에 다른 파일의 사진은 여럿 들어간다")
    void rejectsDuplicateStorageKey() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        long visitLog = insertVisitLog(listing, null, "2026-11-01", null);
        insertVisitPhoto(visitLog, PHOTO_KEY);
        insertVisitPhoto(visitLog, OTHER_PHOTO_KEY);
        long otherLog = insertVisitLog(listing, null, "2026-11-02", null);

        assertThatThrownBy(() -> insertVisitPhoto(otherLog, PHOTO_KEY))
                .satisfies(e -> assertConstraint(e, "visit_photo_storage_key_key"));
    }

    @Test
    @DisplayName("008/FR-015: 사진의 기록 번호와 파일 위치는 비울 수 없다")
    void rejectsVisitPhotoWithoutLogOrKey() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        long visitLog = insertVisitLog(listing, null, "2026-11-01", null);
        insertVisitPhoto(visitLog, PHOTO_KEY);

        assertThatThrownBy(() -> insertVisitPhoto(null, OTHER_PHOTO_KEY))
                .satisfies(e -> assertNotNullViolation(e, "visit_log_id"));
        assertThatThrownBy(() -> insertVisitPhoto(visitLog, null))
                .satisfies(e -> assertNotNullViolation(e, "storage_key"));
    }

    @Test
    @DisplayName("008/FR-015: 사진이 있는 기록은 외래 키로 삭제가 거절되고 사진을 먼저 삭제하면 삭제된다")
    void keepsVisitLogWithPhoto() {
        long listing = insertListing(insertHousehold(), insertComplex(), "84.97", "검토 중", 0);
        long visitLog = insertVisitLog(listing, null, "2026-11-01", null);
        long photo = insertVisitPhoto(visitLog, PHOTO_KEY);

        assertThatThrownBy(() -> delete("visit_log", visitLog))
                .satisfies(e -> assertConstraint(e, "visit_photo_visit_log_id_fkey"));

        assertThat(delete("visit_photo", photo)).isEqualTo(1);
        assertThat(delete("visit_log", visitLog)).isEqualTo(1);
    }

    /** not null 위반은 서버 오류에 제약 이름이 없어 열 이름으로 확인한다. */
    private static void assertNotNullViolation(Throwable e, String column) {
        assertThat(e).isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(PSQLException.class, cause -> {
                    assertThat(cause.getSQLState()).isEqualTo("23502");
                    assertThat(cause.getServerErrorMessage().getColumn()).isEqualTo(column);
                });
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

    private void insertChecklistItem(long household, String label, int sortOrder) {
        jdbc.sql("insert into checklist_item (id, household_id, label, sort_order)"
                        + " values (nextval('checklist_item_id_seq'), :h, :label, :sort)")
                .param("h", household).param("label", label).param("sort", sortOrder).update();
    }

    private long insertAuthor(String name) {
        return jdbc.sql("insert into \"user\" (id, provider, provider_subject, login_email, email_verified)"
                        + " values (nextval('user_id_seq'), 'google', :subject, '\\x01', true) returning id")
                .param("subject", AUTHOR_PREFIX + name).query(Long.class).single();
    }

    private long insertVisitLog(long listing, Long author, String visitedOn, Integer score) {
        return jdbc.sql("insert into visit_log (id, listing_id, author_id, visited_on, score, created_at, updated_at)"
                        + " values (nextval('visit_log_id_seq'), :l, :author, cast(:visitedOn as date), :score, now(), now())"
                        + " returning id")
                .param("l", listing).param("author", author).param("visitedOn", visitedOn).param("score", score)
                .query(Long.class).single();
    }

    private long insertVisitPhoto(Long visitLog, String storageKey) {
        return jdbc.sql("insert into visit_photo (id, visit_log_id, storage_key)"
                        + " values (nextval('visit_photo_id_seq'), :log, :key) returning id")
                .param("log", visitLog, Types.BIGINT).param("key", storageKey, Types.VARCHAR)
                .query(Long.class).single();
    }

    private int delete(String table, long id) {
        return jdbc.sql("delete from " + table + " where id = :id").param("id", id).update();
    }
}
