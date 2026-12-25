package estate.skeleton;

import static org.assertj.core.api.Assertions.assertThat;

import estate.support.IntegrationTest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class FlywayMigrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Test
    void flywayAppliedMigrationsSuccessfully() {
        int failed = jdbc.sql("select count(*) from flyway_schema_history where success = false")
                .query(Integer.class).single();
        int applied = jdbc.sql("select count(*) from flyway_schema_history where version = '0.1' and success = true")
                .query(Integer.class).single();

        assertThat(failed).isZero();
        assertThat(applied).isEqualTo(1);
    }

    @Test
    @DisplayName("007/FR-001 007/US1-1: V7은 이미 있던 가구마다 체크리스트 기본 항목 10개를 정해진 순서로 채운다")
    void fillsDefaultChecklistOfExistingHouseholds() {
        FluentConfiguration flyway = Flyway.configure().dataSource(dataSource)
                .schemas("visit_log_backfill").locations("classpath:db/migration");
        try {
            flyway.target("4").load().migrate();
            assertThat(jdbc.sql("select to_regclass('visit_log_backfill.checklist_item') is null")
                    .query(Boolean.class).single()).as("V4까지는 checklist_item이 없다").isTrue();
            jdbc.sql("insert into visit_log_backfill.household (id) values (1), (2)").update();

            flyway.target("latest").load().migrate();

            Set<Long> ids = new HashSet<>();
            for (long household : List.of(1L, 2L)) {
                assertThat(column("label", household, String.class)).containsExactly("채광", "통풍", "소음", "누수와 결로",
                        "수압과 배수", "주차", "엘리베이터", "조망과 향", "동 위치", "주변 환경");
                assertThat(column("sort_order", household, Integer.class))
                        .isEqualTo(IntStream.rangeClosed(1, 10).boxed().toList());
                ids.addAll(column("id", household, Long.class));
            }
            assertThat(ids).as("두 가구의 항목 번호").hasSize(20);
        } finally {
            jdbc.sql("drop schema if exists visit_log_backfill cascade").update();
        }
    }

    private <T> List<T> column(String name, long household, Class<T> type) {
        return jdbc.sql("select " + name + " from visit_log_backfill.checklist_item where household_id = :id order by sort_order")
                .param("id", household).query(type).list();
    }
}
