package estate.listing.security;

import static estate.support.Households.write;
import static estate.support.LogCapture.logSince;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.common.crypto.ColumnCipher;
import estate.listing.application.VisitPhotoFiles;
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
import estate.support.VisitPhotos.StoreTrouble;

/**
 * T037 B4(research R7, data-model.md 삭제와 보존, FR-022): owner가 가구를 삭제하면 그 가구의 interest_complex, listing, asking_price 행이 없어지고
 * 같은 단지를 관심 단지로 둔 다른 가구의 행과 complex, trade 행은 값까지 그대로다. 관심 단지와 매물은 API로 만든다.
 * 가구 삭제는 재인증 대상이라 로그인 직후(5분 안)에 보내고 시계를 옮기지 않는다(002 HouseholdDeletionCascadeSecurityTest와 같음).
 * T047 B4(FR-020): 매물 삭제는 그 매물과 그 호가 행만 지우고 관심 단지와 다른 매물은 남긴다.
 * 007 B6(매물 삭제 몫): 요청한 사람이 작성하지 않은 임장 기록이 있는 매물의 삭제는 거절하고, 없으면 그 매물의 기록과 체크 결과까지 지운다(007 FR-017, research R9).
 * 008 B6(기록 삭제와 매물 삭제 몫): 삭제한 기록의 사진 행과 파일만 없어지고, 거절된 삭제는 둘 다 남긴다(008 FR-015, research R6).
 * 삭제가 롤백되면 사진 행과 파일이 그대로이고, 저장소나 짝 표식 때문에 파일을 삭제하지 못해도 삭제는 성공하며 파일만 남는다(008 FR-020, FR-024).
 * 011 B6(기록 삭제와 매물 삭제 몫): 축소본이 있는 사진은 축소본 파일도 함께 없어지거나 함께 남는다(011 FR-015).
 * 사진은 VisitPhotos로 바로 넣고 짝 표식은 따로 바꾸지 않으면 이 데이터베이스의 것이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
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
    @Autowired
    TransactionTemplate transaction;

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
    @DisplayName("008/FR-015 008/SC-005 008/US3-1 011/US3-9 011/FR-015 011/SC-007: 사진이 있는 기록 하나를 삭제하면 204이고 그 기록의 사진 행과 파일만 없어지며, 같은 매물의 내 다른 기록과 다른 구성원의 기록, 다른 매물과 다른 가구의 사진 행과 파일은 그대로다")
    void deleteVisitLogRemovesOnlyItsPhotos() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        long listing = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 1-1");
        long otherListing = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 2-2");
        long otherHousehold = ListingWrite.register(mvc, w.ownerB().cookie(), complex, "예시동 3-3");
        long target = createLog(w.memberA(), listing, VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> removed = List.of(photos.insertWithThumbnail(target), photos.insert(target));
        List<Photo> kept = List.of(
                photos.insertWithThumbnail(createLog(w.memberA(), listing, VISITED_ON.minusDays(1))),
                photos.insert(createLog(w.ownerA(), listing, VISITED_ON)),
                photos.insertWithThumbnail(createLog(w.memberA(), otherListing, VISITED_ON)),
                photos.insertWithThumbnail(createLog(w.ownerB(), otherHousehold, VISITED_ON)));
        List<Map<String, Object>> before = photos.expectExactly(Stream.concat(removed.stream(), kept.stream()).toList());

        assertThat(mvc.perform(VisitLogs.deleteRequest(String.valueOf(target)).cookie(w.memberA().cookie())).andReturn()
                .getResponse().getStatus()).as("기록 삭제").isEqualTo(204);

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-015 008/SC-005 008/US3-2 011/US3-9 011/FR-015 011/SC-007: 내 기록에만 사진이 있는 매물을 삭제하면 204이고 그 매물의 모든 기록의 사진 행과 파일이 없어지며, 같은 가구의 다른 매물과 다른 가구의 사진 행과 파일은 그대로다")
    void deleteListingRemovesPhotosOfAllItsVisitLogs() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        long target = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 1-1");
        long otherListing = ListingWrite.register(mvc, w.ownerA().cookie(), complex, "예시동 2-2");
        long otherHousehold = ListingWrite.register(mvc, w.ownerB().cookie(), complex, "예시동 3-3");
        long first = createLog(w.memberA(), target, VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> removed = List.of(photos.insertWithThumbnail(first), photos.insert(first),
                photos.insertWithThumbnail(createLog(w.memberA(), target, VISITED_ON.minusDays(1))));
        long otherListingLog = createLog(w.memberA(), otherListing, VISITED_ON);
        List<Photo> kept = List.of(
                photos.insertWithThumbnail(otherListingLog),
                photos.insert(otherListingLog),
                photos.insertWithThumbnail(createLog(w.ownerB(), otherHousehold, VISITED_ON)));
        List<Map<String, Object>> before = photos.expectExactly(Stream.concat(removed.stream(), kept.stream()).toList());

        assertThat(deleteListing(w.memberA(), target).getResponse().getStatus()).as("매물 삭제").isEqualTo(204);

        photos.expectOnly(before, kept);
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
        List<Map<String, Object>> before = photos.expectExactly(kept);

        expectBlocked(new VisitLogs(jdbc), w.ownerA(), listing);

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-015 008/US3-4 011/US3-9 011/FR-015: 기록 행의 삭제가 실패해 기록 삭제가 롤백되면 기록 행과 사진 행과 파일이 그대로이고 저장소에 삭제를 요청하지 않는다")
    void rolledBackVisitLogDeletionKeepsPhotos() throws Exception {
        long log = createLog(w.memberA(), listingOfA(), VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = List.of(photos.insertWithThumbnail(log), photos.insert(log));

        photos.expectRolledBack(mvc, "visit_log", logDeletion(w.memberA(), log), saved);
    }

    @Test
    @DisplayName("008/FR-015 008/US3-4 011/US3-9 011/FR-015: 매물 행의 삭제가 실패해 매물 삭제가 롤백되면 기록 행과 사진 행과 파일이 그대로이고 저장소에 삭제를 요청하지 않는다")
    void rolledBackListingDeletionKeepsPhotos() throws Exception {
        long listing = listingOfA();
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = photosOfTwoLogs(photos, listing);

        photos.expectRolledBack(mvc, "listing", write(delete(LISTINGS + "/" + listing), w.memberA()), saved);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(StoreTrouble.class)
    @DisplayName("008/FR-015 008/FR-019 008/FR-020 008/FR-024 008/SC-007 008/US3-5 011/US3-9 011/FR-015: 파일 삭제나 저장소의 모든 호출이 실패하거나, 표식이 다른 fingerprint거나 없거나 읽히지 않아도 사진 두 장인 기록의 삭제는 204이고 사진 행이 없으며, 파일과 표식은 그대로이고 로그에 파일 2개를 삭제하지 못했다는 경고가 있고 오브젝트 키가 없다. 짝을 확인하지 못하면 저장소에 삭제를 요청하지 않는다")
    void visitLogDeletionSucceedsWithoutFileDeletion(StoreTrouble trouble, CapturedOutput output) throws Exception {
        long log = createLog(w.memberA(), listingOfA(), VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = List.of(photos.insertWithThumbnail(log), photos.insert(log));

        photos.expectFilesKept(mvc, trouble, logDeletion(w.memberA(), log), saved, output);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(StoreTrouble.class)
    @DisplayName("008/FR-015 008/FR-019 008/FR-020 008/FR-024 008/SC-007 008/US3-5 011/US3-9 011/FR-015: 파일 삭제나 저장소의 모든 호출이 실패하거나, 표식이 다른 fingerprint거나 없거나 읽히지 않아도 기록 둘에 사진 세 장인 매물의 삭제는 204이고 사진 행이 없으며, 파일과 표식은 그대로이고 로그에 파일 3개를 삭제하지 못했다는 경고가 있고 오브젝트 키가 없다. 짝을 확인하지 못하면 저장소에 삭제를 요청하지 않는다")
    void listingDeletionSucceedsWithoutFileDeletion(StoreTrouble trouble, CapturedOutput output) throws Exception {
        long listing = listingOfA();
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = photosOfTwoLogs(photos, listing);

        photos.expectFilesKept(mvc, trouble, write(delete(LISTINGS + "/" + listing), w.memberA()), saved, output);
    }

    @Test
    @DisplayName("008/FR-015 008/FR-019 008/SC-007: 기록 삭제의 파일 삭제에서 메시지에 오브젝트 키가 든 다른 예외가 나도 204이고 사진 행이 없으며, 로그에 삭제하지 못한 건수와 예외의 클래스 이름이 있고 오브젝트 키가 없다")
    void unexpectedStoreExceptionLeaksNoKey(CapturedOutput output) throws Exception {
        long log = createLog(w.memberA(), listingOfA(), VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = List.of(photos.insert(log), photos.insert(log));
        photos.expectExactly(saved);
        store.failNextDeleteWith(new IllegalStateException("가짜 오류 " + saved.getFirst().key() + " " + saved.getLast().key()));
        int logStart = output.getAll().length();

        assertThat(mvc.perform(logDeletion(w.memberA(), log)).andReturn().getResponse().getStatus()).as("기록 삭제").isEqualTo(204);

        assertThat(photos.rows(log)).as("사진 행").isEmpty();
        String logged = logSince(logStart, output);
        VisitPhotos.expectKeptWarning(logged, saved);
        assertThat(logged).contains("IllegalStateException");
    }

    @Test
    @DisplayName("008/FR-015 008/FR-024: fingerprint를 읽지 못하면 기록의 사진 삭제(deleteOf)와 사진 하나 삭제(deleteOne)가 예외로 끝나 롤백되고, 사진 행과 파일이 그대로이며 저장소에서 표식을 읽거나 삭제하지 않는다")
    void unreadableFingerprintRollsBack() throws Exception {
        long log = createLog(w.memberA(), listingOfA(), VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = List.of(photos.insert(log), photos.insert(log));
        List<Map<String, Object>> before = photos.expectExactly(saved);
        VisitPhotoFiles files = photos.filesWithoutFingerprint();

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> files.deleteOf(List.of(log))))
                .isInstanceOf(CannotGetJdbcConnectionException.class);
        photos.expectOnly(before, saved);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> files.deleteOne(saved.getFirst().id())))
                .isInstanceOf(CannotGetJdbcConnectionException.class);
        photos.expectOnly(before, saved);

        assertThat(store.markerReads()).as("표식을 읽은 횟수").isZero();
        assertThat(store.deleteCalls()).as("저장소가 받은 삭제").isEmpty();
    }

    @Test
    @DisplayName("008/FR-024: 사진이 없는 기록의 사진 삭제(deleteOf)는 fingerprint를 읽지 못해도 예외 없이 끝나고 다른 기록의 사진 행과 파일이 그대로다")
    void deletionWithoutPhotosNeedsNoFingerprint() throws Exception {
        long listing = listingOfA();
        long withoutPhoto = createLog(w.memberA(), listing, VISITED_ON);
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> kept = List.of(photos.insert(createLog(w.memberA(), listing, VISITED_ON.minusDays(1))));
        List<Map<String, Object>> before = photos.expectExactly(kept);
        VisitPhotoFiles files = photos.filesWithoutFingerprint();

        assertThatCode(() -> transaction.executeWithoutResult(status -> files.deleteOf(List.of(withoutPhoto)))).doesNotThrowAnyException();

        photos.expectOnly(before, kept);
    }

    private long listingOfA() throws Exception {
        return ListingWrite.register(mvc, w.ownerA().cookie(), complexes.complex("예시마을 1단지"), "예시동 1-1");
    }

    /** 이 매물에 memberA의 기록 둘을 만들고 사진을 두 장(하나는 축소본이 있음)과 한 장 넣는다. */
    private List<Photo> photosOfTwoLogs(VisitPhotos photos, long listingId) throws Exception {
        long first = createLog(w.memberA(), listingId, VISITED_ON);
        long second = createLog(w.memberA(), listingId, VISITED_ON.minusDays(1));
        return List.of(photos.insertWithThumbnail(first), photos.insert(first), photos.insert(second));
    }

    private static MockHttpServletRequestBuilder logDeletion(Person person, long visitLogId) {
        return VisitLogs.deleteRequest(String.valueOf(visitLogId)).cookie(person.cookie());
    }

    private long createLog(Person author, long listingId, LocalDate visitedOn) throws Exception {
        return VisitLogs.create(mvc, author.cookie(), listingId, visitedOn);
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
