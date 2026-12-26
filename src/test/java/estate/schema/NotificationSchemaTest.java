package estate.schema;

import static estate.support.Constraints.assertConstraint;
import static estate.support.Constraints.assertNotNullViolation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import estate.support.IntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** V9__trade_alerts.sql과 V10__visit_alerts.sql의 제약(기본 키, 유니크, 체크, 비울 수 없는 열, 외래 키)과 이미 있는 사용자의 설정 행 채우기를 SQL로 직접 검사한다. 이름이 정해진 제약은 이름으로 확인한다. */
@IntegrationTest
class NotificationSchemaTest {

    private static final String APT = "99999-notification-schema";
    private static final String USER_PREFIX = "notification-schema-";
    private static final String BACKFILL_SCHEMA = "trade_alert_backfill";
    private static final String VISIT_BACKFILL_SCHEMA = "visit_alert_backfill";
    private static final String USER_FK = "notification_delivery_user_id_fkey";
    private static final String KIND_CHECK = "notification_delivery_kind_check";
    /** 시퀀스는 1부터라 없는 번호다. */
    private static final long MISSING_ID = -1;
    private static final Timestamp VISIT_AT = Timestamp.from(Instant.parse("2026-12-20T05:00:00Z"));

    @Autowired
    JdbcClient jdbc;
    @Autowired
    DataSource dataSource;

    private final List<Long> households = new ArrayList<>();

    @BeforeEach
    @AfterEach
    void cleanUp() {
        String users = "(select id from \"user\" where provider_subject like '" + USER_PREFIX + "%')";
        String complexes = "(select id from complex where apt_seq like '" + APT + "%')";
        jdbc.sql("delete from notification_delivery where user_id in " + users
                + " or trade_id in (select id from trade where complex_id in " + complexes + ")"
                + " or listing_id in (select id from listing where complex_id in " + complexes + ")").update();
        jdbc.sql("delete from notification_setting where user_id in " + users).update();
        jdbc.sql("delete from listing where complex_id in " + complexes).update();
        jdbc.sql("delete from trade where complex_id in " + complexes).update();
        jdbc.sql("delete from complex where id in " + complexes).update();
        households.forEach(id -> jdbc.sql("delete from household where id = :id").param("id", id).update());
        households.clear();
        jdbc.sql("delete from \"user\" where id in " + users).update();
    }

    @Test
    @DisplayName("009/FR-008: 같은 사람에게 같은 거래의 같은 종류 발송 기록은 하나만 들어가고, 사람이나 종류가 다르면 들어간다")
    void rejectsDuplicateDelivery() {
        long user = insertUser("a");
        long trade = insertTrade();
        insertDelivery(user, "거래 신규", trade);
        insertDelivery(user, "거래 해제", trade);
        insertDelivery(insertUser("b"), "거래 신규", trade);
        assertThat(deliveriesOf(trade)).isEqualTo(3);

        assertThatThrownBy(() -> insertDelivery(user, "거래 신규", trade))
                .satisfies(e -> assertConstraint(e, "notification_delivery_user_trade_kind_key"));
    }

    @Test
    @DisplayName("010/FR-008 010/SC-003: 같은 사람에게 같은 매물의 같은 방문 일시 발송 기록은 하나만 들어가고, 방문 일시나 사람이 다르면 들어간다")
    void rejectsDuplicateVisitDelivery() {
        long user = insertUser("a");
        long listing = insertListing();
        insertVisitDelivery(user, listing, VISIT_AT);
        insertVisitDelivery(user, listing, Timestamp.from(VISIT_AT.toInstant().plusSeconds(3600)));
        insertVisitDelivery(insertUser("b"), listing, VISIT_AT);
        assertThat(visitDeliveriesOf(listing)).isEqualTo(3);

        assertThatThrownBy(() -> insertVisitDelivery(user, listing, VISIT_AT))
                .satisfies(e -> assertConstraint(e, "notification_delivery_user_listing_visit_key"));
    }

    @Test
    @DisplayName("009/FR-008 010/FR-008: 발송 기록의 종류는 '거래 신규', '거래 해제', '방문'만 들어가고 '신규'와 '기타'는 거절된다")
    void rejectsKindOutsideList() {
        long user = insertUser("a");
        long trade = insertTrade();
        insertDelivery(user, "거래 신규", trade);
        insertDelivery(user, "거래 해제", trade);
        assertThat(deliveriesOf(trade)).isEqualTo(2);
        long listing = insertListing();
        insertVisitDelivery(user, listing, VISIT_AT);
        assertThat(visitDeliveriesOf(listing)).isEqualTo(1);

        // 참조 열이 거래 알림의 모양이든 방문 알림의 모양이든 거절된다
        for (String kind : List.of("신규", "기타")) {
            assertThatThrownBy(() -> insertDelivery(user, kind, trade)).as(kind)
                    .satisfies(e -> assertConstraint(e, KIND_CHECK));
            assertThatThrownBy(() -> insertReferences(user, kind, null, listing, VISIT_AT)).as(kind)
                    .satisfies(e -> assertConstraint(e, KIND_CHECK));
        }
    }

    @Test
    @DisplayName("010/FR-008: '방문'은 매물과 방문 일시만 있고 '거래 신규'는 거래만 있어야 하며, 참조 열 하나라도 짝이 틀리면 거절된다")
    void rejectsReferencesNotMatchingKind() {
        long user = insertUser("a");
        long trade = insertTrade();
        long listing = insertListing();
        insertReferences(user, "방문", null, listing, VISIT_AT);
        insertReferences(user, "거래 신규", trade, null, null);
        assertThat(visitDeliveriesOf(listing)).isEqualTo(1);
        assertThat(deliveriesOf(trade)).isEqualTo(1);

        assertThatThrownBy(() -> insertReferences(user, "방문", trade, listing, VISIT_AT)).as("방문인데 trade_id가 있음")
                .satisfies(e -> assertConstraint(e, KIND_CHECK));
        assertThatThrownBy(() -> insertReferences(user, "방문", null, null, VISIT_AT)).as("방문인데 listing_id가 빔")
                .satisfies(e -> assertConstraint(e, KIND_CHECK));
        assertThatThrownBy(() -> insertReferences(user, "방문", null, listing, null)).as("방문인데 visit_at이 빔")
                .satisfies(e -> assertConstraint(e, KIND_CHECK));
        assertThatThrownBy(() -> insertReferences(user, "거래 신규", null, null, null)).as("거래 신규인데 trade_id가 빔")
                .satisfies(e -> assertConstraint(e, KIND_CHECK));
        assertThatThrownBy(() -> insertReferences(user, "거래 신규", trade, listing, null)).as("거래 신규인데 listing_id가 있음")
                .satisfies(e -> assertConstraint(e, KIND_CHECK));
        assertThatThrownBy(() -> insertReferences(user, "거래 신규", trade, null, VISIT_AT)).as("거래 신규인데 visit_at이 있음")
                .satisfies(e -> assertConstraint(e, KIND_CHECK));
    }

    @Test
    @DisplayName("010/FR-008: 발송 기록의 user_id, kind, created_at은 비울 수 없고 sent_at은 비울 수 있다")
    void rejectsNullColumnsExceptSentAt() {
        long user = insertUser("a");
        long trade = insertTrade();
        Timestamp now = Timestamp.from(Instant.now());
        insertDelivery(user, "거래 신규", trade, now, now);
        insertDelivery(user, "거래 해제", trade, now, null);
        assertThat(deliveriesOf(trade)).isEqualTo(2);
        jdbc.sql("delete from notification_delivery where trade_id = :t").param("t", trade).update();

        assertThatThrownBy(() -> insertDelivery(null, "거래 신규", trade, now, null)).satisfies(e -> assertNotNullViolation(e, "user_id"));
        assertThatThrownBy(() -> insertDelivery(user, null, trade, now, null)).satisfies(e -> assertNotNullViolation(e, "kind"));
        assertThatThrownBy(() -> insertDelivery(user, "거래 신규", trade, null, null)).satisfies(e -> assertNotNullViolation(e, "created_at"));
    }

    @Test
    @DisplayName("009/FR-008: 없는 사용자의 발송 기록은 notification_delivery_user_id_fkey로, 없는 거래의 발송 기록은 다른 외래 키로 거절된다")
    void rejectsDeliveryOfMissingUserOrTrade() {
        long user = insertUser("a");
        long trade = insertTrade();
        insertDelivery(user, "거래 신규", trade);
        assertThat(deliveriesOf(trade)).isEqualTo(1);

        assertThatThrownBy(() -> insertDelivery(MISSING_ID, "거래 신규", trade)).satisfies(e -> {
            assertConstraint(e, USER_FK);
            assertThat(cause(e).getSQLState()).isEqualTo("23503");
        });
        // 거래 쪽 제약의 이름은 문서가 정하지 않았다. 탈퇴와 겹친 만들기를 이름으로 구분하므로 사용자 쪽 이름만 아니면 된다
        assertThatThrownBy(() -> insertDelivery(user, "거래 신규", MISSING_ID)).satisfies(e -> {
            assertThat(cause(e).getSQLState()).isEqualTo("23503");
            assertThat(cause(e).getServerErrorMessage().getConstraint()).isNotEqualTo(USER_FK);
        });
    }

    @Test
    @DisplayName("010/FR-008: 없는 매물의 방문 알림 발송 기록은 notification_delivery_listing_id_fkey로 거절된다")
    void rejectsVisitDeliveryOfMissingListing() {
        long user = insertUser("a");
        long listing = insertListing();
        insertVisitDelivery(user, listing, VISIT_AT);
        assertThat(visitDeliveriesOf(listing)).isEqualTo(1);

        assertThatThrownBy(() -> insertVisitDelivery(user, MISSING_ID, VISIT_AT)).satisfies(e -> {
            assertConstraint(e, "notification_delivery_listing_id_fkey");
            assertThat(cause(e).getSQLState()).isEqualTo("23503");
        });
    }

    @Test
    @DisplayName("010/FR-012: 방문 알림의 시점은 3, 24, 48만 들어가고, 켜짐 여부와 시점은 비울 수 없다")
    void rejectsVisitAlertOutsideRules() {
        long user = insertUser("a");
        insertSetting(user, null);
        for (int hours : List.of(3, 24, 48)) {
            assertThat(updateSetting(user, "visit_alert_lead_hours", hours)).as("시점 %d", hours).isEqualTo(1);
        }

        assertThatThrownBy(() -> updateSetting(user, "visit_alert_lead_hours", 12))
                .satisfies(e -> assertConstraint(e, "notification_setting_visit_alert_lead_hours_check"));
        assertThatThrownBy(() -> updateSetting(user, "visit_alert_lead_hours", null))
                .satisfies(e -> assertNotNullViolation(e, "visit_alert_lead_hours"));
        assertThatThrownBy(() -> updateSetting(user, "visit_alert_on", null))
                .satisfies(e -> assertNotNullViolation(e, "visit_alert_on"));
    }

    @Test
    @DisplayName("009/FR-015: 알림 설정은 사용자마다 한 행이고 켠 시각은 비울 수 있으며, 없는 사용자의 설정은 거절된다")
    void settingIsOneRowPerExistingUser() {
        long user = insertUser("a");
        insertSetting(user, null);
        insertSetting(insertUser("b"), Timestamp.from(Instant.now()));
        assertThat(jdbc.sql("select count(*) from notification_setting where user_id in (select id from \"user\" where provider_subject like :p || '%')")
                .param("p", USER_PREFIX).query(Integer.class).single()).isEqualTo(2);

        assertThatThrownBy(() -> insertSetting(user, Timestamp.from(Instant.now())))
                .satisfies(e -> assertConstraint(e, "notification_setting_pkey"));
        assertThatThrownBy(() -> insertSetting(MISSING_ID, null))
                .satisfies(e -> assertThat(cause(e).getSQLState()).isEqualTo("23503"));
    }

    @Test
    @DisplayName("009/FR-015 009/US1-9: V9는 이미 있던 사용자마다 켠 시각이 마이그레이션을 적용한 시각인 알림 설정 행을 하나씩 만든다")
    void fillsSettingOfExistingUsers() {
        FluentConfiguration flyway = Flyway.configure().dataSource(dataSource)
                .schemas(BACKFILL_SCHEMA).locations("classpath:db/migration");
        try {
            flyway.target(versionBefore(flyway, "9")).load().migrate();
            assertThat(jdbc.sql("select to_regclass('" + BACKFILL_SCHEMA + ".notification_setting') is null")
                    .query(Boolean.class).single()).as("V9 앞에는 notification_setting이 없다").isTrue();
            jdbc.sql("insert into " + BACKFILL_SCHEMA + ".\"user\" (id, provider, provider_subject, login_email, email_verified)"
                            + " values (1, 'google', 'backfill-1', :email, true), (2, 'google', 'backfill-2', :email, true)")
                    .param("email", new byte[] {1}).update();
            Instant before = databaseNow();

            flyway.target("latest").load().migrate();

            Instant after = databaseNow();
            List<Map<String, Object>> rows = jdbc.sql("select user_id, trade_alert_on_at from " + BACKFILL_SCHEMA
                    + ".notification_setting order by user_id").query().listOfRows();
            assertThat(rows).extracting(row -> row.get("user_id")).containsExactly(1L, 2L);
            assertThat(rows).extracting(row -> row.get("trade_alert_on_at")).doesNotContainNull()
                    .allSatisfy(at -> assertThat(((Timestamp) at).toInstant()).isBetween(before, after));
        } finally {
            jdbc.sql("drop schema if exists " + BACKFILL_SCHEMA + " cascade").update();
        }
    }

    @Test
    @DisplayName("010/FR-012 010/US1-9: V10은 이미 있던 알림 설정 행의 방문 알림을 켜짐과 24로 채우고 거래 알림을 켠 시각과 발송 기록을 바꾸지 않는다")
    void fillsVisitAlertOfExistingSettings() {
        String schema = VISIT_BACKFILL_SCHEMA + ".";
        FluentConfiguration flyway = Flyway.configure().dataSource(dataSource)
                .schemas(VISIT_BACKFILL_SCHEMA).locations("classpath:db/migration");
        Timestamp onAt = Timestamp.from(Instant.parse("2026-12-01T00:30:00.123456Z"));
        try {
            flyway.target(versionBefore(flyway, "10")).load().migrate();
            assertThat(jdbc.sql("select count(*) from information_schema.columns where table_schema = :s and column_name = 'visit_alert_on'")
                    .param("s", VISIT_BACKFILL_SCHEMA).query(Integer.class).single()).as("V10 앞에는 visit_alert_on이 없다").isZero();
            jdbc.sql("insert into " + schema + "\"user\" (id, provider, provider_subject, login_email, email_verified)"
                            + " values (1, 'google', 'backfill-1', :email, true), (2, 'google', 'backfill-2', :email, true)")
                    .param("email", new byte[] {1}).update();
            jdbc.sql("insert into " + schema + "complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)"
                    + " values (1, '99999-backfill', '가상단지', '99999', '가상동', '1-1')").update();
            jdbc.sql("insert into " + schema + "trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled,"
                    + " same_key_count, first_seen_at) values (1, 1, date '2026-11-01', 3, 84.97, 50000, false, 1, now())").update();
            jdbc.sql("insert into " + schema + "notification_setting (user_id, trade_alert_on_at) values (1, :onAt), (2, null)")
                    .param("onAt", onAt).update();
            jdbc.sql("insert into " + schema + "notification_delivery (id, user_id, kind, trade_id, created_at, sent_at)"
                            + " values (1, 1, '거래 신규', 1, :onAt, :onAt)").param("onAt", onAt).update();
            String deliveries = "select id, user_id, kind, trade_id, created_at, sent_at from " + schema + "notification_delivery";
            List<Map<String, Object>> before = jdbc.sql(deliveries).query().listOfRows();
            assertThat(before).hasSize(1);

            flyway.target("10").load().migrate();

            assertThat(jdbc.sql("select user_id, trade_alert_on_at, visit_alert_on, visit_alert_lead_hours from " + schema
                    + "notification_setting order by user_id").query().listOfRows())
                    .extracting(row -> row.get("user_id"), row -> row.get("trade_alert_on_at"),
                            row -> row.get("visit_alert_on"), row -> row.get("visit_alert_lead_hours"))
                    .containsExactly(tuple(1L, onAt, true, 24), tuple(2L, null, true, 24));
            assertThat(jdbc.sql(deliveries).query().listOfRows()).isEqualTo(before);
        } finally {
            jdbc.sql("drop schema if exists " + VISIT_BACKFILL_SCHEMA + " cascade").update();
        }
    }

    /** 마이그레이션 목록에서 이 번호보다 작은 가장 큰 번호. 앞 기능의 번호를 여기에 적지 않는다. */
    private static MigrationVersion versionBefore(FluentConfiguration flyway, String next) {
        return Arrays.stream(flyway.load().info().all()).map(MigrationInfo::getVersion).filter(Objects::nonNull)
                .filter(version -> version.compareTo(MigrationVersion.fromVersion(next)) < 0)
                .max(MigrationVersion::compareTo).orElseThrow();
    }

    private Instant databaseNow() {
        return jdbc.sql("select now()").query(Timestamp.class).single().toInstant();
    }

    /** 무결성 위반의 원인인 드라이버 예외. */
    private static PSQLException cause(Throwable e) {
        assertThat(e).isInstanceOf(DataIntegrityViolationException.class).hasRootCauseInstanceOf(PSQLException.class);
        return (PSQLException) ((DataIntegrityViolationException) e).getRootCause();
    }

    private long insertUser(String name) {
        long id = jdbc.sql("select nextval('user_id_seq')").query(Long.class).single();
        jdbc.sql("insert into \"user\" (id, provider, provider_subject, login_email, email_verified)"
                        + " values (:id, 'google', :sub, :email, true)")
                .param("id", id).param("sub", USER_PREFIX + name).param("email", new byte[] {1}).update();
        return id;
    }

    private long insertComplex(String aptSeq) {
        long id = jdbc.sql("select nextval('complex_id_seq')").query(Long.class).single();
        jdbc.sql("insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)"
                        + " values (:id, :apt, '가상단지', '99999', '가상동', '1-1')")
                .param("id", id).param("apt", aptSeq).update();
        return id;
    }

    /** 새 가구와 새 단지의 매물 하나. 암호화 열은 읽지 않아 가짜 바이트다. */
    private long insertListing() {
        long household = jdbc.sql("select nextval('household_id_seq')").query(Long.class).single();
        jdbc.sql("insert into household (id) values (:id)").param("id", household).update();
        households.add(household);
        long id = jdbc.sql("select nextval('listing_id_seq')").query(Long.class).single();
        jdbc.sql("insert into listing (id, household_id, complex_id, dong, exclusive_area, address, status)"
                        + " values (:id, :h, :c, :bytes, 84.97, :bytes, '검토 중')")
                .param("id", id).param("h", household).param("c", insertComplex(APT + "-listing")).param("bytes", new byte[] {1})
                .update();
        return id;
    }

    private long insertTrade() {
        long complex = insertComplex(APT);
        long id = jdbc.sql("select nextval('trade_id_seq')").query(Long.class).single();
        jdbc.sql("insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled,"
                        + " same_key_count, first_seen_at)"
                        + " values (:id, :c, date '2026-11-01', 3, 84.97, 50000, false, 1, now())")
                .param("id", id).param("c", complex).update();
        return id;
    }

    private void insertDelivery(long user, String kind, long trade) {
        insertDelivery(user, kind, trade, Timestamp.from(Instant.now()), null);
    }

    private void insertDelivery(Long user, String kind, Long trade, Timestamp createdAt, Timestamp sentAt) {
        jdbc.sql("insert into notification_delivery (id, user_id, kind, trade_id, created_at, sent_at)"
                        + " values (nextval('notification_delivery_id_seq'), :u, :kind, :t, :created, :sent)")
                .param("u", user).param("kind", kind).param("t", trade).param("created", createdAt).param("sent", sentAt)
                .update();
    }

    private void insertVisitDelivery(long user, long listing, Timestamp visitAt) {
        insertReferences(user, "방문", null, listing, visitAt);
    }

    private void insertReferences(long user, String kind, Long trade, Long listing, Timestamp visitAt) {
        jdbc.sql("insert into notification_delivery (id, user_id, kind, trade_id, listing_id, visit_at, created_at)"
                        + " values (nextval('notification_delivery_id_seq'), :u, :kind, :t, :l, :visit, now())")
                .param("u", user).param("kind", kind).param("t", trade).param("l", listing).param("visit", visitAt).update();
    }

    private int updateSetting(long user, String column, Object value) {
        return jdbc.sql("update notification_setting set " + column + " = :value where user_id = :u")
                .param("value", value).param("u", user).update();
    }

    private void insertSetting(long user, Timestamp onAt) {
        jdbc.sql("insert into notification_setting (user_id, trade_alert_on_at) values (:u, :at)")
                .param("u", user).param("at", onAt).update();
    }

    private int deliveriesOf(long trade) {
        return jdbc.sql("select count(*) from notification_delivery where trade_id = :t").param("t", trade)
                .query(Integer.class).single();
    }

    private int visitDeliveriesOf(long listing) {
        return jdbc.sql("select count(*) from notification_delivery where listing_id = :l").param("l", listing)
                .query(Integer.class).single();
    }
}
