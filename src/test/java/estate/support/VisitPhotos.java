package estate.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import estate.common.crypto.ColumnCipher;

/**
 * 사진 테스트 도우미: {@code new VisitPhotos(jdbc, store, cipher)}. 업로드가 만드는 것과 같은 모양의 행과 암호화한 파일을 API 없이 넣는다.
 * 넣은 행과 파일은 {@code @LoginIntegrationTest}의 Reset이 지운다.
 */
public class VisitPhotos {

    /** 사진 행의 번호와 오브젝트 키. */
    public record Photo(long id, String key) {
    }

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

    /** 이 기록의 사진 행을 번호 오름차순으로. */
    public List<Photo> rows(long visitLogId) {
        return jdbc.sql("select id, storage_key from visit_photo where visit_log_id = :id order by id").param("id", visitLogId)
                .query((rs, n) -> new Photo(rs.getLong("id"), rs.getString("storage_key"))).list();
    }

    /** 이 데이터베이스의 fingerprint. 운영 코드가 잘못 이어 붙인 값을 놓치지 않게 {@code PhotoBucketPair}를 부르지 않고 직접 조회한다. */
    public String fingerprint() {
        String system = jdbc.sql("select system_identifier::text from pg_control_system()").query(String.class).single();
        return system + "/" + jdbc.sql("select current_database()").query(String.class).single();
    }

    /** Origin을 붙인 사진 업로드(POST). 상태 코드는 확인하지 않는다. */
    public static MvcResult upload(MockMvc mvc, Cookie cookie, long visitLogId, byte[] body) throws Exception {
        return mvc.perform(Https.https(post(VisitLogs.logPath(String.valueOf(visitLogId)) + "/photos"))
                .header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN).cookie(cookie)
                .contentType(MediaType.IMAGE_JPEG).content(body)).andReturn();
    }

    /** Origin을 붙인 사진 삭제(DELETE). 상태 코드는 확인하지 않는다. */
    public static MvcResult delete(MockMvc mvc, Cookie cookie, long visitPhotoId) throws Exception {
        return mvc.perform(Https.https(MockMvcRequestBuilders.delete("/api/v1/household/visit-photos/" + visitPhotoId))
                .header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN).cookie(cookie)).andReturn();
    }
}
