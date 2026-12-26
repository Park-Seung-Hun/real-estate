package estate.listing.photo;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

public interface PhotoStore {

    record Item(String key, Instant uploadedAt) {}

    /** 원인 예외가 없고 메시지에는 동작, 오류 종류, HTTP 상태만 있다. */
    class StoreException extends RuntimeException {
        public StoreException(String message) {
            super(message);
        }
    }

    /** 같은 키면 덮어쓴다. */
    void save(String key, byte[] content);

    /** 없는 키면 빈 값. */
    Optional<byte[]> read(String key);

    /** 비었으면 요청 없음. 1,000개씩. 삭제하지 못한 키가 있으면 StoreException. */
    void deleteAll(Collection<String> keys);

    /** 한 페이지에 한 번 부른다. 짝 표식도 들어 있다. */
    void list(Consumer<List<Item>> page);
}
