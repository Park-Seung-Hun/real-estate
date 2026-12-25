package estate.screen;

import static estate.support.Households.secure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.LoginIntegrationTest;
import estate.support.SessionRows;

/**
 * T023 US1 관심 단지 목록과 단지 추가 시트의 단지 목록(FR-003, FR-004, contracts/openapi.yaml). 관심 단지와 매물 행은 SQL로 넣는다.
 * 이름순이 번호순이나 넣은 순서와 같으면 정렬 결함이 숨으므로 단지를 섞은 순서로 만든다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class InterestComplexListTest {

    private static final String HOUSEHOLD = "/api/v1/household";
    private static final String INTEREST_LIST = "/api/v1/household/interest-complexes";
    private static final String SHEET = "/api/v1/complexes";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDate EARLY = LocalDate.of(2026, 3, 5);
    private static final LocalDate LATE = LocalDate.of(2026, 9, 12);

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;

    Households households;
    Complexes complexes;

    @BeforeEach
    void setUp() {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
    }

    @Test
    @DisplayName("US1-1: 로그인해 가구를 만든 사람과 초대로 들어온 사람의 가구 조회와 관심 단지 목록 조회가 200이다")
    void listsAreAvailableAfterLogin() throws Exception {
        World world = households.world();

        for (Person person : List.of(world.ownerA(), world.memberA())) {
            assertThat(body(person, HOUSEHOLD).path("members").size()).isEqualTo(2);
            assertThat(body(person, INTEREST_LIST).path("interestComplexes").isArray()).isTrue();
        }
    }

    @Test
    @DisplayName("US1-2 FR-003: 관심 단지는 이름 가나다순이고 매물 수는 네 상태를 모두 세며 다른 가구의 매물은 빼고 최근 실거래는 한 건이다")
    void interestListOrderCountAndLatestTrade() throws Exception {
        World world = households.world();
        long third = complexes.complex("예시마을 다단지");
        long first = complexes.complex("예시마을 가단지");
        long second = complexes.complex("예시마을 나단지");
        for (long complex : new long[] {second, third, first}) {
            complexes.interest(world.householdA(), complex);
        }
        complexes.interest(world.householdB(), first);
        complexes.listings(world.householdA(), first, 5);
        complexes.listings(world.householdA(), second, 1);
        complexes.listings(world.householdB(), first, 2);
        complexes.listings(world.householdB(), third, 3);
        complexes.trade(first, LATE, 3, "59.98", 70000, false, 1);
        complexes.trade(first, EARLY, 9, "84.97", 99000, false, 1);
        complexes.trade(second, EARLY, 4, "84.97", 80000, false, 1);
        complexes.trade(second, LATE, 5, "84.9700", 92000, false, 2);
        complexes.trade(third, EARLY, 6, "114.5", 150000, false, 1);

        for (Person person : List.of(world.ownerA(), world.memberA())) {
            JsonNode items = interestItems(person);

            assertThat(ids(items)).containsExactly(first, second, third);
            assertInterest(items.get(0), "예시마을 가단지", 5);
            assertTrade(items.get(0), LATE, "59.98", 70000, false);
            assertInterest(items.get(1), "예시마을 나단지", 1);
            assertTrade(items.get(1), LATE, "84.97", 92000, false);
            assertInterest(items.get(2), "예시마을 다단지", 0);
            assertTrade(items.get(2), EARLY, "114.50", 150000, false);
        }
    }

    @Test
    @DisplayName("US1-3 FR-003: 가장 늦은 거래가 해제 거래이면 canceled인 그 거래이고, 거래가 없는 단지는 latestTrade 필드의 값이 null이다")
    void canceledLatestTradeAndNoTrade() throws Exception {
        World world = households.world();
        long traded = complexes.complex("예시마을 가단지");
        long empty = complexes.complex("예시마을 나단지");
        complexes.interest(world.householdA(), traded);
        complexes.interest(world.householdA(), empty);
        complexes.trade(traded, LATE, 3, "59.9832", 71000, true, 1);
        complexes.trade(traded, EARLY, 4, "84.97", 90000, false, 1);

        JsonNode items = interestItems(world.ownerA());

        assertThat(ids(items)).containsExactly(traded, empty);
        assertTrade(items.get(0), LATE, "59.98", 71000, true);
        assertInterest(items.get(1), "예시마을 나단지", 0);
        assertThat(items.get(1).has("latestTrade")).isTrue();
        assertThat(items.get(1).get("latestTrade").isNull()).isTrue();
    }

    @Test
    @DisplayName("US1-4: 다른 가구에 관심 단지가 있어도 관심 단지가 없는 가구의 목록은 빈 배열이다")
    void noInterestComplexGivesEmptyArray() throws Exception {
        World world = households.world();
        long complex = complexes.complex("예시마을 가단지");
        complexes.interest(world.householdA(), complex);
        complexes.listings(world.householdB(), complex, 1);
        assertThat(ids(interestItems(world.ownerA()))).containsExactly(complex);

        JsonNode response = body(world.ownerB(), INTEREST_LIST);

        assertThat(response.path("interestComplexes").isArray()).isTrue();
        assertThat(response.path("interestComplexes").size()).isZero();
    }

    @Test
    @DisplayName("US1-5 FR-004: 시트에는 관심 단지가 아닌 단지만 이름 가나다순으로 나온다")
    void sheetHasOnlyOtherComplexesInNameOrder() throws Exception {
        World world = households.world();
        long last = complexes.complex("예시마을 라단지");
        long chosen = complexes.complex("예시마을 나단지");
        long first = complexes.complex("예시마을 가단지");
        long middle = complexes.complex("예시마을 다단지");
        complexes.interest(world.householdA(), chosen);

        JsonNode items = sheetItems(world.ownerA(), Set.of(last, chosen, first, middle));

        assertThat(ids(items)).containsExactly(first, middle, last);
        assertCandidate(items.get(0), "예시마을 가단지", 0);
        assertCandidate(items.get(1), "예시마을 다단지", 0);
        assertCandidate(items.get(2), "예시마을 라단지", 0);
    }

    @Test
    @DisplayName("US1-7 FR-004: 예전 관심 단지는 남은 매물 수가 상태와 관계없이 우리 가구 몫이고, 매물 없이 뺀 단지는 0이다")
    void sheetCountsRemainingListings() throws Exception {
        World world = households.world();
        long removedEmpty = complexes.complex("예시마을 나단지");
        long removedWithListings = complexes.complex("예시마을 가단지");
        long current = complexes.complex("예시마을 다단지");
        complexes.interest(world.householdA(), removedEmpty);
        complexes.interest(world.householdA(), removedWithListings);
        complexes.interest(world.householdA(), current);
        complexes.listings(world.householdA(), removedWithListings, 2);
        complexes.listings(world.householdA(), current, 1);
        complexes.listings(world.householdB(), removedWithListings, 3);
        complexes.listings(world.householdB(), removedEmpty, 1);
        jdbc.sql("delete from interest_complex where household_id = :h and complex_id in (:ids)")
                .param("h", world.householdA()).param("ids", List.of(removedEmpty, removedWithListings)).update();

        JsonNode items = sheetItems(world.ownerA(), Set.of(removedEmpty, removedWithListings, current));

        assertThat(ids(items)).containsExactly(removedWithListings, removedEmpty);
        assertCandidate(items.get(0), "예시마을 가단지", 2);
        assertCandidate(items.get(1), "예시마을 나단지", 0);
    }

    @Test
    @DisplayName("US1-8: 수집한 단지가 없으면 시트의 단지 목록은 빈 배열이다")
    void sheetIsEmptyWithoutComplexes() throws Exception {
        World world = households.world();

        JsonNode response = body(world.ownerA(), SHEET);

        assertThat(response.path("complexes").isArray()).isTrue();
        assertThat(response.path("complexes").size()).isZero();
        // 대조: 단지가 생기면 같은 요청에 나온다
        long complex = complexes.complex("예시마을 가단지");
        assertThat(ids(body(world.ownerA(), SHEET).path("complexes"))).containsExactly(complex);
    }

    @Test
    @DisplayName("004/FR-003 004/FR-004: 글자 수가 다른 한글 이름을 섞어도 관심 단지 목록과 단지 추가 시트의 단지 목록은 이름의 코드 포인트 순서다")
    void hangulNamesOfDifferentLengthsAreInCodePointOrder() throws Exception {
        World world = households.world();
        long hyoseong = complexes.complex("효성");
        long gang = complexes.complex("강");
        long grandVille = complexes.complex("그랜드빌");
        long garam = complexes.complex("가람");
        Set<Long> mine = Set.of(hyoseong, gang, grandVille, garam);
        for (long complex : new long[] {hyoseong, gang, grandVille, garam}) {
            complexes.interest(world.householdA(), complex);
        }

        JsonNode listed = interestItems(world.ownerA());
        // 관심 단지가 없는 가구의 시트에는 네 단지가 모두 나온다
        JsonNode sheet = sheetItems(world.ownerB(), mine);
        assertSoftly(softly -> {
            softly.assertThat(names(listed)).as("관심 단지 목록").containsExactly("가람", "강", "그랜드빌", "효성");
            softly.assertThat(names(sheet)).as("단지 추가 시트").containsExactly("가람", "강", "그랜드빌", "효성");
        });
    }

    private static List<String> names(JsonNode items) {
        List<String> names = new ArrayList<>();
        for (JsonNode item : items) {
            names.add(item.path("name").stringValue());
        }
        return names;
    }

    private static void assertInterest(JsonNode item, String name, int listingCount) {
        assertThat(item.propertyNames()).contains("complexId", "name", "listingCount", "latestTrade");
        assertThat(item.get("complexId").isIntegralNumber()).isTrue();
        assertThat(item.get("name").stringValue()).isEqualTo(name);
        assertThat(item.get("listingCount").isIntegralNumber()).isTrue();
        assertThat(item.get("listingCount").intValue()).as(name + "의 매물 수").isEqualTo(listingCount);
    }

    private static void assertTrade(JsonNode item, LocalDate dealDate, String area, long amount, boolean canceled) {
        JsonNode trade = item.path("latestTrade");
        assertThat(trade.propertyNames()).contains("dealDate", "exclusiveArea", "amount", "canceled");
        assertThat(trade.get("dealDate").stringValue()).isEqualTo(dealDate.toString());
        assertThat(trade.get("exclusiveArea").isNumber()).isTrue();
        assertThat(trade.get("exclusiveArea").decimalValue()).isEqualByComparingTo(area);
        assertThat(trade.get("amount").isIntegralNumber()).isTrue();
        assertThat(trade.get("amount").longValue()).isEqualTo(amount);
        assertThat(trade.get("canceled").isBoolean()).isTrue();
        assertThat(trade.get("canceled").booleanValue()).isEqualTo(canceled);
    }

    private static void assertCandidate(JsonNode item, String name, int remaining) {
        assertThat(item.propertyNames()).contains("complexId", "name", "remainingListingCount");
        assertThat(item.get("complexId").isIntegralNumber()).isTrue();
        assertThat(item.get("name").stringValue()).isEqualTo(name);
        assertThat(item.get("remainingListingCount").isIntegralNumber()).isTrue();
        assertThat(item.get("remainingListingCount").intValue()).as(name + "의 남은 매물 수").isEqualTo(remaining);
    }

    private JsonNode interestItems(Person person) throws Exception {
        return body(person, INTEREST_LIST).path("interestComplexes");
    }

    /** 시트의 항목 가운데 이 테스트가 넣은 단지만 응답 순서대로. */
    private JsonNode sheetItems(Person person, Set<Long> mine) throws Exception {
        var items = JSON.createArrayNode();
        for (JsonNode item : body(person, SHEET).path("complexes")) {
            if (mine.contains(item.path("complexId").longValue())) {
                items.add(item);
            }
        }
        return items;
    }

    private static List<Long> ids(JsonNode items) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode item : items) {
            ids.add(item.path("complexId").longValue());
        }
        return ids;
    }

    private JsonNode body(Person person, String path) throws Exception {
        MvcResult result = mvc.perform(secure(get(path), person)).andReturn();
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
