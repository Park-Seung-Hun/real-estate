package estate.listing.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.HouseholdLock;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * T028 B5(관심 단지 몫): 관심 단지 추가와 빼기의 가구 행 공유 잠금(research R6, US2-11).
 * 다른 연결이 가구 행을 {@code for update}로 먼저 잡고, 요청이 그 잠금을 기다리는 것을 확인한 뒤 풀어 순서를 실제로 만든다.
 * 가구 삭제 순서는 잠금 연결이 가구와 그 자식 행을 지우고 커밋해 만든다(가구 삭제가 잠금을 먼저 획득한 경우).
 * 공유 잠금을 지운 추가도 외래 키 확인이 가구 행에 for key share를 걸어 같은 자리에서 기다리지만, 가구가 지워진 뒤 삽입이 외래 키 위반으로 끝나
 * 403이 아니게 되어 갈린다. 공유 잠금을 지운 빼기는 가구 행을 건드리지 않아 기다리지 않으므로 awaitWaiting에서 실패한다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class LockOrderSecurityTest {

    static final String ORIGIN = "https://localhost";
    static final String INTEREST = "/api/v1/household/interest-complexes/";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    DataSource dataSource;
    @Autowired
    MutableClock clock;

    Households households;
    Complexes complexes;
    ExecutorService executor;
    final List<Future<?>> sent = new ArrayList<>();

    @BeforeEach
    void setUp() {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() throws Exception {
        // 단언이 실패한 경로에서도 서버 쪽 트랜잭션이 끝난 뒤 다음 테스트로 넘어가게 한다
        for (Future<?> f : sent) {
            try {
                f.get(15, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // 요청 자체의 실패는 각 테스트의 단언이 본다
            }
        }
        sent.clear();
        executor.shutdownNow();
        assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).as("요청 스레드가 끝나야 한다").isTrue();
    }

    @Test
    @DisplayName("T028 B5 R6 US2-11: 가구 행 잠금 뒤에 같은 가구 두 구성원의 같은 단지 추가가 줄 서면 둘 다 204이고 관심 단지 행은 하나다")
    void queuedAddsKeepOneRow() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");

        Future<MvcResult> first;
        Future<MvcResult> second;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            first = submit(() -> mvc.perform(write(put(INTEREST + complex), w.ownerA())).andReturn());
            second = submit(() -> mvc.perform(write(put(INTEREST + complex), w.memberA())).andReturn());
            lock.awaitWaiting(2);
            assertThat(first.isDone()).as("가구 행 잠금이 있는 동안 추가가 끝나면 안 된다").isFalse();
            assertThat(second.isDone()).isFalse();

            lock.rollback();
        }

        assertThat(first.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(204);
        assertThat(second.get(10, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(204);
        assertThat(rowsOf(w.householdA())).containsExactly(complex);
    }

    @Test
    @DisplayName("T028 B5 R6 US2-11: 차례로 보낸 같은 단지 추가 두 번에서 둘째 전에 시계를 옮겨도 added_at은 첫째의 시각이고 행은 하나다")
    void secondAddKeepsFirstAddedAt() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");
        // 로그인 뒤에 시계를 앞으로만 옮긴다. 데이터베이스의 now()가 아니라 서버의 Clock으로 기록하는지도 갈리게 지금과 떨어진 시각을 쓴다
        Instant firstAt = clock.instant().truncatedTo(ChronoUnit.SECONDS).plus(Duration.ofMinutes(3));
        clock.freezeAt(firstAt);

        assertThat(mvc.perform(write(put(INTEREST + complex), w.ownerA())).andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(addedAt(w.householdA(), complex)).as("첫 추가의 시각은 서버 Clock").isEqualTo(firstAt);

        clock.freezeAt(firstAt.plus(Duration.ofHours(1)));
        assertThat(mvc.perform(write(put(INTEREST + complex), w.memberA())).andReturn().getResponse().getStatus()).isEqualTo(204);

        assertThat(rowsOf(w.householdA())).containsExactly(complex);
        assertThat(addedAt(w.householdA(), complex)).as("이미 관심 단지이면 시각을 바꾸지 않는다").isEqualTo(firstAt);
    }

    @Test
    @DisplayName("T028 B5 R6 US2-11: 가구 삭제가 가구 행 잠금을 획득한 동안 온 관심 단지 추가는 가구 삭제가 커밋되면 403 NO_HOUSEHOLD이고 관심 단지 행이 남지 않는다")
    void addAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");
        long other = complexes.complex("예시마을 2단지");
        interest(w.householdA(), other);

        Future<MvcResult> pending;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            pending = submit(() -> mvc.perform(write(put(INTEREST + complex), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            assertThat(pending.isDone()).as("가구 행 잠금이 있는 동안 추가가 끝나면 안 된다").isFalse();

            deleteHousehold(lock, w.householdA());
            lock.commit();
        }

        expectNoHousehold(pending.get(10, TimeUnit.SECONDS));
        assertThat(rowsOf(w.householdA())).as("가구 A의 관심 단지 행이 없다").isEmpty();
        assertThat(jdbc.sql("select count(*) from household where id = :h").param("h", w.householdA()).query(Long.class).single())
                .isZero();
    }

    @Test
    @DisplayName("T028 B5 R6: 가구 삭제가 가구 행 잠금을 획득한 동안 온 관심 단지 빼기도 잠금을 기다리고, 가구 삭제가 커밋되면 403 NO_HOUSEHOLD다")
    void removeAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");
        interest(w.householdA(), complex);
        assertThat(rowsOf(w.householdA())).as("뺄 관심 단지가 있어야 한다").containsExactly(complex);

        Future<MvcResult> pending;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            pending = submit(() -> mvc.perform(write(delete(INTEREST + complex), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            assertThat(pending.isDone()).as("가구 행 잠금이 있는 동안 빼기가 끝나면 안 된다").isFalse();

            deleteHousehold(lock, w.householdA());
            lock.commit();
        }

        expectNoHousehold(pending.get(10, TimeUnit.SECONDS));
        assertThat(rowsOf(w.householdA())).isEmpty();
    }

    /** 잠금을 잡은 트랜잭션에서 가구의 자식 행부터 가구 행까지 지운다(research R7의 가구 삭제 순서). */
    private static void deleteHousehold(HouseholdLock lock, long householdId) throws Exception {
        lock.execute("delete from asking_price where listing_id in (select id from listing where household_id = " + householdId + ")");
        lock.execute("delete from listing where household_id = " + householdId);
        lock.execute("delete from interest_complex where household_id = " + householdId);
        lock.execute("delete from invitation where household_id = " + householdId);
        lock.execute("delete from household_member where household_id = " + householdId);
        lock.execute("delete from household where id = " + householdId);
    }

    private static void expectNoHousehold(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .as("Content-Type이 application/problem+json").isTrue();
        assertThat(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)))
                .isEqualTo(JSON.readTree(ResponseOrderSecurityTest.NO_HOUSEHOLD));
    }

    private <T> Future<T> submit(Callable<T> task) {
        Future<T> f = executor.submit(task);
        sent.add(f);
        return f;
    }

    private List<Long> rowsOf(long householdId) {
        return jdbc.sql("select complex_id from interest_complex where household_id = :h order by complex_id")
                .param("h", householdId).query(Long.class).list();
    }

    private Instant addedAt(long householdId, long complexId) {
        return jdbc.sql("select added_at from interest_complex where household_id = :h and complex_id = :c")
                .param("h", householdId).param("c", complexId).query(Timestamp.class).single().toInstant();
    }

    private void interest(long householdId, long complexId) {
        jdbc.sql("insert into interest_complex (household_id, complex_id, added_at) values (:h, :c, now())")
                .param("h", householdId).param("c", complexId).update();
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder builder, Person person) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        }).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie());
    }
}
