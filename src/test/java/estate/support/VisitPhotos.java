package estate.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import jakarta.servlet.http.Cookie;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;

import estate.common.crypto.ColumnCipher;
import estate.listing.application.VisitPhotoFiles;
import estate.listing.photo.PhotoBucketPair;
import estate.listing.photo.PhotoProperties;
import estate.listing.photo.PhotoStore;

/**
 * 사진 테스트 도우미: {@code new VisitPhotos(jdbc, store, cipher)}. 업로드가 만드는 것과 같은 모양의 행과 암호화한 파일을 API 없이 넣는다.
 * 넣은 행과 파일은 {@code @LoginIntegrationTest}의 Reset이 지운다.
 */
public class VisitPhotos {

    /** 사진 행의 번호와 오브젝트 키, 축소본 파일도 있는지. 축소본이 있는지는 테스트가 정한다. */
    public record Photo(long id, String key, boolean thumbnail) {

        /** 축소본이 없는 사진. */
        public Photo(long id, String key) {
            this(id, key, false);
        }

        /** 오브젝트 키에서 가구 번호를 뺀 부분. */
        public String uuid() {
            return key.substring(key.indexOf('/') + 1);
        }

        /** 이 사진의 파일 키: 사진, 축소본이 있으면 그다음에 축소본. 접미사는 운영 코드에서 가져오지 않는다(바뀌면 저장된 축소본을 잃는다). */
        public List<String> keys() {
            return thumbnail ? List.of(key, key + "-thumbnail") : List.of(key);
        }

        /** 이 사진을 삭제할 때 저장소에 요청하는 키. 축소본이 있는지 기록하지 않으므로 없는 사진에도 두 키다. */
        public List<String> deletionKeys() {
            return List.of(key, key + "-thumbnail");
        }

        /** 축소본을 이어 붙여 업로드한 사진을 두 키의 사진으로. */
        public Photo withThumbnail() {
            return new Photo(id, key, true);
        }
    }

    /** 이 데이터베이스의 것이 아닌 표식. */
    public static final String OTHER_FINGERPRINT = "1234567890123456789/other_database";

    /** 사진 행을 삭제한 뒤 파일을 삭제하지 못하는 경우. */
    public enum StoreTrouble {
        DELETE_CALL_FAILS(FakePhotoStore::failNext),
        EVERY_CALL_FAILS(FakePhotoStore::failAlways),
        OTHER_MARKER(store -> store.putMarker(OTHER_FINGERPRINT)),
        NO_MARKER(FakePhotoStore::removeMarker),
        MARKER_READ_FAILS(FakePhotoStore::failMarkerReads);

        private final Consumer<FakePhotoStore> cause;

        StoreTrouble(Consumer<FakePhotoStore> cause) {
            this.cause = cause;
        }
    }

    private static final String DELETE_BLOCKED = "test_block_row_delete가 막은 삭제";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcClient jdbc;
    private final FakePhotoStore store;
    private final ColumnCipher cipher;

    public VisitPhotos(JdbcClient jdbc, FakePhotoStore store, ColumnCipher cipher) {
        this.jdbc = jdbc;
        this.store = store;
        this.cipher = cipher;
    }

    /** 작은 가짜 사진 한 장을 넣는다. */
    public Photo insert(long visitLogId) {
        return insert(visitLogId, Jpegs.baseline(8, 8));
    }

    /** 그 기록의 행과 암호화한 파일을 넣는다. 저장소에 표식이 없으면 업로드가 한 일과 같게 이 데이터베이스의 표식도 넣는다. */
    public Photo insert(long visitLogId, byte[] jpeg) {
        long householdId = jdbc.sql("select l.household_id from visit_log v join listing l on l.id = v.listing_id where v.id = :id")
                .param("id", visitLogId).query(Long.class).single();
        Photo photo = new Photo(jdbc.sql("select nextval('visit_photo_id_seq')").query(Long.class).single(),
                householdId + "/" + UUID.randomUUID());
        if (store.marker().isEmpty()) {
            store.putMarker(fingerprint());
        }
        store.put(photo.key(), cipher.encrypt(jpeg, photo.key()));
        jdbc.sql("insert into visit_photo (id, visit_log_id, storage_key) values (:id, :log, :key)")
                .param("id", photo.id()).param("log", visitLogId).param("key", photo.key()).update();
        return photo;
    }

    /** 작은 가짜 사진과 그보다 작은 가짜 축소본을 넣는다. */
    public Photo insertWithThumbnail(long visitLogId) {
        return insertWithThumbnail(visitLogId, Jpegs.baseline(8, 8), Jpegs.baseline(4, 4));
    }

    /** {@link #insert(long, byte[])}에 더해, 축소본도 자기 키를 추가 인증 데이터로 암호화해 넣는다. */
    public Photo insertWithThumbnail(long visitLogId, byte[] jpeg, byte[] thumbnail) {
        Photo photo = insert(visitLogId, jpeg).withThumbnail();
        String thumbnailKey = photo.keys().getLast();
        store.put(thumbnailKey, cipher.encrypt(thumbnail, thumbnailKey));
        return photo;
    }

    /** 이 기록의 사진 행을 번호 오름차순으로. 축소본이 없는 사진으로 준다. */
    public List<Photo> rows(long visitLogId) {
        return jdbc.sql("select id, storage_key from visit_photo where visit_log_id = :id order by id").param("id", visitLogId)
                .query((rs, n) -> new Photo(rs.getLong("id"), rs.getString("storage_key"))).list();
    }

    /** 사진 행의 번호와 저장소의 파일 키가 넘긴 사진들과 정확히 같음을 확인하고 행 전체를 번호 오름차순으로 준다. */
    public List<Map<String, Object>> expectExactly(List<Photo> photos) {
        List<Map<String, Object>> rows = allRows();
        assertThat(rows).as("지금 있는 사진 행").extracting(row -> row.get("id"))
                .containsExactlyInAnyOrderElementsOf(photos.stream().map(Photo::id).toList());
        assertThat(store.keys()).as("지금 있는 파일")
                .containsExactlyInAnyOrderElementsOf(photos.stream().flatMap(photo -> photo.keys().stream()).toList());
        return rows;
    }

    /** 남을 사진의 행은 {@code before}의 값까지 그대로이고 그 행뿐이며, 파일도 남을 사진의 것뿐이다. */
    public void expectOnly(List<Map<String, Object>> before, List<Photo> kept) {
        Set<Long> ids = kept.stream().map(Photo::id).collect(Collectors.toSet());
        assertThat(allRows()).as("남을 사진의 행만 그대로 있다")
                .isEqualTo(before.stream().filter(row -> ids.contains(row.get("id"))).toList()).hasSize(kept.size());
        assertThat(store.keys()).as("남을 사진의 파일만 있다")
                .containsExactlyInAnyOrderElementsOf(kept.stream().flatMap(photo -> photo.keys().stream()).toList());
    }

    /** 이 테이블의 행 삭제를 트리거로 실패시키는 동안 보낸 삭제 요청이 그 실패로 끝나고, 기록 행과 사진 행과 파일이 그대로이며 저장소가 삭제 요청을 받지 않았다. */
    public void expectRolledBack(MockMvc mvc, String table, MockHttpServletRequestBuilder deletion, List<Photo> photos) {
        List<Map<String, Object>> before = expectExactly(photos);
        List<Map<String, Object>> visitLogs = visitLogRows();
        try {
            jdbc.sql("create or replace function test_block_row_delete() returns trigger language plpgsql as $$ begin raise exception '"
                    + DELETE_BLOCKED + "'; end $$").update();
            jdbc.sql("create trigger test_block_row_delete before delete on " + table
                    + " for each row execute function test_block_row_delete()").update();

            assertThatThrownBy(() -> mvc.perform(deletion)).hasStackTraceContaining(DELETE_BLOCKED);
        } finally {
            jdbc.sql("drop trigger if exists test_block_row_delete on " + table).update();
            jdbc.sql("drop function if exists test_block_row_delete()").update();
        }
        assertThat(visitLogRows()).as("기록 행이 그대로").isEqualTo(visitLogs);
        expectOnly(before, photos);
        assertThat(store.deleteCalls()).as("저장소가 받은 삭제").isEmpty();
    }

    /** 이 경우의 저장소에서 보낸 삭제 요청이 204이고 사진 행이 없으며, 파일과 표식은 그대로이고 로그에 {@link #expectKeptWarning}의 경고가 있다. photos는 이 요청이 삭제할 사진 전부다. */
    public void expectFilesKept(MockMvc mvc, StoreTrouble trouble, MockHttpServletRequestBuilder deletion, List<Photo> photos,
            CapturedOutput output) throws Exception {
        expectExactly(photos);
        trouble.cause.accept(store);
        Optional<String> marker = store.marker();
        int logStart = output.getAll().length();

        assertThat(mvc.perform(deletion).andReturn().getResponse().getStatus()).as("삭제").isEqualTo(204);

        assertThat(allRows()).as("사진 행").isEmpty();
        assertThat(store.keys()).as("파일이 그대로")
                .containsExactlyInAnyOrderElementsOf(photos.stream().flatMap(photo -> photo.keys().stream()).toList());
        assertThat(store.marker()).as("표식이 그대로").isEqualTo(marker);
        assertThat(store.deleteCalls().stream().flatMap(List::stream)).as("저장소가 받은 삭제. 짝을 확인하지 못하면 없다")
                .containsExactlyInAnyOrderElementsOf(trouble == StoreTrouble.DELETE_CALL_FAILS
                        ? photos.stream().flatMap(photo -> photo.deletionKeys().stream()).toList() : List.of());
        assertThat(expectKeptWarning(LogCapture.logSince(logStart, output), photos)).as("경고에 적힌 종류")
                .contains(trouble == StoreTrouble.DELETE_CALL_FAILS ? "가짜 저장소의 실패" : "짝 확인 실패");
    }

    /** 삭제하지 못한 사진의 수를 적은 WARN이 한 줄이고 그 오브젝트 키가 없는 로그다. 그 줄을 준다. */
    public static String expectKeptWarning(String log, List<Photo> photos) {
        List<String> warnings = log.lines().filter(line -> line.contains("사진 파일 " + photos.size() + "개를 삭제하지 못했습니다")).toList();
        assertThat(warnings).as("파일을 남겼다는 경고").hasSize(1).allMatch(line -> line.contains("WARN"));
        assertThat(log).doesNotContain(photos.stream().map(Photo::uuid).toList());
        return warnings.get(0);
    }

    private List<Map<String, Object>> visitLogRows() {
        return jdbc.sql("select * from visit_log order by id").query().listOfRows();
    }

    private List<Map<String, Object>> allRows() {
        return jdbc.sql("select id, visit_log_id, storage_key from visit_photo order by id").query().listOfRows();
    }

    /** 이 데이터베이스의 fingerprint. 운영 코드가 잘못 이어 붙인 값을 놓치지 않게 {@code PhotoBucketPair}를 부르지 않고 직접 조회한다. */
    public String fingerprint() {
        String system = jdbc.sql("select system_identifier::text from pg_control_system()").query(String.class).single();
        return system + "/" + jdbc.sql("select current_database()").query(String.class).single();
    }

    /** 연결을 주지 않는 DataSource의 JdbcClient로 만들어 fingerprint 조회가 늘 실패하는 짝 확인. */
    public static PhotoBucketPair pairWithoutDatabase(PhotoStore store) {
        return new PhotoBucketPair(JdbcClient.create(new AbstractDataSource() {
            @Override
            public Connection getConnection() throws SQLException {
                throw new SQLException("연결을 주지 않는 DataSource");
            }

            @Override
            public Connection getConnection(String username, String password) throws SQLException {
                return getConnection();
            }
        }), store);
    }

    /** {@link #pairWithoutDatabase}를 넣어 직접 만든 VisitPhotoFiles. 행 삭제에는 실제 jdbc를 쓴다. {@code @Transactional}이 걸리지 않으므로 부르는 쪽이 트랜잭션을 연다. */
    public VisitPhotoFiles filesWithoutFingerprint() {
        PhotoProperties properties = new PhotoProperties("http://127.0.0.1:1", "garage", "photos-test", "test-photo-access-key",
                "test-photo-secret-key", Duration.ofSeconds(1), DataSize.ofMegabytes(5), 100);
        return new VisitPhotoFiles(jdbc, store, pairWithoutDatabase(store), properties, Clock.systemUTC());
    }

    /** 사진 업로드의 경로. visitLogId는 번호가 아닌 값일 수 있다. */
    public static String uploadPath(String visitLogId) {
        return VisitLogs.logPath(visitLogId) + "/photos";
    }

    /** 사진 하나의 경로. visitPhotoId는 번호가 아닌 값일 수 있다. */
    public static String photoPath(String visitPhotoId) {
        return "/api/v1/household/visit-photos/" + visitPhotoId;
    }

    /** 축소본의 경로. visitPhotoId는 번호가 아닌 값일 수 있다. */
    public static String thumbnailPath(String visitPhotoId) {
        return photoPath(visitPhotoId) + "/thumbnail";
    }

    /** Origin을 붙인 사진 업로드(POST) 요청. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder uploadRequest(String visitLogId, byte[] body) {
        return Https.https(post(uploadPath(visitLogId))).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN)
                .contentType(MediaType.IMAGE_JPEG).content(body);
    }

    /** {@link #uploadRequest}를 이 사람의 쿠키로 보낸다. 상태 코드는 확인하지 않는다. */
    public static MvcResult upload(MockMvc mvc, Cookie cookie, long visitLogId, byte[] body) throws Exception {
        return mvc.perform(uploadRequest(String.valueOf(visitLogId), body).cookie(cookie)).andReturn();
    }

    /** 사진 업로드(POST)가 201임을 확인하고 번호를 준다. */
    public static long create(MockMvc mvc, Cookie cookie, long visitLogId, byte[] body) throws Exception {
        MvcResult result = upload(mvc, cookie, visitLogId, body);
        assertThat(result.getResponse().getStatus()).as("사진 업로드").isEqualTo(201);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("visitPhotoId").longValue();
    }

    /** 사진 보기(GET) 요청. 브라우저의 그림 요청처럼 그림만 받는다고 보내므로, 오류 본문도 이 Accept로 온다. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder viewRequest(String visitPhotoId) {
        return Https.https(get(photoPath(visitPhotoId))).header(HttpHeaders.ACCEPT, "image/*");
    }

    /** 사진 보기(GET)가 200임을 확인하고 그 바이트를 준다. */
    public static byte[] view(MockMvc mvc, Cookie cookie, long visitPhotoId) throws Exception {
        MvcResult result = mvc.perform(viewRequest(String.valueOf(visitPhotoId)).cookie(cookie)).andReturn();
        assertThat(result.getResponse().getStatus()).as("사진 보기").isEqualTo(200);
        return result.getResponse().getContentAsByteArray();
    }

    /** 축소본 보기(GET) 요청. Accept는 {@link #viewRequest}와 같다. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder thumbnailRequest(String visitPhotoId) {
        return Https.https(get(thumbnailPath(visitPhotoId))).header(HttpHeaders.ACCEPT, "image/*");
    }

    /** 축소본 보기(GET)가 200임을 확인하고 그 바이트를 준다. */
    public static byte[] thumbnail(MockMvc mvc, Cookie cookie, long visitPhotoId) throws Exception {
        MvcResult result = mvc.perform(thumbnailRequest(String.valueOf(visitPhotoId)).cookie(cookie)).andReturn();
        assertThat(result.getResponse().getStatus()).as("축소본 보기").isEqualTo(200);
        return result.getResponse().getContentAsByteArray();
    }

    /** 이 사람이 보기로 받은 그림의 픽셀이 원래 그림과 같다. */
    public static void expectPicture(MockMvc mvc, Cookie cookie, long visitPhotoId, byte[] original) throws Exception {
        assertThat(Jpegs.pixels(view(mvc, cookie, visitPhotoId))).isEqualTo(Jpegs.pixels(original));
    }

    /** Origin을 붙인 사진 삭제(DELETE) 요청. 쿠키는 부르는 쪽이 붙인다. */
    public static MockHttpServletRequestBuilder deleteRequest(String visitPhotoId) {
        return Https.https(MockMvcRequestBuilders.delete(photoPath(visitPhotoId))).header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN);
    }

    /** {@link #deleteRequest}를 이 사람의 쿠키로 보낸다. 상태 코드는 확인하지 않는다. */
    public static MvcResult delete(MockMvc mvc, Cookie cookie, long visitPhotoId) throws Exception {
        return mvc.perform(deleteRequest(String.valueOf(visitPhotoId)).cookie(cookie)).andReturn();
    }

    /** 이 사람이 보낸 사진 삭제(DELETE)가 204임을 확인한다. */
    public static void expectDeleted(MockMvc mvc, Cookie cookie, long visitPhotoId) throws Exception {
        assertThat(delete(mvc, cookie, visitPhotoId).getResponse().getStatus()).as("사진 삭제").isEqualTo(204);
    }
}
