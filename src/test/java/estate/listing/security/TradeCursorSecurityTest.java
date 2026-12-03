package estate.listing.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.Complexes.Standard;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * T025 B10 실거래 목록 커서(research R4, contracts TradePage, FR-006, FR-007, SC-007).
 * 거래는 {@code Complexes.standard(today)}로 넣는다. 84.97 면적의 목록 거래 25건 가운데 19번째부터 23번째까지 계약일이 같아 20건 경계에 걸리고,
 * 번호 순서가 계약일 순서와 달라 번호만으로 정렬하거나 이어 읽는 구현은 통과하지 않는다.
 * 오늘은 서버의 Clock을 Asia/Seoul로 바꾼 날짜다(research R10). 로그인은 시계를 옮기기 전에 하고, 시계는 앞으로만 옮긴다(세션 만료 계산에 쓰이므로).
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class TradeCursorSecurityTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    Complexes complexes;
    Person person;

    @BeforeEach
    void setUp() throws Exception {
        Households households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        person = households.newPerson();
        households.createHousehold(person);
    }

    /** 시계를 지금 시각에 멈추고 그 한국 날짜를 준다(테스트 도중 날짜가 넘어가지 않게). */
    private LocalDate freezeToday() {
        Instant now = clock.instant();
        clock.freezeAt(now);
        return LocalDate.ofInstant(now, SEOUL);
    }

    @Test
    @DisplayName("T025 B10 FR-006 004/SC-007: limit을 1부터 25까지와 50으로 바꿔 끝까지 이어 받아도 거래 번호가 계약일과 번호의 내림차순 그대로 겹치거나 빠지지 않고, 마지막 페이지에서만 nextCursor가 null이다")
    void pagesCoverAllWithoutOverlap() throws Exception {
        Standard s = complexes.standard(freezeToday());
        List<Integer> limits = new ArrayList<>(IntStream.rangeClosed(1, 25).boxed().toList());
        limits.add(50);

        for (int limit : limits) {
            List<Long> received = new ArrayList<>();
            String cursor = null;
            int pages = 0;
            do {
                JsonNode page = page(s.complexId(), "84.97", String.valueOf(limit), cursor);
                pages++;
                JsonNode items = page.path("items");
                assertThat(items.isArray()).isTrue();
                assertThat(page.has("nextCursor")).as("nextCursor는 늘 있는 필드").isTrue();
                JsonNode next = page.path("nextCursor");
                if (next.isNull()) {
                    cursor = null;
                } else {
                    assertThat(next.isString()).as("limit %d의 %d쪽 nextCursor", limit, pages).isTrue();
                    assertThat(items).as("다음이 있는 페이지는 limit만큼 찬다(limit %d, %d쪽)", limit, pages).hasSize(limit);
                    cursor = next.asString();
                }
                items.forEach(item -> received.add(item.path("tradeId").longValue()));
                assertThat(pages).as("limit %d에서 페이지가 끝나지 않는다", limit).isLessThanOrEqualTo(25);
            } while (cursor != null);

            assertThat(received).as("limit %d로 끝까지 이어 받은 거래 번호", limit).containsExactlyElementsOf(s.listed84());
            assertThat(pages).as("limit %d의 페이지 수(마지막이 꽉 차도 빈 페이지를 하나 더 두지 않는다)", limit)
                    .isEqualTo((25 + limit - 1) / limit);
        }
    }

    @Test
    @DisplayName("T025 B10 FR-006 FR-007: 20건씩 받으면 같은 계약일이 걸린 경계에서 두 페이지가 20건과 5건으로 나뉘고, 건수 0과 5년보다 오래된 거래는 없으며, 건수 2 거래는 한 항목에 sameKeyCount 2이고 해제 거래는 canceled다")
    void twentyPerPageWithCounts() throws Exception {
        Standard s = complexes.standard(freezeToday());
        List<Long> listed = s.listed84();

        JsonNode first = page(s.complexId(), "84.97", "20", null);
        assertThat(ids(first)).containsExactlyElementsOf(listed.subList(0, 20));
        assertThat(first.path("items").get(18).path("dealDate").asString()).as("20건 경계의 앞뒤 거래가 같은 계약일이어야 경계 확인이 된다")
                .isEqualTo(first.path("items").get(19).path("dealDate").asString());
        assertThat(first.path("nextCursor").isString()).isTrue();

        JsonNode second = page(s.complexId(), "84.97", "20", first.path("nextCursor").asString());
        assertThat(ids(second)).containsExactlyElementsOf(listed.subList(20, 25));
        assertThat(second.has("nextCursor")).isTrue();
        assertThat(second.path("nextCursor").isNull()).as("마지막 페이지의 nextCursor는 null").isTrue();

        List<JsonNode> all = new ArrayList<>();
        first.path("items").forEach(all::add);
        second.path("items").forEach(all::add);
        assertThat(all).extracting(item -> item.path("tradeId").longValue())
                .as("건수 0 거래와 5년보다 오래된 거래는 목록에 없다").doesNotContain(s.countZero(), s.old());
        for (JsonNode item : all) {
            long id = item.path("tradeId").longValue();
            assertThat(item.path("sameKeyCount").isIntegralNumber()).isTrue();
            assertThat(item.path("sameKeyCount").intValue()).as("거래 %d의 sameKeyCount", id).isEqualTo(id == s.countTwo() ? 2 : 1);
            assertThat(item.path("canceled").isBoolean()).isTrue();
            assertThat(item.path("canceled").booleanValue()).as("거래 %d의 canceled", id).isEqualTo(id == s.canceled());
        }
    }

    @Test
    @DisplayName("T025 B10 FR-006 004/SC-007: 첫 페이지를 받은 뒤 더 늦은 계약일 거래와 커서와 같은 계약일의 새 거래를 넣어도 다음 페이지는 남은 5건 그대로이고, 새로 연 목록에는 두 거래가 있다")
    void insertBetweenPagesDoesNotRepeat() throws Exception {
        LocalDate today = freezeToday();
        Standard s = complexes.standard(today);
        List<Long> listed = s.listed84();

        JsonNode first = page(s.complexId(), "84.97", "20", null);
        assertThat(ids(first)).containsExactlyElementsOf(listed.subList(0, 20));
        LocalDate cursorDate = LocalDate.parse(first.path("items").get(19).path("dealDate").asString());
        // 수집이 두 페이지 사이에 넣은 거래: 이미 받은 어느 거래보다 늦은 계약일과, 커서와 같은 계약일이면서 번호가 더 큰 것
        long later = complexes.trade(s.complexId(), today, 40, "84.97", 95000, false, 1);
        long sameDay = complexes.trade(s.complexId(), cursorDate, 41, "84.97", 96000, false, 1);

        JsonNode second = page(s.complexId(), "84.97", "20", first.path("nextCursor").asString());
        assertThat(ids(second)).as("이미 받은 거래가 밀려 다시 나오지 않고 새 거래도 커서 앞이라 나오지 않는다")
                .containsExactlyElementsOf(listed.subList(20, 25));
        assertThat(second.path("nextCursor").isNull()).isTrue();

        // 대조: 넣은 두 거래는 목록 조건에 맞는 거래다
        assertThat(ids(page(s.complexId(), "84.97", "50", null))).contains(later, sameDay).hasSize(27);
    }

    @Test
    @DisplayName("T025 B10 R4: 전용면적 59.98 목록에 59.98 거래와 59.9832 거래가 계약일 내림차순으로 함께 나오고 84.97 거래는 없다")
    void roundedAreasShareOneList() throws Exception {
        Standard s = complexes.standard(freezeToday());

        JsonNode page = page(s.complexId(), "59.98", "20", null);

        assertThat(ids(page)).containsExactly(s.plain5998(), s.rounded5998());
        assertThat(page.path("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("T025 B10 R10: 한국 시간 23시 30분에는 오늘에서 5년 전 날 거래가 들어가고 그 전날 거래는 빠지며, UTC로는 아직 같은 날인 다음 날 0시 30분에는 한 날씩 밀린다")
    void fiveYearBoundaryUsesSeoulDate() throws Exception {
        // 시계를 앞으로만 옮기도록 내일(한국 날짜)을 기준으로 둔다
        LocalDate day = LocalDate.ofInstant(clock.instant(), SEOUL).plusDays(1);
        long complex = complexes.complex("예시마을 4단지");
        long nextDayEdge = complexes.trade(complex, day.plusDays(1).minusYears(5), 3, "84.97", 80000, false, 1);
        long dayEdge = complexes.trade(complex, day.minusYears(5), 2, "84.97", 80000, false, 1);
        // 두 시각 모두에서 빠지는 거래(5년보다 하루 이상 앞섬)
        complexes.trade(complex, day.minusYears(5).minusDays(1), 1, "84.97", 80000, false, 1);

        Instant lateEvening = ZonedDateTime.of(day, LocalTime.of(23, 30), SEOUL).toInstant();
        clock.freezeAt(lateEvening);
        assertThat(ids(page(complex, "84.97", "50", null))).as("오늘이 %s이면 %s부터", day, day.minusYears(5))
                .containsExactly(nextDayEdge, dayEdge);

        Instant afterMidnight = ZonedDateTime.of(day.plusDays(1), LocalTime.of(0, 30), SEOUL).toInstant();
        assertThat(LocalDate.ofInstant(afterMidnight, ZoneId.of("UTC"))).as("UTC 날짜는 아직 %s", day).isEqualTo(day);
        clock.freezeAt(afterMidnight);
        assertThat(ids(page(complex, "84.97", "50", null))).as("한국 날짜가 %s이면 %s부터", day.plusDays(1), day.plusDays(1).minusYears(5))
                .containsExactly(nextDayEdge);
    }

    @Test
    @DisplayName("T025 B10 B6 R2 R4: area 없음과 틀린 형식, limit 0과 51과 숫자 아님, 형식이 틀린 cursor는 400 VALIDATION_FAILED이고 pointer는 질의 값 이름이며, 경계 안의 값은 200이다")
    void invalidQueryIsValidationFailed() throws Exception {
        Standard s = complexes.standard(freezeToday());
        long c = s.complexId();

        // 경계 안: contracts의 area pattern(정수 1~3자리, 소수 0~2자리)과 limit 1~50
        for (String area : new String[] {"84.97", "84.9", "60", "1"}) {
            expectOk(c, area, "20", null);
        }
        for (String limit : new String[] {"1", "50"}) {
            expectOk(c, "84.97", limit, null);
        }
        assertThat(ids(page(c, "84.97", "1", null))).containsExactly(s.listed84().getFirst());
        assertThat(ids(page(c, "84.97", "50", null))).hasSize(25);

        expectInvalid(c, null, "20", null, "area");
        for (String area : new String[] {"", "abc", "84.97abc", "-84.97", "59.983", "84.970", "1000", "1e2", "84,97"}) {
            expectInvalid(c, area, "20", null, "area");
        }
        for (String limit : new String[] {"0", "51", "abc", "1.5", "-1"}) {
            expectInvalid(c, "84.97", limit, null, "limit");
        }
        for (String cursor : new String[] {"!!!", "abc", b64("2026-08-02"), b64("2026-08-02_abc"), b64("2026-13-02_1"), b64("abc_1")}) {
            expectInvalid(c, "84.97", "20", cursor, "cursor");
        }
    }

    private void expectOk(long complexId, String area, String limit, String cursor) throws Exception {
        MvcResult result = mvc.perform(request(complexId, area, limit, cursor)).andReturn();
        assertThat(result.getResponse().getStatus()).as("area=%s limit=%s", area, limit).isEqualTo(200);
    }

    private void expectInvalid(long complexId, String area, String limit, String cursor, String pointer) throws Exception {
        MvcResult result = mvc.perform(request(complexId, area, limit, cursor)).andReturn();
        String label = "area=" + area + " limit=" + limit + " cursor=" + cursor;
        assertThat(result.getResponse().getStatus()).as(label).isEqualTo(400);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .as(label).isTrue();
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("code").asString()).as(label).isEqualTo("VALIDATION_FAILED");
        assertThat(body.path("errors")).as(label).hasSize(1);
        // errors[0].detail 문구는 문서가 정하지 않아 비교하지 않는다
        assertThat(body.path("errors").get(0).path("pointer").asString()).as(label).isEqualTo(pointer);
    }

    private JsonNode page(long complexId, String area, String limit, String cursor) throws Exception {
        MvcResult result = mvc.perform(request(complexId, area, limit, cursor)).andReturn();
        assertThat(result.getResponse().getStatus()).as("area=%s limit=%s cursor=%s", area, limit, cursor).isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private MockHttpServletRequestBuilder request(long complexId, String area, String limit, String cursor) {
        MockHttpServletRequestBuilder builder = https(get("/api/v1/complexes/" + complexId + "/trades")).cookie(person.cookie());
        if (area != null) {
            builder.param("area", area);
        }
        if (limit != null) {
            builder.param("limit", limit);
        }
        if (cursor != null) {
            builder.param("cursor", cursor);
        }
        return builder;
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("tradeId").longValue()));
        return ids;
    }

    private static String b64(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequestBuilder https(MockHttpServletRequestBuilder builder) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        });
    }
}
