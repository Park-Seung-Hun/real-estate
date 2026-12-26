package estate.schema;

import static estate.support.Constraints.assertConstraint;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import estate.support.IntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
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

/** V9__trade_alerts.sql의 제약(기본 키, 유니크, 체크, 비울 수 없는 열, 외래 키)과 이미 있는 사용자의 설정 행 채우기를 SQL로 직접 검사한다. 이름이 정해진 제약은 이름으로 확인한다. */
@IntegrationTest
class NotificationSchemaTest {

    private static final String APT = "99999-notification-schema";
    private static final String USER_PREFIX = "notification-schema-";
    private static final String BACKFILL_SCHEMA = "trade_alert_backfill";
    private static final String USER_FK = "notification_delivery_user_id_fkey";
    /** 시퀀스는 1부터라 없는 번호다. */
    private static final long MISSING_ID = -1;

    @Autowired
    JdbcClient jdbc;
    @Autowired
    DataSource dataSource;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        String users = "(select id from \"user\" where provider_subject like '" + USER_PREFIX + "%')";
        String complexes = "(select id from complex where apt_seq = '" + APT + "')";
        jdbc.sql("delete from notification_delivery where user_id in " + users
                + " or trade_id in (select id from trade where complex_id in " + complexes + ")").update();
        jdbc.sql("delete from notification_setting where user_id in " + users).update();
        jdbc.sql("delete from \"user\" where id in " + users).update();
        jdbc.sql("delete from trade where complex_id in " + complexes).update();
        jdbc.sql("delete from complex where id in " + complexes).update();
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
    @DisplayName("009/FR-008: 발송 기록의 종류는 '거래 신규'와 '거래 해제'만 들어가고 '신규'와 '방문'은 거절된다")
    void rejectsKindOutsideList() {
        long user = insertUser("a");
        long trade = insertTrade();
        insertDelivery(user, "거래 신규", trade);
        insertDelivery(user, "거래 해제", trade);
        assertThat(deliveriesOf(trade)).isEqualTo(2);

        for (String kind : List.of("신규", "방문")) {
            assertThatThrownBy(() -> insertDelivery(user, kind, trade)).as(kind)
                    .satisfies(e -> assertConstraint(e, "notification_delivery_kind_check"));
        }
    }

    @Test
    @DisplayName("009/FR-008: 발송 기록의 user_id, kind, trade_id, created_at은 비울 수 없고 sent_at은 비울 수 있다")
    void rejectsNullColumnsExceptSentAt() {
        long user = insertUser("a");
        long trade = insertTrade();
        Timestamp now = Timestamp.from(Instant.now());
        insertDelivery(user, "거래 신규", trade, now, now);
        insertDelivery(user, "거래 해제", trade, now, null);
        assertThat(deliveriesOf(trade)).isEqualTo(2);
        jdbc.sql("delete from notification_delivery where trade_id = :t").param("t", trade).update();

        assertThatThrownBy(() -> insertDelivery(null, "거래 신규", trade, now, null)).satisfies(e -> assertNotNull(e, "user_id"));
        assertThatThrownBy(() -> insertDelivery(user, null, trade, now, null)).satisfies(e -> assertNotNull(e, "kind"));
        assertThatThrownBy(() -> insertDelivery(user, "거래 신규", null, now, null)).satisfies(e -> assertNotNull(e, "trade_id"));
        assertThatThrownBy(() -> insertDelivery(user, "거래 신규", trade, null, null)).satisfies(e -> assertNotNull(e, "created_at"));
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
            flyway.target(versionBeforeV9(flyway)).load().migrate();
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

    /** 마이그레이션 목록에서 9보다 작은 가장 큰 번호. 앞 기능의 번호를 여기에 적지 않는다. */
    private static MigrationVersion versionBeforeV9(FluentConfiguration flyway) {
        return Arrays.stream(flyway.load().info().all()).map(MigrationInfo::getVersion).filter(Objects::nonNull)
                .filter(version -> version.compareTo(MigrationVersion.fromVersion("9")) < 0)
                .max(MigrationVersion::compareTo).orElseThrow();
    }

    private Instant databaseNow() {
        return jdbc.sql("select now()").query(Timestamp.class).single().toInstant();
    }

    private static void assertNotNull(Throwable e, String column) {
        assertThat(cause(e).getSQLState()).isEqualTo("23502");
        assertThat(cause(e).getServerErrorMessage().getColumn()).isEqualTo(column);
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

    private long insertTrade() {
        long complex = jdbc.sql("select nextval('complex_id_seq')").query(Long.class).single();
        jdbc.sql("insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)"
                        + " values (:id, :apt, '가상단지', '99999', '가상동', '1-1')")
                .param("id", complex).param("apt", APT).update();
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

    private void insertSetting(long user, Timestamp onAt) {
        jdbc.sql("insert into notification_setting (user_id, trade_alert_on_at) values (:u, :at)")
                .param("u", user).param("at", onAt).update();
    }

    private int deliveriesOf(long trade) {
        return jdbc.sql("select count(*) from notification_delivery where trade_id = :t").param("t", trade)
                .query(Integer.class).single();
    }
}
