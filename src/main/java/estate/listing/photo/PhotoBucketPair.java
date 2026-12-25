package estate.listing.photo;

import estate.listing.photo.PhotoStore.StoreException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 사진 버킷과 데이터베이스의 짝 표식을 확인한다(008 research R7). 확인 결과를 기억하지 않고 호출마다 표식을 읽는다.
 */
@Component
public class PhotoBucketPair {

    public static final String KEY = "database-fingerprint";

    private static final Logger log = LoggerFactory.getLogger(PhotoBucketPair.class);

    private final JdbcClient jdbc;
    private final PhotoStore store;

    public PhotoBucketPair(JdbcClient jdbc, PhotoStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    /** 저장소를 쓰기 전의 확인. 없으면 만들고 다시 읽는다. 짝이 아니거나 읽지 못하면 StoreException. */
    public void requirePaired() {
        String fingerprint;
        try {
            fingerprint = fingerprint();
        } catch (DataAccessException e) {
            throw new StoreException("사진 버킷의 짝 확인에 실패했습니다: " + e.getClass().getSimpleName());
        }
        Optional<byte[]> mark = store.read(KEY);
        if (mark.isEmpty()) {
            store.save(KEY, fingerprint.getBytes(StandardCharsets.UTF_8));
            mark = store.read(KEY);
        }
        if (!isSame(mark, fingerprint)) {
            throw new StoreException("사진 버킷의 짝 확인에 실패했습니다: 짝이 맞지 않음");
        }
    }

    /** 이 데이터베이스의 fingerprint. 데이터베이스 예외를 그대로 던진다. */
    public String fingerprint() {
        return jdbc.sql("select system_identifier || '/' || current_database() from pg_control_system()")
                .query(String.class).single();
    }

    /** 표식이 이 값과 같은가. 만들지 않는다. 없거나 다르거나 읽지 못하면 false. */
    public boolean matches(String fingerprint) {
        try {
            return isSame(store.read(KEY), fingerprint);
        } catch (StoreException e) {
            return false;
        }
    }

    private static boolean isSame(Optional<byte[]> mark, String fingerprint) {
        if (mark.isEmpty()) {
            return false;
        }
        boolean same = new String(mark.get(), StandardCharsets.UTF_8).equals(fingerprint);
        if (!same) {
            log.warn("사진 버킷이 다른 데이터베이스와 짝지어져 있습니다");
        }
        return same;
    }
}
