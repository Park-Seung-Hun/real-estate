package estate.listing.security;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static estate.support.Https.https;
import static estate.support.LogCapture.atDebugLevel;
import static estate.support.LogCapture.logSince;
import static estate.support.ProblemExpectations.expectExactProblem;
import static estate.support.VisitPhotos.OTHER_FINGERPRINT;
import static estate.support.VisitPhotos.expectKeptWarning;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.ObjectMapper;

import estate.common.crypto.ColumnCipher;
import estate.listing.photo.JpegMetadata;
import estate.support.Complexes;
import estate.support.FakePhotoStore;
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
import estate.support.VisitPhotos;
import estate.support.VisitPhotos.Photo;
import estate.support.VisitPhotos.StoreTrouble;

/**
 * 008 B1: 다른 가구의 사진과 기록은 없는 것과 같은 404다(FR-012).
 * 008 B2: 작성자가 아닌 사람(owner 포함)과 작성자가 비워진 기록의 업로드와 삭제는 403이고 보기는 구성원 모두 된다. 나가거나 제거된 사람은 볼 수 없다(FR-010, FR-016).
 * 008 B3: 업로드와 보기와 삭제가 거절되는 순서, 뺀 단지의 409, 본문을 읽기 전에 거절한 큰 업로드의 응답(FR-011, FR-013, research R3).
 * 008 B7: 메타데이터, 오브젝트 키, 저장소 주소가 로그와 응답에 없다(FR-014, FR-019).
 * 008 B10: 저장된 파일은 암호문이고, 파일이나 행의 키를 다른 자리로 옮기면 사진이 나오지 않는다(FR-014, research R5).
 * 008 B11: 다른 데이터베이스와 짝지어진 버킷에는 업로드가 저장되지 않고, 삭제는 행만 삭제하고 파일을 남긴다(FR-023, FR-024, research R6, R7).
 * 011 B1: 축소본 보기의 권한과 거절되는 순서는 사진 보기와 같다(011 FR-014).
 * 011 B2, B3: 저장된 축소본은 메타데이터가 없는 암호문이고 자리를 바꾸면 열리지 않으며, 저장이 실패한 업로드는 행을 남기지 않는다(011 FR-010, FR-011, FR-018).
 * 011 B4: 축소본 보기의 응답은 보관하지 않고 오브젝트 키와 메타데이터가 로그와 응답에 없다(011 FR-014).
 * 011 B6(사진 삭제 몫): 사진을 삭제하면 축소본 파일도 함께 없어진다(011 FR-015).
 * sendError로 끝나는 500과 Tomcat이 읽지 않은 본문을 다루는 방식은 실제 서버로, 나머지는 MockMvc로 본다. 사진은 모두 코드로 만든 가짜다.
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class VisitPhotoSecurityTest {

    // specs/008-visit-photos/contracts/openapi.yaml의 VisitPhotoLimit, InvalidPhoto 예시
    static final String VISIT_PHOTO_LIMIT = """
            {"type": "https://example.com/problems/visit-photo-limit", "title": "사진을 더 추가할 수 없습니다", "status": 409,
             "detail": "사진은 기록 하나에 10장까지 추가할 수 있습니다.", "code": "VISIT_PHOTO_LIMIT"}""";
    private static final String INVALID_PHOTO = """
            {"type": "https://example.com/problems/validation-failed", "title": "입력값이 올바르지 않습니다", "status": 400,
             "detail": "입력값 하나를 확인해 주세요.", "code": "VALIDATION_FAILED",
             "errors": [{"pointer": "#", "detail": "사용할 수 없는 사진입니다. 다른 사진을 골라 주세요."}]}""";
    /** 저장소 장애와 짝이 맞지 않는 버킷의 500. 다른 500과 같이 code가 없다. */
    private static final String SERVER_ERROR = """
            {"type": "about:blank", "title": "Internal Server Error", "status": 500}""";

    private static final ObjectMapper JSON = new ObjectMapper();
    /** 메타데이터에 Jpegs.MARKER가 든 올바른 사진. */
    private static final byte[] PHOTO = Jpegs.withFakeMetadata(Jpegs.baseline(16, 8));
    /** PHOTO와 그림이 다른 올바른 사진. */
    private static final byte[] OTHER_PHOTO = Jpegs.withFakeMetadata(Jpegs.baseline(8, 16));
    /** 메타데이터에 Jpegs.MARKER가 든 올바른 축소본. 두 사진과도 서로도 그림이 다르다. */
    private static final byte[] THUMBNAIL = Jpegs.withFakeMetadata(Jpegs.baseline(6, 4));
    private static final byte[] OTHER_THUMBNAIL = Jpegs.withFakeMetadata(Jpegs.baseline(4, 5));
    private static final byte[] NOT_A_PHOTO = (Jpegs.MARKER + " 사진이 아닌 본문").getBytes(StandardCharsets.UTF_8);
    /** 아무 데도 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값. */
    private static final List<String> MISSING = List.of(String.valueOf(Long.MAX_VALUE), "0", "abc", "9223372036854775808");
    /** 오브젝트 키의 모양. 저장이 실패한 업로드의 키는 알 수 없어 이 모양으로 찾는다. */
    private static final String ANY_KEY = "\\d+/[0-9a-f]{8}-[0-9a-f]{4}-";
    private static final String OTHER_ORIGIN = "https://evil.example.com";
    /** 짝이 다르다는 경고의 글. */
    private static final String MISMATCH_WARNING = "사진 버킷이 다른 데이터베이스와 짝지어져 있습니다";
    private static final String BOUNDARY = "photo-boundary";
    private static final String MULTIPART = MediaType.MULTIPART_FORM_DATA_VALUE + "; boundary=" + BOUNDARY;
    /** boundary가 없는 것과 있는 것. */
    private static final List<String> MULTIPART_TYPES = List.of(MediaType.MULTIPART_FORM_DATA_VALUE, MULTIPART);

    @LocalServerPort
    int port;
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
    @Value("${estate.photos.endpoint}")
    String endpoint;
    @Value("${estate.photos.bucket}")
    String bucket;

    private RealServerClient server;
    private Households households;
    private VisitPhotos photos;
    private LocalDate today;
    private World world;
    private Person owner;
    private Person member;
    private long complex;
    private long listing;

    @BeforeEach
    void setUp() throws Exception {
        server = new RealServerClient(port);
        households = new Households(mvc, jdbc, sessions);
        photos = new VisitPhotos(jdbc, store, cipher);
        today = clock.freezeToday();
        world = households.world();
        owner = world.ownerA();
        member = world.memberA();
        complex = new Complexes(jdbc).complex("예시마을 1단지");
        listing = ListingWrite.register(mvc, owner.cookie(), complex, "예시동 123-4");
    }

    @Test
    @DisplayName("008/FR-012 008/SC-004 008/US1-14: 다른 가구의 사진의 보기와 다른 가구의 기록에 보낸 업로드(올바른 사진, 사진이 아닌 본문)는 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값과 글자까지 같은 404이고 사진 행과 파일이 그대로이며, 그 가구 사람의 같은 보기는 200, 작성자의 같은 업로드는 201이다")
    void otherHouseholdIsTheSameNotFound() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        long uploaded = VisitPhotos.create(mvc, owner.cookie(), log, PHOTO);
        VisitPhotos.expectPicture(mvc, owner.cookie(), uploaded, PHOTO);
        List<Photo> kept = photos.rows(log);
        List<Map<String, Object>> before = photos.expectExactly(kept);

        List<MockHttpServletRequestBuilder> requests = new ArrayList<>();
        for (String id : idsWith(uploaded)) {
            requests.add(VisitPhotos.viewRequest(id));
        }
        for (String id : idsWith(log)) {
            requests.add(VisitPhotos.uploadRequest(id, PHOTO));
            requests.add(VisitPhotos.uploadRequest(id, NOT_A_PHOTO));
        }
        List<String> bodies = new ArrayList<>();
        for (MockHttpServletRequestBuilder request : requests) {
            MvcResult result = send(request, world.ownerB());
            expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
            bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        }

        assertThat(bodies).as("모든 404 본문이 글자까지 같다").hasSize(15).containsOnly(bodies.getFirst());
        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-011 008/FR-012 008/US1-14 실서버: 2MB를 넘고 업로드 상한 안인 본문을 다른 가구의 기록과 없는 기록에 업로드하면 둘 다 연결이 끊기지 않고 글자까지 같은 404가 온다")
    void largeUploadStillGetsNotFound() throws Exception {
        String log = String.valueOf(VisitLogs.create(mvc, owner.cookie(), listing, today));
        byte[] large = new byte[3 * 1024 * 1024];

        List<String> bodies = new ArrayList<>();
        for (String id : List.of(log, MISSING.getFirst())) {
            HttpResponse<String> response = uploadToServer(world.ownerB(), id, large);
            expectExactProblem(response, 404, ResponseOrderSecurityTest.NOT_FOUND);
            bodies.add(response.body());
        }

        assertThat(bodies.get(1)).isEqualTo(bodies.get(0));
        photos.expectExactly(List.of());
    }

    @Test
    @DisplayName("008/FR-010 008/FR-011 008/FR-012 실서버: Content-Type을 multipart/form-data로 표시한 업로드도 본문보다 접근을 먼저 확인한다. 다른 가구의 기록과 없는 기록이면 1MB를 넘는 본문이어도 image/jpeg로 보낸 것과 글자까지 같은 404, 같은 가구의 남의 기록이면 403 PERMISSION_DENIED이고 사진 행과 파일이 없다")
    void multipartUploadIsRejectedLikeAnyOther() throws Exception {
        String log = String.valueOf(VisitLogs.create(mvc, owner.cookie(), listing, today));
        // multipart 해석의 기본 파일 상한(1MB)을 넘고 업로드 상한 안이다
        List<byte[]> bodies = List.of(PHOTO, multipart(PHOTO), multipart(new byte[2 * 1024 * 1024]));

        for (byte[] body : bodies) {
            for (String id : List.of(log, MISSING.getFirst())) {
                HttpResponse<String> asJpeg = uploadToServer(world.ownerB(), id, body);
                expectExactProblem(asJpeg, 404, ResponseOrderSecurityTest.NOT_FOUND);
                for (String type : MULTIPART_TYPES) {
                    HttpResponse<String> response = uploadToServer(world.ownerB(), id, type, body);
                    expectExactProblem(response, 404, ResponseOrderSecurityTest.NOT_FOUND);
                    assertThat(response.body()).isEqualTo(asJpeg.body());
                }
            }
            for (String type : MULTIPART_TYPES) {
                expectExactProblem(uploadToServer(member, log, type, body), 403, VisitLogSecurityTest.PERMISSION_DENIED);
            }
        }
        photos.expectExactly(List.of());
    }

    @Test
    @DisplayName("008/FR-006 008/FR-011 실서버: 내 기록의 업로드는 Content-Type이 아니라 내용으로 판단한다. multipart/form-data로 표시해도 본문이 올바른 JPEG면 201이고 그 사진이 보이며, JPEG를 파트에 담은 multipart 본문은 pointer #의 400이고 사진 행과 파일이 그대로다")
    void multipartUploadIsJudgedByContent() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        String logId = String.valueOf(log);

        for (String type : MULTIPART_TYPES) {
            assertThat(uploadToServer(owner, logId, type, PHOTO).statusCode()).as(type).isEqualTo(201);
        }
        List<Photo> kept = photos.rows(log);
        assertThat(kept).hasSize(2);
        List<Map<String, Object>> before = photos.expectExactly(kept);
        for (Photo photo : kept) {
            VisitPhotos.expectPicture(mvc, owner.cookie(), photo.id(), PHOTO);
        }

        for (String type : MULTIPART_TYPES) {
            expectExactProblem(uploadToServer(owner, logId, type, multipart(PHOTO)), 400, INVALID_PHOTO);
        }
        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-010 008/SC-004 008/US1-15: owner와 member가 서로의 기록이나 작성자가 비워진 기록에 업로드하면 사진이 아닌 본문이어도 403 PERMISSION_DENIED이고 사진 행과 파일이 그대로이며, 세 기록의 사진은 두 사람 모두 보고 자기 기록의 같은 업로드는 201이다")
    void onlyTheAuthorCanUpload() throws Exception {
        long ownerLog = VisitLogs.create(mvc, owner.cookie(), listing, today);
        long memberLog = VisitLogs.create(mvc, member.cookie(), listing, today);
        long left = new VisitLogs(jdbc).insert(listing, null, today, null, null, new LinkedHashMap<>(), clock.instant());
        List<Photo> kept = List.of(photos.insert(ownerLog, PHOTO), photos.insert(memberLog, PHOTO), photos.insert(left, PHOTO));
        List<Map<String, Object>> before = photos.expectExactly(kept);

        for (byte[] body : List.of(PHOTO, NOT_A_PHOTO)) {
            for (long log : List.of(memberLog, left)) {
                expectExactProblem(upload(owner, log, body), 403, VisitLogSecurityTest.PERMISSION_DENIED);
            }
            for (long log : List.of(ownerLog, left)) {
                expectExactProblem(upload(member, log, body), 403, VisitLogSecurityTest.PERMISSION_DENIED);
            }
        }
        photos.expectOnly(before, kept);

        for (Photo photo : kept) {
            VisitPhotos.expectPicture(mvc, owner.cookie(), photo.id(), PHOTO);
            VisitPhotos.expectPicture(mvc, member.cookie(), photo.id(), PHOTO);
        }
        // 짝: 작성자가 보낸 같은 본문은 저장된다
        VisitPhotos.create(mvc, owner.cookie(), ownerLog, PHOTO);
        VisitPhotos.create(mvc, member.cookie(), memberLog, PHOTO);
    }

    @Test
    @DisplayName("008/FR-016 008/US3-6 011/FR-014 011/US3-7 011/SC-006: 사진이 있는 기록을 남긴 member가 가구를 나가면 그 사진의 보기가 403 NO_HOUSEHOLD, 다른 가구에 들어간 뒤에는 404이고, 남은 owner는 그대로 본다")
    void memberWhoLeftCannotView() throws Exception {
        expectNotViewableAfter(write(MockMvcRequestBuilders.delete("/api/v1/household/membership"), member));
    }

    @Test
    @DisplayName("008/FR-016 008/US3-6 011/FR-014 011/US3-7 011/SC-006: 사진이 있는 기록을 남긴 member가 제거되면 그 사진의 보기가 403 NO_HOUSEHOLD, 다른 가구에 들어간 뒤에는 404이고, 남은 owner는 그대로 본다")
    void removedMemberCannotView() throws Exception {
        expectNotViewableAfter(write(MockMvcRequestBuilders.delete("/api/v1/household/members/" + member.userId()), owner));
    }

    @Test
    @DisplayName("008/FR-011 008/US1-16: 사진이 아닌 본문의 업로드는 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD, 다른 가구의 기록 404, 남의 기록 403 PERMISSION_DENIED의 순서로 거절되고, 내 기록이면 그 본문은 pointer #의 400이며 사진 행과 파일이 없고, 올바른 사진이면 201이다")
    void uploadIsRejectedInOrder() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);

        // 앞 단계에 걸리는 요청은 뒤 단계에도 걸린다. 순서가 바뀌면 본문이 달라진다
        expectExactProblem(mvc.perform(uploadFromOtherOrigin(log)).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
        expectExactProblem(send(uploadFromOtherOrigin(log), world.loner()), 403, ListingLocationSecurityTest.ORIGIN_REJECTED);
        expectExactProblem(upload(world.loner(), log, NOT_A_PHOTO), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        expectExactProblem(upload(world.ownerB(), log, NOT_A_PHOTO), 404, ResponseOrderSecurityTest.NOT_FOUND);
        expectExactProblem(upload(member, log, NOT_A_PHOTO), 403, VisitLogSecurityTest.PERMISSION_DENIED);
        expectExactProblem(upload(owner, log, NOT_A_PHOTO), 400, INVALID_PHOTO);
        photos.expectExactly(List.of());

        VisitPhotos.create(mvc, owner.cookie(), log, PHOTO);
    }

    @Test
    @DisplayName("008/FR-011 008/US1-16: 사진의 보기는 로그인이 없으면 401 UNAUTHENTICATED, 가구가 없으면 403 NO_HOUSEHOLD이고 구성원에게는 200이다")
    void viewRequiresLoginAndHousehold() throws Exception {
        long photo = photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO).id();
        MockHttpServletRequestBuilder withoutLogin = VisitPhotos.viewRequest(String.valueOf(photo));

        expectExactProblem(mvc.perform(withoutLogin).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
        expectExactProblem(view(world.loner(), photo), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        VisitPhotos.expectPicture(mvc, member.cookie(), photo, PHOTO);
    }

    @Test
    @DisplayName("008/FR-011 008/FR-013 008/US1-17: 뺀 단지의 내 기록에 사진이 아닌 본문을 업로드하면 400, 올바른 사진이면 409 COMPLEX_NOT_INTEREST이고 10장인 기록도 VISIT_PHOTO_LIMIT가 아니라 COMPLEX_NOT_INTEREST이며 사진 행과 파일이 그대로다. 보기는 두 구성원에게 409, 다른 가구 사람에게 404다")
    void removedComplexIsConflict() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        long full = VisitLogs.create(mvc, owner.cookie(), listing, today.minusDays(1));
        List<Photo> kept = IntStream.range(0, 10).mapToObj(i -> photos.insert(full, PHOTO)).toList();
        List<Map<String, Object>> before = photos.expectExactly(kept);
        expectExactProblem(upload(owner, full, PHOTO), 409, VISIT_PHOTO_LIMIT);
        Complexes.removeInterest(mvc, owner, complex);

        expectExactProblem(upload(owner, log, NOT_A_PHOTO), 400, INVALID_PHOTO);
        expectExactProblem(upload(owner, log, PHOTO), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(upload(owner, full, PHOTO), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        photos.expectOnly(before, kept);

        long photo = kept.getFirst().id();
        expectExactProblem(view(owner, photo), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(view(member, photo), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(view(world.ownerB(), photo), 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    @Test
    @DisplayName("008/FR-004 008/FR-014 008/SC-002: 업로드한 사진은 가구 번호와 UUID의 키에 저장되고, 저장된 바이트에는 업로드한 사진도 메타데이터를 삭제한 사진도 없으며, 그 키로 복호화한 내용과 다운로드한 사진에 메타데이터가 없고 그림은 같다")
    void storedFileIsEncryptedWithoutMetadata() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        assertThat(Jpegs.text(PHOTO)).as("전제: 업로드하는 사진에는 메타데이터가 있다").contains(Jpegs.MARKER);

        long uploaded = VisitPhotos.create(mvc, owner.cookie(), log, PHOTO);

        Photo photo = photos.rows(log).getFirst();
        photos.expectExactly(List.of(photo));
        assertThat(photo.id()).isEqualTo(uploaded);
        assertThat(photo.key()).matches(world.householdA() + "/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
        byte[] stored = store.bytes(photo.key());
        assertThat(Jpegs.text(stored)).doesNotContain(Jpegs.text(PHOTO), Jpegs.text(stripped(PHOTO)), Jpegs.MARKER);
        for (byte[] opened : List.of(cipher.decryptBytes(stored, photo.key()), VisitPhotos.view(mvc, member.cookie(), uploaded))) {
            assertThat(Jpegs.text(opened)).doesNotContain(Jpegs.MARKER);
            assertThat(Jpegs.pixels(opened)).isEqualTo(Jpegs.pixels(PHOTO));
        }
    }

    @Test
    @DisplayName("008/FR-014 실서버: 같은 가구의 한 사진의 파일을 다른 사진의 오브젝트 키 자리에 넣으면 그 사진의 보기가 code 없는 500이고 그림이 없으며, 파일을 옮기지 않은 사진은 그대로 보인다")
    void fileMovedToAnotherKeyDoesNotOpen() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        Photo target = photos.insert(log, PHOTO);
        Photo source = photos.insert(log, OTHER_PHOTO);
        VisitPhotos.expectPicture(mvc, owner.cookie(), target.id(), PHOTO);

        store.put(target.key(), store.bytes(source.key()), clock.instant());

        expectExactProblem(viewOnServer(owner, target.id()), 500, SERVER_ERROR);
        VisitPhotos.expectPicture(mvc, owner.cookie(), source.id(), OTHER_PHOTO);
    }

    @Test
    @DisplayName("008/FR-014: 두 가구의 사진 행의 storage_key를 맞바꾸면 두 가구 모두 자기 사진의 보기가 없는 사진과 글자까지 같은 404이고 다른 가구의 사진이 나오지 않는다")
    void swappedKeysOfTwoHouseholdsAreNotFound() throws Exception {
        Person other = world.ownerB();
        long otherListing = ListingWrite.register(mvc, other.cookie(), complex, "예시동 234-5");
        Photo photoA = photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO);
        Photo photoB = photos.insert(VisitLogs.create(mvc, other.cookie(), otherListing, today), OTHER_PHOTO);
        VisitPhotos.expectPicture(mvc, owner.cookie(), photoA.id(), PHOTO);
        VisitPhotos.expectPicture(mvc, other.cookie(), photoB.id(), OTHER_PHOTO);

        swapKeys(photoA, photoB);

        String missing = send(VisitPhotos.viewRequest(MISSING.getFirst()), owner).getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (MvcResult result : List.of(view(owner, photoA.id()), view(other, photoB.id()))) {
            expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
            assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(missing);
        }
    }

    @Test
    @DisplayName("011/US3-7 011/FR-014 011/SC-006: 다른 가구의 사진의 축소본 보기는 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값의 축소본 보기, 그 사진의 보기와 글자까지 같은 404이고, 그 가구의 구성원은 200이다")
    void otherHouseholdsThumbnailIsTheSameNotFound() throws Exception {
        long photo = photos.insertWithThumbnail(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO, THUMBNAIL).id();
        expectThumbnail(owner, photo, THUMBNAIL);
        expectThumbnail(member, photo, THUMBNAIL);

        List<MvcResult> results = new ArrayList<>(List.of(view(world.ownerB(), photo)));
        for (String id : idsWith(photo)) {
            results.add(send(VisitPhotos.thumbnailRequest(id), world.ownerB()));
        }

        List<String> bodies = new ArrayList<>();
        for (MvcResult result : results) {
            expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
            bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        }
        assertThat(bodies).as("모든 404 본문이 글자까지 같다").hasSize(6).containsOnly(bodies.getFirst());
    }

    @Test
    @DisplayName("011/US3-7 011/FR-014 011/SC-006: 축소본 보기는 로그인이 없으면 401 UNAUTHENTICATED, 가구가 없으면 403 NO_HOUSEHOLD이고 구성원에게는 200이다")
    void thumbnailRequiresLoginAndHousehold() throws Exception {
        long photo = photos.insertWithThumbnail(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO, THUMBNAIL).id();
        expectThumbnail(member, photo, THUMBNAIL);

        expectExactProblem(mvc.perform(VisitPhotos.thumbnailRequest(String.valueOf(photo))).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
        expectExactProblem(thumbnail(world.loner(), photo), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
    }

    @Test
    @DisplayName("011/US3-7 011/FR-014: 200이던 축소본 보기가 단지를 관심 단지에서 빼면 두 구성원에게 409 COMPLEX_NOT_INTEREST이고, 다른 가구 사람에게는 409보다 먼저 404다")
    void thumbnailInRemovedComplexIsConflict() throws Exception {
        long photo = photos.insertWithThumbnail(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO, THUMBNAIL).id();
        expectThumbnail(owner, photo, THUMBNAIL);

        Complexes.removeInterest(mvc, owner, complex);

        expectExactProblem(thumbnail(owner, photo), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(thumbnail(member, photo), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(thumbnail(world.ownerB(), photo), 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    @Test
    @DisplayName("011/FR-014 011/SC-006: 두 가구의 사진 행의 storage_key를 맞바꾸면 두 가구 모두 자기 사진의 축소본 보기가 없는 사진과 글자까지 같은 404이고 다른 가구의 축소본이 나오지 않는다")
    void swappedKeysOfTwoHouseholdsHideThumbnails() throws Exception {
        Person other = world.ownerB();
        long otherListing = ListingWrite.register(mvc, other.cookie(), complex, "예시동 234-5");
        Photo photoA = photos.insertWithThumbnail(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO, THUMBNAIL);
        Photo photoB = photos.insertWithThumbnail(VisitLogs.create(mvc, other.cookie(), otherListing, today), OTHER_PHOTO, OTHER_THUMBNAIL);
        expectThumbnail(owner, photoA.id(), THUMBNAIL);
        expectThumbnail(other, photoB.id(), OTHER_THUMBNAIL);

        swapKeys(photoA, photoB);

        String missing = send(VisitPhotos.thumbnailRequest(MISSING.getFirst()), owner).getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (MvcResult result : List.of(thumbnail(owner, photoA.id()), thumbnail(other, photoB.id()))) {
            expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
            assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(missing);
        }
    }

    @Test
    @DisplayName("011/US3-4 011/US3-8 011/FR-010 011/FR-011 011/SC-006: 사진 뒤에 이어 붙여 업로드한 축소본은 사진의 키에 -thumbnail을 붙인 자리에 저장되고, 저장된 바이트에는 업로드한 축소본도 메타데이터를 삭제한 축소본도 없으며, 자기 키로만 복호화되고 복호화한 내용과 축소본 보기에 메타데이터가 없고 그림은 같다. 저장된 사진과 사진 보기는 메타데이터를 삭제한 사진의 바이트뿐이다")
    void storedThumbnailIsEncryptedWithoutMetadata() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        assertThat(Jpegs.text(THUMBNAIL)).as("전제: 업로드하는 축소본에는 메타데이터가 있다").contains(Jpegs.MARKER);

        long uploaded = VisitPhotos.create(mvc, owner.cookie(), log, Jpegs.withThumbnail(PHOTO, THUMBNAIL));

        Photo photo = photos.rows(log).getFirst().withThumbnail();
        photos.expectExactly(List.of(photo));
        String thumbnailKey = photo.key() + "-thumbnail";
        byte[] stored = store.bytes(thumbnailKey);
        assertThat(Jpegs.text(stored)).doesNotContain(Jpegs.text(THUMBNAIL), Jpegs.text(stripped(THUMBNAIL)), Jpegs.MARKER);
        assertThatThrownBy(() -> cipher.decryptBytes(stored, photo.key())).as("사진의 키로 복호화").isInstanceOf(IllegalStateException.class);
        for (byte[] opened : List.of(cipher.decryptBytes(stored, thumbnailKey), VisitPhotos.thumbnail(mvc, member.cookie(), uploaded))) {
            assertThat(Jpegs.text(opened)).doesNotContain(Jpegs.MARKER);
            assertThat(Jpegs.pixels(opened)).isEqualTo(Jpegs.pixels(THUMBNAIL));
        }
        // 픽셀 비교는 첫 그림만 읽어, 이어 붙인 본문을 통째로 저장해도 통과한다
        for (byte[] opened : List.of(cipher.decryptBytes(store.bytes(photo.key()), photo.key()), VisitPhotos.view(mvc, member.cookie(), uploaded))) {
            assertThat(opened).isEqualTo(stripped(PHOTO));
        }
    }

    @Test
    @DisplayName("011/US3-8 011/FR-011 실서버: 두 사진의 축소본 파일을 맞바꾸면 두 축소본 보기가, 축소본을 그 사진의 자리로 옮기면 사진 보기가, 사진을 그 축소본의 자리로 옮기면 축소본 보기가 code 없는 500이고 그림이 없으며, 옮기지 않은 파일의 보기는 그대로다")
    void movedThumbnailDoesNotOpen() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        Photo first = photos.insertWithThumbnail(log, PHOTO, THUMBNAIL);
        Photo second = photos.insertWithThumbnail(log, OTHER_PHOTO, OTHER_THUMBNAIL);
        Photo thumbnailMoved = photos.insertWithThumbnail(log, PHOTO, THUMBNAIL);
        Photo photoMoved = photos.insertWithThumbnail(log, PHOTO, THUMBNAIL);
        for (Photo photo : List.of(first, thumbnailMoved, photoMoved)) {
            VisitPhotos.expectPicture(mvc, owner.cookie(), photo.id(), PHOTO);
            expectThumbnail(owner, photo.id(), THUMBNAIL);
        }
        expectThumbnail(owner, second.id(), OTHER_THUMBNAIL);

        byte[] firstThumbnail = store.bytes(first.key() + "-thumbnail");
        store.put(first.key() + "-thumbnail", store.bytes(second.key() + "-thumbnail"), clock.instant());
        store.put(second.key() + "-thumbnail", firstThumbnail, clock.instant());
        store.put(thumbnailMoved.key(), store.bytes(thumbnailMoved.key() + "-thumbnail"), clock.instant());
        store.put(photoMoved.key() + "-thumbnail", store.bytes(photoMoved.key()), clock.instant());

        for (Photo photo : List.of(first, second, photoMoved)) {
            expectExactProblem(thumbnailOnServer(owner, photo.id()), 500, SERVER_ERROR);
        }
        expectExactProblem(viewOnServer(owner, thumbnailMoved.id()), 500, SERVER_ERROR);
        VisitPhotos.expectPicture(mvc, owner.cookie(), first.id(), PHOTO);
        VisitPhotos.expectPicture(mvc, owner.cookie(), second.id(), OTHER_PHOTO);
        expectThumbnail(owner, thumbnailMoved.id(), THUMBNAIL);
        VisitPhotos.expectPicture(mvc, owner.cookie(), photoMoved.id(), PHOTO);
    }

    @Test
    @DisplayName("011/FR-014: 축소본을 이어 붙인 업로드의 응답은 사진 번호뿐이고, 그 응답과 축소본 보기의 응답에 오브젝트 키와 저장소 주소와 버킷 이름이 없으며, 축소본 보기의 응답은 image/jpeg, nosniff, 보관하지 않는 Cache-Control, 파일 이름 없는 inline, 다른 응답과 같은 CSP다")
    void thumbnailResponseHidesTheStorageAndIsNotCached() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);

        MvcResult uploaded = upload(owner, log, Jpegs.withThumbnail(PHOTO, THUMBNAIL));
        assertThat(uploaded.getResponse().getStatus()).isEqualTo(201);
        Photo photo = photos.rows(log).getFirst();
        assertThat(JSON.readTree(uploaded.getResponse().getContentAsString(StandardCharsets.UTF_8)))
                .isEqualTo(JSON.readTree("{\"visitPhotoId\": " + photo.id() + "}"));
        MvcResult viewed = thumbnail(owner, photo.id());
        assertThat(viewed.getResponse().getStatus()).isEqualTo(200);

        for (MvcResult result : List.of(uploaded, viewed)) {
            assertThat(wholeOf(result)).as(result.getRequest().getMethod() + " " + result.getRequest().getRequestURI())
                    .doesNotContain(photo.key(), photo.uuid(), endpoint, bucket);
        }
        expectHeader(viewed, HttpHeaders.CONTENT_TYPE, "image/jpeg");
        expectHeader(viewed, "X-Content-Type-Options", "nosniff");
        expectHeader(viewed, HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate");
        expectHeader(viewed, HttpHeaders.CONTENT_DISPOSITION, "inline");
        String policy = uploaded.getResponse().getHeader("Content-Security-Policy");
        assertThat(policy).as("전제: 다른 응답의 CSP").contains("default-src 'self'");
        expectHeader(viewed, "Content-Security-Policy", policy);
    }

    @Test
    @DisplayName("011/FR-014 실서버: estate 로거를 DEBUG로 바꿔도 축소본의 업로드와 보기가 성공, 404(다른 가구, 없어진 파일), 500(축소본과 사진의 저장 실패, 읽기 실패, 복호화 실패)으로 끝난 뒤 로그와 응답에 메타데이터와 오브젝트 키가 없다")
    void thumbnailLeaksNothingAtDebugLevel(CapturedOutput output) throws Throwable {
        atDebugLevel(output, () -> expectThumbnailLeaksNothing(output));
    }

    @Test
    @DisplayName("008/FR-014 011/US4-3: 업로드와 기록 목록과 보기의 응답에 오브젝트 키와 저장소 주소와 버킷 이름이 없고, 보기의 응답은 image/jpeg, nosniff, 보관하지 않는 Cache-Control, 파일 이름 없는 inline, 다른 응답과 같은 CSP다")
    void responsesHideTheStorageAndPhotoIsNotCached() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);

        MvcResult uploaded = upload(owner, log, PHOTO);
        assertThat(uploaded.getResponse().getStatus()).isEqualTo(201);
        Photo photo = photos.rows(log).getFirst();
        assertThat(JSON.readTree(uploaded.getResponse().getContentAsString(StandardCharsets.UTF_8)))
                .isEqualTo(JSON.readTree("{\"visitPhotoId\": " + photo.id() + "}"));
        MvcResult list = mvc.perform(secure(get(VisitLogs.path(String.valueOf(listing))), owner)).andReturn();
        assertThat(JSON.readTree(list.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("visitLogs").path(0).path("visitPhotoIds"))
                .as("목록에 이 사진이 있다").isEqualTo(JSON.readTree("[" + photo.id() + "]"));
        MvcResult viewed = view(owner, photo.id());
        assertThat(viewed.getResponse().getStatus()).isEqualTo(200);

        for (MvcResult result : List.of(uploaded, list, viewed)) {
            assertThat(wholeOf(result)).as(result.getRequest().getMethod() + " " + result.getRequest().getRequestURI())
                    .doesNotContain(photo.key(), photo.uuid(), endpoint, bucket);
        }
        expectHeader(viewed, HttpHeaders.CONTENT_TYPE, "image/jpeg");
        expectHeader(viewed, "X-Content-Type-Options", "nosniff");
        expectHeader(viewed, HttpHeaders.CACHE_CONTROL, "no-cache, no-store, max-age=0, must-revalidate");
        expectHeader(viewed, HttpHeaders.CONTENT_DISPOSITION, "inline");
        String policy = list.getResponse().getHeader("Content-Security-Policy");
        assertThat(policy).as("전제: 다른 응답의 CSP").contains("default-src 'self'");
        expectHeader(viewed, "Content-Security-Policy", policy);
    }

    @Test
    @DisplayName("008/FR-019 008/SC-007 실서버: 업로드와 보기가 성공, 400, 409, 404(가구 부분이 다른 키, 없어진 파일), 500(복호화 실패, 저장과 읽기 실패)으로 끝난 뒤 로그와 응답에 메타데이터와 오브젝트 키가 없다")
    void leaksNothing(CapturedOutput output) throws Exception {
        expectNothingLeaks(output);
    }

    @Test
    @DisplayName("008/FR-019 008/SC-007 실서버: estate 로거를 DEBUG로 바꿔도 업로드와 보기의 성공과 실패의 로그와 응답에 메타데이터와 오브젝트 키가 없다")
    void leaksNothingAtDebugLevel(CapturedOutput output) throws Throwable {
        atDebugLevel(output, () -> expectNothingLeaks(output));
    }

    @Test
    @DisplayName("008/FR-020 실서버: 파일 저장이 실패한 업로드와 파일 읽기가 실패한 보기는 code 없는 500이고 사진 행과 파일이 그대로이며, 저장소가 다시 응답하면 200과 201이다")
    void storeFailureIsServerError() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        List<Photo> kept = List.of(photos.insert(log, PHOTO));
        List<Map<String, Object>> before = photos.expectExactly(kept);

        store.failNext();
        expectExactProblem(uploadToServer(owner, String.valueOf(log), PHOTO), 500, SERVER_ERROR);
        store.failNext();
        expectExactProblem(viewOnServer(owner, kept.getFirst().id()), 500, SERVER_ERROR);
        photos.expectOnly(before, kept);

        VisitPhotos.expectPicture(mvc, owner.cookie(), kept.getFirst().id(), PHOTO);
        VisitPhotos.create(mvc, owner.cookie(), log, PHOTO);
    }

    @Test
    @DisplayName("011/US3-11 011/FR-018 실서버: 축소본을 이어 붙인 업로드의 첫째 저장(축소본)이 실패하면 code 없는 500이고 사진 행과 파일이 그대로이며, 둘째 저장(사진)이 실패하면 code 없는 500이고 사진 행은 그대로이고 -thumbnail로 끝나는 파일 하나만 늘어난다")
    void thumbnailUploadStoreFailureIsServerError() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        List<Photo> kept = List.of(photos.insert(log, PHOTO));
        List<Map<String, Object>> before = photos.expectExactly(kept);
        byte[] body = Jpegs.withThumbnail(PHOTO, THUMBNAIL);

        store.failCall(1);
        expectExactProblem(uploadToServer(owner, String.valueOf(log), body), 500, SERVER_ERROR);
        photos.expectOnly(before, kept);

        store.failCall(2);
        expectExactProblem(uploadToServer(owner, String.valueOf(log), body), 500, SERVER_ERROR);
        assertThat(photos.rows(log)).as("사진 행이 그대로").isEqualTo(kept);
        assertThat(store.keys()).as("원래 파일과 축소본 하나").hasSize(2).contains(kept.getFirst().key())
                .filteredOn(key -> key.endsWith("-thumbnail")).hasSize(1);
    }

    @Test
    @DisplayName("008/FR-023 008/FR-024 008/SC-006 008/US1-19 실서버: 업로드에 성공한 버킷의 표식이 다른 fingerprint로 바뀌면 다음 업로드는 code 없는 500이고 사진 행과 파일과 표식이 그대로이며, 짝이 다르다는 WARN이 한 줄이고 두 fingerprint가 로그와 응답에 없다. 저장된 사진의 보기는 200, 사진이 아닌 본문은 400, 남의 기록은 403 그대로다")
    void mismatchedBucketRejectsUpload(CapturedOutput output) throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        long othersLog = VisitLogs.create(mvc, member.cookie(), listing, today);
        long uploaded = VisitPhotos.create(mvc, owner.cookie(), log, PHOTO);
        List<Photo> kept = photos.rows(log);
        List<Map<String, Object>> before = photos.expectExactly(kept);
        String fingerprint = photos.fingerprint();
        assertThat(store.marker()).as("전제: 첫 업로드 뒤에는 짝이 맞다").contains(fingerprint);
        store.putMarker(OTHER_FINGERPRINT);
        int logStart = output.getAll().length();

        HttpResponse<String> rejected = uploadToServer(owner, String.valueOf(log), PHOTO);

        expectExactProblem(rejected, 500, SERVER_ERROR);
        photos.expectOnly(before, kept);
        assertThat(store.marker()).as("표식이 그대로").contains(OTHER_FINGERPRINT);
        VisitPhotos.expectPicture(mvc, owner.cookie(), uploaded, PHOTO);
        expectExactProblem(upload(owner, log, NOT_A_PHOTO), 400, INVALID_PHOTO);
        expectExactProblem(upload(owner, othersLog, PHOTO), 403, VisitLogSecurityTest.PERMISSION_DENIED);

        String logged = logSince(logStart, output);
        assertThat(logged.lines().filter(line -> line.contains(MISMATCH_WARNING)))
                .as("거절한 업로드의 경고 한 줄. 보기와 앞에서 거절된 업로드는 표식을 확인하지 않는다").hasSize(1).allMatch(line -> line.contains("WARN"));
        assertThat(logged).doesNotContain(fingerprint, OTHER_FINGERPRINT);
        assertThat(wholeOf(rejected)).doesNotContain(fingerprint, OTHER_FINGERPRINT);
    }

    @Test
    @DisplayName("008/FR-023: 표식이 없는 버킷에 업로드하면 이 데이터베이스의 system_identifier와 이름으로 표식을 만들고 201이다")
    void firstUploadPairsTheBucket() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        assertThat(store.marker()).as("전제: 표식이 없다").isEmpty();

        VisitPhotos.create(mvc, owner.cookie(), log, PHOTO);

        assertThat(store.marker()).contains(photos.fingerprint());
        photos.expectExactly(photos.rows(log));
    }

    @Test
    @DisplayName("008/FR-023 008/FR-024 실서버: 표식을 읽지 못하면 업로드가 code 없는 500이고 사진 행과 파일이 그대로다")
    void unreadableMarkerRejectsUpload() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        List<Photo> kept = List.of(photos.insert(log, PHOTO));
        List<Map<String, Object>> before = photos.expectExactly(kept);
        store.failMarkerReads();

        expectExactProblem(uploadToServer(owner, String.valueOf(log), PHOTO), 500, SERVER_ERROR);

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-012 008/SC-004 008/US2-4: 다른 가구의 사진의 삭제는 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값과 글자까지 같은 404이고 사진 행과 파일이 그대로이며, 작성자의 같은 삭제는 204다")
    void otherHouseholdCannotDelete() throws Exception {
        List<Photo> kept = List.of(photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO));
        List<Map<String, Object>> before = photos.expectExactly(kept);

        List<String> bodies = new ArrayList<>();
        for (String id : idsWith(kept.getFirst().id())) {
            MvcResult result = send(VisitPhotos.deleteRequest(id), world.ownerB());
            expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
            bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        }

        assertThat(bodies).as("모든 404 본문이 글자까지 같다").hasSize(5).containsOnly(bodies.getFirst());
        photos.expectOnly(before, kept);
        VisitPhotos.expectDeleted(mvc, owner.cookie(), kept.getFirst().id());
        photos.expectOnly(before, List.of());
    }

    @Test
    @DisplayName("008/FR-010 008/SC-004 008/US2-4: owner와 member가 서로의 사진이나 작성자가 비워진 기록의 사진을 삭제하면 403 PERMISSION_DENIED이고 사진 행과 파일이 그대로이며, 자기 사진의 삭제는 204이고 그 사진만 없어진다")
    void onlyTheAuthorCanDelete() throws Exception {
        Photo ownerPhoto = photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO);
        Photo memberPhoto = photos.insert(VisitLogs.create(mvc, member.cookie(), listing, today), PHOTO);
        Photo left = photos.insert(new VisitLogs(jdbc).insert(listing, null, today, null, null, new LinkedHashMap<>(), clock.instant()), PHOTO);
        List<Photo> kept = List.of(ownerPhoto, memberPhoto, left);
        List<Map<String, Object>> before = photos.expectExactly(kept);

        for (Photo photo : List.of(memberPhoto, left)) {
            expectExactProblem(delete(owner, photo), 403, VisitLogSecurityTest.PERMISSION_DENIED);
        }
        for (Photo photo : List.of(ownerPhoto, left)) {
            expectExactProblem(delete(member, photo), 403, VisitLogSecurityTest.PERMISSION_DENIED);
        }
        photos.expectOnly(before, kept);

        VisitPhotos.expectDeleted(mvc, owner.cookie(), ownerPhoto.id());
        VisitPhotos.expectDeleted(mvc, member.cookie(), memberPhoto.id());
        photos.expectOnly(before, List.of(left));
    }

    @Test
    @DisplayName("008/FR-011: 사진의 삭제는 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD의 순서로 거절되고, 작성자도 다른 Origin이면 403이며 사진 행과 파일이 그대로다")
    void deletionRequiresLoginOriginAndHousehold() throws Exception {
        List<Photo> kept = List.of(photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO));
        List<Map<String, Object>> before = photos.expectExactly(kept);

        // 앞 단계에 걸리는 요청은 뒤 단계에도 걸린다. 순서가 바뀌면 본문이 달라진다
        expectExactProblem(mvc.perform(deleteFromOtherOrigin(kept.getFirst())).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
        for (Person person : List.of(world.loner(), owner)) {
            expectExactProblem(send(deleteFromOtherOrigin(kept.getFirst()), person), 403, ListingLocationSecurityTest.ORIGIN_REJECTED);
        }
        expectExactProblem(delete(world.loner(), kept.getFirst()), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-011 008/FR-013 008/US2-5: 뺀 단지의 내 사진의 삭제는 409 COMPLEX_NOT_INTEREST, 같은 가구의 남의 사진의 삭제는 403 PERMISSION_DENIED이고 사진 행과 파일이 그대로다")
    void deletionInRemovedComplexIsConflict() throws Exception {
        Photo mine = photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO);
        Photo others = photos.insert(VisitLogs.create(mvc, member.cookie(), listing, today), PHOTO);
        List<Photo> kept = List.of(mine, others);
        List<Map<String, Object>> before = photos.expectExactly(kept);
        Complexes.removeInterest(mvc, owner, complex);

        expectExactProblem(delete(owner, mine), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(delete(owner, others), 403, VisitLogSecurityTest.PERMISSION_DENIED);

        photos.expectOnly(before, kept);
    }

    @Test
    @DisplayName("008/FR-008: 200으로 보이던 내 사진을 삭제하면 그 사진의 보기가 404 NOT_FOUND다")
    void deletedPhotoIsNotFound() throws Exception {
        Photo photo = photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO);
        VisitPhotos.expectPicture(mvc, owner.cookie(), photo.id(), PHOTO);

        VisitPhotos.expectDeleted(mvc, owner.cookie(), photo.id());

        expectExactProblem(view(owner, photo.id()), 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    @Test
    @DisplayName("011/US3-9 011/FR-015 011/SC-007: 축소본이 있는 사진 둘과 없는 사진 하나에서 축소본이 있는 것을 삭제하면 204이고 그 사진 행과 두 파일만 없어지며, 이어서 축소본이 없는 것을 삭제해도 204이고 남은 사진의 두 파일은 그대로다")
    void deletingPhotoRemovesItsThumbnail() throws Exception {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        Photo target = photos.insertWithThumbnail(log);
        Photo withoutThumbnail = photos.insert(log);
        Photo other = photos.insertWithThumbnail(log);
        List<Map<String, Object>> before = photos.expectExactly(List.of(target, withoutThumbnail, other));

        VisitPhotos.expectDeleted(mvc, owner.cookie(), target.id());
        photos.expectOnly(before, List.of(withoutThumbnail, other));

        VisitPhotos.expectDeleted(mvc, owner.cookie(), withoutThumbnail.id());
        photos.expectOnly(before, List.of(other));
    }

    @Test
    @DisplayName("008/FR-024 008/US1-19 011/US3-9 011/FR-015: 표식이 다른 fingerprint면 내 사진의 삭제는 204이고 사진 행만 없어지며 파일과 표식은 그대로이고 저장소에 삭제를 요청하지 않는다. 짝이 다르다는 WARN이 한 줄이고 파일 1개를 삭제하지 못했다는 경고가 있으며 두 fingerprint와 오브젝트 키가 로그에 없다")
    void mismatchedBucketKeepsFileOfDeletedPhoto(CapturedOutput output) throws Exception {
        Photo photo = photos.insertWithThumbnail(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO, THUMBNAIL);
        int logStart = output.getAll().length();

        photos.expectFilesKept(mvc, StoreTrouble.OTHER_MARKER, VisitPhotos.deleteRequest(String.valueOf(photo.id())).cookie(owner.cookie()),
                List.of(photo), output);

        String logged = logSince(logStart, output);
        assertThat(logged.lines().filter(line -> line.contains(MISMATCH_WARNING))).hasSize(1).allMatch(line -> line.contains("WARN"));
        assertThat(logged).doesNotContain(photos.fingerprint(), OTHER_FINGERPRINT);
    }

    @Test
    @DisplayName("008/FR-024: 표식이 없으면 내 사진의 삭제는 204이고 사진 행만 없어지며 파일은 그대로이고 저장소에 삭제를 요청하지 않으며 표식이 만들어지지 않는다")
    void unpairedBucketKeepsFileOfDeletedPhoto(CapturedOutput output) throws Exception {
        Photo photo = photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO);

        photos.expectFilesKept(mvc, StoreTrouble.NO_MARKER, VisitPhotos.deleteRequest(String.valueOf(photo.id())).cookie(owner.cookie()),
                List.of(photo), output);
    }

    @Test
    @DisplayName("008/FR-019 008/FR-024: 표식 읽기만 실패하면 내 사진의 삭제는 204이고 사진 행만 없어지며 파일은 그대로이고 저장소에 삭제를 요청하지 않는다. 파일 1개를 삭제하지 못했다는 경고가 있고 오브젝트 키가 로그에 없다")
    void unreadableMarkerKeepsFileOfDeletedPhoto(CapturedOutput output) throws Exception {
        Photo photo = photos.insert(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO);

        photos.expectFilesKept(mvc, StoreTrouble.MARKER_READ_FAILS, VisitPhotos.deleteRequest(String.valueOf(photo.id())).cookie(owner.cookie()),
                List.of(photo), output);
    }

    @Test
    @DisplayName("008/FR-019 008/SC-007 008/US3-5 011/US3-9 011/FR-015: 저장소의 모든 호출이 실패하면 내 사진의 삭제는 204이고 사진 행만 없어지며 파일은 그대로이고 저장소에 삭제를 요청하지 않는다. 파일 1개를 삭제하지 못했다는 경고가 있고 오브젝트 키가 로그에 없다")
    void stoppedStoreKeepsFileOfDeletedPhoto(CapturedOutput output) throws Exception {
        Photo photo = photos.insertWithThumbnail(VisitLogs.create(mvc, owner.cookie(), listing, today), PHOTO, THUMBNAIL);

        photos.expectFilesKept(mvc, StoreTrouble.EVERY_CALL_FAILS, VisitPhotos.deleteRequest(String.valueOf(photo.id())).cookie(owner.cookie()),
                List.of(photo), output);
    }

    @Test
    @DisplayName("008/FR-019 008/SC-007: estate 로거를 DEBUG로 바꿔도 사진 삭제의 성공과 파일 삭제 실패(204이고 파일이 남음)의 로그에 오브젝트 키가 없다")
    void deletionLeaksNoKey(CapturedOutput output) throws Throwable {
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        Photo deleted = photos.insert(log, PHOTO);
        Photo fileKept = photos.insert(log, PHOTO);
        int logStart = output.getAll().length();

        atDebugLevel(output, () -> {
            VisitPhotos.expectDeleted(mvc, owner.cookie(), deleted.id());
            assertThat(store.keys()).as("성공한 삭제").containsExactly(fileKept.key());
            store.failNext();
            VisitPhotos.expectDeleted(mvc, owner.cookie(), fileKept.id());
        });

        assertThat(store.deleteCalls()).as("전제: 두 번 모두 그 사진의 두 키를 한 번에 요청했다").satisfiesExactly(
                keys -> assertThat(keys).containsExactlyInAnyOrderElementsOf(deleted.deletionKeys()),
                keys -> assertThat(keys).containsExactlyInAnyOrderElementsOf(fileKept.deletionKeys()));
        assertThat(store.keys()).as("전제: 파일 삭제가 실패했다").containsExactly(fileKept.key());
        String logged = logSince(logStart, output);
        expectKeptWarning(logged, List.of(fileKept));
        assertThat(logged).doesNotContain(deleted.uuid());
    }

    private MvcResult delete(Person person, Photo photo) throws Exception {
        return VisitPhotos.delete(mvc, person.cookie(), photo.id());
    }

    private static MockHttpServletRequestBuilder deleteFromOtherOrigin(Photo photo) {
        return https(MockMvcRequestBuilders.delete(VisitPhotos.photoPath(String.valueOf(photo.id())))).header(HttpHeaders.ORIGIN, OTHER_ORIGIN);
    }

    /** member가 사진이 있는 기록을 남기고 가구를 떠나면 사진과 축소본의 보기가 403 NO_HOUSEHOLD, 다른 가구에 들어간 뒤에는 404이고 남은 owner는 그대로 본다. */
    private void expectNotViewableAfter(MockHttpServletRequestBuilder departure) throws Exception {
        long photo = photos.insertWithThumbnail(VisitLogs.create(mvc, member.cookie(), listing, today), PHOTO, THUMBNAIL).id();
        VisitPhotos.expectPicture(mvc, member.cookie(), photo, PHOTO);
        expectThumbnail(member, photo, THUMBNAIL);

        mvc.perform(departure).andExpect(status().isNoContent());

        expectExactProblem(view(member, photo), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        expectExactProblem(thumbnail(member, photo), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        VisitPhotos.expectPicture(mvc, owner.cookie(), photo, PHOTO);
        expectThumbnail(owner, photo, THUMBNAIL);
        households.accept(member, households.invite(world.ownerB(), 3));
        expectExactProblem(view(member, photo), 404, ResponseOrderSecurityTest.NOT_FOUND);
        expectExactProblem(thumbnail(member, photo), 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    /** 업로드와 보기를 성공과 실패의 종류마다 한 번씩 보낸 로그와 응답에 메타데이터의 가짜 글자와 오브젝트 키가 없다. */
    private void expectNothingLeaks(CapturedOutput output) throws Exception {
        // 앞 사례가 남긴 출력(실패한 사례의 요청 덤프 포함)은 보지 않는다
        int logStart = output.getAll().length();
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        String logId = String.valueOf(log);
        List<String> responses = new ArrayList<>();

        MvcResult uploaded = upload(owner, log, PHOTO);
        assertThat(uploaded.getResponse().getStatus()).isEqualTo(201);
        responses.add(wholeOf(uploaded));
        Photo photo = photos.rows(log).getFirst();
        MvcResult viewed = view(owner, photo.id());
        assertThat(viewed.getResponse().getStatus()).isEqualTo(200);
        responses.add(wholeOf(viewed));

        MvcResult invalid = upload(owner, log, NOT_A_PHOTO);
        expectExactProblem(invalid, 400, INVALID_PHOTO);
        responses.add(wholeOf(invalid));

        // 앞부분만 같은 가구 번호다. 그 키의 파일은 열리므로 404는 가구 부분을 대조한 결과다
        Photo foreign = photos.insert(log, PHOTO);
        String foreignKey = world.householdA() + "1/" + UUID.randomUUID();
        store.put(foreignKey, cipher.encrypt(PHOTO, foreignKey), clock.instant());
        moveKey(foreign.id(), foreignKey);
        Photo missing = photos.insert(log, PHOTO);
        store.deleteAll(List.of(missing.key()));
        for (Photo notFound : List.of(foreign, missing)) {
            MvcResult result = view(owner, notFound.id());
            expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
            responses.add(wholeOf(result));
        }

        Photo broken = photos.insert(log, PHOTO);
        store.put(broken.key(), store.bytes(photo.key()), clock.instant());
        HttpResponse<String> notDecrypted = viewOnServer(owner, broken.id());
        store.failNext();
        HttpResponse<String> notSaved = uploadToServer(owner, logId, PHOTO);
        store.failNext();
        HttpResponse<String> notRead = viewOnServer(owner, photo.id());
        for (HttpResponse<String> failed : List.of(notDecrypted, notSaved, notRead)) {
            expectExactProblem(failed, 500, SERVER_ERROR);
            responses.add(wholeOf(failed));
        }

        Complexes.removeInterest(mvc, owner, complex);
        for (MvcResult conflict : List.of(upload(owner, log, PHOTO), view(owner, photo.id()))) {
            expectExactProblem(conflict, 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
            responses.add(wholeOf(conflict));
        }

        assertThat(photo.key()).as("전제: 키의 모양").containsPattern(ANY_KEY);
        assertThat(logSince(logStart, output)).as("로그").doesNotContain(Jpegs.MARKER).doesNotContainPattern(ANY_KEY);
        assertThat(responses).hasSize(10).allSatisfy(response -> assertThat(response).as("응답").doesNotContain(Jpegs.MARKER)
                .doesNotContainPattern(ANY_KEY));
    }

    /** 축소본의 업로드와 보기를 성공, 404, 500의 종류마다 한 번씩 보낸 로그와 응답에 메타데이터의 가짜 글자와 오브젝트 키가 없다. */
    private void expectThumbnailLeaksNothing(CapturedOutput output) throws Exception {
        int logStart = output.getAll().length();
        long log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        byte[] body = Jpegs.withThumbnail(PHOTO, THUMBNAIL);
        List<String> responses = new ArrayList<>();

        MvcResult uploaded = upload(owner, log, body);
        assertThat(uploaded.getResponse().getStatus()).isEqualTo(201);
        responses.add(wholeOf(uploaded));
        Photo photo = photos.rows(log).getFirst().withThumbnail();
        photos.expectExactly(List.of(photo));
        MvcResult viewed = thumbnail(owner, photo.id());
        assertThat(viewed.getResponse().getStatus()).isEqualTo(200);
        responses.add(wholeOf(viewed));

        Photo missing = photos.insertWithThumbnail(log, PHOTO, THUMBNAIL);
        store.deleteAll(missing.keys());
        for (MvcResult notFound : List.of(thumbnail(world.ownerB(), photo.id()), thumbnail(owner, missing.id()))) {
            expectExactProblem(notFound, 404, ResponseOrderSecurityTest.NOT_FOUND);
            responses.add(wholeOf(notFound));
        }

        Photo broken = photos.insertWithThumbnail(log, PHOTO, THUMBNAIL);
        store.put(broken.key() + "-thumbnail", store.bytes(photo.key() + "-thumbnail"), clock.instant());
        HttpResponse<String> notDecrypted = thumbnailOnServer(owner, broken.id());
        store.failCall(1);
        HttpResponse<String> thumbnailNotSaved = uploadToServer(owner, String.valueOf(log), body);
        store.failCall(2);
        HttpResponse<String> photoNotSaved = uploadToServer(owner, String.valueOf(log), body);
        store.failNext();
        HttpResponse<String> notRead = thumbnailOnServer(owner, photo.id());
        for (HttpResponse<String> failed : List.of(notDecrypted, thumbnailNotSaved, photoNotSaved, notRead)) {
            expectExactProblem(failed, 500, SERVER_ERROR);
            responses.add(wholeOf(failed));
        }

        assertThat(photo.key()).as("전제: 키의 모양").containsPattern(ANY_KEY);
        assertThat(logSince(logStart, output)).as("로그").doesNotContain(Jpegs.MARKER).doesNotContainPattern(ANY_KEY);
        assertThat(responses).hasSize(8).allSatisfy(response -> assertThat(response).as("응답").doesNotContain(Jpegs.MARKER)
                .doesNotContainPattern(ANY_KEY));
    }

    /** 이 사람이 축소본 보기로 받은 그림의 픽셀이 원래 축소본과 같다. */
    private void expectThumbnail(Person person, long photoId, byte[] original) throws Exception {
        assertThat(Jpegs.pixels(VisitPhotos.thumbnail(mvc, person.cookie(), photoId))).isEqualTo(Jpegs.pixels(original));
    }

    /** 메타데이터를 삭제한 바이트. */
    private static byte[] stripped(byte[] jpeg) {
        return JpegMetadata.strip(jpeg, 0, 2048).orElseThrow().jpeg();
    }

    /** 두 사진 행의 storage_key를 맞바꾼다. storage_key가 유니크라 임시 값을 거친다. */
    private void swapKeys(Photo first, Photo second) {
        moveKey(first.id(), "swapping");
        moveKey(second.id(), first.key());
        moveKey(first.id(), second.key());
    }

    private void moveKey(long photoId, String key) {
        assertThat(jdbc.sql("update visit_photo set storage_key = :key where id = :id").param("key", key).param("id", photoId).update()).isOne();
    }

    private static List<String> idsWith(long id) {
        List<String> ids = new ArrayList<>(MISSING);
        ids.add(String.valueOf(id));
        return ids;
    }

    private static void expectHeader(MvcResult result, String name, String value) {
        assertThat(result.getResponse().getHeaders(name)).as(name).containsExactly(value);
    }

    private MvcResult view(Person person, long photoId) throws Exception {
        return send(VisitPhotos.viewRequest(String.valueOf(photoId)), person);
    }

    private MvcResult thumbnail(Person person, long photoId) throws Exception {
        return send(VisitPhotos.thumbnailRequest(String.valueOf(photoId)), person);
    }

    private MvcResult upload(Person person, long visitLogId, byte[] body) throws Exception {
        return VisitPhotos.upload(mvc, person.cookie(), visitLogId, body);
    }

    private MvcResult send(MockHttpServletRequestBuilder request, Person person) throws Exception {
        return mvc.perform(request.cookie(person.cookie())).andReturn();
    }

    private static MockHttpServletRequestBuilder uploadFromOtherOrigin(long visitLogId) {
        return https(post(VisitPhotos.uploadPath(String.valueOf(visitLogId)))).header(HttpHeaders.ORIGIN, OTHER_ORIGIN)
                .contentType(MediaType.IMAGE_JPEG).content(NOT_A_PHOTO);
    }

    private HttpResponse<String> uploadToServer(Person person, String visitLogId, byte[] body) throws Exception {
        return uploadToServer(person, visitLogId, MediaType.IMAGE_JPEG_VALUE, body);
    }

    private HttpResponse<String> uploadToServer(Person person, String visitLogId, String contentType, byte[] body) throws Exception {
        return server.send(HttpRequest.newBuilder(server.url(VisitPhotos.uploadPath(visitLogId)))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .header(HttpHeaders.CONTENT_TYPE, contentType).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN)
                .header(HttpHeaders.COOKIE, sessionCookie(person)));
    }

    /** 파일 파트 하나에 이 내용을 담은 올바른 multipart 본문. */
    private static byte[] multipart(byte[] file) {
        String head = "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"photo.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\n";
        return (head + Jpegs.text(file) + "\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.ISO_8859_1);
    }

    private HttpResponse<String> viewOnServer(Person person, long photoId) throws Exception {
        return viewOnServer(person, VisitPhotos.photoPath(String.valueOf(photoId)));
    }

    private HttpResponse<String> thumbnailOnServer(Person person, long photoId) throws Exception {
        return viewOnServer(person, VisitPhotos.thumbnailPath(String.valueOf(photoId)));
    }

    private HttpResponse<String> viewOnServer(Person person, String path) throws Exception {
        return server.send(HttpRequest.newBuilder(server.url(path)).GET()
                .header(HttpHeaders.ACCEPT, "image/*").header(HttpHeaders.COOKIE, sessionCookie(person)));
    }

    private static String sessionCookie(Person person) {
        return LoginClient.SESSION_COOKIE + "=" + person.cookie().getValue();
    }

    /** 응답의 머리글과 본문. 본문은 바이트 하나를 글자 하나로 읽는다. */
    private static String wholeOf(MvcResult result) {
        StringBuilder whole = new StringBuilder();
        for (String name : result.getResponse().getHeaderNames()) {
            whole.append(name).append(": ").append(result.getResponse().getHeaders(name)).append('\n');
        }
        return whole.append(Jpegs.text(result.getResponse().getContentAsByteArray())).toString();
    }

    private static String wholeOf(HttpResponse<String> response) {
        return response.headers().map() + "\n" + response.body();
    }
}
