package estate.listing.photo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.sun.net.httpserver.HttpServer;
import estate.common.storage.S3Clients;
import estate.listing.photo.PhotoStore.Item;
import estate.listing.photo.PhotoStore.StoreException;
import estate.support.GarageContainer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** 사진 버킷 어댑터를 실제 S3 호환 저장소(Garage 컨테이너)로 확인한다(008 research R6, R8, R11). */
@ExtendWith(OutputCaptureExtension.class)
class S3PhotoStoreTest {

    private static final GarageContainer GARAGE = new GarageContainer();
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String UNREACHABLE = "http://127.0.0.1:1";
    private static final String MISSING_BUCKET = "no-such-photo-bucket";
    private static final String KEY = "7/00000000-0000-4000-8000-0000000000b1";
    private static final String LOG_CHECK = "로그가 잡히는지 확인";
    private static final byte[] CONTENT = {0, 1, 2, (byte) 254, (byte) 255};

    private static S3PhotoStore store;

    @BeforeAll
    static void startGarage() {
        GARAGE.start();
        store = store(GARAGE.endpoint(), GarageContainer.PHOTO_BUCKET, TIMEOUT);
    }

    @AfterAll
    static void stopGarage() {
        if (store != null) {
            store.close();
        }
        GARAGE.stop();
    }

    @Test
    @DisplayName("008/FR-014: 저장한 바이트를 그대로 읽고, 없는 키의 읽기는 빈 값이다")
    void readsSavedBytes() {
        String key = newKey();

        store.save(key, CONTENT);

        assertThat(store.read(key)).hasValue(CONTENT);
        assertThat(store.read(newKey())).isEmpty();
    }

    @Test
    @DisplayName("008/FR-023: 짝 표식의 키로 저장한 글자를 바로 다시 읽고, 다시 저장하면 새 값이 나온다")
    void readsLatestFingerprint() {
        String key = "database-fingerprint";

        store.save(key, "1000000000000000001/first".getBytes(StandardCharsets.UTF_8));
        assertThat(store.read(key)).hasValue("1000000000000000001/first".getBytes(StandardCharsets.UTF_8));

        store.save(key, "1000000000000000002/second".getBytes(StandardCharsets.UTF_8));
        assertThat(store.read(key)).hasValue("1000000000000000002/second".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("008/FR-015 008/SC-005: 없는 키가 섞인 묶음 삭제가 성공하고 다른 파일은 그대로다")
    void deletesOnlyGivenKeys() {
        String deleted = newKey();
        String kept = newKey();
        store.save(deleted, CONTENT);
        store.save(kept, CONTENT);
        assertThat(store.read(deleted)).isPresent();

        store.deleteAll(List.of(newKey(), deleted));

        assertThat(store.read(deleted)).isEmpty();
        assertThat(store.read(kept)).hasValue(CONTENT);
    }

    @Test
    @DisplayName("008/FR-018 008/SC-005: 파일 1,001개의 목록이 여러 페이지로 끝까지 오고 한 번의 삭제 호출로 모두 없어진다")
    void listsAndDeletesMoreThanOnePage() {
        String prefix = "1001/";
        List<String> keys = IntStream.rangeClosed(1, 1001).mapToObj(i -> prefix + UUID.randomUUID()).toList();
        Instant before = Instant.now();
        keys.parallelStream().forEach(key -> store.save(key, new byte[] {'a'}));

        List<List<Item>> pages = new ArrayList<>();
        store.list(pages::add);

        assertThat(pages).hasSizeGreaterThan(1);
        List<Item> items = pages.stream().flatMap(List::stream).filter(item -> item.key().startsWith(prefix)).toList();
        assertThat(items).extracting(Item::key).containsExactlyInAnyOrderElementsOf(keys);
        // 컨테이너의 시계가 이 PC와 조금 다를 수 있다
        assertThat(items).extracting(Item::uploadedAt).allSatisfy(uploadedAt -> assertThat(uploadedAt)
                .isBetween(before.minus(Duration.ofMinutes(5)), Instant.now().plus(Duration.ofMinutes(5))));

        store.deleteAll(keys);

        List<String> left = new ArrayList<>();
        store.list(page -> page.forEach(item -> left.add(item.key())));
        assertThat(left).noneMatch(key -> key.startsWith(prefix));
    }

    @Test
    @DisplayName("008/FR-015: 빈 목록의 삭제는 저장소에 요청을 보내지 않는다")
    void deletesNothingWithoutRequest() {
        try (S3PhotoStore unreachable = store(UNREACHABLE, GarageContainer.PHOTO_BUCKET, TIMEOUT)) {
            assertThatThrownBy(() -> unreachable.deleteAll(List.of(KEY))).isInstanceOf(StoreException.class);

            assertThatCode(() -> unreachable.deleteAll(List.of())).doesNotThrowAnyException();
        }
    }

    @Test
    @DisplayName("008/FR-015 008/FR-019: 응답에 삭제하지 못한 키가 있으면 오브젝트 키가 없는 예외가 된다")
    void failsWhenSomeKeyWasNotDeleted() throws IOException {
        byte[] body = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><DeleteResult><Error><Key>" + KEY + "</Key>"
                + "<Code>InternalError</Code><Message>" + KEY + "</Message></Error></DeleteResult>")
                .getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/xml");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try (S3PhotoStore partial = store("http://127.0.0.1:" + server.getAddress().getPort(),
                GarageContainer.PHOTO_BUCKET, TIMEOUT)) {
            assertThatThrownBy(() -> partial.deleteAll(List.of(KEY)))
                    .isInstanceOf(StoreException.class)
                    .hasNoCause()
                    .message().doesNotContain(KEY);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("008/SC-005: 파일 1,001개의 삭제는 1,000개와 1개의 두 요청으로 나뉘고 빠지거나 겹치는 키가 없다")
    void splitsDeletionIntoRequestsOfOneThousand() throws IOException {
        // Garage는 키가 1,000개를 넘는 요청도 받아 주어, 요청마다 든 키를 직접 센다
        List<String> keys = IntStream.rangeClosed(1, 1001).mapToObj(i -> newKey()).toList();
        List<List<String>> requests = new CopyOnWriteArrayList<>();
        byte[] body = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><DeleteResult/>".getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(Pattern.compile("<Key>([^<]*)</Key>").matcher(request).results()
                    .map(match -> match.group(1)).toList());
            exchange.getResponseHeaders().set("Content-Type", "application/xml");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try (S3PhotoStore counted = store("http://127.0.0.1:" + server.getAddress().getPort(),
                GarageContainer.PHOTO_BUCKET, TIMEOUT)) {
            counted.deleteAll(keys);
        } finally {
            server.stop(0);
        }

        assertThat(requests).extracting(List::size).containsExactlyInAnyOrder(1000, 1);
        assertThat(requests.stream().flatMap(List::stream)).containsExactlyInAnyOrderElementsOf(keys);
    }

    @Test
    @DisplayName("008/FR-014: 사진 키로는 원본 응답 버킷에 저장도 읽기도 목록도 403이다")
    void photoKeyCannotUseRawBucket() {
        String key = "2026-11-20/090000/99999-202611-p1.xml.gz";
        try (S3Client collector = S3Clients.create(GARAGE.endpoint(), GarageContainer.REGION,
                GarageContainer.ACCESS_KEY, GarageContainer.SECRET_KEY, TIMEOUT);
                S3PhotoStore raw = store(GARAGE.endpoint(), GarageContainer.RAW_BUCKET, TIMEOUT)) {
            collector.putObject(request -> request.bucket(GarageContainer.RAW_BUCKET).key(key),
                    RequestBody.fromBytes(CONTENT));
            assertThat(collector.listObjectsV2(request -> request.bucket(GarageContainer.RAW_BUCKET)).contents())
                    .extracting(object -> object.key()).contains(key);

            assertThatThrownBy(() -> raw.save(KEY, CONTENT))
                    .isInstanceOf(StoreException.class).hasMessageContaining("403");
            assertThatThrownBy(() -> raw.read(key))
                    .isInstanceOf(StoreException.class).hasMessageContaining("403");
            assertThatThrownBy(() -> raw.list(page -> { }))
                    .isInstanceOf(StoreException.class).hasMessageContaining("403");
        }
    }

    static Stream<Arguments> calls() {
        return Stream.of(
                call("저장", target -> target.save(KEY, CONTENT)),
                call("읽기", target -> target.read(KEY)),
                call("삭제", target -> target.deleteAll(List.of(KEY))),
                call("목록", target -> target.list(page -> { })));
    }

    private static Arguments call(String name, Consumer<S3PhotoStore> call) {
        return Arguments.of(name, call);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("calls")
    @DisplayName("008/FR-019 008/SC-007: 없는 버킷과 연결되지 않는 주소의 실패는 원인 없는 예외이고 메시지와 로그에 오브젝트 키, 버킷 이름, 주소, 비밀 키가 없다")
    void failureHidesKeyBucketAddressAndSecret(String name, Consumer<S3PhotoStore> call, CapturedOutput output) {
        List<String> hidden = List.of(KEY, MISSING_BUCKET, GARAGE.endpoint().replace("http://", ""), "127.0.0.1",
                GarageContainer.PHOTO_SECRET_KEY);

        for (String endpoint : List.of(GARAGE.endpoint(), UNREACHABLE)) {
            try (S3PhotoStore broken = store(endpoint, MISSING_BUCKET, TIMEOUT)) {
                Runnable failing = () -> assertThatThrownBy(() -> call.accept(broken))
                        .isInstanceOf(StoreException.class)
                        .hasNoCause()
                        .message().isNotBlank().doesNotContain(hidden);

                assertThat(logsOf(Level.INFO, failing, output)).contains(LOG_CHECK).doesNotContain(hidden);
                // SDK는 DEBUG에서 요청 주소(오브젝트 키 포함)를 스스로 남긴다. 기본 수준에서는 나오지 않고, 비밀 키는 DEBUG에도 없다
                assertThat(logsOf(Level.DEBUG, failing, output)).contains(LOG_CHECK)
                        .doesNotContain(GarageContainer.PHOTO_SECRET_KEY);
            }
        }
    }

    /** 앱 로거는 DEBUG, SDK 로거는 준 수준으로 두고 실행하는 동안의 로그. */
    private static String logsOf(Level sdkLevel, Runnable action, CapturedOutput output) {
        Logger estate = (Logger) LoggerFactory.getLogger("estate");
        Logger sdk = (Logger) LoggerFactory.getLogger("software.amazon.awssdk");
        Level estateBefore = estate.getLevel();
        Level sdkBefore = sdk.getLevel();
        int start = output.getAll().length();
        try {
            estate.setLevel(Level.DEBUG);
            sdk.setLevel(sdkLevel);
            estate.debug(LOG_CHECK);
            sdk.info(LOG_CHECK);
            action.run();
        } finally {
            estate.setLevel(estateBefore);
            sdk.setLevel(sdkBefore);
        }
        return output.getAll().substring(start);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("calls")
    @DisplayName("008/FR-020: 응답하지 않는 주소는 정한 시간 상한 뒤에 예외로 끝난다")
    void stopsWaitingAtTimeout(String name, Consumer<S3PhotoStore> call) throws IOException {
        // 연결만 받고 답하지 않는다
        ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        try (S3PhotoStore waiting = store("http://127.0.0.1:" + silent.getLocalPort(), GarageContainer.PHOTO_BUCKET,
                Duration.ofSeconds(1))) {
            long start = System.nanoTime();

            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThatThrownBy(() -> call.accept(waiting))
                    .isInstanceOf(StoreException.class).hasNoCause());

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThan(Duration.ofMillis(900));
        } finally {
            silent.close();
        }
    }

    @Test
    @DisplayName("008/FR-020: 머리글과 본문 일부만 보내고 멈춘 저장소의 읽기도 정한 시간 상한 뒤에 예외로 끝난다")
    void stopsWaitingWhenBodyStalls() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 1000);
            exchange.getResponseBody().write(CONTENT);
            // 닫지 않아 연결이 열린 채로 남는다. 연결은 server.stop이 닫는다
            exchange.getResponseBody().flush();
        });
        server.start();
        try (S3PhotoStore waiting = store("http://127.0.0.1:" + server.getAddress().getPort(),
                GarageContainer.PHOTO_BUCKET, Duration.ofSeconds(1))) {
            // 멈춘 연결을 끊을 때 JDK가 남은 본문을 5초까지 더 기다리는 일이 드물게 있어, 세 번 가운데 가장 짧은 시간을 본다
            Duration limit = Duration.ofSeconds(3);
            Duration shortest = Duration.ofDays(1);
            for (int i = 0; i < 3 && shortest.compareTo(limit) > 0; i++) {
                long start = System.nanoTime();
                // 45초는 끝나지 않는 구현에서 테스트가 멈추지 않게 하는 상한이고, 확인하는 상한은 3초다
                assertTimeoutPreemptively(Duration.ofSeconds(45), () -> assertThatThrownBy(() -> waiting.read(KEY))
                        .isInstanceOf(StoreException.class).hasNoCause());
                Duration taken = Duration.ofNanos(System.nanoTime() - start);
                shortest = taken.compareTo(shortest) < 0 ? taken : shortest;
            }

            assertThat(shortest).isBetween(Duration.ofMillis(900), limit);
        } finally {
            server.stop(0);
        }
    }

    private static S3PhotoStore store(String endpoint, String bucket, Duration timeout) {
        return new S3PhotoStore(new PhotoProperties(endpoint, GarageContainer.REGION, bucket,
                GarageContainer.PHOTO_ACCESS_KEY, GarageContainer.PHOTO_SECRET_KEY, timeout, DataSize.ofMegabytes(5),
                100));
    }

    private static String newKey() {
        return "7/" + UUID.randomUUID();
    }
}
