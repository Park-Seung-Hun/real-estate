package estate.listing;

import static estate.support.Households.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import estate.common.crypto.ColumnCipher;
import estate.support.Complexes;
import estate.support.FakePhotoStore;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Jpegs;
import estate.support.ListingWrite;
import estate.support.LogCapture;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;
import estate.support.VisitPhotos;
import estate.support.VisitPhotos.Photo;

/**
 * 008 US1 사진 추가와 함께 보기의 서버 시나리오(FR-005~FR-007, FR-009, FR-013)와 업로드 용량의 경계(FR-006),
 * US2 사진 하나 삭제의 서버 시나리오(FR-008, FR-009), US3 떠난 사람의 사진 보존과 멈춘 저장소(FR-016, FR-020).
 * 011 US3 축소본의 업로드와 보기(011 FR-009, FR-012, FR-013). 저장이 실패한 업로드는 VisitPhotoSecurityTest가 본다.
 * 메타데이터와 구조의 경계는 JpegMetadataTest가, 거절되는 순서와 다른 가구는 VisitPhotoSecurityTest가 본다. 용량 상한은 이 클래스에서만 작게 둔다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "estate.photos.max-upload-size=20KB")
class VisitPhotoTest {

    private static final int MAX_UPLOAD_BYTES = 20 * 1024;
    /** 다른 사진과 그림이 다르고 가로가 상한과 같은 축소본. */
    private static final byte[] THUMBNAIL = Jpegs.baseline(384, 8);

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

    private VisitPhotos photos;
    private LocalDate today;
    private Person owner;
    private Person member;
    private long complex;
    private long listing;
    private long log;

    @BeforeEach
    void setUp() throws Exception {
        photos = new VisitPhotos(jdbc, store, cipher);
        today = clock.freezeToday();
        Households.World world = new Households(mvc, jdbc, sessions).world();
        owner = world.ownerA();
        member = world.memberA();
        complex = new Complexes(jdbc).complex("예시마을 1단지");
        listing = ListingWrite.register(mvc, owner.cookie(), complex, "예시동 123-4");
        log = VisitLogs.create(mvc, owner.cookie(), listing, today);
    }

    @Test
    @DisplayName("008/FR-007 008/FR-009 008/US1-2: 시계를 옮기며 사진 세 장을 차례로 업로드하면 모두 201이고 기록 목록의 visitPhotoIds가 업로드한 순서이며, 기록의 createdAt과 updatedAt은 업로드 전 그대로다")
    void photosAreListedInUploadOrder() throws Exception {
        JsonNode before = logIn(owner, log);
        List<Long> uploaded = new ArrayList<>();
        for (int width : List.of(24, 8, 16)) {
            clock.freezeLater(60);
            uploaded.add(VisitPhotos.create(mvc, owner.cookie(), log, Jpegs.baseline(width, 8)));
        }
        // 색인된 값을 바꿔 첫 행의 저장된 자리를 맨 뒤로 보낸다. 번호로 정렬하지 않으면 순서가 달라진다
        jdbc.sql("update visit_photo set storage_key = storage_key || '-moved' where id = :id").param("id", uploaded.getFirst()).update();

        JsonNode after = logIn(owner, log);
        assertThat(photoIds(after)).hasSize(3).isEqualTo(uploaded);
        assertThat(after.path("updatedAt").stringValue()).isNotBlank().isEqualTo(before.path("updatedAt").stringValue());
        assertThat(after.path("createdAt")).isEqualTo(before.path("createdAt"));
    }

    @Test
    @DisplayName("008/FR-007 008/US1-3: 두 구성원의 기록에 각각 업로드한 사진을 두 사람 모두 목록에서 자기 기록의 번호로 받고 그림이 업로드한 것과 같으며, 사진이 없는 기록은 빈 배열이다")
    void bothMembersSeeBothPhotos() throws Exception {
        long memberLog = VisitLogs.create(mvc, member.cookie(), listing, today);
        long withoutPhoto = VisitLogs.create(mvc, member.cookie(), listing, today.minusDays(1));
        byte[] ownerJpeg = Jpegs.baseline(16, 8);
        byte[] memberJpeg = Jpegs.progressive(8, 16);
        long ownerPhoto = VisitPhotos.create(mvc, owner.cookie(), log, ownerJpeg);
        long memberPhoto = VisitPhotos.create(mvc, member.cookie(), memberLog, memberJpeg);

        for (Person viewer : List.of(owner, member)) {
            assertThat(photoIds(logIn(viewer, log))).containsExactly(ownerPhoto);
            assertThat(photoIds(logIn(viewer, memberLog))).containsExactly(memberPhoto);
            assertThat(photoIds(logIn(viewer, withoutPhoto))).isEmpty();
            VisitPhotos.expectPicture(mvc, viewer.cookie(), ownerPhoto, ownerJpeg);
            VisitPhotos.expectPicture(mvc, viewer.cookie(), memberPhoto, memberJpeg);
        }
    }

    @Test
    @DisplayName("008/FR-005: 사진이 아홉 장인 기록의 업로드는 201이고, 열 장이 된 기록의 업로드는 409 VISIT_PHOTO_LIMIT이며 사진 행과 파일이 그대로다")
    void eleventhPhotoIsRejected() throws Exception {
        IntStream.range(0, 9).forEach(i -> photos.insert(log));
        VisitPhotos.create(mvc, owner.cookie(), log, Jpegs.baseline(8, 8));
        List<Photo> kept = photos.rows(log);
        assertThat(kept).hasSize(10);
        List<Map<String, Object>> before = photos.expectExactly(kept);

        expectProblem(upload(Jpegs.baseline(8, 8)), 409, "VISIT_PHOTO_LIMIT");

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-006: 용량이 설정한 상한과 같은 사진은 201이고 1바이트 넘는 사진은 400 VALIDATION_FAILED이며 사진 행과 파일이 늘지 않는다")
    void uploadSizeIsLimited() throws Exception {
        VisitPhotos.create(mvc, owner.cookie(), log, jpegOf(MAX_UPLOAD_BYTES));
        List<Photo> kept = photos.rows(log);
        List<Map<String, Object>> before = photos.expectExactly(kept);

        expectProblem(upload(jpegOf(MAX_UPLOAD_BYTES + 1)), 400, "VALIDATION_FAILED");

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("011/US3-1 011/FR-009: 사진 뒤에 축소본을 이어 붙인 업로드는 201이고, 축소본 보기는 축소본의 그림이며 사진 보기는 축소본 없이 업로드한 같은 사진의 보기와 바이트까지 같다")
    void thumbnailIsStoredWithThePhoto() throws Exception {
        byte[] jpeg = Jpegs.baseline(16, 8);
        long withoutThumbnail = VisitPhotos.create(mvc, owner.cookie(), log, jpeg);

        long photo = VisitPhotos.create(mvc, owner.cookie(), log, Jpegs.withThumbnail(jpeg, THUMBNAIL));

        assertThat(Jpegs.pixels(VisitPhotos.thumbnail(mvc, owner.cookie(), photo))).isEqualTo(Jpegs.pixels(THUMBNAIL));
        VisitPhotos.expectPicture(mvc, owner.cookie(), photo, jpeg);
        assertThat(VisitPhotos.view(mvc, owner.cookie(), photo)).isEqualTo(VisitPhotos.view(mvc, owner.cookie(), withoutThumbnail));
    }

    @Test
    @DisplayName("011/US3-5 011/FR-012: 축소본이 없는 업로드와, 잘린 축소본이나 가로가 384픽셀을 넘는 축소본을 이어 붙인 업로드는 201이고 사진 파일만 저장되며 축소본 보기가 사진 보기와 같은 바이트다")
    void photoWithoutUsableThumbnailIsStoredAlone() throws Exception {
        byte[] jpeg = Jpegs.baseline(16, 8);
        byte[] truncated = Arrays.copyOf(THUMBNAIL, THUMBNAIL.length - 2);

        for (byte[] body : List.of(jpeg, Jpegs.withThumbnail(jpeg, truncated), Jpegs.withThumbnail(jpeg, Jpegs.baseline(385, 8)))) {
            long photo = VisitPhotos.create(mvc, owner.cookie(), log, body);

            photos.expectExactly(photos.rows(log));
            VisitPhotos.expectPicture(mvc, owner.cookie(), photo, jpeg);
            assertThat(VisitPhotos.thumbnail(mvc, owner.cookie(), photo)).isEqualTo(VisitPhotos.view(mvc, owner.cookie(), photo));
        }
    }

    @Test
    @DisplayName("011/US3-5 011/FR-012: 상한 안이라 201인 사진도 축소본을 이어 붙여 합친 크기가 상한을 넘으면 400 VALIDATION_FAILED이고 사진 행과 파일이 늘지 않는다")
    void uploadSizeIncludesThumbnail() throws Exception {
        byte[] jpeg = jpegOf(MAX_UPLOAD_BYTES - THUMBNAIL.length + 1);
        VisitPhotos.create(mvc, owner.cookie(), log, jpeg);
        List<Photo> kept = photos.rows(log);
        List<Map<String, Object>> before = photos.expectExactly(kept);

        expectProblem(upload(Jpegs.withThumbnail(jpeg, THUMBNAIL)), 400, "VALIDATION_FAILED");

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-006: 가로가 2,048픽셀인 사진의 업로드는 201이고 용량 상한 안이어도 2,049픽셀인 사진은 400 VALIDATION_FAILED이며 사진 행과 파일이 늘지 않는다")
    void uploadedPhotoSideIsLimited() throws Exception {
        VisitPhotos.create(mvc, owner.cookie(), log, Jpegs.baseline(2048, 1));
        List<Photo> kept = photos.rows(log);
        List<Map<String, Object>> before = photos.expectExactly(kept);
        byte[] tooWide = Jpegs.baseline(2049, 1);
        assertThat(tooWide.length).as("전제: 용량은 상한 안이다").isLessThanOrEqualTo(MAX_UPLOAD_BYTES);

        expectProblem(upload(tooWide), 400, "VALIDATION_FAILED");

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("011/US3-6 011/FR-013: 축소본 없이 저장된 사진의 축소본 보기는 200이고 사진 보기와 바이트까지 같으며 WARN이 없고, 사진 파일도 없으면 404 NOT_FOUND이고 파일이 없다는 WARN이 한 줄이다")
    void photoWithoutThumbnailIsShownInstead(CapturedOutput output) throws Exception {
        Photo photo = photos.insert(log, Jpegs.baseline(16, 8));
        int beforeView = output.getAll().length();

        byte[] shown = VisitPhotos.thumbnail(mvc, owner.cookie(), photo.id());

        assertThat(warnings(beforeView, output)).isEmpty();
        assertThat(shown).isEqualTo(VisitPhotos.view(mvc, owner.cookie(), photo.id()));

        store.deleteAll(photo.keys());
        int beforeMissing = output.getAll().length();
        expectProblem(mvc.perform(VisitPhotos.thumbnailRequest(String.valueOf(photo.id())).cookie(owner.cookie())).andReturn(), 404, "NOT_FOUND");
        assertThat(warnings(beforeMissing, output)).singleElement().asString().contains("사진 " + photo.id() + "의 파일이 없습니다");
    }

    @Test
    @DisplayName("008/FR-013 008/US1-17: 관심 단지에서 뺀 동안 409이던 사진이 단지를 다시 추가하면 목록에 그대로 있고 같은 그림으로 보인다")
    void photoReturnsWithTheComplex() throws Exception {
        byte[] jpeg = Jpegs.baseline(16, 8);
        long photo = VisitPhotos.create(mvc, owner.cookie(), log, jpeg);
        Complexes.removeInterest(mvc, owner, complex);
        expectProblem(view(photo), 409, "COMPLEX_NOT_INTEREST");

        Complexes.addInterest(mvc, owner, complex);

        assertThat(photoIds(logIn(owner, log))).containsExactly(photo);
        VisitPhotos.expectPicture(mvc, owner.cookie(), photo, jpeg);
    }

    @Test
    @DisplayName("008/FR-010: 상태가 계약인 매물의 기록에도 사진을 업로드할 수 있다")
    void contractedListingAcceptsPhoto() throws Exception {
        assertThat(jdbc.sql("update listing set status = '계약' where id = :id").param("id", listing).update()).isOne();

        long photo = VisitPhotos.create(mvc, owner.cookie(), log, Jpegs.baseline(8, 8));

        assertThat(photoIds(logIn(owner, log))).containsExactly(photo);
    }

    @Test
    @DisplayName("008/FR-012: 사진 행은 있고 파일만 없어진 사진의 보기는 404 NOT_FOUND이고, 파일이 있는 다른 사진은 그대로 보인다")
    void photoWithoutFileIsNotFound() throws Exception {
        byte[] jpeg = Jpegs.baseline(16, 8);
        Photo lost = photos.insert(log, jpeg);
        Photo other = photos.insert(log, jpeg);
        VisitPhotos.expectPicture(mvc, owner.cookie(), lost.id(), jpeg);

        store.deleteAll(List.of(lost.key()));

        expectProblem(view(lost.id()), 404, "NOT_FOUND");
        VisitPhotos.expectPicture(mvc, owner.cookie(), other.id(), jpeg);
    }

    @Test
    @DisplayName("008/FR-008 008/FR-009 008/SC-005 008/US2-1: 로그인한 지 10분이 지나 가구 삭제가 401 REAUTH_REQUIRED인 사람도 사진 세 장 가운데 둘째의 삭제는 204이고, 그 사진 행과 파일만 없어지고 목록은 나머지 둘을 원래 순서로 담으며 기록의 createdAt과 updatedAt은 그대로다")
    void deletingOnePhotoKeepsTheOthers() throws Exception {
        List<Photo> saved = List.of(photos.insert(log), photos.insert(log), photos.insert(log));
        List<Photo> kept = List.of(saved.get(0), saved.get(2));
        List<Map<String, Object>> before = photos.expectExactly(saved);
        JsonNode logBefore = logIn(owner, log);
        clock.freezeLater(600);
        expectProblem(mvc.perform(write(delete("/api/v1/household"), owner)).andReturn(), 401, "REAUTH_REQUIRED");

        VisitPhotos.expectDeleted(mvc, owner.cookie(), saved.get(1).id());

        photos.expectOnly(before, kept);
        JsonNode logAfter = logIn(owner, log);
        assertThat(photoIds(logAfter)).isEqualTo(kept.stream().map(Photo::id).toList());
        assertThat(logAfter.path("updatedAt").stringValue()).isNotBlank().isEqualTo(logBefore.path("updatedAt").stringValue());
        assertThat(logAfter.path("createdAt")).isEqualTo(logBefore.path("createdAt"));
    }

    @Test
    @DisplayName("008/FR-007 008/FR-008 008/US1-4: 사진 세 장 가운데 둘째를 삭제하고 한 장을 업로드하면 새 사진이 삭제한 자리가 아니라 맨 뒤에 붙는다")
    void photoUploadedAfterDeletionIsLast() throws Exception {
        List<Photo> saved = List.of(photos.insert(log), photos.insert(log), photos.insert(log));
        VisitPhotos.expectDeleted(mvc, owner.cookie(), saved.get(1).id());

        long uploaded = VisitPhotos.create(mvc, owner.cookie(), log, Jpegs.baseline(16, 8));

        assertThat(photoIds(logIn(owner, log))).containsExactly(saved.get(0).id(), saved.get(2).id(), uploaded);
    }

    @Test
    @DisplayName("008/FR-016 008/US3-6: 사진이 있는 기록을 남긴 member가 가구를 나가도 owner의 목록에 그 사진 번호가 있고 같은 그림으로 보인다")
    void photoStaysAfterMemberLeaves() throws Exception {
        long memberLog = VisitLogs.create(mvc, member.cookie(), listing, today);
        byte[] jpeg = Jpegs.baseline(16, 8);
        long photo = photos.insert(memberLog, jpeg).id();

        assertThat(mvc.perform(write(delete("/api/v1/household/membership"), member)).andReturn().getResponse().getStatus())
                .as("떠나기").isEqualTo(204);

        assertThat(photoIds(logIn(owner, memberLog))).containsExactly(photo);
        VisitPhotos.expectPicture(mvc, owner.cookie(), photo, jpeg);
    }

    @Test
    @DisplayName("008/FR-020 008/SC-009: 저장소의 모든 호출이 실패하는 동안에도 사진이 있는 매물의 조회와 기록 목록은 200, 사진 없는 기록의 작성은 201, 수정과 삭제는 204다")
    void stoppedStoreKeepsListingAndVisitLogsUsable() throws Exception {
        long photo = photos.insert(log).id();
        store.failAlways();

        ListingWrite.read(mvc, owner.cookie(), listing);
        assertThat(photoIds(logIn(owner, log))).containsExactly(photo);
        String withoutPhoto = String.valueOf(VisitLogs.create(mvc, owner.cookie(), listing, today.minusDays(1)));
        String body = VisitLogs.updateBody(today.minusDays(1), List.of(), "고친 가짜 메모", 3);
        assertThat(mvc.perform(VisitLogs.updateRequest(withoutPhoto, body).cookie(owner.cookie())).andReturn().getResponse().getStatus())
                .as("기록 수정").isEqualTo(204);
        assertThat(mvc.perform(VisitLogs.deleteRequest(withoutPhoto).cookie(owner.cookie())).andReturn().getResponse().getStatus())
                .as("기록 삭제").isEqualTo(204);
    }

    /** logStart 뒤의 WARN 줄. {@link LogCapture#logSince}가 남기는 표시 한 줄은 뺀다. */
    private static List<String> warnings(int logStart, CapturedOutput output) {
        return LogCapture.logSince(logStart, output).lines()
                .filter(line -> line.contains("WARN") && !line.contains("log-capture-marker")).toList();
    }

    /** 설명 구간으로 채워 정확히 size바이트인 올바른 사진. */
    private static byte[] jpegOf(int size) {
        byte[] small = Jpegs.baseline(8, 8);
        // 구간의 표시와 길이가 4바이트다
        byte[] jpeg = Jpegs.insertAfterSoi(small, Jpegs.segment(0xFE, new byte[size - small.length - 4]));
        assertThat(jpeg).hasSize(size);
        return jpeg;
    }

    private MvcResult upload(byte[] body) throws Exception {
        return VisitPhotos.upload(mvc, owner.cookie(), log, body);
    }

    private MvcResult view(long photoId) throws Exception {
        return mvc.perform(VisitPhotos.viewRequest(String.valueOf(photoId)).cookie(owner.cookie())).andReturn();
    }

    private static void expectProblem(MvcResult result, int status, String code) throws Exception {
        status().is(status).match(result);
        jsonPath("$.code").value(code).match(result);
    }

    /** 이 사람이 받은 목록에서 이 기록의 항목. */
    private JsonNode logIn(Person viewer, long visitLogId) throws Exception {
        JsonNode list = VisitLogs.list(mvc, viewer.cookie(), listing);
        return list.get(VisitLogs.ids(list).indexOf(visitLogId));
    }

    private static List<Long> photoIds(JsonNode visitLog) {
        JsonNode ids = visitLog.path("visitPhotoIds");
        assertThat(ids.isArray()).as("visitPhotoIds가 배열").isTrue();
        List<Long> photoIds = new ArrayList<>();
        ids.forEach(id -> photoIds.add(id.longValue()));
        return photoIds;
    }
}
