package estate.listing.security;

import static estate.support.Households.write;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.common.crypto.ColumnCipher;
import estate.support.Complexes;
import estate.support.FakePhotoStore;
import estate.support.HouseholdLock;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.Jpegs;
import estate.support.ListingWrite;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.RealServerClient;
import estate.support.SessionRows;
import estate.support.VisitLogs;
import estate.support.VisitLogs.Item;
import estate.support.VisitPhotos;
import estate.support.VisitPhotos.Photo;

/**
 * T028 B5(관심 단지 몫): 관심 단지 추가와 빼기의 가구 행 공유 잠금(research R6, US2-11).
 * 다른 연결이 가구 행을 {@code for update}로 먼저 잡고, 요청이 그 잠금을 기다리는 것을 확인한 뒤 풀어 순서를 실제로 만든다.
 * 가구 삭제 순서는 잠금 연결이 가구와 그 자식 행을 지우고 커밋해 만든다(가구 삭제가 잠금을 먼저 획득한 경우).
 * 공유 잠금을 지운 추가도 외래 키 확인이 가구 행에 for key share를 걸어 같은 자리에서 기다리지만, 가구가 지워진 뒤 삽입이 외래 키 위반으로 끝나
 * 403이 아니게 되어 갈린다. 공유 잠금을 지운 빼기는 가구 행을 건드리지 않아 기다리지 않으므로 awaitWaiting에서 실패한다.
 * T038 B5(등록 몫): 가구 삭제와 매물 등록, 관심 단지 빼기와 매물 등록, 가구 삭제의 매물 행 잠금(research R6, R7, FR-022).
 * 가구 삭제는 잠금 연결이 흉내 내지 않고 실제 API(재인증 대상이라 로그인 직후, 시계를 옮기지 않음)로 보낸다.
 * 403 NO_HOUSEHOLD 본문은 MockMvc와 실제 서버(RANDOM_PORT) 둘 다로 본다.
 * T048 B5(수정 몫): 매물 수정과 수정, 상태 변경, 매물 삭제, 가구 삭제가 매물 행 잠금에서 줄 서는 순서(research R5, R6, R7).
 * 매물 행을 다른 연결이 먼저 잡고, 먼저 보낼 요청이 기다리는 것을 확인한 뒤 다음 요청을 보내 줄 선 순서를 정한다.
 * 006 B5(호가 추가 몫): 호가 추가와 매물 삭제, 가구 삭제, 다른 호가 추가가 매물 행 잠금에서 줄 서는 순서(006 research R2).
 * 007 B5(기록 작성 몫): 구성원 제거, 나가기, 가구 삭제와 기록 작성이 가구 행에서, 같은 방문일의 작성 둘이 매물 행에서 줄 서는 순서(007 research R6).
 * 007 B5(수정과 삭제 몫): 구성원 제거, 가구 삭제와 기록 수정, 삭제가 가구 행에서, 같은 기록의 삭제와 수정, 같은 날로 바꾸는 수정 둘이 매물 행에서 줄 서는 순서.
 * 007 B5(체크리스트 몫): 같은 버전의 체크리스트 저장 둘, 체크리스트 저장과 기록 작성, 구성원 제거, 나가기, 가구 삭제와 체크리스트 저장이
 * 가구 행에서 줄 서는 순서(007 research R7).
 * 007 B5(매물 삭제, 제거, 나가기 몫): 기록 작성과 매물 삭제가 매물 행에서, 기록 작성과 제거, 나가기, 매물 삭제와 제거, 나가기, 가구 삭제가
 * 가구 행에서 줄 서는 순서(007 research R6).
 * 008 B5(제거, 나가기, 장수 몫): 구성원 제거, 나가기와 사진 업로드가 가구 행에서, 열 장째 업로드 둘이 매물 행에서 줄 서는 순서와, 파일을 저장하는 동안
 * 두 행이 잠겨 있지 않음(008 research R5). 업로드는 잠그기 전에 파일을 저장하므로 거절되어도 파일은 남는다.
 * 008 B5(사진 삭제 몫): 구성원 제거, 나가기, 가구 삭제와 사진 삭제가 가구 행에서, 같은 사진의 삭제 둘, 기록 삭제, 매물 삭제와 사진 삭제가
 * 매물 행에서 줄 서는 순서(008 research R5).
 * 008 B5(삭제와 겹치는 업로드 몫): 기록 삭제, 매물 삭제와 사진 업로드가 매물 행에서, 가구 삭제와 사진 업로드가 가구 행에서 줄 서는 두 순서(008 research R5).
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class LockOrderSecurityTest {

    static final String INTEREST = "/api/v1/household/interest-complexes/";
    static final String LISTINGS = "/api/v1/household/listings";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;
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
    @Autowired
    FakePhotoStore store;
    @Autowired
    ColumnCipher cipher;

    Households households;
    Complexes complexes;
    ExecutorService executor;
    final List<Future<?>> sent = new ArrayList<>();

    @BeforeEach
    void setUp() {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        executor = Executors.newFixedThreadPool(4);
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
        assertThat(complexes.addedAt(w.householdA(), complex)).as("첫 추가의 시각은 서버 Clock").containsExactly(firstAt);

        clock.freezeAt(firstAt.plus(Duration.ofHours(1)));
        assertThat(mvc.perform(write(put(INTEREST + complex), w.memberA())).andReturn().getResponse().getStatus()).isEqualTo(204);

        assertThat(rowsOf(w.householdA())).containsExactly(complex);
        assertThat(complexes.addedAt(w.householdA(), complex)).as("이미 관심 단지이면 시각을 바꾸지 않는다").containsExactly(firstAt);
    }

    @Test
    @DisplayName("T028 B5 R6 US2-11: 가구 삭제가 가구 행 잠금을 획득한 동안 온 관심 단지 추가는 가구 삭제가 커밋되면 403 NO_HOUSEHOLD이고 관심 단지 행이 남지 않는다")
    void addAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");
        long other = complexes.complex("예시마을 2단지");
        complexes.interest(w.householdA(), other);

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
        complexes.interest(w.householdA(), complex);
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

    @Test
    @DisplayName("T038 B5 R6 R7: 가구 삭제 API가 가구 행 잠금을 획득한 동안 온 매물 등록(MockMvc, 실제 서버)과 관심 단지 추가는 삭제가 커밋되면 403 NO_HOUSEHOLD이고 그 가구의 매물, 호가, 관심 단지 행이 남지 않는다(등록의 가구 행 for key share를 지우면 등록이 외래 키 위반으로 403이 아니게 되어 실패)")
    void registerDuringHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");
        long other = complexes.complex("예시마을 2단지");
        long third = complexes.complex("예시마을 3단지");
        expectStatus(mvc.perform(write(put(INTEREST + complex), w.ownerA())).andReturn(), 204);
        long existing = listingIdOf(mvc.perform(register(w.ownerA(), complex, "가짜동L101")).andReturn());
        assertThat(listingRows(w.householdA())).as("가구 A에 기존 매물이 있어야 삭제가 매물 행 잠금에서 기다린다").containsExactly(existing);
        assertThat(priceCount(existing)).isEqualTo(1);

        Future<MvcResult> deletion;
        Future<MvcResult> registration;
        Future<HttpResponse<String>> realRegistration;
        Future<MvcResult> addition;
        // 가구 삭제는 가구 행을 for update로 잡은 뒤 이 매물 행에서 기다린다. 그동안 가구 행 잠금은 삭제가 쥐고 있다
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, existing)) {
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            registration = submit(() -> mvc.perform(register(w.memberA(), other, "가짜동L202")).andReturn());
            lock.awaitWaiting(2);
            realRegistration = submit(registerOnRealServer(w.ownerA(), other, "가짜동L303"));
            lock.awaitWaiting(3);
            addition = submit(() -> mvc.perform(write(put(INTEREST + third), w.memberA())).andReturn());
            lock.awaitWaiting(4);
            assertThat(deletion.isDone()).as("매물 행 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();
            assertThat(registration.isDone()).as("가구 삭제가 가구 행을 쥔 동안 등록이 끝나면 안 된다").isFalse();
            assertThat(realRegistration.isDone()).isFalse();
            assertThat(addition.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(registration.get(10, TimeUnit.SECONDS));
        expectNoHousehold(realRegistration.get(10, TimeUnit.SECONDS));
        expectNoHousehold(addition.get(10, TimeUnit.SECONDS));
        assertThat(jdbc.sql("select count(*) from listing").query(Long.class).single()).as("기존 매물도 새 매물도 남지 않는다").isZero();
        assertThat(jdbc.sql("select count(*) from asking_price").query(Long.class).single()).as("호가가 남지 않는다").isZero();
        assertThat(rowsOf(w.householdA())).as("관심 단지 행이 남지 않는다").isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T038 B5 R6 R7: 매물 등록이 가구 행 공유 잠금을 획득한 뒤 관심 단지 삽입에서 기다리는 동안 온 가구 삭제는 가구 행에서 기다리고, 등록 201 뒤 삭제 204로 그 매물까지 지운다(등록의 가구 행 for key share를 지우면 삭제가 기다리지 않아 awaitWaiting(2)에서 실패)")
    void deletionAfterRegistrationRemovesNewListing() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");

        Future<MvcResult> registration;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = openTransaction(w)) {
            // 외래 키 확인을 끈 삽입이라 이 연결은 가구 행을 잠그지 않는다. 그래서 가구 삭제를 막는 것은 등록의 공유 잠금뿐이다
            lock.execute("set local session_replication_role = replica");
            lock.execute("insert into interest_complex (household_id, complex_id, added_at) values ("
                    + w.householdA() + ", " + complex + ", now())");
            registration = submit(() -> mvc.perform(register(w.memberA(), complex, "가짜동R101")).andReturn());
            lock.awaitWaiting(1);
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(2);
            assertThat(registration.isDone()).as("같은 관심 단지 행의 삽입이 커밋 전이면 등록이 끝나면 안 된다").isFalse();
            assertThat(deletion.isDone()).as("등록이 가구 행 공유 잠금을 쥔 동안 가구 삭제가 끝나면 안 된다").isFalse();

            lock.rollback();
        }

        long created = listingIdOf(registration.get(10, TimeUnit.SECONDS));
        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        assertThat(created).as("등록이 매물을 만들었다").isPositive();
        assertThat(jdbc.sql("select count(*) from listing where id = :id").param("id", created).query(Long.class).single())
                .as("먼저 커밋된 매물까지 지운다").isZero();
        assertThat(priceCount(created)).as("그 매물의 호가도 지운다").isZero();
        assertThat(rowsOf(w.householdA())).as("등록이 만든 관심 단지 행도 지운다").isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T038 B5 R6 US3-6: 관심 단지를 뺀 뒤 그 단지에 매물을 등록하면 201이고 관심 단지 행이 다시 생긴다(차례로 보낸 요청이라 잠금 호출을 지워도 통과하고, 등록의 관심 단지 삽입을 지우면 실패)")
    void registerAfterRemoveRecreatesInterest() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");
        expectStatus(mvc.perform(write(put(INTEREST + complex), w.ownerA())).andReturn(), 204);
        assertThat(rowsOf(w.householdA())).as("뺄 관심 단지가 있어야 한다").containsExactly(complex);
        expectStatus(mvc.perform(write(delete(INTEREST + complex), w.memberA())).andReturn(), 204);
        assertThat(rowsOf(w.householdA())).as("빼기가 행을 지웠다").isEmpty();

        long created = listingIdOf(mvc.perform(register(w.ownerA(), complex, "가짜동S101")).andReturn());

        assertThat(rowsOf(w.householdA())).as("등록이 관심 단지를 다시 만든다").containsExactly(complex);
        assertThat(listingRows(w.householdA())).containsExactly(created);
        assertThat(complexOf(created)).isEqualTo(complex);
        assertThat(priceCount(created)).isEqualTo(1);
    }

    @Test
    @DisplayName("T038 B5 R6: 매물을 등록한 뒤 그 단지를 관심 단지에서 빼면 204이고 매물과 호가 행은 뺀 단지의 매물로 남고 관심 단지 행은 없다(차례로 보낸 요청이라 잠금 호출을 지워도 통과하고, 빼기가 매물까지 지우면 실패)")
    void removeAfterRegisterKeepsListing() throws Exception {
        World w = households.world();
        long complex = complexes.complex("예시마을 1단지");
        expectStatus(mvc.perform(write(put(INTEREST + complex), w.ownerA())).andReturn(), 204);
        long created = listingIdOf(mvc.perform(register(w.memberA(), complex, "가짜동S202")).andReturn());
        assertThat(rowsOf(w.householdA())).containsExactly(complex);

        expectStatus(mvc.perform(write(delete(INTEREST + complex), w.ownerA())).andReturn(), 204);

        assertThat(rowsOf(w.householdA())).as("관심 단지 행은 없다").isEmpty();
        assertThat(listingRows(w.householdA())).as("매물 행은 남는다").containsExactly(created);
        assertThat(complexOf(created)).as("뺀 단지의 매물이다").isEqualTo(complex);
        assertThat(jdbc.sql("select status from listing where id = :id").param("id", created).query(String.class).single()).isEqualTo("검토 중");
        assertThat(jdbc.sql("select amount from asking_price where listing_id = :id").param("id", created).query(Long.class).list())
                .as("첫 호가도 남는다").containsExactly(92000L);
    }

    @Test
    @DisplayName("T038 B5 R7 FR-022: 다른 연결이 매물의 호가 행을 커밋하지 않고 넣어 매물 행에 for key share를 건 동안 온 가구 삭제는 기다렸다가, 그 호가가 커밋되면 그 호가까지 지우고 204다(가구 삭제의 매물 행 for update를 지우면 커밋된 호가를 못 보고 매물 삭제가 외래 키 위반이 되어 204가 아니게 실패)")
    void deletionWaitsForCommittedPriceAndRemovesIt() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> deletion;
        try (HouseholdLock lock = openTransaction(w)) {
            insertPrice(lock, listing);
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            assertThat(deletion.isDone()).as("매물 행의 공유 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();

            lock.commit();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        assertThat(priceCount(listing)).as("등록의 호가와 커밋된 호가 모두 지운다").isZero();
        assertThat(listingRows(w.householdA())).isEmpty();
        assertThat(rowsOf(w.householdA())).isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T038 B5 R7 FR-022: 다른 연결이 매물의 호가 행을 커밋하지 않고 넣은 동안 온 가구 삭제는 기다렸다가, 그 삽입이 롤백되면 그대로 204다(대조 장면이라 어느 잠금 호출을 지워도 통과한다)")
    void deletionWaitsForRolledBackPrice() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> deletion;
        try (HouseholdLock lock = openTransaction(w)) {
            insertPrice(lock, listing);
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            assertThat(deletion.isDone()).as("매물 행의 공유 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        assertThat(priceCount(listing)).isZero();
        assertThat(listingRows(w.householdA())).isEmpty();
        assertThat(rowsOf(w.householdA())).isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T048 B5 004/FR-019 R5 R6: 다른 연결이 매물 행을 잡은 동안 같은 버전의 수정 두 건이 줄 서면 먼저 줄 선 수정이 204, 뒤의 수정이 409 LISTING_MODIFIED이고 먼저 처리된 값과 버전 1이 남는다(수정의 매물 행 for update를 지우면 둘 다 버전 0을 읽어 204가 되어 실패)")
    void queuedSameVersionUpdatesKeepFirst() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> first;
        Future<MvcResult> second;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            first = submit(() -> mvc.perform(update(w.ownerA(), listing, "가짜동V101", 0)).andReturn());
            lock.awaitWaiting(1);
            second = submit(() -> mvc.perform(update(w.memberA(), listing, "가짜동V202", 0)).andReturn());
            lock.awaitWaiting(2);
            assertThat(first.isDone()).as("매물 행 잠금이 있는 동안 수정이 끝나면 안 된다").isFalse();
            assertThat(second.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(first.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(second.get(10, TimeUnit.SECONDS), 409, ResponseOrderSecurityTest.LISTING_MODIFIED);
        JsonNode read = read(w.ownerA(), listing);
        assertThat(read.path("dong").asString()).as("먼저 처리된 수정의 값이 남는다").isEqualTo("가짜동V101");
        assertThat(read.path("version").intValue()).as("수정 한 번만 버전을 올린다").isEqualTo(1);
    }

    @Test
    @DisplayName("T048 B5 004/FR-017 004/FR-019 R5 R6: 다른 연결이 매물 행을 잡은 동안 상태 변경 뒤에 같은 버전의 수정이 줄 서면 상태 변경이 204, 수정이 409 LISTING_MODIFIED이고 바뀐 상태와 원래 동이 남는다(수정의 매물 행 for update를 지우면 수정이 버전 0을 읽어 204가 되어 실패)")
    void updateAfterStatusChangeConflicts() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> statusChange;
        Future<MvcResult> edit;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            statusChange = submit(() -> mvc.perform(status(w.memberA(), listing, "보류")).andReturn());
            lock.awaitWaiting(1);
            edit = submit(() -> mvc.perform(update(w.ownerA(), listing, "가짜동V303", 0)).andReturn());
            lock.awaitWaiting(2);
            assertThat(statusChange.isDone()).as("매물 행 잠금이 있는 동안 상태 변경이 끝나면 안 된다").isFalse();
            assertThat(edit.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(statusChange.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(edit.get(10, TimeUnit.SECONDS), 409, ResponseOrderSecurityTest.LISTING_MODIFIED);
        JsonNode read = read(w.ownerA(), listing);
        assertThat(read.path("status").asString()).isEqualTo("보류");
        assertThat(read.path("dong").asString()).as("수정의 값은 저장되지 않는다").isEqualTo("가짜동P101");
        assertThat(read.path("version").intValue()).as("상태 변경이 버전을 올린다").isEqualTo(1);
    }

    @Test
    @DisplayName("T048 B5 004/FR-021 R6 R7: 다른 연결이 매물 행을 잡은 동안 매물 삭제 뒤에 수정이 줄 서면 삭제가 204, 수정이 404 NOT_FOUND이고 매물과 호가 행이 없다(수정의 매물 행 for update를 지우면 수정이 지워지기 전 행을 읽어 404가 아니게 되어 실패)")
    void updateAfterListingDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> deletion;
        Future<MvcResult> edit;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            deletion = submit(() -> mvc.perform(write(delete(LISTINGS + "/" + listing), w.memberA())).andReturn());
            lock.awaitWaiting(1);
            edit = submit(() -> mvc.perform(update(w.ownerA(), listing, "가짜동V404", 0)).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("매물 행 잠금이 있는 동안 삭제가 끝나면 안 된다").isFalse();
            assertThat(edit.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(edit.get(10, TimeUnit.SECONDS), 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(listingRows(w.householdA())).as("매물 행이 없다").isEmpty();
        assertThat(priceCount(listing)).as("호가 행이 없다").isZero();
    }

    @Test
    @DisplayName("T048 B5 004/FR-022 R6 R7: 가구 삭제 API가 매물 행 잠금을 기다리는 동안 온 수정은 그 뒤에 줄 서고, 가구 삭제 204 뒤 수정은 404 NOT_FOUND이며 매물, 호가, 가구 행이 없다(수정의 매물 행 for update를 지우면 수정이 지워지기 전 행을 읽어 404가 아니게 되어 실패)")
    void updateAfterHouseholdDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> deletion;
        Future<MvcResult> edit;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            edit = submit(() -> mvc.perform(update(w.memberA(), listing, "가짜동V505", 0)).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("매물 행 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();
            assertThat(edit.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(edit.get(10, TimeUnit.SECONDS), 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(listingRows(w.householdA())).isEmpty();
        assertThat(priceCount(listing)).isZero();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("006/FR-007 006/SC-005 006/US1-10: 다른 연결이 매물 행을 잡은 동안 매물 삭제 뒤에 호가 추가가 줄 서면 삭제가 204, 호가 추가가 404 NOT_FOUND이고 매물과 호가 행이 없다(호가 추가의 매물 행 for update를 지우면 삽입이 외래 키 위반으로 404가 아니게 되어 실패)")
    void addPriceAfterListingDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> deletion;
        Future<MvcResult> addition;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            deletion = submit(() -> mvc.perform(write(delete(LISTINGS + "/" + listing), w.memberA())).andReturn());
            lock.awaitWaiting(1);
            addition = submit(() -> mvc.perform(addPrice(w.ownerA(), listing, 95000)).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("매물 행 잠금이 있는 동안 삭제가 끝나면 안 된다").isFalse();
            assertThat(addition.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(addition.get(10, TimeUnit.SECONDS), 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(listingRows(w.householdA())).as("매물 행이 없다").isEmpty();
        assertThat(priceCount(listing)).as("호가 행이 없다").isZero();
    }

    @Test
    @DisplayName("006/FR-007 006/SC-005 006/US1-10: 가구 삭제 API가 매물 행 잠금을 기다리는 동안 온 호가 추가는 그 뒤에 줄 서고, 가구 삭제 204 뒤 호가 추가는 404 NOT_FOUND이며 매물, 호가, 가구 행이 없다(호가 추가의 매물 행 for update를 지우면 삽입이 외래 키 위반으로 404가 아니게 되어 실패)")
    void addPriceAfterHouseholdDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> deletion;
        Future<MvcResult> addition;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            addition = submit(() -> mvc.perform(addPrice(w.memberA(), listing, 95000)).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("매물 행 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();
            assertThat(addition.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(addition.get(10, TimeUnit.SECONDS), 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(listingRows(w.householdA())).isEmpty();
        assertThat(priceCount(listing)).isZero();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("006/FR-007 006/SC-005 006/US1-10: 다른 연결이 매물 행을 잡은 동안 호가 추가 뒤에 매물 삭제가 줄 서면 호가 추가가 201, 삭제가 204이고 등록한 호가와 추가한 호가가 모두 없다(매물 삭제의 매물 행 for update를 지우면 추가한 호가를 못 보고 외래 키 위반이 되어 204가 아니게 실패)")
    void listingDeletionAfterAddPriceRemovesBothPrices() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> addition;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            addition = submit(() -> mvc.perform(addPrice(w.ownerA(), listing, 95000)).andReturn());
            lock.awaitWaiting(1);
            deletion = submit(() -> mvc.perform(write(delete(LISTINGS + "/" + listing), w.memberA())).andReturn());
            lock.awaitWaiting(2);
            assertThat(addition.isDone()).as("매물 행 잠금이 있는 동안 호가 추가가 끝나면 안 된다").isFalse();
            assertThat(deletion.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(addition.get(10, TimeUnit.SECONDS), 201);
        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        assertThat(listingRows(w.householdA())).as("매물 행이 없다").isEmpty();
        assertThat(priceCount(listing)).as("등록한 호가와 추가한 호가가 모두 없다").isZero();
    }

    @Test
    @DisplayName("006/FR-007 006/SC-005 006/US1-10: 다른 연결이 매물 행을 잡은 동안 호가 추가 뒤에 가구 삭제가 줄 서면 호가 추가가 201, 가구 삭제가 204이고 등록한 호가와 추가한 호가, 매물, 가구 행이 모두 없다(가구 삭제의 매물 행 for update를 지우면 추가한 호가를 못 보고 외래 키 위반이 되어 204가 아니게 실패)")
    void householdDeletionAfterAddPriceRemovesBothPrices() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> addition;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            addition = submit(() -> mvc.perform(addPrice(w.memberA(), listing, 95000)).andReturn());
            lock.awaitWaiting(1);
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(2);
            assertThat(addition.isDone()).as("매물 행 잠금이 있는 동안 호가 추가가 끝나면 안 된다").isFalse();
            assertThat(deletion.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(addition.get(10, TimeUnit.SECONDS), 201);
        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        assertThat(listingRows(w.householdA())).isEmpty();
        assertThat(priceCount(listing)).as("등록한 호가와 추가한 호가가 모두 없다").isZero();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("006/FR-005 006/US1-5: 다른 연결이 매물 행을 잡은 동안 같은 날짜의 호가 추가 둘이 줄 서면 둘 다 201이고 두 행이 남으며, 나중에 줄 선 호가가 현재 호가이고 이력은 나중 것, 먼저 것, 등록한 것의 순서다(조회의 번호 내림차순을 지우면 실패. 매물 행 for update를 지워도 삽입의 외래 키 확인이 같은 자리에서 기다려 통과할 수 있다)")
    void queuedSameDayPricesKeepBothInOrder() throws Exception {
        // 등록한 호가와 추가한 두 호가의 날짜가 자정을 넘어 갈리지 않게 멈춘다
        clock.freezeToday();
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> first;
        Future<MvcResult> second;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            // 먼저 줄 선 금액을 더 크게 해 금액 순서로는 통과하지 못하게 한다
            first = submit(() -> mvc.perform(addPrice(w.ownerA(), listing, 95000)).andReturn());
            lock.awaitWaiting(1);
            second = submit(() -> mvc.perform(addPrice(w.memberA(), listing, 94000)).andReturn());
            lock.awaitWaiting(2);
            assertThat(first.isDone()).as("매물 행 잠금이 있는 동안 호가 추가가 끝나면 안 된다").isFalse();
            assertThat(second.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(first.get(10, TimeUnit.SECONDS), 201);
        expectStatus(second.get(10, TimeUnit.SECONDS), 201);
        assertThat(priceCount(listing)).as("등록한 호가와 추가한 두 호가").isEqualTo(3);
        JsonNode read = read(w.ownerA(), listing);
        assertThat(read.path("askingPrice").path("amount").longValue()).as("나중에 줄 선 호가가 현재 호가").isEqualTo(94000);
        assertThat(read.path("askingPrices")).extracting(p -> p.path("amount").longValue()).containsExactly(94000L, 95000L, 92000L);
    }

    @Test
    @DisplayName("007/FR-020 007/US4-10: 가구 행 잠금 뒤에 구성원 제거, 그 구성원의 기록 작성(올바른 본문, 방문일이 내일인 본문)이 줄 서면 제거가 204, 두 작성이 모두 403 NO_HOUSEHOLD이고 기록이 없다(작성의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우거나 본문을 먼저 해석하면 403이 아니게 되어 실패)")
    void createAfterMemberRemovalIsForbidden() throws Exception {
        World w = households.world();
        expectCreateForbiddenAfter(w, write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA()));
    }

    @Test
    @DisplayName("007/FR-020 007/US4-10: 가구 행 잠금 뒤에 나가기, 그 사람의 기록 작성(올바른 본문, 방문일이 내일인 본문)이 줄 서면 나가기가 204, 두 작성이 모두 403 NO_HOUSEHOLD이고 기록이 없다(작성의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우거나 본문을 먼저 해석하면 403이 아니게 되어 실패)")
    void createAfterLeavingIsForbidden() throws Exception {
        World w = households.world();
        expectCreateForbiddenAfter(w, write(delete("/api/v1/household/membership"), w.memberA()));
    }

    @Test
    @DisplayName("007/FR-020: 가구 행 잠금 뒤에 가구 삭제, 기록 작성이 줄 서면 삭제가 204, 작성이 403 NO_HOUSEHOLD이고 기록과 가구 행이 없다(작성의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서 실패)")
    void createAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> deletion;
        Future<MvcResult> creation;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            creation = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "가짜메모")).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("가구 행 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();
            assertThat(creation.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(creation.get(10, TimeUnit.SECONDS));
        assertThat(new VisitLogs(jdbc).rows(listing)).as("기록과 체크 결과가 없다").isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("007/FR-020: 가구 행 잠금 뒤에 기록 작성, 가구 삭제가 줄 서면 작성이 201, 삭제가 204이고 그 기록과 체크 결과, 매물, 가구 행이 없다(작성의 가구 행 공유 잠금을 지우면 작성이 기다리지 않아 awaitWaiting(1)에서 실패)")
    void householdDeletionAfterCreateRemovesLog() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> creation;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            creation = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "가짜메모")).andReturn());
            lock.awaitWaiting(1);
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(2);
            assertThat(creation.isDone()).as("가구 행 잠금이 있는 동안 작성이 끝나면 안 된다").isFalse();
            assertThat(deletion.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(creation.get(10, TimeUnit.SECONDS), 201);
        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        assertThat(new VisitLogs(jdbc).rows(listing)).as("기록과 체크 결과가 없다").isEmpty();
        assertThat(listingRows(w.householdA())).isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("007/FR-004 007/SC-002: 매물 행 잠금 뒤에 같은 사람의 같은 방문일 작성 둘이 줄 서면 먼저 줄 선 작성이 201, 뒤의 작성이 409 VISIT_LOG_EXISTS이고 먼저 저장한 기록 하나만 남는다(작성의 매물 행 for update를 지우면 둘 다 기록이 없다고 읽어 유니크 위반이 되어 409가 아니게 실패)")
    void queuedSameDayCreatesKeepFirst() throws Exception {
        clock.freezeToday();
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> first;
        Future<MvcResult> second;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            first = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "먼저 쓴 메모")).andReturn());
            lock.awaitWaiting(1);
            second = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "나중에 쓴 메모")).andReturn());
            lock.awaitWaiting(2);
            assertThat(first.isDone()).as("매물 행 잠금이 있는 동안 작성이 끝나면 안 된다").isFalse();
            assertThat(second.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(first.get(10, TimeUnit.SECONDS), 201);
        expectExactProblem(second.get(10, TimeUnit.SECONDS), 409, VisitLogSecurityTest.VISIT_LOG_EXISTS);
        assertThat(jdbc.sql("select memo from visit_log where listing_id = :l").param("l", listing).query(String.class).list())
                .as("먼저 저장한 기록 하나").containsExactly("먼저 쓴 메모");
    }

    @Test
    @DisplayName("007/FR-019 007/FR-020 007/US4-10: 가구 행 잠금 뒤에 구성원 제거, 그 구성원의 기록 수정, 같은 기록의 삭제가 줄 서면 제거가 204, 수정과 삭제가 403 NO_HOUSEHOLD이고, 방문일, 메모, 점수, 체크 결과, updated_at까지 제거된 사람의 기록이 작성자만 비고 그대로 남는다(수정이나 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)나 awaitWaiting(3)에서, 구성원 다시 확인을 지우면 403 NO_HOUSEHOLD가 아니게 되어 실패)")
    void changeAfterMemberRemovalIsForbidden() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);
        List<String> rows = new VisitLogs(jdbc).rows(listing);
        assertThat(rows).as("기록 하나와 체크 결과 열").hasSize(11);

        Future<MvcResult> removal;
        Future<MvcResult> update;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            removal = submit(() -> mvc.perform(write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            update = submit(() -> mvc.perform(updateLog(w.memberA(), log, 0)).andReturn());
            lock.awaitWaiting(2);
            deletion = submit(() -> mvc.perform(deleteLog(w.memberA(), log)).andReturn());
            lock.awaitWaiting(3);
            assertThat(removal.isDone()).as("가구 행 잠금이 있는 동안 제거가 끝나면 안 된다").isFalse();
            assertThat(update.isDone()).isFalse();
            assertThat(deletion.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(removal.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(update.get(10, TimeUnit.SECONDS));
        expectNoHousehold(deletion.get(10, TimeUnit.SECONDS));
        assertThat(new VisitLogs(jdbc).rows(listing)).as("제거된 사람의 기록은 작성자만 빈다").isEqualTo(VisitLogs.withoutAuthor(rows));
    }

    @Test
    @DisplayName("007/FR-020: 가구 행 잠금 뒤에 가구 삭제, 기록 수정, 같은 기록의 삭제가 줄 서면 가구 삭제가 204, 수정과 삭제가 403 NO_HOUSEHOLD이고 기록과 가구 행이 없다(수정이나 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)나 awaitWaiting(3)에서 실패)")
    void changeAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);

        Future<MvcResult> householdDeletion;
        Future<MvcResult> update;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            householdDeletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            update = submit(() -> mvc.perform(updateLog(w.memberA(), log, 0)).andReturn());
            lock.awaitWaiting(2);
            deletion = submit(() -> mvc.perform(deleteLog(w.memberA(), log)).andReturn());
            lock.awaitWaiting(3);
            assertThat(householdDeletion.isDone()).as("가구 행 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();
            assertThat(update.isDone()).isFalse();
            assertThat(deletion.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(householdDeletion.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(update.get(10, TimeUnit.SECONDS));
        expectNoHousehold(deletion.get(10, TimeUnit.SECONDS));
        assertThat(new VisitLogs(jdbc).rows(listing)).as("기록과 체크 결과가 없다").isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("007/FR-012 007/FR-020: 매물 행 잠금 뒤에 같은 기록의 삭제, 수정이 줄 서면 삭제가 204, 수정이 404 NOT_FOUND이고 기록과 체크 결과가 없다(삭제나 수정의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(1)이나 awaitWaiting(2)에서, 수정이 잠근 뒤 기록을 다시 읽지 않으면 404가 아니게 되어 실패)")
    void updateAfterLogDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);

        Future<MvcResult> deletion;
        Future<MvcResult> update;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            deletion = submit(() -> mvc.perform(deleteLog(w.memberA(), log)).andReturn());
            lock.awaitWaiting(1);
            update = submit(() -> mvc.perform(updateLog(w.memberA(), log, 0)).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("매물 행 잠금이 있는 동안 삭제가 끝나면 안 된다").isFalse();
            assertThat(update.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(update.get(10, TimeUnit.SECONDS), 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(new VisitLogs(jdbc).rows(listing)).as("기록과 체크 결과가 없다").isEmpty();
        assertThat(listingRows(w.householdA())).containsExactly(listing);
    }

    @Test
    @DisplayName("007/FR-004 007/FR-020 007/SC-002: 매물 행 잠금 뒤에 방문일이 다른 내 기록 둘을 같은 셋째 날로 바꾸는 수정 둘이 줄 서면 먼저 줄 선 수정이 204, 뒤의 수정이 409 VISIT_LOG_EXISTS이고 뒤의 기록은 원래 방문일 그대로다(수정의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(1)에서 실패)")
    void queuedUpdatesToTheSameDayKeepFirst() throws Exception {
        LocalDate today = clock.freezeToday();
        World w = households.world();
        long listing = listingWithInterest(w);
        long firstLog = savedLog(w.memberA(), listing, -1);
        long secondLog = savedLog(w.memberA(), listing, -2);

        Future<MvcResult> first;
        Future<MvcResult> second;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            first = submit(() -> mvc.perform(updateLog(w.memberA(), firstLog, 0)).andReturn());
            lock.awaitWaiting(1);
            second = submit(() -> mvc.perform(updateLog(w.memberA(), secondLog, 0)).andReturn());
            lock.awaitWaiting(2);
            assertThat(first.isDone()).as("매물 행 잠금이 있는 동안 수정이 끝나면 안 된다").isFalse();
            assertThat(second.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(first.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(second.get(10, TimeUnit.SECONDS), 409, VisitLogSecurityTest.VISIT_LOG_EXISTS);
        assertThat(jdbc.sql("select concat_ws('|', id, visited_on, memo) from visit_log where listing_id = :l order by id").param("l", listing)
                .query(String.class).list())
                .containsExactly(firstLog + "|" + today + "|고친 메모", secondLog + "|" + today.minusDays(2) + "|저장한 메모");
    }

    @Test
    @DisplayName("007/FR-015 007/FR-020 007/SC-008 007/US3-8: 가구 행 잠금 뒤에 두 구성원의 같은 버전 체크리스트 저장 둘이 줄 서면 먼저 줄 선 저장이 200, 뒤의 저장이 409 CHECKLIST_MODIFIED이고 먼저 저장한 항목이 남는다(저장의 가구 행 for update를 지우면 둘 다 바뀌기 전 버전을 읽어 뒤의 저장이 409가 아니게 되어 실패)")
    void queuedSameVersionChecklistSavesKeepFirst() throws Exception {
        World w = households.world();
        JsonNode checklist = VisitLogs.checklist(mvc, w.ownerA().cookie());

        Future<MvcResult> first;
        Future<MvcResult> second;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            first = submit(() -> mvc.perform(addToChecklist(w.memberA(), checklist, "층간 소음")).andReturn());
            lock.awaitWaiting(1);
            second = submit(() -> mvc.perform(addToChecklist(w.ownerA(), checklist, "놀이터")).andReturn());
            lock.awaitWaiting(2);
            assertThat(first.isDone()).as("가구 행 잠금이 있는 동안 저장이 끝나면 안 된다").isFalse();
            assertThat(second.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(first.get(10, TimeUnit.SECONDS), 200);
        expectExactProblem(second.get(10, TimeUnit.SECONDS), 409, VisitLogSecurityTest.CHECKLIST_MODIFIED);
        assertThat(VisitLogs.items(VisitLogs.checklist(mvc, w.ownerA().cookie()))).extracting(Item::label).as("먼저 저장한 항목이 남는다")
                .hasSize(11).endsWith("주변 환경", "층간 소음");
    }

    @Test
    @DisplayName("007/FR-005 007/FR-020 007/US3-10: 가구 행 잠금 뒤에 체크리스트 저장, 기록 작성이 줄 서면 저장이 200, 작성이 201이고 기록이 바뀐 항목의 이름과 순서로 저장되어 이름을 바꾼 항목은 체크됨, 추가한 항목은 체크되지 않음, 삭제한 항목은 없음이다(작성의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 잠그기 전에 항목을 읽으면 바뀌기 전 항목으로 저장되어 실패)")
    void createAfterChecklistSaveUsesNewItems() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        JsonNode checklist = VisitLogs.checklist(mvc, w.ownerA().cookie());
        List<Item> items = VisitLogs.items(checklist);
        Item renamed = items.get(2);
        Item deleted = items.get(5);
        String saved = VisitLogs.checklistBody(checklist, List.of(items.get(6), new Item(null, "놀이터"), new Item(renamed.id(), "층간 소음"),
                items.getFirst()));
        String log = VisitLogs.body(LocalDate.ofInstant(clock.instant(), SEOUL), List.of(renamed.id(), deleted.id()), null, null);

        Future<MvcResult> save;
        Future<MvcResult> creation;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            save = submit(() -> mvc.perform(VisitLogs.saveChecklistRequest(saved).cookie(w.ownerA().cookie())).andReturn());
            lock.awaitWaiting(1);
            creation = submit(() -> mvc.perform(VisitLogs.createRequest(String.valueOf(listing), log).cookie(w.memberA().cookie())).andReturn());
            lock.awaitWaiting(2);
            assertThat(save.isDone()).as("가구 행 잠금이 있는 동안 저장이 끝나면 안 된다").isFalse();
            assertThat(creation.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(save.get(10, TimeUnit.SECONDS), 200);
        expectStatus(creation.get(10, TimeUnit.SECONDS), 201);
        assertThat(jdbc.sql("""
                select concat_ws('|', c.item_label, c.checked) from visit_log_check c join visit_log v on v.id = c.visit_log_id
                where v.listing_id = :l order by c.sort_order""").param("l", listing).query(String.class).list())
                .containsExactly("엘리베이터|f", "놀이터|f", "층간 소음|t", "채광|f");
    }

    @Test
    @DisplayName("007/FR-020 007/US4-10: 가구 행 잠금 뒤에 구성원 제거, 그 구성원의 체크리스트 저장(올바른 본문, 이름이 빈 본문)이 줄 서면 제거가 204, 두 저장이 모두 403 NO_HOUSEHOLD이고 가구의 항목이 그대로다(저장의 가구 행 for update를 지우거나 본문을 먼저 해석하면 awaitWaiting(3)에서, 구성원 다시 확인을 지우면 올바른 저장이 200이 되어 실패)")
    void saveChecklistAfterMemberRemovalIsForbidden() throws Exception {
        World w = households.world();
        expectChecklistSaveForbiddenAfter(w, write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA()));
    }

    @Test
    @DisplayName("007/FR-020 007/US4-10: 가구 행 잠금 뒤에 나가기, 그 사람의 체크리스트 저장(올바른 본문, 이름이 빈 본문)이 줄 서면 나가기가 204, 두 저장이 모두 403 NO_HOUSEHOLD이고 가구의 항목이 그대로다(저장의 가구 행 for update를 지우거나 본문을 먼저 해석하면 awaitWaiting(3)에서, 구성원 다시 확인을 지우면 올바른 저장이 200이 되어 실패)")
    void saveChecklistAfterLeavingIsForbidden() throws Exception {
        World w = households.world();
        expectChecklistSaveForbiddenAfter(w, write(delete("/api/v1/household/membership"), w.memberA()));
    }

    @Test
    @DisplayName("007/FR-020: 가구 행 잠금 뒤에 가구 삭제, 체크리스트 저장이 줄 서면 삭제가 204, 저장이 403 NO_HOUSEHOLD이고 항목과 가구 행이 없다(저장의 가구 행 for update를 지우면 저장의 삽입이 잠금 오류로 중단되어 403이 아니게 실패)")
    void saveChecklistAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        JsonNode checklist = VisitLogs.checklist(mvc, w.memberA().cookie());

        Future<MvcResult> deletion;
        Future<MvcResult> save;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            deletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            save = submit(() -> mvc.perform(addToChecklist(w.memberA(), checklist, "놀이터")).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("가구 행 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();
            assertThat(save.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(save.get(10, TimeUnit.SECONDS));
        assertThat(new VisitLogs(jdbc).itemRows(w.householdA())).as("항목이 없다").isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("007/FR-020 007/SC-003 007/US4-3: 매물 행 잠금 뒤에 다른 구성원의 기록 작성, 매물 삭제가 줄 서면 작성이 201, 삭제가 409 LISTING_HAS_OTHERS_VISIT_LOG이고 매물, 호가, 기록이 남는다(매물 삭제의 매물 행 for update를 지우면 기록이 없다고 읽고 지나가 외래 키 위반이 되어 409가 아니게 실패)")
    void listingDeletionAfterCreateIsRejected() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> creation;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            creation = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "가짜메모")).andReturn());
            lock.awaitWaiting(1);
            deletion = submit(() -> mvc.perform(deleteListing(w.ownerA(), listing)).andReturn());
            lock.awaitWaiting(2);
            assertThat(creation.isDone()).as("매물 행 잠금이 있는 동안 작성이 끝나면 안 된다").isFalse();
            assertThat(deletion.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(creation.get(10, TimeUnit.SECONDS), 201);
        expectExactProblem(deletion.get(10, TimeUnit.SECONDS), 409, DeleteCascadeSecurityTest.LISTING_HAS_OTHERS_VISIT_LOG);
        assertThat(listingRows(w.householdA())).as("매물 행이 남는다").containsExactly(listing);
        assertThat(priceCount(listing)).as("호가 행이 남는다").isEqualTo(1);
        assertThat(new VisitLogs(jdbc).rows(listing)).as("작성한 기록과 체크 결과 열이 남는다").hasSize(11);
    }

    @Test
    @DisplayName("007/FR-020 007/US4-3: 매물 행 잠금 뒤에 자기 기록만 있는 매물의 삭제, 다른 구성원의 기록 작성이 줄 서면 삭제가 204, 작성이 404 NOT_FOUND이고 매물, 호가, 기록이 없다(작성의 매물 행 for update를 지우면 삽입이 외래 키 위반으로 404가 아니게 되어 실패)")
    void createAfterListingDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        savedLog(w.ownerA(), listing, -1);
        assertThat(new VisitLogs(jdbc).rows(listing)).as("삭제하는 사람의 기록이 있다").hasSize(11);

        Future<MvcResult> deletion;
        Future<MvcResult> creation;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            deletion = submit(() -> mvc.perform(deleteListing(w.ownerA(), listing)).andReturn());
            lock.awaitWaiting(1);
            creation = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "가짜메모")).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("매물 행 잠금이 있는 동안 삭제가 끝나면 안 된다").isFalse();
            assertThat(creation.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectExactProblem(creation.get(10, TimeUnit.SECONDS), 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(listingRows(w.householdA())).as("매물 행이 없다").isEmpty();
        assertThat(priceCount(listing)).as("호가 행이 없다").isZero();
        assertThat(new VisitLogs(jdbc).rows(listing)).as("기록과 체크 결과가 없다").isEmpty();
    }

    @Test
    @DisplayName("007/FR-019 007/FR-020 007/US4-10: 가구 행 잠금 뒤에 구성원의 기록 작성, 그 구성원의 제거가 줄 서면 작성이 201, 제거가 204이고 그 기록이 작성자가 비워진 채 남는다(제거가 작성자 비우기를 가구 행 for update보다 먼저 하면 아직 없는 기록을 놓쳐 작성자가 남아 실패)")
    void memberRemovalAfterCreateClearsAuthor() throws Exception {
        World w = households.world();
        expectAuthorClearedAfterCreate(w, write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA()));
    }

    @Test
    @DisplayName("007/FR-019 007/FR-020: 가구 행 잠금 뒤에 구성원의 기록 작성, 그 사람의 나가기가 줄 서면 작성이 201, 나가기가 204이고 그 기록이 작성자가 비워진 채 남는다(나가기가 작성자 비우기를 가구 행 for update보다 먼저 하면 아직 없는 기록을 놓쳐 작성자가 남아 실패)")
    void leavingAfterCreateClearsAuthor() throws Exception {
        World w = households.world();
        expectAuthorClearedAfterCreate(w, write(delete("/api/v1/household/membership"), w.memberA()));
    }

    @Test
    @DisplayName("007/FR-020: 가구 행 잠금 뒤에 자기 기록만 있는 매물의 삭제, 그 사람의 나가기가 줄 서면 삭제와 나가기가 모두 204이고 매물, 호가, 기록이 없다(매물 삭제의 가구 행 공유 잠금을 지우면 삭제가 기다리지 않아 awaitWaiting(1)에서 실패)")
    void leavingAfterListingDeletion() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        savedLog(w.memberA(), listing, -1);
        assertThat(new VisitLogs(jdbc).rows(listing)).as("삭제하는 사람의 기록이 있다").hasSize(11);

        Future<MvcResult> deletion;
        Future<MvcResult> leaving;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            deletion = submit(() -> mvc.perform(deleteListing(w.memberA(), listing)).andReturn());
            lock.awaitWaiting(1);
            leaving = submit(() -> mvc.perform(write(delete("/api/v1/household/membership"), w.memberA())).andReturn());
            lock.awaitWaiting(2);
            assertThat(deletion.isDone()).as("가구 행 잠금이 있는 동안 매물 삭제가 끝나면 안 된다").isFalse();
            assertThat(leaving.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(deletion.get(10, TimeUnit.SECONDS), 204);
        expectStatus(leaving.get(10, TimeUnit.SECONDS), 204);
        assertThat(listingRows(w.householdA())).as("매물 행이 없다").isEmpty();
        assertThat(priceCount(listing)).as("호가 행이 없다").isZero();
        assertThat(new VisitLogs(jdbc).rows(listing)).as("기록과 체크 결과가 없다").isEmpty();
    }

    @Test
    @DisplayName("007/FR-019 007/FR-020: 가구 행 잠금 뒤에 나가기, 그 사람의 매물 삭제 둘(자기 기록만 있는 매물, 기록이 없는 매물)이 줄 서면 나가기가 204, 두 삭제가 모두 403 NO_HOUSEHOLD이고 매물과 호가가 그대로이며 기록은 작성자만 빈다(매물 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우면 기록이 없는 매물의 삭제가 204가 되어 실패)")
    void listingDeletionAfterLeavingIsForbidden() throws Exception {
        World w = households.world();
        expectListingDeletionForbiddenAfter(w, write(delete("/api/v1/household/membership"), w.memberA()));
    }

    @Test
    @DisplayName("007/FR-019 007/FR-020: 가구 행 잠금 뒤에 구성원 제거, 그 구성원의 매물 삭제 둘(자기 기록만 있는 매물, 기록이 없는 매물)이 줄 서면 제거가 204, 두 삭제가 모두 403 NO_HOUSEHOLD이고 매물과 호가가 그대로이며 기록은 작성자만 빈다(매물 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우면 기록이 없는 매물의 삭제가 204가 되어 실패)")
    void listingDeletionAfterMemberRemovalIsForbidden() throws Exception {
        World w = households.world();
        expectListingDeletionForbiddenAfter(w, write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA()));
    }

    @Test
    @DisplayName("007/FR-020: 가구 행 잠금 뒤에 가구 삭제, 매물 삭제가 줄 서면 가구 삭제가 204, 매물 삭제가 403 NO_HOUSEHOLD이고 매물과 가구 행이 없다(매물 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서 실패)")
    void listingDeletionAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);

        Future<MvcResult> householdDeletion;
        Future<MvcResult> deletion;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            householdDeletion = submit(() -> mvc.perform(write(delete("/api/v1/household"), w.ownerA())).andReturn());
            lock.awaitWaiting(1);
            deletion = submit(() -> mvc.perform(deleteListing(w.memberA(), listing)).andReturn());
            lock.awaitWaiting(2);
            assertThat(householdDeletion.isDone()).as("가구 행 잠금이 있는 동안 가구 삭제가 끝나면 안 된다").isFalse();
            assertThat(deletion.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(householdDeletion.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(deletion.get(10, TimeUnit.SECONDS));
        assertThat(listingRows(w.householdA())).isEmpty();
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("008/FR-017 008/US1-18: 가구 행 잠금 뒤에 구성원 제거, 그 구성원의 사진 업로드가 줄 서면 제거가 204, 업로드가 403 NO_HOUSEHOLD이고 사진 행이 없으며 먼저 저장한 파일은 남는다(업로드의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우면 403 NO_HOUSEHOLD가 아니게 되어 실패)")
    void uploadAfterMemberRemovalIsForbidden() throws Exception {
        World w = households.world();
        expectUploadForbiddenAfter(w, write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA()));
    }

    @Test
    @DisplayName("008/FR-017: 가구 행 잠금 뒤에 나가기, 그 사람의 사진 업로드가 줄 서면 나가기가 204, 업로드가 403 NO_HOUSEHOLD이고 사진 행이 없으며 먼저 저장한 파일은 남는다(업로드의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우면 403 NO_HOUSEHOLD가 아니게 되어 실패)")
    void uploadAfterLeavingIsForbidden() throws Exception {
        World w = households.world();
        expectUploadForbiddenAfter(w, write(delete("/api/v1/household/membership"), w.memberA()));
    }

    @Test
    @DisplayName("008/FR-017 008/US1-18: 가구 행 잠금 뒤에 구성원의 사진 업로드, 그 구성원의 제거가 줄 서면 업로드가 201, 제거가 204이고 그 사진이 작성자가 비워진 기록에 남는다(업로드의 가구 행 공유 잠금을 지우면 업로드가 기다리지 않아 awaitWaiting(1)에서 실패)")
    void memberRemovalAfterUploadKeepsPhoto() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);

        Future<MvcResult> upload;
        Future<MvcResult> removal;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            upload = submit(() -> upload(w.memberA(), log));
            lock.awaitWaiting(1);
            removal = submit(() -> mvc.perform(write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA())).andReturn());
            lock.awaitWaiting(2);
            assertThat(upload.isDone()).as("가구 행 잠금이 있는 동안 업로드가 끝나면 안 된다").isFalse();
            assertThat(removal.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(upload.get(10, TimeUnit.SECONDS), 201);
        expectStatus(removal.get(10, TimeUnit.SECONDS), 204);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> kept = photos.rows(log);
        assertThat(kept).as("업로드한 사진이 남는다").hasSize(1);
        photos.expectExactly(kept);
        assertThat(new VisitLogs(jdbc).rows(listing).getFirst()).as("기록의 작성자가 비어 있다").startsWith(log + "|" + listing + "|-|");
    }

    @Test
    @DisplayName("008/FR-005 008/SC-008: 매물 행 잠금 뒤에 사진이 아홉 장인 기록의 업로드 둘이 줄 서면 먼저 줄 선 업로드가 201, 뒤의 업로드가 409 VISIT_PHOTO_LIMIT이고 사진 행이 열 개다(업로드의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(1)에서, 잠근 뒤의 장수 확인을 지우면 뒤의 업로드도 201이 되어 실패)")
    void queuedTenthPhotosKeepOne() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        IntStream.range(0, 9).forEach(i -> photos.insert(log));

        Future<MvcResult> first;
        Future<MvcResult> second;
        try (HouseholdLock lock = HouseholdLock.holdingListing(dataSource, listing)) {
            first = submit(() -> upload(w.memberA(), log));
            lock.awaitWaiting(1);
            second = submit(() -> upload(w.memberA(), log));
            lock.awaitWaiting(2);
            assertThat(first.isDone()).as("매물 행 잠금이 있는 동안 업로드가 끝나면 안 된다").isFalse();
            assertThat(second.isDone()).isFalse();
            assertThat(store.keys()).as("두 업로드 모두 이른 장수 확인을 지나 파일을 저장했다").hasSize(11);

            lock.rollback();
        }

        expectStatus(first.get(10, TimeUnit.SECONDS), 201);
        expectExactProblem(second.get(10, TimeUnit.SECONDS), 409, VisitPhotoSecurityTest.VISIT_PHOTO_LIMIT);
        assertThat(photos.rows(log)).as("한 기록의 사진 행").hasSize(10);
    }

    @Test
    @DisplayName("008/FR-017: 업로드가 파일을 저장하는 동안 트랜잭션이 없고 다른 연결이 가구 행과 매물 행을 기다리지 않고 잠글 수 있으며 업로드는 201이다(두 행 가운데 하나라도 잠근 채 파일을 저장하면 for update nowait가 실패)")
    void rowsAreNotLockedWhileSavingFile() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);
        List<String> locked = new ArrayList<>();
        List<Boolean> inTransaction = new ArrayList<>();
        store.duringSave(() -> {
            // 저장하는 동작은 업로드 요청의 스레드에서 실행된다
            inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            try (HouseholdLock other = openTransaction(w)) {
                other.execute("select id from household where id = " + w.householdA() + " for update nowait");
                locked.add("가구");
                other.execute("select id from listing where id = " + listing + " for update nowait");
                locked.add("매물");
            } catch (Exception e) {
                throw new IllegalStateException("저장하는 동안 행을 잠그지 못했다", e);
            }
        });

        MvcResult upload = upload(w.memberA(), log);

        assertThat(inTransaction).as("파일을 저장하는 동안 업로드의 트랜잭션").containsExactly(false);
        assertThat(locked).as("파일을 저장하는 동안 잠근 행").containsExactly("가구", "매물");
        expectStatus(upload, 201);
    }

    @Test
    @DisplayName("008/FR-017 008/US2-7: 가구 행 잠금 뒤에 구성원 제거, 그 구성원의 사진 삭제가 줄 서면 제거가 204, 사진 삭제가 403 NO_HOUSEHOLD이고 사진 행과 파일이 남는다(사진 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우면 403 NO_HOUSEHOLD가 아니게 되어 실패)")
    void photoDeletionAfterMemberRemovalIsForbidden() throws Exception {
        World w = households.world();
        expectPhotoDeletionForbiddenAfter(w, write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA()));
    }

    @Test
    @DisplayName("008/FR-017: 가구 행 잠금 뒤에 나가기, 그 사람의 사진 삭제가 줄 서면 나가기가 204, 사진 삭제가 403 NO_HOUSEHOLD이고 사진 행과 파일이 남는다(사진 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서, 구성원 다시 확인을 지우면 403 NO_HOUSEHOLD가 아니게 되어 실패)")
    void photoDeletionAfterLeavingIsForbidden() throws Exception {
        World w = households.world();
        expectPhotoDeletionForbiddenAfter(w, write(delete("/api/v1/household/membership"), w.memberA()));
    }

    @Test
    @DisplayName("008/FR-017 008/US2-7: 가구 행 잠금 뒤에 구성원의 사진 삭제, 그 구성원의 제거가 줄 서면 둘 다 204이고 그 사진 행과 파일이 없다(사진 삭제의 가구 행 공유 잠금을 지우면 사진 삭제가 기다리지 않아 awaitWaiting(1)에서 실패)")
    void memberRemovalAfterPhotoDeletion() throws Exception {
        World w = households.world();
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        Photo photo = photos.insert(savedLog(w.memberA(), listingWithInterest(w), -1));
        List<Map<String, Object>> before = photos.expectExactly(List.of(photo));

        List<MvcResult> results = queued(HouseholdLock.holding(dataSource, w.householdA()), deletePhoto(w.memberA(), photo),
                write(delete("/api/v1/household/members/" + w.memberA().userId()), w.ownerA()));

        expectStatus(results.get(0), 204);
        expectStatus(results.get(1), 204);
        photos.expectOnly(before, List.of());
    }

    @Test
    @DisplayName("008/FR-017: 가구 행 잠금 뒤에 가구 삭제, 사진 삭제가 줄 서면 가구 삭제가 204, 사진 삭제가 403 NO_HOUSEHOLD이고 사진 행과 파일이 없다(사진 삭제의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서 실패)")
    void photoDeletionAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        Photo photo = photos.insert(savedLog(w.memberA(), listingWithInterest(w), -1));
        List<Map<String, Object>> before = photos.expectExactly(List.of(photo));

        List<MvcResult> results = queued(HouseholdLock.holding(dataSource, w.householdA()), write(delete("/api/v1/household"), w.ownerA()),
                deletePhoto(w.memberA(), photo));

        expectStatus(results.get(0), 204);
        expectNoHousehold(results.get(1));
        photos.expectOnly(before, List.of());
    }

    @Test
    @DisplayName("008/US2-3: 매물 행 잠금 뒤에 같은 사진의 삭제 둘이 줄 서면 먼저 줄 선 삭제가 204, 뒤의 삭제가 404 NOT_FOUND이고 그 사진 행과 파일만 없다(사진 삭제의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(1)에서, 잠근 뒤 사진을 다시 읽지 않으면 404가 아니게 되어 실패)")
    void queuedDeletionsOfTheSamePhoto() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        Photo photo = photos.insert(log);
        Photo other = photos.insert(log);
        List<Map<String, Object>> before = photos.expectExactly(List.of(photo, other));

        List<MvcResult> results = queued(HouseholdLock.holdingListing(dataSource, listing), deletePhoto(w.memberA(), photo),
                deletePhoto(w.memberA(), photo));

        expectStatus(results.get(0), 204);
        expectExactProblem(results.get(1), 404, ResponseOrderSecurityTest.NOT_FOUND);
        photos.expectOnly(before, List.of(other));
    }

    @Test
    @DisplayName("008/FR-017: 매물 행 잠금 뒤에 기록 삭제, 그 기록의 사진 삭제가 줄 서면 기록 삭제가 204, 사진 삭제가 404 NOT_FOUND이고 사진 행과 파일이 없다(사진 삭제의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(2)에서, 잠근 뒤 사진과 기록을 모두 다시 읽지 않으면 404가 아니게 되어 실패)")
    void photoDeletionAfterLogDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);
        expectPhotoDeletionNotFoundAfter(w, listing, log, deleteLog(w.memberA(), log));
    }

    @Test
    @DisplayName("008/FR-017: 매물 행 잠금 뒤에 매물 삭제, 그 매물의 사진 삭제가 줄 서면 매물 삭제가 204, 사진 삭제가 404 NOT_FOUND이고 사진 행과 파일이 없다(사진 삭제의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(2)에서 실패)")
    void photoDeletionAfterListingDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        expectPhotoDeletionNotFoundAfter(w, listing, savedLog(w.memberA(), listing, -1), deleteListing(w.memberA(), listing));
    }

    @Test
    @DisplayName("008/FR-017 008/US3-7: 매물 행 잠금 뒤에 사진이 있는 기록의 삭제, 그 기록의 사진 업로드가 줄 서면 기록 삭제가 204, 업로드가 404 NOT_FOUND이고 사진 행이 없으며 원래 사진의 파일은 없어지고 업로드한 파일 하나만 남는다(기록 삭제나 업로드의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(1)이나 awaitWaiting(2)에서, 업로드가 잠근 뒤 기록을 다시 읽지 않으면 404가 아니게 되어 실패)")
    void uploadAfterLogDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);

        MvcResult upload = uploadQueuedAfter(w, log, () -> HouseholdLock.holdingListing(dataSource, listing), deleteLog(w.memberA(), log));

        expectExactProblem(upload, 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    @Test
    @DisplayName("008/FR-017 008/US3-7: 매물 행 잠금 뒤에 사진 업로드, 그 기록의 삭제가 줄 서면 업로드가 201, 기록 삭제가 204이고 사진 행과 파일이 모두 없다(업로드의 매물 행 for update를 지우면 업로드가 기다리지 않아 awaitWaiting(1)에서 실패)")
    void logDeletionAfterUploadRemovesPhoto() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);

        expectUploadedPhotoRemovedBy(w, log, HouseholdLock.holdingListing(dataSource, listing), deleteLog(w.memberA(), log));
    }

    @Test
    @DisplayName("008/FR-017 008/US3-7: 매물 행 잠금 뒤에 사진이 있는 매물의 삭제, 그 매물의 기록에 사진 업로드가 줄 서면 매물 삭제가 204, 업로드가 404 NOT_FOUND이고 사진 행이 없으며 원래 사진의 파일은 없어지고 업로드한 파일 하나만 남는다(업로드의 매물 행 for update를 지우면 기다리지 않아 awaitWaiting(2)에서 실패)")
    void uploadAfterListingDeletionIsNotFound() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);

        MvcResult upload = uploadQueuedAfter(w, log, () -> HouseholdLock.holdingListing(dataSource, listing), deleteListing(w.memberA(), listing));

        expectExactProblem(upload, 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    @Test
    @DisplayName("008/FR-017 008/US3-7: 매물 행 잠금 뒤에 사진 업로드, 그 매물의 삭제가 줄 서면 업로드가 201, 매물 삭제가 204이고 사진 행과 파일이 모두 없다(업로드의 매물 행 for update를 지우면 업로드가 기다리지 않아 awaitWaiting(1)에서 실패)")
    void listingDeletionAfterUploadRemovesPhoto() throws Exception {
        World w = households.world();
        long listing = listingWithInterest(w);
        long log = savedLog(w.memberA(), listing, -1);

        expectUploadedPhotoRemovedBy(w, log, HouseholdLock.holdingListing(dataSource, listing), deleteListing(w.memberA(), listing));
    }

    @Test
    @DisplayName("008/FR-017 008/US3-7: 가구 행 잠금 뒤에 사진이 있는 가구의 삭제, 구성원의 사진 업로드가 줄 서면 가구 삭제가 204, 업로드가 403 NO_HOUSEHOLD이고 사진 행이 없으며 원래 사진의 파일은 없어지고 업로드한 파일 하나만 남는다(업로드의 가구 행 공유 잠금을 지우면 awaitWaiting(2)에서 실패)")
    void uploadAfterHouseholdDeletionIsForbidden() throws Exception {
        World w = households.world();
        long log = savedLog(w.memberA(), listingWithInterest(w), -1);

        MvcResult upload = uploadQueuedAfter(w, log, () -> HouseholdLock.holding(dataSource, w.householdA()),
                write(delete("/api/v1/household"), w.ownerA()));

        expectNoHousehold(upload);
    }

    @Test
    @DisplayName("008/FR-017 008/US3-7: 가구 행 잠금 뒤에 구성원의 사진 업로드, 가구 삭제가 줄 서면 업로드가 201, 가구 삭제가 204이고 사진 행과 파일이 모두 없다(업로드의 가구 행 공유 잠금을 지우면 업로드가 기다리지 않아 awaitWaiting(1)에서 실패)")
    void householdDeletionAfterUploadRemovesPhoto() throws Exception {
        World w = households.world();
        long log = savedLog(w.memberA(), listingWithInterest(w), -1);

        expectUploadedPhotoRemovedBy(w, log, HouseholdLock.holding(dataSource, w.householdA()), write(delete("/api/v1/household"), w.ownerA()));
    }

    /**
     * 사진 한 장이 있는 memberA의 기록이 없어지는 삭제 뒤에 그 기록의 업로드가 이 잠금 뒤에 줄 서면 삭제 204이고, 사진 행이 없으며
     * 업로드가 잠그기 전에 저장한 파일 하나만 남는다. 업로드의 응답을 준다.
     */
    private MvcResult uploadQueuedAfter(World w, long log, Callable<HouseholdLock> lock, MockHttpServletRequestBuilder deletion)
            throws Exception {
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        Photo original = photos.insert(log);
        photos.expectExactly(List.of(original));

        List<MvcResult> results = queued(lock.call(), deletion, uploadPhoto(w.memberA(), log));

        expectStatus(results.get(0), 204);
        assertThat(photos.rows(log)).as("사진 행이 없다").isEmpty();
        assertThat(store.keys()).as("업로드한 파일만 남아 정리 대상이 된다").hasSize(1).doesNotContain(original.key());
        return results.get(1);
    }

    /** memberA의 축소본 없는 업로드 뒤에 그 기록이 없어지는 삭제가 이 잠금 뒤에 줄 서면 업로드 201, 삭제 204이고 업로드한 사진의 행과 파일이 없다. */
    private void expectUploadedPhotoRemovedBy(World w, long log, HouseholdLock held, MockHttpServletRequestBuilder deletion) throws Exception {
        List<MvcResult> results = queued(held, uploadPhoto(w.memberA(), log), deletion);

        expectStatus(results.get(0), 201);
        expectStatus(results.get(1), 204);
        assertThat(store.deleteCalls().stream().flatMap(List::stream)).as("삭제가 업로드한 사진 하나의 두 키를 요청했다").hasSize(2);
        new VisitPhotos(jdbc, store, cipher).expectOnly(List.of(), List.of());
    }

    private static MockHttpServletRequestBuilder uploadPhoto(Person person, long visitLogId) {
        return VisitPhotos.uploadRequest(String.valueOf(visitLogId), Jpegs.baseline(8, 8)).cookie(person.cookie());
    }

    /** memberA가 가구를 떠나는 요청 뒤에 그 사람의 사진 삭제가 가구 행에서 줄 서면 떠나기 204, 삭제 403이고 사진 행과 파일이 그대로다. */
    private void expectPhotoDeletionForbiddenAfter(World w, MockHttpServletRequestBuilder departure) throws Exception {
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        Photo photo = photos.insert(savedLog(w.memberA(), listingWithInterest(w), -1));
        List<Map<String, Object>> before = photos.expectExactly(List.of(photo));

        List<MvcResult> results = queued(HouseholdLock.holding(dataSource, w.householdA()), departure, deletePhoto(w.memberA(), photo));

        expectStatus(results.get(0), 204);
        expectNoHousehold(results.get(1));
        photos.expectOnly(before, List.of(photo));
    }

    /** memberA의 기록이나 매물의 삭제 뒤에 그 기록의 사진 삭제가 매물 행에서 줄 서면 앞의 삭제 204, 사진 삭제 404이고 사진 행과 파일이 없다. */
    private void expectPhotoDeletionNotFoundAfter(World w, long listing, long log, MockHttpServletRequestBuilder deletion) throws Exception {
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        Photo photo = photos.insert(log);
        List<Map<String, Object>> before = photos.expectExactly(List.of(photo));

        List<MvcResult> results = queued(HouseholdLock.holdingListing(dataSource, listing), deletion, deletePhoto(w.memberA(), photo));

        expectStatus(results.get(0), 204);
        expectExactProblem(results.get(1), 404, ResponseOrderSecurityTest.NOT_FOUND);
        photos.expectOnly(before, List.of());
    }

    /** 이 잠금 뒤에 두 요청을 차례로 줄 세우고, 잠금을 푼 뒤 받은 두 응답을 그 순서로 준다. */
    private List<MvcResult> queued(HouseholdLock held, MockHttpServletRequestBuilder first, MockHttpServletRequestBuilder second)
            throws Exception {
        Future<MvcResult> firstResult;
        Future<MvcResult> secondResult;
        try (HouseholdLock lock = held) {
            firstResult = submit(() -> mvc.perform(first).andReturn());
            lock.awaitWaiting(1);
            secondResult = submit(() -> mvc.perform(second).andReturn());
            lock.awaitWaiting(2);

            lock.rollback();
        }
        return List.of(firstResult.get(10, TimeUnit.SECONDS), secondResult.get(10, TimeUnit.SECONDS));
    }

    private static MockHttpServletRequestBuilder deletePhoto(Person person, Photo photo) {
        return VisitPhotos.deleteRequest(String.valueOf(photo.id())).cookie(person.cookie());
    }

    /** memberA가 가구를 떠나는 요청 뒤에 그 사람의 사진 업로드가 가구 행에서 줄 서면 떠나기 204, 업로드 403이고 사진 행은 없으며 저장한 파일은 남는다. */
    private void expectUploadForbiddenAfter(World w, MockHttpServletRequestBuilder departure) throws Exception {
        long log = savedLog(w.memberA(), listingWithInterest(w), -1);

        Future<MvcResult> departed;
        Future<MvcResult> upload;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            departed = submit(() -> mvc.perform(departure).andReturn());
            lock.awaitWaiting(1);
            upload = submit(() -> upload(w.memberA(), log));
            lock.awaitWaiting(2);
            assertThat(departed.isDone()).as("가구 행 잠금이 있는 동안 떠나기가 끝나면 안 된다").isFalse();
            assertThat(upload.isDone()).isFalse();
            assertThat(store.keys()).as("업로드는 잠그기 전에 파일을 저장한다").hasSize(1);

            lock.rollback();
        }

        expectStatus(departed.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(upload.get(10, TimeUnit.SECONDS));
        assertThat(new VisitPhotos(jdbc, store, cipher).rows(log)).as("사진 행이 없다").isEmpty();
        assertThat(store.keys()).as("저장한 파일은 남아 정리 대상이 된다").hasSize(1);
    }

    private MvcResult upload(Person person, long visitLogId) throws Exception {
        return VisitPhotos.upload(mvc, person.cookie(), visitLogId, Jpegs.baseline(8, 8));
    }

    /** memberA의 기록 작성 뒤에 그 사람이 가구를 떠나는 요청이 가구 행에서 줄 서면 작성 201, 떠나기 204이고 그 기록의 작성자가 비어 있다. */
    private void expectAuthorClearedAfterCreate(World w, MockHttpServletRequestBuilder departure) throws Exception {
        long listing = listingWithInterest(w);

        Future<MvcResult> creation;
        Future<MvcResult> departed;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            creation = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "가짜메모")).andReturn());
            lock.awaitWaiting(1);
            departed = submit(() -> mvc.perform(departure).andReturn());
            lock.awaitWaiting(2);
            assertThat(creation.isDone()).as("가구 행 잠금이 있는 동안 작성이 끝나면 안 된다").isFalse();
            assertThat(departed.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(creation.get(10, TimeUnit.SECONDS), 201);
        expectStatus(departed.get(10, TimeUnit.SECONDS), 204);
        List<String> rows = new VisitLogs(jdbc).rows(listing);
        assertThat(rows).as("작성한 기록과 체크 결과 열이 남는다").hasSize(11);
        assertThat(rows.getFirst()).as("기록의 작성자가 비어 있다").contains("|" + listing + "|-|");
    }

    /**
     * memberA가 가구를 떠나는 요청 뒤에 그 사람의 매물 삭제 둘(자기 기록만 있는 매물, 기록이 없는 매물)이 가구 행에서 줄 서면
     * 떠나기 204, 삭제는 모두 403이고 두 매물과 호가가 그대로이며 기록은 작성자만 빈다.
     */
    private void expectListingDeletionForbiddenAfter(World w, MockHttpServletRequestBuilder departure) throws Exception {
        long listing = listingWithInterest(w);
        long withoutLog = ListingWrite.register(mvc, w.ownerA().cookie(), complexOf(listing), "가짜주소 2-2");
        savedLog(w.memberA(), listing, -1);
        VisitLogs logs = new VisitLogs(jdbc);
        List<String> listings = ListingWrite.rows(jdbc);
        List<String> rows = logs.rows(listing);
        assertThat(rows).as("기록 하나와 체크 결과 열").hasSize(11);
        assertThat(rows.getFirst()).as("떠나기 전에는 작성자가 있다").contains("|" + listing + "|" + w.memberA().userId() + "|");
        assertThat(logs.rows(withoutLog)).isEmpty();

        Future<MvcResult> departed;
        Future<MvcResult> deletion;
        Future<MvcResult> deletionWithoutLog;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            departed = submit(() -> mvc.perform(departure).andReturn());
            lock.awaitWaiting(1);
            deletion = submit(() -> mvc.perform(deleteListing(w.memberA(), listing)).andReturn());
            lock.awaitWaiting(2);
            deletionWithoutLog = submit(() -> mvc.perform(deleteListing(w.memberA(), withoutLog)).andReturn());
            lock.awaitWaiting(3);
            assertThat(departed.isDone()).as("가구 행 잠금이 있는 동안 떠나기가 끝나면 안 된다").isFalse();
            assertThat(deletion.isDone()).isFalse();
            assertThat(deletionWithoutLog.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(departed.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(deletion.get(10, TimeUnit.SECONDS));
        expectNoHousehold(deletionWithoutLog.get(10, TimeUnit.SECONDS));
        assertThat(ListingWrite.rows(jdbc)).as("두 매물과 호가가 그대로").isEqualTo(listings);
        assertThat(logs.rows(listing)).as("기록은 작성자만 빈다").isEqualTo(VisitLogs.withoutAuthor(rows));
    }

    private static MockHttpServletRequestBuilder deleteListing(Person person, long listingId) {
        return ListingWrite.DELETE.mock(String.valueOf(listingId), null).cookie(person.cookie());
    }

    /** memberA가 가구를 떠나는 요청 뒤에 그 사람의 체크리스트 저장 둘(올바른 본문, 틀린 본문)이 가구 행에서 줄 서면 떠나기 204, 저장은 모두 403이고 항목이 그대로다. */
    private void expectChecklistSaveForbiddenAfter(World w, MockHttpServletRequestBuilder departure) throws Exception {
        JsonNode checklist = VisitLogs.checklist(mvc, w.memberA().cookie());
        List<String> rows = new VisitLogs(jdbc).itemRows(w.householdA());
        assertThat(rows).as("기본 항목 열").hasSize(10);

        Future<MvcResult> departed;
        Future<MvcResult> save;
        Future<MvcResult> invalidSave;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            departed = submit(() -> mvc.perform(departure).andReturn());
            lock.awaitWaiting(1);
            save = submit(() -> mvc.perform(addToChecklist(w.memberA(), checklist, "놀이터")).andReturn());
            lock.awaitWaiting(2);
            invalidSave = submit(() -> mvc.perform(addToChecklist(w.memberA(), checklist, " ")).andReturn());
            lock.awaitWaiting(3);
            assertThat(departed.isDone()).as("가구 행 잠금이 있는 동안 떠나기가 끝나면 안 된다").isFalse();
            assertThat(save.isDone()).isFalse();
            assertThat(invalidSave.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(departed.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(save.get(10, TimeUnit.SECONDS));
        expectNoHousehold(invalidSave.get(10, TimeUnit.SECONDS));
        assertThat(new VisitLogs(jdbc).itemRows(w.householdA())).as("가구의 항목이 그대로").isEqualTo(rows);
    }

    /** 조회한 checklist의 버전으로 맨 뒤에 항목 하나를 더하는 저장 요청. label이 공백이면 틀린 본문이다. */
    private static MockHttpServletRequestBuilder addToChecklist(Person person, JsonNode checklist, String label) {
        List<Item> items = VisitLogs.items(checklist);
        items.add(new Item(null, label));
        return VisitLogs.saveChecklistRequest(VisitLogs.checklistBody(checklist, items)).cookie(person.cookie());
    }

    /** memberA가 가구를 떠나는 요청 뒤에 그 사람의 작성 둘(올바른 본문, 틀린 본문)이 가구 행에서 줄 서면 떠나기 204, 작성은 모두 403이고 기록이 없다. */
    private void expectCreateForbiddenAfter(World w, MockHttpServletRequestBuilder departure) throws Exception {
        long listing = listingWithInterest(w);

        Future<MvcResult> departed;
        Future<MvcResult> creation;
        Future<MvcResult> invalidCreation;
        try (HouseholdLock lock = HouseholdLock.holding(dataSource, w.householdA())) {
            departed = submit(() -> mvc.perform(departure).andReturn());
            lock.awaitWaiting(1);
            creation = submit(() -> mvc.perform(createLog(w.memberA(), listing, 0, "가짜메모")).andReturn());
            lock.awaitWaiting(2);
            invalidCreation = submit(() -> mvc.perform(createLog(w.memberA(), listing, 1, "가짜메모")).andReturn());
            lock.awaitWaiting(3);
            assertThat(departed.isDone()).as("가구 행 잠금이 있는 동안 떠나기가 끝나면 안 된다").isFalse();
            assertThat(creation.isDone()).isFalse();
            assertThat(invalidCreation.isDone()).isFalse();

            lock.rollback();
        }

        expectStatus(departed.get(10, TimeUnit.SECONDS), 204);
        expectNoHousehold(creation.get(10, TimeUnit.SECONDS));
        expectNoHousehold(invalidCreation.get(10, TimeUnit.SECONDS));
        assertThat(new VisitLogs(jdbc).rows(listing)).as("나간 사람의 기록이 없다").isEmpty();
    }

    /** 기록 작성 요청. 방문일은 한국 시간 오늘에서 daysFromToday만큼 뒤다(1이면 틀린 본문). */
    private MockHttpServletRequestBuilder createLog(Person person, long listingId, int daysFromToday, String memo) {
        LocalDate visitedOn = LocalDate.ofInstant(clock.instant(), SEOUL).plusDays(daysFromToday);
        return VisitLogs.createRequest(String.valueOf(listingId), VisitLogs.body(visitedOn, List.of(), memo, null)).cookie(person.cookie());
    }

    /** 기록을 API로 저장하고 번호를 준다. 방문일은 한국 시간 오늘에서 daysFromToday만큼 뒤다. */
    private long savedLog(Person person, long listingId, int daysFromToday) throws Exception {
        LocalDate visitedOn = LocalDate.ofInstant(clock.instant(), SEOUL).plusDays(daysFromToday);
        return VisitLogs.create(mvc, person.cookie(), listingId, VisitLogs.body(visitedOn, List.of(), "저장한 메모", 2));
    }

    /** 방문일(한국 시간 오늘에서 daysFromToday만큼 뒤), 체크, 메모, 점수를 모두 {@link #savedLog}와 다르게 바꾸는 수정 요청. */
    private MockHttpServletRequestBuilder updateLog(Person person, long visitLogId, int daysFromToday) {
        LocalDate visitedOn = LocalDate.ofInstant(clock.instant(), SEOUL).plusDays(daysFromToday);
        return VisitLogs.updateRequest(String.valueOf(visitLogId), VisitLogs.updateBody(visitedOn, List.of("소음"), "고친 메모", 5))
                .cookie(person.cookie());
    }

    private static MockHttpServletRequestBuilder deleteLog(Person person, long visitLogId) {
        return VisitLogs.deleteRequest(String.valueOf(visitLogId)).cookie(person.cookie());
    }

    /** 호가 추가 요청. 확인 날짜는 등록한 호가와 같은 오늘이다. */
    private MockHttpServletRequestBuilder addPrice(Person person, long listingId, long amount) {
        String body = JSON.writeValueAsString(JSON.createObjectNode().put("askingPrice", amount).put("priceSource", "호갱노노")
                .put("checkedOn", LocalDate.ofInstant(clock.instant(), SEOUL).toString()));
        return ListingWrite.ADD_PRICE.mock(String.valueOf(listingId), body).cookie(person.cookie());
    }

    /** 매물 수정 요청. 동과 버전만 바꾸고 나머지는 경계 안의 가짜 값이다. */
    private MockHttpServletRequestBuilder update(Person person, long listingId, String dong, int version) {
        String body = JSON.writeValueAsString(JSON.createObjectNode().put("dong", dong).put("ho", "가짜호0202").put("exclusiveArea", 59.98)
                .put("address", "가짜주소 8-8").put("visitAt", "2026-12-06T14:30").put("version", version));
        return ListingWrite.UPDATE.mock(String.valueOf(listingId), body).cookie(person.cookie());
    }

    private MockHttpServletRequestBuilder status(Person person, long listingId, String status) {
        String body = JSON.writeValueAsString(JSON.createObjectNode().put("status", status));
        return ListingWrite.STATUS.mock(String.valueOf(listingId), body).cookie(person.cookie());
    }

    /** 매물 조회가 200이고 그 본문을 준다. */
    private JsonNode read(Person person, long listingId) throws Exception {
        MvcResult result = mvc.perform(write(get(LISTINGS + "/" + listingId), person)).andReturn();
        expectStatus(result, 200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 관심 단지를 API로 추가하고 매물 하나를 API로 등록한다. 매물과 첫 호가가 있음을 확인하고 매물 번호를 준다. */
    private long listingWithInterest(World w) throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        expectStatus(mvc.perform(write(put(INTEREST + complex), w.ownerA())).andReturn(), 204);
        long listing = listingIdOf(mvc.perform(register(w.ownerA(), complex, "가짜동P101")).andReturn());
        assertThat(listingRows(w.householdA())).containsExactly(listing);
        assertThat(priceCount(listing)).isEqualTo(1);
        return listing;
    }

    /** 커밋하지 않은 호가 행. 외래 키 확인이 매물 행에 for key share를 건다. */
    private static void insertPrice(HouseholdLock lock, long listingId) throws Exception {
        lock.execute("insert into asking_price (id, listing_id, amount, source, checked_on) values (nextval('asking_price_id_seq'), "
                + listingId + ", 93000, '기타', date '2026-01-02')");
    }

    /**
     * 커밋하지 않은 행을 넣을 열린 트랜잭션. HouseholdLock에 잠금 없이 여는 도우미가 없어, 장면과 무관한 가구 없는 사람의 사용자 행을 잡아 연다.
     * 어느 요청도 그 사용자 행을 건드리지 않으므로 대기 수에 들어가지 않는다.
     */
    private HouseholdLock openTransaction(World w) throws Exception {
        return HouseholdLock.holdingUser(dataSource, w.loner().userId());
    }

    /** 매물 등록 요청. 동만 바꾸고 나머지는 경계 안의 가짜 값이다. */
    private MockHttpServletRequestBuilder register(Person person, long complexId, String dong) {
        return write(post(LISTINGS), person).contentType(MediaType.APPLICATION_JSON).content(listingBody(complexId, dong));
    }

    private Callable<HttpResponse<String>> registerOnRealServer(Person person, long complexId, String dong) {
        RealServerClient server = new RealServerClient(port);
        String body = listingBody(complexId, dong);
        return () -> server.send(HttpRequest.newBuilder(server.url(LISTINGS))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", RealServerClient.ORIGIN)
                .header("Cookie", LoginClient.SESSION_COOKIE + "=" + person.cookie().getValue()));
    }

    private String listingBody(long complexId, String dong) {
        return JSON.writeValueAsString(JSON.createObjectNode().put("complexId", complexId).put("dong", dong).put("ho", "가짜호0101")
                .put("exclusiveArea", 84.97).put("address", "가짜주소 9-9").put("askingPrice", 92000).put("priceSource", "중개사무소")
                .put("checkedOn", LocalDate.ofInstant(clock.instant(), SEOUL).toString()));
    }

    /** 등록 응답이 201이고 listingId가 정수다. 그 번호를 준다. */
    private static long listingIdOf(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).as("매물 등록").isEqualTo(201);
        JsonNode id = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("listingId");
        assertThat(id.isIntegralNumber()).as("등록 응답의 listingId").isTrue();
        return id.asLong();
    }

    private static void expectStatus(MvcResult result, int status) {
        assertThat(result.getResponse().getStatus()).as(result.getRequest().getMethod() + " " + result.getRequest().getRequestURI())
                .isEqualTo(status);
    }

    private static void expectNoHousehold(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(MediaType.parseMediaType(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow())
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as("Content-Type이 application/problem+json").isTrue();
        assertThat(JSON.readTree(response.body())).isEqualTo(JSON.readTree(ResponseOrderSecurityTest.NO_HOUSEHOLD));
    }

    private List<Long> listingRows(long householdId) {
        return jdbc.sql("select id from listing where household_id = :h order by id").param("h", householdId).query(Long.class).list();
    }

    private long complexOf(long listingId) {
        return jdbc.sql("select complex_id from listing where id = :id").param("id", listingId).query(Long.class).single();
    }

    private long priceCount(long listingId) {
        return jdbc.sql("select count(*) from asking_price where listing_id = :id").param("id", listingId).query(Long.class).single();
    }

    private long householdCount(long householdId) {
        return jdbc.sql("select count(*) from household where id = :h").param("h", householdId).query(Long.class).single();
    }

    /** 잠금을 잡은 트랜잭션에서 가구의 자식 행부터 가구 행까지 지운다(research R7의 가구 삭제 순서). */
    private static void deleteHousehold(HouseholdLock lock, long householdId) throws Exception {
        lock.execute("delete from asking_price where listing_id in (select id from listing where household_id = " + householdId + ")");
        lock.execute("delete from listing where household_id = " + householdId);
        lock.execute("delete from interest_complex where household_id = " + householdId);
        lock.execute("delete from invitation where household_id = " + householdId);
        lock.execute("delete from household_member where household_id = " + householdId);
        lock.execute("delete from checklist_item where household_id = " + householdId);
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
}
