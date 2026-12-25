package estate.listing.security;

import static estate.support.Households.write;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.common.crypto.ColumnCipher;
import estate.support.Complexes;
import estate.support.FakePhotoStore;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;
import estate.support.VisitPhotos;
import estate.support.VisitPhotos.Photo;

/**
 * T037 B4(research R7, data-model.md 삭제와 보존, FR-022): owner가 가구를 삭제하면 그 가구의 interest_complex, listing, asking_price 행이 없어지고
 * 같은 단지를 관심 단지로 둔 다른 가구의 행과 complex, trade 행은 값까지 그대로다. 관심 단지와 매물은 API로 만든다.
 * 가구 삭제는 재인증 대상이라 로그인 직후(5분 안)에 보내고 시계를 옮기지 않는다(002 HouseholdDeletionCascadeSecurityTest와 같음).
 * T047 B4(FR-020): 매물 삭제는 그 매물과 그 호가 행만 지우고 관심 단지와 다른 매물은 남긴다.
 * 007 B6(매물 삭제 몫): 요청한 사람이 작성하지 않은 임장 기록이 있는 매물의 삭제는 거절하고, 없으면 그 매물의 기록과 체크 결과까지 지운다(007 FR-017, research R9).
 * 008 B6(기록 삭제와 매물 삭제 몫): 삭제한 기록의 사진 행과 파일만 없어지고, 거절된 삭제는 둘 다 남긴다(008 FR-015, research R6).
 * 사진은 VisitPhotos로 바로 넣고 짝 표식은 이 데이터베이스의 것이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class DeleteCascadeSecurityTest {

    static final String INTEREST = "/api/v1/household/interest-complexes/";
    static final String LISTINGS = "/api/v1/household/listings";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // specs/007-visit-log/contracts/openapi.yaml의 ListingHasOthersVisitLog 예시
    static final String LISTING_HAS_OTHERS_VISIT_LOG = """
            {"type": "https://example.com/problems/listing-has-others-visit-log", "title": "다른 구성원의 기록이 있는 매물입니다", "status": 409,
             "detail": "다른 구성원의 기록이 있어 지울 수 없습니다", "code": "LISTING_HAS_OTHERS_VISIT_LOG"}""";
    private static final LocalDate VISITED_ON = LocalDate.of(2026, 10, 18);

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;
    @Autowired
    FakePhotoStore store;
    @Autowired
    ColumnCipher cipher;

    World w;
    Complexes complexes;

    @BeforeEach
    void setUp() throws Exception {
        w = new Households(mvc, jdbc, sessions).world();
        complexes = new Complexes(jdbc);
    }

    @Test
    @DisplayName("T037 B4 R7 FR-022: 가구 A와 B가 같은 단지를 관심 단지로 두고 매물을 등록했을 때 가구 A를 삭제하면 A의 관심 단지, 매물, 호가 행만 없어지고 B의 행과 단지, 실거래 행은 값까지 그대로다")
    void deleteRemovesOnlyThatHouseholdsListingRows() throws Exception {
        long shared = complexes.complex("예시마을 1단지");
        long onlyA = complexes.complex("예시마을 2단지");
        complexes.trade(shared, LocalDate.of(2025, 3, 2), 7, "84.97", 90000, false, 1);
        complexes.trade(onlyA, LocalDate.of(2025, 4, 3), 8, "59.98", 70000, true, 1);
        addInterest(w.ownerA(), shared);
        addInterest(w.ownerA(), onlyA);
        addInterest(w.ownerB(), shared);
        // 가구 A에는 매물이 둘이라 여러 매물 행을 잠그고 지우는 경로를 지난다
        long a1 = register(w.ownerA(), shared, "가짜동A101", "가짜호A1203", "가짜주소A 1-1", 92000);
        long a2 = register(w.memberA(), onlyA, "가짜동A202", null, "가짜주소A 2-2", 81000);
        long b1 = register(w.ownerB(), shared, "가짜동B303", "가짜호B0405", "가짜주소B 3-3", 93000);

        Snapshot before = snapshot(List.of(shared, onlyA));
        String a = Long.toString(w.householdA());
        assertThat(before.interests()).as("가구 A의 관심 단지 행이 있었다")
                .filteredOn(row -> row.get("household_id").toString().equals(a))
                .extracting(row -> row.get("complex_id")).containsExactlyInAnyOrder(shared, onlyA);
        assertThat(before.listings()).as("가구 A의 매물 행이 있었다")
                .filteredOn(row -> row.get("household_id").toString().equals(a))
                .extracting(row -> row.get("id")).containsExactlyInAnyOrder(a1, a2);
        assertThat(before.prices()).as("가구 A의 매물마다 호가 행이 있었다")
                .extracting(row -> row.get("listing_id")).containsExactlyInAnyOrder(a1, a2, b1);

        deleteHousehold(w.ownerA());

        Snapshot after = snapshot(List.of(shared, onlyA));
        assertThat(after.interests()).as("가구 A의 관심 단지 행만 없어지고 가구 B의 행은 added_at까지 그대로")
                .isEqualTo(before.interests().stream().filter(row -> !row.get("household_id").toString().equals(a)).toList())
                .isNotEmpty();
        assertThat(after.listings()).as("가구 A의 매물 행만 없어지고 가구 B의 매물은 암호문까지 그대로")
                .isEqualTo(before.listings().stream().filter(row -> !row.get("household_id").toString().equals(a)).toList())
                .isNotEmpty();
        assertThat(after.prices()).as("가구 A 매물의 호가 행만 없어지고 가구 B 매물의 호가는 그대로")
                .isEqualTo(before.prices().stream().filter(row -> ((Number) row.get("listing_id")).longValue() == b1).toList())
                .isNotEmpty();
        assertThat(after.complexes()).as("단지 행이 그대로(가구 A만의 관심 단지 포함)").isEqualTo(before.complexes()).hasSize(2);
        assertThat(after.trades()).as("실거래 행이 그대로").isEqualTo(before.trades()).hasSize(2);
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T037 B4 R7 FR-022: 매물 없이 관심 단지만 있는 가구 A를 삭제하면 204이고 A의 관심 단지 행이 없어지며 같은 단지를 둔 가구 B의 행은 그대로다")
    void deleteRemovesInterestOnlyHousehold() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        addInterest(w.ownerA(), complex);
        addInterest(w.ownerB(), complex);
        List<Map<String, Object>> interests = interestRows();
        assertThat(interests).as("가구 A와 B의 관심 단지 행이 있었다")
                .extracting(row -> row.get("household_id")).containsExactlyInAnyOrder(w.householdA(), w.householdB());

        deleteHousehold(w.ownerA());

        assertThat(interestRows()).as("가구 A의 행만 없어지고 가구 B의 행은 added_at까지 그대로")
                .isEqualTo(interests.stream().filter(row -> ((Number) row.get("household_id")).longValue() == w.householdB()).toList())
                .hasSize(1);
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T047 B4 R7 004/FR-020: 매물 하나를 삭제하면 204이고 그 매물과 그 호가 행만 없어지며, 같은 단지의 같은 가구 다른 매물과 다른 가구 매물, 그 호가, 관심 단지 행(added_at 포함), 단지와 실거래 행은 값까지 그대로다")
    void deleteListingRemovesOnlyThatListingAndItsPrices() throws Exception {
        long shared = complexes.complex("예시마을 1단지");
        long onlyA = complexes.complex("예시마을 2단지");
        complexes.trade(shared, LocalDate.of(2025, 3, 2), 7, "84.97", 90000, false, 1);
        long target = register(w.ownerA(), shared, "가짜동A111", "가짜호A1111", "가짜주소A 1-1", 92000);
        long sameComplex = register(w.memberA(), shared, "가짜동A222", null, "가짜주소A 2-2", 81000);
        long otherComplex = register(w.ownerA(), onlyA, "가짜동A333", "가짜호A3333", "가짜주소A 3-3", 70000);
        long otherHousehold = register(w.ownerB(), shared, "가짜동B444", "가짜호B4444", "가짜주소B 4-4", 93000);
        // 매물마다 호가 행을 둘로 늘려, 대상 매물의 호가를 모두 지우는지와 다른 매물의 호가를 건드리지 않는지를 함께 본다
        jdbc.sql("""
                insert into asking_price (id, listing_id, amount, source, checked_on)
                select nextval('asking_price_id_seq'), id, 50000, '기타', date '2026-11-01' from listing order by id""").update();

        Snapshot before = snapshot(List.of(shared, onlyA));
        assertThat(before.listings()).extracting(row -> row.get("id"))
                .containsExactlyInAnyOrder(target, sameComplex, otherComplex, otherHousehold);
        assertThat(before.prices()).as("매물마다 호가 행이 둘").hasSize(8)
                .filteredOn(row -> ((Number) row.get("listing_id")).longValue() == target).hasSize(2);
        assertThat(before.interests()).as("가구 A의 관심 단지 둘과 가구 B의 관심 단지 하나")
                .extracting(row -> row.get("household_id") + "/" + row.get("complex_id"))
                .containsExactlyInAnyOrder(w.householdA() + "/" + shared, w.householdA() + "/" + onlyA, w.householdB() + "/" + shared);

        assertThat(mvc.perform(write(delete(LISTINGS + "/" + target), w.memberA())).andReturn().getResponse().getStatus())
                .as("매물 삭제").isEqualTo(204);

        Snapshot after = snapshot(List.of(shared, onlyA));
        assertThat(after.listings()).as("대상 매물 행만 없어지고 나머지 매물은 암호문까지 그대로")
                .isEqualTo(before.listings().stream().filter(row -> ((Number) row.get("id")).longValue() != target).toList())
                .hasSize(3);
        assertThat(after.prices()).as("대상 매물의 호가 행만 없어지고 다른 매물의 호가는 그대로")
                .isEqualTo(before.prices().stream().filter(row -> ((Number) row.get("listing_id")).longValue() != target).toList())
                .hasSize(6);
        assertThat(after.interests()).as("관심 단지 행은 added_at까지 그대로").isEqualTo(before.interests());
        assertThat(after.complexes()).isEqualTo(before.complexes()).hasSize(2);
        assertThat(after.trades()).isEqualTo(before.trades()).hasSize(1);
    }

    @Test
    @DisplayName("007/FR-017 007/SC-003 007/US4-1: 내 기록과 함께 다른 구성원의 기록이나 작성자가 비워진 기록이 있는 매물의 삭제는 owner와 member 모두 계약 예시와 같은 409 LISTING_HAS_OTHERS_VISIT_LOG이고 매물, 호가, 모든 기록과 체크 결과가 그대로다")
    void othersVisitLogBlocksDeletion() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        VisitLogs logs = new VisitLogs(jdbc);
        long memberLog = listingWithLogs(complex, w.ownerA(), w.memberA());
        long ownerLog = listingWithLogs(complex, w.memberA(), w.ownerA());
        long leftLogForOwner = listingWithLogs(complex, w.ownerA(), null);
        long leftLogForMember = listingWithLogs(complex, w.memberA(), null);

        expectBlocked(logs, w.ownerA(), memberLog);
        expectBlocked(logs, w.memberA(), ownerLog);
        expectBlocked(logs, w.ownerA(), leftLogForOwner);
        expectBlocked(logs, w.memberA(), leftLogForMember);
    }

    @Test
    @DisplayName("007/FR-017 007/US4-2: 내 기록 둘만 있는 매물과 기록이 없는 매물의 삭제는 204이고 그 매물, 호가, 기록과 체크 결과가 없어지며, 같은 가구의 다른 매물과 다른 가구의 매물, 그 호가와 기록, 관심 단지 행은 값까지 그대로다")
    void deleteListingRemovesOwnVisitLogs() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        VisitLogs logs = new VisitLogs(jdbc);
        long target = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 1-1");
        VisitLogs.create(mvc, w.memberA().cookie(), target, VisitLogs.body(VISITED_ON, List.of(), "가짜 메모 하나", 4));
        VisitLogs.create(mvc, w.memberA().cookie(), target, VisitLogs.body(VISITED_ON.minusDays(1), List.of(), null, null));
        long withoutLogs = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 2-2");
        long sameHousehold = listingWithLogs(complex, w.memberA(), w.ownerA());
        long otherHousehold = ListingWrite.register(mvc, w.ownerB().cookie(), complex, "예시동 3-3");
        VisitLogs.create(mvc, w.ownerB().cookie(), otherHousehold, VisitLogs.body(VISITED_ON, List.of(), "가짜 메모 둘", 3));

        assertThat(logs.rows(target)).as("내 기록 둘과 그 체크 결과 스물").hasSize(22);
        assertThat(logs.rows(withoutLogs)).isEmpty();
        List<String> sameHouseholdLogs = logs.rows(sameHousehold);
        List<String> otherHouseholdLogs = logs.rows(otherHousehold);
        assertThat(sameHouseholdLogs).hasSize(22);
        assertThat(otherHouseholdLogs).hasSize(11);
        Snapshot before = snapshot(List.of(complex));

        for (long id : new long[] {target, withoutLogs}) {
            assertThat(deleteListing(w.memberA(), id).getResponse().getStatus()).as("매물 삭제").isEqualTo(204);
        }

        Snapshot after = snapshot(List.of(complex));
        assertThat(logs.rows(target)).as("그 매물의 기록과 체크 결과가 없다").isEmpty();
        assertThat(after.listings()).as("삭제한 두 매물 행만 없어진다")
                .isEqualTo(before.listings().stream().filter(row -> !List.of(target, withoutLogs).contains(row.get("id"))).toList())
                .hasSize(2);
        assertThat(after.prices()).as("삭제한 두 매물의 호가 행만 없어진다")
                .isEqualTo(before.prices().stream().filter(row -> !List.of(target, withoutLogs).contains(row.get("listing_id"))).toList())
                .hasSize(2);
        assertThat(logs.rows(sameHousehold)).as("같은 가구 다른 매물의 기록이 그대로").isEqualTo(sameHouseholdLogs);
        assertThat(logs.rows(otherHousehold)).as("다른 가구 매물의 기록이 그대로").isEqualTo(otherHouseholdLogs);
        assertThat(after.interests()).as("관심 단지 행은 added_at까지 그대로").isEqualTo(before.interests()).hasSize(2);
    }

    @Test
    @DisplayName("007/FR-017 004/FR-012: 남의 기록이 있는 매물의 삭제는 단지를 관심 단지에서 빼기 전에는 409 LISTING_HAS_OTHERS_VISIT_LOG, 뺀 뒤에는 409 COMPLEX_NOT_INTEREST이고 둘 다 매물, 호가, 기록이 그대로다")
    void removedComplexComesBeforeOthersVisitLog() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        VisitLogs logs = new VisitLogs(jdbc);
        long listing = listingWithLogs(complex, w.ownerA(), w.memberA());

        expectBlocked(logs, w.ownerA(), listing);
        assertThat(mvc.perform(write(delete(INTEREST + complex), w.memberA())).andReturn().getResponse().getStatus())
                .as("관심 단지 빼기").isEqualTo(204);

        expectRejected(logs, w.ownerA(), listing, 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
    }

    @Test
    @DisplayName("007/FR-022 007/FR-023: 다른 가구의 기록이 있는 매물의 삭제는 409가 아니라 없는 매물과 같은 404 NOT_FOUND이고 그 매물, 호가, 기록이 그대로다")
    void otherHouseholdsListingWithVisitLogIsNotFound() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        VisitLogs logs = new VisitLogs(jdbc);
        long listing = listingWithLogs(complex, w.ownerA(), w.memberA());

        expectRejected(logs, w.ownerB(), listing, 404, ResponseOrderSecurityTest.NOT_FOUND);
        expectExactProblem(deleteListing(w.ownerB(), listing + 1_000_000), 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    @Test
    @DisplayName("008/FR-015 008/SC-005 008/US3-1: 사진이 있는 기록 하나를 삭제하면 204이고 그 기록의 사진 행과 파일만 없어지며, 같은 매물의 내 다른 기록과 다른 구성원의 기록, 다른 매물과 다른 가구의 사진 행과 파일은 그대로다")
    void deleteVisitLogRemovesOnlyItsPhotos() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        long listing = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 1-1");
        long otherListing = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 2-2");
        long otherHousehold = ListingWrite.register(mvc, w.ownerB().cookie(), complex, "예시동 3-3");
        long target = createLog(w.memberA(), listing, VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> removed = List.of(photos.insert(target), photos.insert(target));
        List<Photo> kept = List.of(
                photos.insert(createLog(w.memberA(), listing, VISITED_ON.minusDays(1))),
                photos.insert(createLog(w.ownerA(), listing, VISITED_ON)),
                photos.insert(createLog(w.memberA(), otherListing, VISITED_ON)),
                photos.insert(createLog(w.ownerB(), otherHousehold, VISITED_ON)));
        List<Map<String, Object>> before = expectPhotos(removed, kept);

        assertThat(mvc.perform(VisitLogs.deleteRequest(String.valueOf(target)).cookie(w.memberA().cookie())).andReturn()
                .getResponse().getStatus()).as("기록 삭제").isEqualTo(204);

        expectOnlyKept(before, kept);
    }

    @Test
    @DisplayName("008/FR-015 008/SC-005 008/US3-2: 내 기록에만 사진이 있는 매물을 삭제하면 204이고 그 매물의 모든 기록의 사진 행과 파일이 없어지며, 같은 가구의 다른 매물과 다른 가구의 사진 행과 파일은 그대로다")
    void deleteListingRemovesPhotosOfAllItsVisitLogs() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        long target = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 1-1");
        long otherListing = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 2-2");
        long otherHousehold = ListingWrite.register(mvc, w.ownerB().cookie(), complex, "예시동 3-3");
        long first = createLog(w.memberA(), target, VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> removed = List.of(photos.insert(first), photos.insert(first), photos.insert(createLog(w.memberA(), target, VISITED_ON.minusDays(1))));
        List<Photo> kept = List.of(
                photos.insert(createLog(w.memberA(), otherListing, VISITED_ON)),
                photos.insert(createLog(w.ownerB(), otherHousehold, VISITED_ON)));
        List<Map<String, Object>> before = expectPhotos(removed, kept);

        assertThat(deleteListing(w.memberA(), target).getResponse().getStatus()).as("매물 삭제").isEqualTo(204);

        expectOnlyKept(before, kept);
    }

    @Test
    @DisplayName("008/FR-015 008/US3-2: 내 기록과 다른 구성원의 기록에 사진이 있는 매물의 삭제는 409 LISTING_HAS_OTHERS_VISIT_LOG이고 모든 사진 행과 파일이 그대로다")
    void blockedListingDeletionKeepsPhotos() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        long listing = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 1-1");
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> kept = List.of(
                photos.insert(createLog(w.ownerA(), listing, VISITED_ON)),
                photos.insert(createLog(w.memberA(), listing, VISITED_ON)));
        List<Map<String, Object>> before = expectPhotos(List.of(), kept);

        expectBlocked(new VisitLogs(jdbc), w.ownerA(), listing);

        expectOnlyKept(before, kept);
    }

    private long createLog(Person author, long listingId, LocalDate visitedOn) throws Exception {
        return VisitLogs.create(mvc, author.cookie(), listingId, VisitLogs.body(visitedOn, List.of(), null, null));
    }

    /** 삭제하기 전에 없어질 사진과 남을 사진의 행과 파일이 모두 있음을 확인하고 행 전체를 준다. */
    private List<Map<String, Object>> expectPhotos(List<Photo> removed, List<Photo> kept) {
        List<Map<String, Object>> rows = photoRows();
        assertThat(rows).as("삭제 전의 사진 행").extracting(row -> row.get("id"))
                .containsExactlyInAnyOrderElementsOf(Stream.concat(removed.stream(), kept.stream()).map(Photo::id).toList());
        assertThat(store.keys()).as("삭제 전의 파일")
                .containsExactlyInAnyOrderElementsOf(Stream.concat(removed.stream(), kept.stream()).map(Photo::key).toList());
        return rows;
    }

    /** 남을 사진의 행은 값까지 그대로이고 파일은 남을 사진의 것만 있다. */
    private void expectOnlyKept(List<Map<String, Object>> before, List<Photo> kept) {
        Set<Long> ids = kept.stream().map(Photo::id).collect(Collectors.toSet());
        assertThat(photoRows()).as("남을 사진의 행만 그대로 있다")
                .isEqualTo(before.stream().filter(row -> ids.contains(row.get("id"))).toList()).hasSize(kept.size());
        assertThat(store.keys()).as("남을 사진의 파일만 있다").containsExactlyInAnyOrderElementsOf(kept.stream().map(Photo::key).toList());
    }

    private List<Map<String, Object>> photoRows() {
        return jdbc.sql("select id, visit_log_id, storage_key from visit_photo order by id").query().listOfRows();
    }

    /** 가구 A의 매물에 author의 기록과 다른 사람의 기록을 하나씩 둔다. other가 null이면 작성자가 비워진 기록이다. */
    private long listingWithLogs(long complexId, Person author, Person other) throws Exception {
        long listing = ListingWrite.register(mvc, w.ownerA().cookie(), complexId, "예시동 9-9");
        VisitLogs.create(mvc, author.cookie(), listing, VisitLogs.body(VISITED_ON, List.of(), "내 가짜 메모", 5));
        if (other == null) {
            LinkedHashMap<String, Boolean> checks = new LinkedHashMap<>(Map.of("채광", true));
            new VisitLogs(jdbc).insert(listing, null, VISITED_ON, 2, "나간 사람의 가짜 메모", checks, Instant.parse("2026-10-19T00:30:00Z"));
        } else {
            VisitLogs.create(mvc, other.cookie(), listing, VisitLogs.body(VISITED_ON, List.of(), "남의 가짜 메모", null));
        }
        return listing;
    }

    private void expectBlocked(VisitLogs logs, Person person, long listingId) throws Exception {
        expectRejected(logs, person, listingId, 409, LISTING_HAS_OTHERS_VISIT_LOG);
    }

    /** 매물 삭제가 이 응답으로 거절되고 모든 매물과 호가, 그 매물의 기록과 체크 결과가 그대로다. */
    private void expectRejected(VisitLogs logs, Person person, long listingId, int status, String problem) throws Exception {
        List<String> listings = ListingWrite.rows(jdbc);
        List<String> visitLogs = logs.rows(listingId);
        assertThat(visitLogs).as("매물에 기록 둘과 체크 결과가 있다").hasSizeGreaterThan(2);

        expectExactProblem(deleteListing(person, listingId), status, problem);

        assertThat(ListingWrite.rows(jdbc)).as("매물과 호가가 그대로").isEqualTo(listings);
        assertThat(logs.rows(listingId)).as("기록과 체크 결과가 그대로").isEqualTo(visitLogs);
    }

    private MvcResult deleteListing(Person person, long listingId) throws Exception {
        return mvc.perform(write(delete(LISTINGS + "/" + listingId), person)).andReturn();
    }

    private void deleteHousehold(Person owner) throws Exception {
        assertThat(mvc.perform(write(delete("/api/v1/household"), owner)).andReturn().getResponse().getStatus())
                .as("가구 삭제").isEqualTo(204);
    }

    private void addInterest(Person person, long complexId) throws Exception {
        assertThat(mvc.perform(write(put(INTEREST + complexId), person)).andReturn().getResponse().getStatus())
                .as("관심 단지 추가").isEqualTo(204);
    }

    /** 매물 등록(201). 응답의 listingId를 준다. */
    private long register(Person person, long complexId, String dong, String ho, String address, long askingPrice) throws Exception {
        var body = JSON.createObjectNode().put("complexId", complexId).put("dong", dong).put("ho", ho).put("exclusiveArea", 84.97)
                .put("address", address).put("askingPrice", askingPrice).put("priceSource", "중개사무소")
                .put("checkedOn", LocalDate.ofInstant(clock.instant(), SEOUL).toString());
        MvcResult result = mvc.perform(write(post(LISTINGS), person).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body))).andReturn();
        assertThat(result.getResponse().getStatus()).as("매물 등록").isEqualTo(201);
        JsonNode listingId = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("listingId");
        assertThat(listingId.isIntegralNumber()).as("등록 응답의 listingId").isTrue();
        return listingId.asLong();
    }

    private long householdCount(long householdId) {
        return jdbc.sql("select count(*) from household where id = :h").param("h", householdId).query(Long.class).single();
    }

    private List<Map<String, Object>> interestRows() {
        return jdbc.sql("select household_id, complex_id, added_at from interest_complex order by household_id, complex_id")
                .query().listOfRows();
    }

    private record Snapshot(List<Map<String, Object>> interests, List<Map<String, Object>> listings, List<Map<String, Object>> prices,
                            List<Map<String, Object>> complexes, List<Map<String, Object>> trades) {
    }

    /** 단지와 실거래는 이 테스트가 만든 단지의 것만 본다(다른 테스트가 남긴 수집 자료와 섞이지 않게). */
    private Snapshot snapshot(List<Long> complexIds) {
        return new Snapshot(
                interestRows(),
                jdbc.sql("""
                        select id, household_id, complex_id, encode(dong, 'hex') as dong, encode(ho, 'hex') as ho, exclusive_area,
                               encode(address, 'hex') as address, visit_at, status, version
                        from listing order by id""").query().listOfRows(),
                jdbc.sql("select id, listing_id, amount, source, checked_on from asking_price order by id").query().listOfRows(),
                jdbc.sql("select * from complex where id in (:ids) order by id").param("ids", complexIds).query().listOfRows(),
                jdbc.sql("select * from trade where complex_id in (:ids) order by id").param("ids", complexIds).query().listOfRows());
    }
}
