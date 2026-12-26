package estate.support;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

import estate.listing.photo.PhotoBucketPair;
import estate.listing.photo.PhotoStore;

/**
 * 메모리 사진 저장소(008 research R11). {@code @LoginIntegrationTest}의 {@code PhotoStore}는 이 객체이고 Reset이 테스트마다 비운다.
 * 짝 표식은 사진 파일과 나눠 다룬다. {@link #keys}, {@link #failNext}, {@link #failCall}, {@link #duringSave}는 사진 파일에만 적용되고
 * {@link #failAlways}는 표식에도 적용된다. {@link #list}에는 실제 버킷처럼 표식도 들어 있다.
 * 끼워 넣은 동작은 잠금 밖에서 실행하므로 그 안에서 다른 요청이 이 저장소를 써도 된다.
 */
public class FakePhotoStore implements PhotoStore {

    /** S3의 묶음 삭제 한 요청과 목록 한 페이지가 다루는 키의 수. */
    private static final int S3_LIMIT = 1000;

    private record Stored(byte[] content, Instant uploadedAt) {
    }

    private final MutableClock clock;
    private final TreeMap<String, Stored> files = new TreeMap<>();
    private final List<List<String>> deleteCalls = new ArrayList<>();
    private Stored marker;
    private int markerReads;
    private boolean markerReadsFail;
    private boolean alwaysFail;
    /** 실패할 때까지 남은 호출의 수. 0이면 정한 실패가 없다. */
    private int callsUntilFailure;
    private RuntimeException nextDeleteFailure;
    private int pageSize;
    private Runnable duringSave;
    private Runnable afterMarkerSave;

    public FakePhotoStore(MutableClock clock) {
        this.clock = clock;
        reset();
    }

    @Override
    public void save(String key, byte[] content) {
        if (key.equals(PhotoBucketPair.KEY)) {
            saveMarker(content);
            return;
        }
        Runnable action;
        synchronized (this) {
            countCall("저장");
            action = duringSave;
        }
        action.run();
        put(key, content);
    }

    private void saveMarker(byte[] content) {
        Runnable action;
        synchronized (this) {
            failIf(alwaysFail, "저장");
            marker = new Stored(content.clone(), clock.instant());
            action = afterMarkerSave;
        }
        action.run();
    }

    @Override
    public synchronized Optional<byte[]> read(String key) {
        if (key.equals(PhotoBucketPair.KEY)) {
            markerReads++;
            failIf(alwaysFail || markerReadsFail, "읽기");
            return Optional.ofNullable(marker).map(stored -> stored.content().clone());
        }
        countCall("읽기");
        return Optional.ofNullable(files.get(key)).map(stored -> stored.content().clone());
    }

    @Override
    public synchronized void deleteAll(Collection<String> keys) {
        List<String> all = List.copyOf(keys);
        for (int from = 0; from < all.size(); from += S3_LIMIT) {
            List<String> batch = all.subList(from, Math.min(from + S3_LIMIT, all.size()));
            deleteCalls.add(batch);
            throwNextDeleteFailure();
            countCall("삭제");
            batch.forEach(files::remove);
            if (batch.contains(PhotoBucketPair.KEY)) {
                marker = null;
            }
        }
    }

    @Override
    public void list(Consumer<List<Item>> page) {
        List<Item> items = new ArrayList<>();
        int size;
        synchronized (this) {
            files.forEach((key, stored) -> items.add(new Item(key, stored.uploadedAt())));
            if (marker != null) {
                items.add(new Item(PhotoBucketPair.KEY, marker.uploadedAt()));
            }
            size = pageSize;
        }
        int from = 0;
        do {
            synchronized (this) {
                countCall("목록 조회");
            }
            page.accept(List.copyOf(items.subList(from, Math.min(from + size, items.size()))));
            from += size;
        } while (from < items.size());
    }

    /** 저장된 사진 파일의 키. 표식은 없다. */
    public synchronized Set<String> keys() {
        return new TreeSet<>(files.keySet());
    }

    /** 저장된 바이트 그대로(암호문). 없는 키면 예외. */
    public synchronized byte[] bytes(String key) {
        return stored(key).content().clone();
    }

    /** 없는 키면 예외. */
    public synchronized Instant uploadedAt(String key) {
        return stored(key).uploadedAt();
    }

    private Stored stored(String key) {
        return Optional.ofNullable(files.get(key)).orElseThrow(() -> new AssertionError("저장된 파일이 없음: " + key));
    }

    /** 파일을 바로 넣거나 바꾼다. 호출로 세지 않고 실패와 끼워 넣은 동작의 대상이 아니다. */
    public synchronized void put(String key, byte[] content, Instant uploadedAt) {
        files.put(key, new Stored(content.clone(), uploadedAt));
    }

    /** {@link #put(String, byte[], Instant)}과 같고 업로드 시각은 지금 시각이다. */
    void put(String key, byte[] content) {
        put(key, content, clock.instant());
    }

    /** 다음 호출 하나를 실패시킨다. */
    public void failNext() {
        failCall(1);
    }

    /** reset까지 모든 호출을 실패시킨다. 표식의 호출도 실패한다. */
    public synchronized void failAlways() {
        alwaysFail = true;
    }

    /** 지금부터 n번째(1부터) 호출 하나를 실패시킨다. 목록의 페이지 하나와 삭제 묶음 하나가 호출 하나다. */
    public synchronized void failCall(int n) {
        callsUntilFailure = n;
    }

    /** 다음 삭제 묶음에서 파일을 삭제하기 전에 이 예외를 던진다. StoreException이 아닌 실패를 만들 때 쓴다. */
    public synchronized void failNextDeleteWith(RuntimeException failure) {
        nextDeleteFailure = failure;
    }

    /** 사진 파일을 저장할 때마다 파일이 보이기 전에 실행한다. */
    public synchronized void duringSave(Runnable action) {
        duringSave = action;
    }

    /** 목록 한 페이지의 오브젝트 수. 표식도 하나로 센다. */
    public synchronized void pageSize(int size) {
        pageSize = size;
    }

    /** 삭제 묶음마다 받은 키. 실패한 묶음도 들어 있다. */
    public synchronized List<List<String>> deleteCalls() {
        return List.copyOf(deleteCalls);
    }

    public synchronized Optional<String> marker() {
        return Optional.ofNullable(marker).map(stored -> new String(stored.content(), StandardCharsets.UTF_8));
    }

    public synchronized void putMarker(String fingerprint) {
        marker = new Stored(fingerprint.getBytes(StandardCharsets.UTF_8), clock.instant());
    }

    public synchronized void removeMarker() {
        marker = null;
    }

    /** reset까지 표식 읽기만 실패시킨다. */
    public synchronized void failMarkerReads() {
        markerReadsFail = true;
    }

    /** 운영 코드가 표식을 저장할 때마다 저장한 직후 실행한다. {@link #putMarker}에는 실행하지 않는다. */
    public synchronized void afterMarkerSave(Runnable action) {
        afterMarkerSave = action;
    }

    /** 운영 코드가 표식을 읽은 횟수. 실패한 읽기도 센다. */
    public synchronized int markerReads() {
        return markerReads;
    }

    /** 파일, 표식, 호출 기록, 정한 실패와 동작을 모두 비운다. */
    public synchronized void reset() {
        files.clear();
        deleteCalls.clear();
        marker = null;
        markerReads = 0;
        markerReadsFail = false;
        alwaysFail = false;
        callsUntilFailure = 0;
        nextDeleteFailure = null;
        pageSize = S3_LIMIT;
        duringSave = () -> {
        };
        afterMarkerSave = () -> {
        };
    }

    private void throwNextDeleteFailure() {
        RuntimeException failure = nextDeleteFailure;
        nextDeleteFailure = null;
        if (failure != null) {
            throw failure;
        }
    }

    private void countCall(String action) {
        boolean fail = callsUntilFailure > 0 && --callsUntilFailure == 0;
        failIf(fail || alwaysFail, action);
    }

    private static void failIf(boolean fail, String action) {
        if (fail) {
            throw new StoreException("사진 파일 " + action + "에 실패했습니다: 가짜 저장소의 실패");
        }
    }
}
