package estate.listing;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;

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
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * 006 US1 호가 추가와 이력 시나리오. 매물은 92,000, 네이버 부동산, 2026-11-30의 첫 호가로 등록한다.
 * 입력 형식, 확인 순서, 잠금 순서, 다른 가구의 요청은 listing/security의 테스트가 본다. 단지와 주소는 모두 가짜 값이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class AskingPriceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    World world;
    long id;
    String today;

    @BeforeEach
    void setUp() throws Exception {
        today = clock.freezeToday().toString();
        world = new Households(mvc, jdbc, sessions).world();
        id = ListingWrite.register(mvc, world.ownerA().cookie(), new Complexes(jdbc).complex("예시마을 1단지"), "예시동 123-4");
    }

    @Test
    @DisplayName("006/US1-1 006/US1-2 006/FR-001 006/FR-005: 더 늦은 날짜의 호가를 추가하면 201과 그 호가를 주고, 두 구성원의 조회에서 그 호가가 현재 호가이며 이력은 새 호가, 첫 호가의 순서다")
    void laterPriceBecomesCurrentForBothMembers() throws Exception {
        long firstId = jdbc.sql("select id from asking_price").query(Long.class).single();

        JsonNode added = add(world.ownerA(), 95000, "호갱노노", today);

        long addedId = jdbc.sql("select id from asking_price where amount = 95000").query(Long.class).single();
        assertThat(added).isEqualTo(JSON.readTree("""
                {"askingPriceId": %d, "amount": 95000, "source": "호갱노노", "checkedOn": "%s"}""".formatted(addedId, today)));
        for (Person person : List.of(world.ownerA(), world.memberA())) {
            JsonNode listing = ListingWrite.read(mvc, person.cookie(), id);
            assertThat(listing.path("askingPrice")).isEqualTo(JSON.readTree("""
                    {"amount": 95000, "source": "호갱노노", "checkedOn": "%s"}""".formatted(today)));
            assertThat(listing.path("askingPrices")).isEqualTo(JSON.readTree("""
                    [{"askingPriceId": %d, "amount": 95000, "source": "호갱노노", "checkedOn": "%s"},
                     {"askingPriceId": %d, "amount": 92000, "source": "네이버 부동산", "checkedOn": "2026-11-30"}]"""
                    .formatted(addedId, today, firstId)));
        }
    }

    @Test
    @DisplayName("006/US1-4 006/FR-001 006/FR-004 006/FR-005: 더 이른 날짜의 호가는 이력의 날짜 순서에 맞는 자리에 들어가고 현재 호가는 그대로다")
    void earlierPriceKeepsCurrent() throws Exception {
        add(world.ownerA(), 91000, "호갱노노", today);

        // 가장 이른 날짜 뒤에 가운데 날짜를 넣어 저장한 순서와 날짜 순서가 갈리게 한다
        JsonNode added = add(world.ownerA(), 90000, "직방", "2026-11-01");
        add(world.ownerA(), 97000, "중개사무소", "2026-11-15");

        JsonNode listing = ListingWrite.read(mvc, world.ownerA().cookie(), id);
        // 201 본문은 현재 호가가 아니라 방금 추가한 호가다. 이력의 맨 끝이 2026-11-01이다
        assertThat(added).isEqualTo(JSON.readTree("""
                {"askingPriceId": %d, "amount": 90000, "source": "직방", "checkedOn": "2026-11-01"}"""
                .formatted(listing.path("askingPrices").path(3).path("askingPriceId").longValue())));
        assertThat(listing.path("askingPrice")).isEqualTo(JSON.readTree("""
                {"amount": 91000, "source": "호갱노노", "checkedOn": "%s"}""".formatted(today)));
        assertThat(listing.path("askingPrices")).extracting(p -> p.path("checkedOn").asString() + " " + p.path("amount").longValue())
                .containsExactly(today + " 91000", "2026-11-30 92000", "2026-11-15 97000", "2026-11-01 90000");
    }

    @Test
    @DisplayName("006/US1-5 006/FR-004 006/FR-005: 같은 날의 호가는 나중에 저장한 것이 이력의 맨 위와 현재 호가이고, 금액과 출처와 날짜가 모두 같은 호가도 추가된다")
    void sameDayPricesPutTheLatestFirst() throws Exception {
        long first = add(world.ownerA(), 95000, "호갱노노", today).path("askingPriceId").longValue();
        long second = add(world.ownerA(), 94000, "직방", today).path("askingPriceId").longValue();
        assertThat(ListingWrite.read(mvc, world.ownerA().cookie(), id).path("askingPrice").path("amount").longValue()).isEqualTo(94000);

        long same = add(world.memberA(), 94000, "직방", today).path("askingPriceId").longValue();

        assertThat(ListingWrite.read(mvc, world.ownerA().cookie(), id).path("askingPrices"))
                .extracting(p -> p.path("askingPriceId").longValue()).hasSize(4).startsWith(same, second, first);
    }

    @Test
    @DisplayName("006/US1-7 006/FR-006: 호가가 추가되기 전에 읽은 version의 매물 수정은 204이고, version은 수정 한 번만큼만 오르며 추가한 호가가 이력에 남는다")
    void addedPriceDoesNotConflictWithOpenEdit() throws Exception {
        add(world.memberA(), 95000, "호갱노노", today);

        MvcResult updated = mvc.perform(ListingWrite.UPDATE.mock(Long.toString(id), ListingWrite.UPDATE.validBody(0))
                .cookie(world.ownerA().cookie())).andReturn();

        assertThat(updated.getResponse().getStatus()).isEqualTo(204);
        JsonNode listing = ListingWrite.read(mvc, world.ownerA().cookie(), id);
        assertThat(listing.path("version").intValue()).isOne();
        assertThat(listing.path("askingPrices")).extracting(p -> p.path("amount").longValue()).containsExactly(95000L, 92000L);
    }

    @Test
    @DisplayName("006/SC-001 006/FR-004: 늦은 날짜, 이른 날짜, 첫 호가와 같은 값으로 세 번 추가해도 그때마다 행 하나가 늘고 매물 행과 앞의 호가 행이 글자까지 그대로다")
    void addingKeepsEarlierRows() throws Exception {
        record Added(long amount, String source, String checkedOn) {
        }
        for (Added price : List.of(new Added(95000, "호갱노노", today), new Added(90000, "직방", "2026-11-01"),
                new Added(92000, "네이버 부동산", "2026-11-30"))) {
            List<String> before = ListingWrite.rows(jdbc);

            add(world.ownerA(), price.amount(), price.source(), price.checkedOn());

            assertThat(ListingWrite.rows(jdbc)).hasSize(before.size() + 1).startsWith(before.toArray(String[]::new));
        }
    }

    /** 호가 추가가 201이고 그 본문을 준다. */
    private JsonNode add(Person person, long amount, String source, String checkedOn) throws Exception {
        String body = JSON.writeValueAsString(JSON.createObjectNode().put("askingPrice", amount).put("priceSource", source)
                .put("checkedOn", checkedOn));
        MvcResult result = mvc.perform(ListingWrite.ADD_PRICE.mock(Long.toString(id), body).cookie(person.cookie())).andReturn();
        assertThat(result.getResponse().getStatus()).as("호가 추가").isEqualTo(201);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
