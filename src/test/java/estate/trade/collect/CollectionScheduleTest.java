package estate.trade.collect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.NestedTestConfiguration;
import org.springframework.test.context.NestedTestConfiguration.EnclosingConfiguration;

import estate.support.AdvisoryLocks;
import estate.support.ApplicationYml;
import estate.support.CollectorFixture;
import estate.support.CollectorIntegrationTest;
import estate.support.FakeTradeApiServer.Reply;
import estate.support.FakeTradeApiServer.Request;
import estate.support.LogCapture;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.TradeFixtures;

/**
 * T033 예약: cron 자리표시와 기본값, zone(FR-002), 지역이 없을 때, 실행 요약 로그와 실패한 범위 로그(FR-021),
 * 실행 종류(research R3), 겹친 수집 가운데 하나만 실행하는 권고 잠금(011 US1). 멈춰 있던 날을 따라잡지 않는 것은 Spring 스케줄러의 동작이라 테스트하지 않는다(research R3).
 * 값은 모두 가짜다.
 */
@CollectorIntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class CollectionScheduleTest {

    private static final String LAWD = TradeFixtures.LAWD_CD;
    private static final String OTHER = TradeFixtures.OTHER_LAWD_CD;
    /** 한국 시간 2026-10-05 09:00. 이번 달 202610, 재수집 기간 202605~202610. */
    private static final Instant T0 = Instant.parse("2026-10-05T00:00:00Z");
    private static final Instant YESTERDAY = T0.minus(Duration.ofDays(1));
    private static final List<String> WINDOW = List.of("202605", "202606", "202607", "202608", "202609", "202610");
    private static final String SKIP_LINE = "수집할 지역이 없어 예약 실행을 건너뜁니다";
    private static final String OVERLAP_LINE = "다른 수집이 실행 중이라 예약 실행을 건너뜁니다";
    private static final long LOCK_KEY = 3_001L;
    private static final String SUMMARY = "수집 실행 요약: ";
    private static final String NO_HISTORY = "이력={신규=0, 해제=0, 등기=0, 사라짐=0}";

    /** {@link WithoutRegions}를 돌릴 때는 바깥 인스턴스도 그 컨텍스트(가짜 서버 없음)로 주입되어 비어 있다. */
    @Autowired(required = false)
    CollectorFixture fixture;
    @Autowired
    MutableClock clock;
    @Autowired
    CollectionRun run;
    @Autowired
    ApplicationContext context;
    @Autowired
    DataSource dataSource;
    @Autowired
    TaskScheduler scheduler;

    AdvisoryLocks advisoryLocks;

    @BeforeEach
    void setUp() {
        advisoryLocks = new AdvisoryLocks(dataSource);
        if (fixture != null) {
            fixture.reset();
        }
        clock.freezeAt(T0);
    }

    @AfterEach
    void tearDown() {
        if (fixture != null) {
            fixture.reset();
        }
    }

    @Test
    @DisplayName("FR-002: 예약 cron은 설정값 자리표시이고 기본값은 0 0 9 * * *, zone은 Asia/Seoul")
    void cronIsPlaceholderInSeoulZone() throws Exception {
        Scheduled scheduled = CollectionRun.class.getMethod("scheduledRun").getAnnotation(Scheduled.class);
        assertThat(scheduled).isNotNull();
        assertThat(scheduled.cron()).isEqualTo("${estate.collector.cron}");
        assertThat(scheduled.zone()).isEqualTo("Asia/Seoul");

        // 환경 변수 없이 application.yml만으로 풀면 기본값(테스트 컨텍스트의 cron은 "-"로 덮여 있다)
        assertThat(ApplicationYml.resolve(scheduled.cron())).isEqualTo("0 0 9 * * *");
        // 예약이 켜져 있어야 cron이 돈다(@EnableScheduling)
        assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class)).isNotEmpty();
    }

    @Test
    @DisplayName("예약 메서드는 설정의 지역(99999)으로 실행한다")
    void scheduledRunUsesConfiguredRegions() {
        fixture.server().fallback(r -> Reply.body(TradeFixtures.response()));

        run.scheduledRun();

        List<Request> requests = fixture.server().requests();
        assertThat(requests).allSatisfy(r -> assertThat(r.lawdCd()).isEqualTo(LAWD));
        assertThat(requests.stream().map(Request::dealYmd))
                .containsExactlyInAnyOrderElementsOf(CollectionCalendar.initialLoadMonths(T0));
    }

    @Test
    @DisplayName("지역 목록이 비면 요청 0회이고 건너뛴다는 로그 한 줄만 남긴다")
    void emptyRegionListLogsOneLine(CapturedOutput output) {
        // 설정(99999)이나 DB의 지역을 대신 쓰면 요청이 생기게 둔다
        WINDOW.forEach(m -> insertRange(LAWD, m, "성공", YESTERDAY, null));

        run.run(List.of());

        assertThat(fixture.server().requestCount()).isZero();
        assertThat(lines(output, SKIP_LINE)).hasSize(1);
        assertThat(lines(output, SUMMARY)).isEmpty();
    }

    @Test
    @DisplayName("FR-021: 매일 수집 요약(대상, 성공, 실패, 재시도 포함 호출 수, 종류별 이력, 멈춘 이유)과 실패 범위 로그")
    void dailySummaryAndFailureLines(CapturedOutput output) {
        WINDOW.forEach(m -> insertRange(LAWD, m, "성공", YESTERDAY, null));
        // 어제 202609: A(1, 등기일 빔), B(1)
        insertTrade("202609", 98500, 1, YESTERDAY);
        insertTrade("202609", 99000, 1, YESTERDAY);
        // 오늘 202609: A(등기일 생김) -> 등기, A의 해제 키 -> 해제, 새 키 C -> 신규, B 없음 -> 사라짐
        fixture.server().enqueue(LAWD, "202609", 1, Reply.body(TradeFixtures.response(
                TradeFixtures.item(LAWD, "202609", "99999-1").with("rgstDate", "26.10.01"),
                TradeFixtures.item(LAWD, "202609", "99999-1").canceled("26.09.20"),
                TradeFixtures.item(LAWD, "202609", "99999-1").with("dealAmount", "98,000"))));
        // 202607은 세 번 모두 HTTP 503(호출 3회)
        fixture.server().enqueue(LAWD, "202607", 1, Reply.status(503));

        run.run(List.of(LAWD));

        assertThat(fixture.server().requestCount(LAWD, "202607", 1)).as("전제: 세 번 시도").isEqualTo(3);
        assertThat(historyTypes()).as("전제: 종류별 한 행").containsExactlyInAnyOrder("신규", "해제", "등기", "사라짐");
        assertThat(lines(output, SUMMARY)).singleElement().asString().contains(
                "수집 실행 요약: 종류=매일 수집, 대상 범위=6, 성공=5, 실패=1, 호출=8, "
                        + "이력={신규=1, 해제=1, 등기=1, 사라짐=1}, 멈춘 이유=없음");
        assertThat(lines(output, "수집 실패 범위: ")).singleElement().asString()
                .contains("수집 실패 범위: 지역=99999, 계약년월=202607, 이유=HTTP_ERROR: 503");
    }

    @Test
    @DisplayName("FR-021, research R3: 빈 DB는 매일 수집 요약(대상 0)과 초기 적재 요약을 남긴다")
    void initialLoadSummary(CapturedOutput output) {
        run.run(List.of(LAWD));

        assertThat(lines(output, SUMMARY)).hasSize(2);
        assertThat(lines(output, "종류=매일 수집")).singleElement().asString().contains(
                "수집 실행 요약: 종류=매일 수집, 대상 범위=0, 성공=0, 실패=0, 호출=0, " + NO_HISTORY + ", 멈춘 이유=없음");
        assertThat(lines(output, "종류=초기 적재")).singleElement().asString().contains(
                "수집 실행 요약: 종류=초기 적재, 대상 범위=60, 성공=60, 실패=0, 호출=60, " + NO_HISTORY + ", 멈춘 이유=없음");
        assertThat(lines(output, "종류=범위 확장")).isEmpty();
        assertThat(lines(output, "수집 실패 범위: ")).isEmpty();
    }

    @Test
    @DisplayName("research R3: fetch_range에 다른 지역(설정에서 뺀 지역 포함)의 행이 있으면 새 지역은 범위 확장")
    void newRegionBesideOthersIsExpansion(CapturedOutput output) {
        WINDOW.forEach(m -> insertRange(LAWD, m, "성공", YESTERDAY, null));

        run.run(List.of(OTHER));

        assertThat(fixture.server().requests()).hasSize(60).allSatisfy(r -> assertThat(r.lawdCd()).isEqualTo(OTHER));
        assertThat(lines(output, "종류=범위 확장")).singleElement().asString().contains(
                "수집 실행 요약: 종류=범위 확장, 대상 범위=60, 성공=60, 실패=0, 호출=60, " + NO_HISTORY + ", 멈춘 이유=없음");
        assertThat(lines(output, "종류=초기 적재")).isEmpty();
    }

    @Test
    @DisplayName("research R3: 빈 DB에 두 지역이면 먼저 적재한 지역은 초기 적재, 다음 지역은 범위 확장")
    void twoNewRegionsInitialThenExpansion(CapturedOutput output) {
        run.run(List.of(LAWD, OTHER));

        assertThat(fixture.server().requestCount()).isEqualTo(120);
        assertThat(lines(output, "종류=초기 적재")).hasSize(1);
        assertThat(lines(output, "종류=범위 확장")).hasSize(1);
        assertThat(lines(output, SUMMARY)).hasSize(3);
    }

    @Test
    @DisplayName("FR-021: 멈춘 실행의 요약은 멈춘 이유를, 실패 범위 로그는 멈춘 범위와 시도하지 않은 범위를 적는다")
    void stoppedRunSummaryHasReason(CapturedOutput output) {
        WINDOW.forEach(m -> insertRange(LAWD, m, "성공", YESTERDAY, null));
        fixture.server().enqueue(LAWD, "202607", 1,
                Reply.body(TradeFixtures.resultError("22", "LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR")));

        run.run(List.of(LAWD));

        assertThat(lines(output, SUMMARY)).singleElement().asString().contains(
                "수집 실행 요약: 종류=매일 수집, 대상 범위=6, 성공=2, 실패=4, 호출=3, " + NO_HISTORY
                        + ", 멈춘 이유=DAILY_LIMIT");
        List<String> failures = lines(output, "수집 실패 범위: ");
        assertThat(failures).hasSize(4);
        assertThat(failures).anySatisfy(l -> assertThat(l)
                .contains("수집 실패 범위: 지역=99999, 계약년월=202607, 이유=DAILY_LIMIT"));
        for (String m : List.of("202608", "202609", "202610")) {
            assertThat(failures).anySatisfy(l -> assertThat(l)
                    .contains("수집 실패 범위: 지역=99999, 계약년월=" + m + ", 이유=RUN_STOPPED: DAILY_LIMIT"));
        }
    }

    @Test
    @DisplayName("011/US1-1 011/US1-2 011/FR-001 011/FR-002: 수집이 첫 요청을 보내는 동안 시작한 수집은 건너뛴다는 INFO 한 줄만 남기고, 호출과 이력과 범위는 하나만 실행했을 때와 같다")
    void overlappingCollectionIsSkipped(CapturedOutput output) {
        windowWithChanges();
        CompletableFuture<Void> overlapping = startAnotherRunAtTheFirstRequest();
        int logStart = output.getAll().length();

        run.run(List.of(LAWD));

        assertThat(overlapping).as("겹친 실행이 예외 없이 끝남").isCompleted();
        assertThat(fixture.server().requestCount()).isEqualTo(6);
        assertThat(lines(output, SUMMARY)).hasSize(1);
        assertThat(lines(output, OVERLAP_LINE)).singleElement().asString().contains("INFO").endsWith(OVERLAP_LINE);
        assertThat(LogCapture.logSince(logStart, output).lines().filter(l -> !l.contains("log-capture-marker")))
                .noneMatch(l -> l.contains("WARN") || l.contains("ERROR"));
        assertThat(historyTypes()).containsExactlyInAnyOrder("신규", "등기", "사라짐");
        assertThat(rows("select trade_id from trade_history")).as("거래마다 이력 한 행").doesNotHaveDuplicates();
        assertThat(rows("select deal_ymd, status from fetch_range order by deal_ymd"))
                .isEqualTo(WINDOW.stream().map(m -> Map.<String, Object>of("deal_ymd", m, "status", "성공")).toList());
    }

    @Test
    @DisplayName("011/FR-001 011/FR-002: 초기 적재를 하는 동안 시작한 수집도 건너뛴다는 로그 한 줄만 남기고, 초기 적재는 60개월을 한 번씩만 호출한다")
    void collectionDuringInitialLoadIsSkipped(CapturedOutput output) {
        CompletableFuture<Void> overlapping = startAnotherRunAtTheFirstRequest();

        run.run(List.of(LAWD));

        assertThat(overlapping).as("겹친 실행이 예외 없이 끝남").isCompleted();
        assertThat(fixture.server().requestCount()).isEqualTo(60);
        assertThat(lines(output, "종류=초기 적재")).hasSize(1);
        assertThat(lines(output, OVERLAP_LINE)).hasSize(1);
    }

    @Test
    @DisplayName("011/FR-002: 다른 연결이 수집의 잠금을 획득한 동안의 실행은 호출도 원본 저장도 하지 않고 범위와 이력을 바꾸지 않으며 건너뛴다는 로그 한 줄을 남긴다")
    void heldLockLeavesEverythingUnchanged(CapturedOutput output) {
        windowWithChanges();
        String ranges = "select * from fetch_range order by lawd_cd, deal_ymd";
        String history = "select * from trade_history order by id";
        List<Map<String, Object>> rangesBefore = rows(ranges);
        List<Map<String, Object>> historyBefore = rows(history);

        try (AdvisoryLocks.Held _ = advisoryLocks.acquire(LOCK_KEY)) {
            run.run(List.of(LAWD));
        }

        assertThat(fixture.server().requestCount()).isZero();
        assertThat(fixture.rawStore().saved()).isEmpty();
        assertThat(rows(ranges)).isEqualTo(rangesBefore);
        assertThat(rows(history)).isEqualTo(historyBefore);
        assertThat(lines(output, OVERLAP_LINE)).hasSize(1);
    }

    @Test
    @DisplayName("011/FR-002: 수집의 잠금을 획득하지 못한 실행은 fetch_range가 잠겨 있어도 기다리지 않고 끝난다")
    void skippedRunDoesNotReadRanges() throws Exception {
        // 닫는 순서는 테이블 잠금, 실행 스레드, 권고 잠금이다. 테이블 잠금이 남으면 실행도 뒷정리도 끝나지 않는다
        try (AdvisoryLocks.Held _ = advisoryLocks.acquire(LOCK_KEY);
                ExecutorService executor = Executors.newSingleThreadExecutor();
                Connection blocker = dataSource.getConnection();
                Statement statement = blocker.createStatement()) {
            blocker.setAutoCommit(false);
            try {
                statement.execute("lock table fetch_range in access exclusive mode");

                assertThat(executor.submit(() -> run.run(List.of(LAWD)))).succeedsWithin(Duration.ofSeconds(5));
            } finally {
                blocker.rollback();
            }
        }
    }

    @Test
    @DisplayName("011/US1-3 011/FR-003: 수집의 잠금을 획득한 연결이 끊기면 잠금을 해제하지 않았어도 다음 실행이 수집한다")
    void lostConnectionReleasesTheLock(CapturedOutput output) {
        WINDOW.forEach(m -> insertRange(LAWD, m, "성공", YESTERDAY, null));

        try (AdvisoryLocks.Held _ = advisoryLocks.acquire(LOCK_KEY)) {
            advisoryLocks.terminate();

            run.run(List.of(LAWD));
        }

        expectCollected(output);
    }

    @Test
    @DisplayName("011/US1-5 011/FR-003: 스냅숏을 읽지 못해 예외로 끝난 실행 뒤에 권고 잠금이 남지 않고 다음 실행이 수집한다")
    void failedRunReleasesTheLock(CapturedOutput output) {
        WINDOW.forEach(m -> insertRange(LAWD, m, "성공", YESTERDAY, null));
        fixture.jdbc().sql("alter table fetch_range rename to fetch_range_renamed").update();
        try {
            assertThatThrownBy(() -> run.run(List.of(LAWD))).isInstanceOf(DataAccessException.class);
        } finally {
            fixture.jdbc().sql("alter table fetch_range_renamed rename to fetch_range").update();
        }
        assertThat(fixture.jdbc().sql("select to_regclass('fetch_range') is not null").query(Boolean.class).single())
                .as("되돌린 이름").isTrue();
        assertThat(advisoryLocks.count()).as("예외로 끝난 뒤의 권고 잠금").isZero();

        run.run(List.of(LAWD));

        expectCollected(output);
    }

    @Test
    @DisplayName("011/US1-4 011/FR-004: 다른 연결이 수집의 잠금을 획득한 동안에도 지역이 빈 실행은 지역이 없다는 로그 한 줄만 남긴다")
    void emptyRegionListDoesNotTryTheLock(CapturedOutput output) {
        try (AdvisoryLocks.Held _ = advisoryLocks.acquire(LOCK_KEY)) {
            run.run(List.of());
        }

        assertThat(lines(output, SKIP_LINE)).hasSize(1);
        assertThat(lines(output, "다른 수집이 실행 중이라")).isEmpty();
        assertThat(fixture.server().requestCount()).isZero();
    }

    @Test
    @DisplayName("011/US2-1 011/US2-2 011/FR-005: 예약 작업 셋이 동시에 실행된다")
    void threeScheduledTasksRunTogether() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(3);
        CountDownLatch met = new CountDownLatch(3);
        Runnable task = () -> {
            try {
                barrier.await(5, TimeUnit.SECONDS);
                met.countDown();
            } catch (Exception e) {
                // 만나지 못한 작업은 세지 않는다
            }
        };
        List<ScheduledFuture<?>> scheduled = Stream.<ScheduledFuture<?>>generate(() -> scheduler.schedule(task, Instant.now()))
                .limit(3).toList();
        try {
            assertThat(met.await(5, TimeUnit.SECONDS)).as("예약 작업 셋이 만남").isTrue();
        } finally {
            // 기다리는 작업이 남으면 같은 컨텍스트를 쓰는 다음 테스트의 스레드를 차지한다
            scheduled.forEach(future -> future.cancel(true));
            barrier.reset();
        }
    }

    /** 지역 설정이 없는 컨텍스트(collector를 쓰지 않는 001, 002 테스트와 같은 컨텍스트, 가짜 서버 빈 없음). */
    @Nested
    @NestedTestConfiguration(EnclosingConfiguration.OVERRIDE)
    @LoginIntegrationTest
    class WithoutRegions {

        @Autowired
        CollectionRun noRegionRun;
        @Autowired
        Environment environment;

        @Test
        @DisplayName("지역을 설정하지 않으면 예약 실행은 예외 없이 건너뛴다는 로그 한 줄만 남긴다")
        void scheduledRunLogsSkipOnce(CapturedOutput output) {
            assertThat(environment.getProperty("estate.collector.regions")).as("전제: 지역 설정 없음").isNullOrEmpty();

            assertThatCode(noRegionRun::scheduledRun).doesNotThrowAnyException();

            assertThat(lines(output, SKIP_LINE)).hasSize(1);
            assertThat(lines(output, SUMMARY)).isEmpty();
        }
    }

    // ---- 도우미 ----

    private static List<String> lines(CapturedOutput output, String fragment) {
        return output.getOut().lines().filter(l -> l.contains(fragment)).toList();
    }

    /** 가짜 서버가 첫 요청을 받았을 때 수집을 한 번 더 시작한다. 가짜 서버가 콜백의 예외를 무시하므로 끝난 결과를 돌려주어 밖에서 확인하게 한다. */
    private CompletableFuture<Void> startAnotherRunAtTheFirstRequest() {
        CompletableFuture<Void> overlapping = new CompletableFuture<>();
        AtomicBoolean started = new AtomicBoolean();
        fixture.server().onRequest(request -> {
            if (started.compareAndSet(false, true)) {
                try {
                    run.run(List.of(LAWD));
                    overlapping.complete(null);
                } catch (Throwable e) {
                    overlapping.completeExceptionally(e);
                }
            }
        });
        return overlapping;
    }

    /** 재수집 기간 여섯 범위를 한 번씩 수집했고 건너뛴 로그가 없다. */
    private void expectCollected(CapturedOutput output) {
        assertThat(fixture.server().requestCount()).isEqualTo(6);
        assertThat(lines(output, SUMMARY)).hasSize(1);
        assertThat(lines(output, OVERLAP_LINE)).isEmpty();
    }

    /** 어제 성공한 재수집 기간 여섯 범위. 202609의 오늘 응답은 등기 하나(98500), 신규 하나(98000), 사라짐 하나(99000)를 만든다. */
    private void windowWithChanges() {
        WINDOW.forEach(m -> insertRange(LAWD, m, "성공", YESTERDAY, null));
        insertTrade("202609", 98500, 1, YESTERDAY);
        insertTrade("202609", 99000, 1, YESTERDAY);
        fixture.server().enqueue(LAWD, "202609", 1, Reply.body(TradeFixtures.response(
                TradeFixtures.item(LAWD, "202609", "99999-1").with("rgstDate", "26.10.01"),
                TradeFixtures.item(LAWD, "202609", "99999-1").with("dealAmount", "98,000"))));
    }

    private List<Map<String, Object>> rows(String sql) {
        return fixture.jdbc().sql(sql).query().listOfRows();
    }

    private void insertRange(String lawd, String ymd, String status, Instant fetchedAt, String reason) {
        fixture.jdbc().sql("""
                insert into fetch_range (lawd_cd, deal_ymd, status, fetched_at, failure_reason)
                values (:l, :y, :s, cast(:f as timestamptz), :r)""")
                .param("l", lawd).param("y", ymd).param("s", status)
                .param("f", fetchedAt == null ? null : fetchedAt.atOffset(ZoneOffset.UTC)).param("r", reason)
                .update();
    }

    /** 단지 99999-1, 그 달 15일, 7층, 84.97(TradeFixtures.item과 같은 키), 등기일과 동은 빈 거래 행. */
    private void insertTrade(String ymd, long amount, int count, Instant firstSeenAt) {
        fixture.jdbc().sql("""
                insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)
                values (nextval('complex_id_seq'), '99999-1', '가상단지', :l, '가상동', '123')
                on conflict (apt_seq) do nothing""")
                .param("l", LAWD).update();
        fixture.jdbc().sql("""
                insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled,
                    same_key_count, first_seen_at)
                select nextval('trade_id_seq'), id, :d, 7, 84.97, :amt, false, :c, cast(:f as timestamptz)
                from complex where apt_seq = '99999-1'""")
                .param("d", LocalDate.of(Integer.parseInt(ymd.substring(0, 4)), Integer.parseInt(ymd.substring(4)), 15))
                .param("amt", amount).param("c", count).param("f", firstSeenAt.atOffset(ZoneOffset.UTC)).update();
    }

    private List<String> historyTypes() {
        return fixture.jdbc().sql("select change_type from trade_history").query(String.class).list();
    }
}
