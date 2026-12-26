package estate.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import estate.notification.application.TradeAlertJudge;
import estate.notification.port.TradeChange;
import estate.notification.port.TradeChangeSource;
import estate.support.Complexes;
import estate.support.Complexes.Delivery;
import estate.support.GoogleAccount;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * 거래 변경 수신 어댑터의 SQL 조건과 거래 알림 판정의 조건이 같은 이력을 고르는지 비교한다(핵심 흐름의 "알림 발송기" 테스트, research R4).
 * 경우마다 단지, 사람, 거래, 이력을 따로 둔다. 한 단지에 조건을 만족하는 다른 사람이 있으면 두 구현의 차이가 가려진다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class TradeAlertCandidatesTest {

    static final Instant NOW = Instant.parse("2026-12-14T03:00:00.123456Z");
    /** 따로 정하지 않은 이력의 수집 시각. */
    static final Instant OBSERVED = NOW.minus(Duration.ofDays(1));
    static final Instant DAY_BEFORE = OBSERVED.minus(Duration.ofDays(1));
    static final Instant HOUR_AFTER = OBSERVED.plus(Duration.ofHours(1));
    static final Instant THREE_DAYS_AGO = NOW.minus(Duration.ofDays(3));

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;
    @Autowired
    TradeChangeSource source;
    @Autowired
    TradeAlertJudge judge;

    Households households;
    Complexes complexes;
    /** 이 테스트가 만든 거래 번호와 경우의 이름. */
    final Map<Long, String> cases = new HashMap<>();

    @BeforeEach
    void setUp() {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
    }

    /** 알림이 될 이력 하나: 경우의 이름과 발송 기록의 종류. */
    private record Alert(String name, String kind) {
    }

    @Test
    @DisplayName("009/FR-002 009/FR-003 009/FR-004 009/FR-005 009/FR-008 009/SC-002 009/US1-5 009/US1-7: "
            + "어댑터가 반환한 이력과 판정이 행을 만든 이력이 모두 기대한 이력과 같고, 판정 뒤 어댑터는 비어 있다")
    void adapterAndJudgePickTheSameChanges() throws Exception {
        change("조건을 만족하는 신규", satisfied(OBSERVED), "신규", OBSERVED);
        change("조건을 만족하는 해제", satisfied(OBSERVED), "해제", OBSERVED);
        change("끈 사람", interestOf(households.newPerson(), DAY_BEFORE, DAY_BEFORE, null), "신규", OBSERVED);
        change("켠 시각이 이력보다 뒤", interestOf(households.newPerson(), DAY_BEFORE, DAY_BEFORE, HOUR_AFTER), "신규", OBSERVED);
        change("이력 뒤에 들어온 구성원", interestWithLateMember(), "신규", OBSERVED);
        change("이력 뒤에 관심 단지로 둔 가구", interestOf(households.newPerson(), DAY_BEFORE, HOUR_AFTER, DAY_BEFORE), "신규", OBSERVED);
        observedAgain("다시 보인 키", 1, OBSERVED.minus(Duration.ofHours(1)));
        observedAgain("건수가 늘어난 기존 키", 2, NOW.minus(Duration.ofDays(30)));
        change("등기", satisfied(OBSERVED), "등기", OBSERVED);
        change("사라짐", satisfied(OBSERVED), "사라짐", OBSERVED);
        Person alreadyRecorded = households.newPerson();
        long recorded = change("이미 발송 기록이 있는 조합", interestOf(alreadyRecorded, DAY_BEFORE, DAY_BEFORE, DAY_BEFORE), "신규", OBSERVED);
        complexes.delivery(alreadyRecorded.userId(), recorded, "거래 신규", HOUR_AFTER, HOUR_AFTER);
        Person recordedAsOtherKind = households.newPerson();
        long otherKind = change("다른 종류의 발송 기록만 있는 조합",
                interestOf(recordedAsOtherKind, DAY_BEFORE, DAY_BEFORE, DAY_BEFORE), "신규", OBSERVED);
        complexes.delivery(recordedAsOtherKind.userId(), otherKind, "거래 해제", HOUR_AFTER, HOUR_AFTER);
        Person recordedForOtherTrade = households.newPerson();
        long twoTrades = interestOf(recordedForOtherTrade, DAY_BEFORE, DAY_BEFORE, DAY_BEFORE);
        long sent = change("같은 사람에게 이미 발송 기록이 있는 거래", twoTrades, "신규", OBSERVED);
        complexes.delivery(recordedForOtherTrade.userId(), sent, "거래 신규", HOUR_AFTER, HOUR_AFTER);
        cases.put(complexes.changedTrade(twoTrades, "신규", 91000, OBSERVED), "다른 거래의 같은 종류 발송 기록만 있는 사람");
        change("검증되지 않은 사람", interestOf(unverifiedPerson(), DAY_BEFORE, DAY_BEFORE, DAY_BEFORE), "신규", OBSERVED);
        Instant fourDaysAgo = NOW.minus(Duration.ofDays(4));
        change("3일이 지난 이력", satisfied(fourDaysAgo), "신규", fourDaysAgo);

        change("정확히 3일", satisfied(THREE_DAYS_AGO), "신규", THREE_DAYS_AGO);
        Instant microOlder = THREE_DAYS_AGO.minus(1, ChronoUnit.MICROS);
        change("3일보다 1마이크로초 오래됨", satisfied(microOlder), "신규", microOlder);
        change("추가 시각이 수집 시각과 같음", interestOf(households.newPerson(), DAY_BEFORE, OBSERVED, DAY_BEFORE), "신규", OBSERVED);
        change("들어온 시각이 수집 시각과 같음", interestOf(households.newPerson(), OBSERVED, DAY_BEFORE, DAY_BEFORE), "신규", OBSERVED);
        change("켠 시각이 수집 시각과 같음", interestOf(households.newPerson(), DAY_BEFORE, DAY_BEFORE, OBSERVED), "신규", OBSERVED);
        clock.freezeAt(NOW);
        Set<Alert> expected = Set.of(new Alert("조건을 만족하는 신규", "거래 신규"), new Alert("조건을 만족하는 해제", "거래 해제"),
                new Alert("정확히 3일", "거래 신규"), new Alert("다른 종류의 발송 기록만 있는 조합", "거래 신규"),
                new Alert("다른 거래의 같은 종류 발송 기록만 있는 사람", "거래 신규"));
        List<TradeChange> histories = histories();
        assertThat(histories).as("경우마다 이력 하나").hasSize(21);

        // 판정이 만든 행이 어댑터의 결과를 비우므로 어댑터를 먼저 읽는다
        Set<Alert> fromAdapter = adapterChanges().stream()
                .map(c -> new Alert(cases.get(c.tradeId()), "거래 " + c.changeType())).collect(Collectors.toSet());
        List<Delivery> before = complexes.deliveries();
        int created = judge.judge(histories, NOW);
        List<Delivery> added = complexes.deliveries().stream().filter(row -> !before.contains(row)).toList();

        assertThat(fromAdapter).as("어댑터가 반환한 이력").isEqualTo(expected);
        assertThat(added.stream().map(row -> new Alert(cases.get(row.tradeId()), row.kind())).collect(Collectors.toSet()))
                .as("판정이 행을 만든 이력").isEqualTo(expected);
        assertThat(created).as("judge의 반환").isEqualTo(added.size());
        assertThat(adapterChanges()).as("판정 뒤 어댑터가 반환한 이력").isEmpty();
    }

    @Test
    @DisplayName("009/SC-002 009/FR-008: 두 사람 가운데 한 명만 발송 기록이 있는 이력은 어댑터가 반환하고, 판정은 나머지 한 명의 행만 만든다")
    void changeWithOneRecipientLeftIsReturned() throws Exception {
        Person owner = households.newPerson();
        long complex = interestOf(owner, DAY_BEFORE, DAY_BEFORE, DAY_BEFORE);
        Person member = households.addMember(owner);
        households.joinedAt(member, DAY_BEFORE);
        households.tradeAlertOnAt(member, DAY_BEFORE);
        long trade = change("한 명만 발송 기록이 있음", complex, "신규", OBSERVED);
        long existing = complexes.delivery(owner.userId(), trade, "거래 신규", HOUR_AFTER, HOUR_AFTER);
        clock.freezeAt(NOW);

        List<TradeChange> changes = adapterChanges();
        assertThat(changes).containsExactly(new TradeChange(trade, complex, "신규", OBSERVED, OBSERVED));

        assertThat(judge.judge(changes, NOW)).isEqualTo(1);
        assertThat(complexes.deliveries()).filteredOn(row -> row.id() != existing).singleElement().satisfies(row -> {
            assertThat(row.userId()).as("발송 기록이 없던 사람").isEqualTo(member.userId());
            assertThat(row.tradeId()).isEqualTo(trade);
            assertThat(row.kind()).isEqualTo("거래 신규");
            assertThat(row.createdAt()).isEqualTo(NOW);
            assertThat(row.sentAt()).isNull();
        });
    }

    @Test
    @DisplayName("009/FR-008: 같은 이력을 다시 판정해도 예외가 없고 발송 기록이 그대로다")
    void judgingAgainCreatesNothing() throws Exception {
        change("조건을 만족하는 신규", satisfied(OBSERVED), "신규", OBSERVED);
        clock.freezeAt(NOW);
        List<TradeChange> histories = histories();
        assertThat(judge.judge(histories, NOW)).as("첫 판정").isEqualTo(1);
        List<Delivery> first = complexes.deliveries();
        assertThat(first).hasSize(1);

        assertThat(judge.judge(histories, NOW)).as("두 번째 판정").isZero();

        assertThat(complexes.deliveries()).isEqualTo(first);
    }

    /** 세 시각이 모두 수집 시각보다 하루 앞인 새 사람의 관심 단지. */
    private long satisfied(Instant observedAt) throws Exception {
        Instant before = observedAt.minus(Duration.ofDays(1));
        return interestOf(households.newPerson(), before, before, before);
    }

    /** 이 사람의 새 가구가 관심 단지로 둔 새 단지. tradeAlertOnAt이 null이면 꺼짐이다. */
    private long interestOf(Person person, Instant joinedAt, Instant addedAt, Instant tradeAlertOnAt) throws Exception {
        long household = households.createHousehold(person);
        households.joinedAt(person, joinedAt);
        households.tradeAlertOnAt(person, tradeAlertOnAt);
        long complex = complexes.complex("예시마을 1단지");
        complexes.interest(household, complex, addedAt);
        return complex;
    }

    /** owner는 거래 알림을 껐고, 나머지 조건을 만족하는 구성원이 이력 뒤에 들어온 가구의 관심 단지. */
    private long interestWithLateMember() throws Exception {
        Person owner = households.newPerson();
        long complex = interestOf(owner, DAY_BEFORE, DAY_BEFORE, null);
        Person member = households.addMember(owner);
        households.joinedAt(member, HOUR_AFTER);
        households.tradeAlertOnAt(member, DAY_BEFORE);
        return complex;
    }

    private Person unverifiedPerson() throws Exception {
        String id = UUID.randomUUID().toString();
        return households.newPerson(GoogleAccount.of("unverified-" + id, "unverified-" + id + "@example.com").withEmailVerified(false));
    }

    /** 처음 발견한 시각과 수집 시각이 같은 거래와 이력 하나. */
    private long change(String name, long complexId, String changeType, Instant at) {
        long trade = complexes.changedTrade(complexId, changeType, 90000, at);
        cases.put(trade, name);
        return trade;
    }

    /** 처음 발견한 시각보다 뒤인 OBSERVED에 신규 이력이 생긴 거래. 나머지 조건은 만족한다. */
    private void observedAgain(String name, int sameKeyCount, Instant firstSeenAt) throws Exception {
        long trade = complexes.trade(satisfied(OBSERVED), LocalDate.of(2026, 11, 10), 7, "84.97", 90000, false, sameKeyCount, firstSeenAt);
        complexes.history(trade, "신규", OBSERVED);
        cases.put(trade, name);
    }

    /** 어댑터가 반환한 이력 가운데 이 테스트가 만든 거래의 것. */
    private List<TradeChange> adapterChanges() {
        return source.changes(NOW).stream().filter(c -> cases.containsKey(c.tradeId())).toList();
    }

    /** 이 테스트가 만든 거래의 모든 이력. 조건을 걸지 않는다. */
    private List<TradeChange> histories() {
        return jdbc.sql("""
                select h.trade_id, t.complex_id, h.change_type, h.observed_at, t.first_seen_at
                from trade_history h join trade t on t.id = h.trade_id
                where h.trade_id in (:ids) order by h.id""")
                .param("ids", cases.keySet())
                .query((rs, n) -> new TradeChange(rs.getLong("trade_id"), rs.getLong("complex_id"), rs.getString("change_type"),
                        rs.getTimestamp("observed_at").toInstant(), rs.getTimestamp("first_seen_at").toInstant()))
                .list();
    }
}
