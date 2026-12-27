package estate.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import estate.common.crypto.ColumnCipher;
import estate.listing.application.VisitPhotoFiles;
import estate.listing.photo.PhotoStore.StoreException;
import estate.support.ApplicationYml;
import estate.support.Complexes;
import estate.support.FakePhotoStore;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.ListingWrite;
import estate.support.LogCapture;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;
import estate.support.VisitPhotos;
import estate.support.VisitPhotos.Photo;

/**
 * 008 US4 남은 사진 파일 정리(B11. FR-018, FR-019, FR-023). 예약을 기다리지 않고 {@code cleanUp()}을 직접 부른다.
 * 011 B5: 축소본은 자기 사진의 행과 대조하고 상한은 사진과 축소본을 합친 파일 수다(011 FR-016, FR-017).
 * 모든 사례에는 행이 있고 이틀 된 사진 {@code saved}가 있고, 표식은 이 데이터베이스의 것이다. 상한은 이 클래스에서만 1,001이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "estate.photos.cleanup-max-delete=" + VisitPhotoCleanupTest.MAX_DELETE)
class VisitPhotoCleanupTest {

    static final int MAX_DELETE = 1001;
    private static final Duration DAY = Duration.ofHours(24);
    /** 정리와 짝 확인이 남긴 로그 한 줄의 수준과 문구. */
    private static final Pattern LOG_LINE = Pattern.compile("^\\S+\\s+([A-Z]+) .*(?:VisitPhotoFiles|PhotoBucketPair)\\s+: (.*)$");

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
    VisitPhotoFiles files;
    @Autowired
    ApplicationContext context;

    private VisitPhotos photos;
    private long log;
    private Photo saved;
    private int orphans;

    @BeforeEach
    void setUp() throws Exception {
        photos = new VisitPhotos(jdbc, store, cipher);
        LocalDate today = clock.freezeToday();
        Households households = new Households(mvc, jdbc, sessions);
        Person owner = households.newPerson();
        households.createHousehold(owner);
        long listing = ListingWrite.register(mvc, owner.cookie(), new Complexes(jdbc).complex("예시마을 1단지"), "예시동 123-4");
        log = VisitLogs.create(mvc, owner.cookie(), listing, today);
        saved = photos.insert(log);
        store.put(saved.key(), store.bytes(saved.key()), clock.instant().minus(DAY.multipliedBy(2)));
    }

    @Test
    @DisplayName("008/FR-018 008/SC-006 008/US4-1: 행이 있는 이틀 된 파일, 행이 없는 정확히 24시간 된 파일, 행이 없는 24시간에서 1초 모자란 파일 가운데 둘째만 없어진다")
    void onlyOldOrphanIsDeleted(CapturedOutput output) {
        String old = orphan();
        String young = orphan(clock.instant().minus(DAY).plusSeconds(1));

        cleanUp(output);

        assertThat(store.keys()).containsExactlyInAnyOrder(saved.key(), young);
        assertThat(store.deleteCalls()).containsExactly(List.of(old));
    }

    @Test
    @DisplayName("008/FR-018 008/US4-3: 목록이 두 개씩 네 페이지로 나뉘어 와도 끝까지 대조해 행이 없는 하루 된 파일 다섯을 모두 삭제하고 행이 있는 파일은 남긴다")
    void everyPageIsCompared(CapturedOutput output) {
        orphans(5);
        store.pageSize(2);

        cleanUp(output);

        assertThat(store.keys()).containsExactly(saved.key());
    }

    @Test
    @DisplayName("008/FR-018 008/US4-2: 첫 페이지에 삭제 대상이 있고 둘째 페이지의 목록 조회가 실패하면 삭제 호출이 없고 예외가 나오지 않으며, 다음 실행이 삭제한다")
    void failedListingDeletesNothing(CapturedOutput output) {
        orphan();
        store.pageSize(1);
        store.failCall(2);

        List<String> logged = cleanUp(output);

        expectNothingDeleted();
        expectNotCompared(logged);
        cleanUp(output);
        assertThat(store.keys()).as("다음 실행 뒤").containsExactly(saved.key());
    }

    @Test
    @DisplayName("008/FR-018 008/FR-019 008/US4-2: 저장된 사진을 조회하지 못하면 삭제 호출이 없고 예외가 나오지 않으며 로그에 SQL이 없고, 다음 실행이 삭제한다")
    void failedRowQueryDeletesNothing(CapturedOutput output) {
        orphan();
        int logStart = output.getAll().length();
        List<String> logged;
        jdbc.sql("alter table visit_photo rename to visit_photo_renamed").update();
        try {
            logged = cleanUp(output);
        } finally {
            jdbc.sql("alter table visit_photo_renamed rename to visit_photo").update();
        }
        assertThat(jdbc.sql("select to_regclass('visit_photo') is not null").query(Boolean.class).single()).as("되돌린 이름").isTrue();

        expectNothingDeleted();
        expectNotCompared(logged);
        assertThat(LogCapture.logSince(logStart, output)).doesNotContain("visit_photo");
        cleanUp(output);
        assertThat(store.keys()).as("다음 실행 뒤").containsExactly(saved.key());
    }

    @Test
    @DisplayName("008/FR-018 008/FR-019 008/US4-2: 1,000개와 1개의 두 묶음 가운데 첫 묶음의 삭제가 실패하면 그 묶음의 파일만 남고 다음 묶음은 삭제되며, 로그에 두 수가 있고 다음 실행이 남은 것을 삭제한다")
    void failedBatchDoesNotStopTheNext(CapturedOutput output) {
        String first = orphan();
        orphans(1000);
        // StoreException이 아니고 메시지에 키가 든 실패여도 다음 묶음을 잇고 로그에 키를 적지 않는다
        store.failNextDeleteWith(new IllegalStateException("삭제 실패: " + first));

        List<String> logged = cleanUp(output);

        assertThat(store.deleteCalls()).extracting(List::size).containsExactly(1000, 1);
        Set<String> kept = new TreeSet<>(store.deleteCalls().getFirst());
        kept.add(saved.key());
        assertThat(store.keys()).as("실패한 묶음의 파일과 행이 있는 파일").isEqualTo(kept);
        assertThat(logged).contains("INFO 사진 파일 정리: 삭제 1개, 실패 1000개");

        assertThat(cleanUp(output)).contains("INFO 사진 파일 정리: 삭제 1000개, 실패 0개");
        assertThat(store.keys()).as("다음 실행 뒤").containsExactly(saved.key());
    }

    @Test
    @DisplayName("008/FR-018 008/US4-4: 짝이 맞으면 저장된 사진이 하나도 없어도 하루가 지난 파일을 모두 삭제한다")
    void noRowsStillCleansUp(CapturedOutput output) {
        orphan();
        assertThat(jdbc.sql("delete from visit_photo").update()).as("사진 행").isOne();

        cleanUp(output);

        assertThat(store.keys()).isEmpty();
    }

    @Test
    @DisplayName("008/FR-023 008/SC-006 008/US4-4: 표식이 다른 데이터베이스의 것이면 삭제 호출이 없고 표식이 그대로이며 대상 수와 fingerprint가 없는 WARN 한 줄만 남고, 표식을 삭제한 다음 실행은 이 데이터베이스의 표식을 만들고 삭제한다")
    void otherDatabasesBucketIsNotCleaned(CapturedOutput output) {
        orphan();
        store.putMarker(VisitPhotos.OTHER_FINGERPRINT);

        List<String> logged = cleanUp(output);

        expectNothingDeleted();
        assertThat(store.marker()).contains(VisitPhotos.OTHER_FINGERPRINT);
        assertThat(logged).filteredOn(line -> line.startsWith("WARN")).singleElement().asString()
                .contains("버킷이 다른 데이터베이스와 짝지어져").doesNotContainPattern("\\d");

        store.removeMarker();
        cleanUp(output);
        assertThat(store.marker()).contains(photos.fingerprint());
        assertThat(store.keys()).as("다시 짝지은 뒤").containsExactly(saved.key());
    }

    @Test
    @DisplayName("008/FR-023: 표식이 없으면 이 데이터베이스의 fingerprint로 만들고 삭제를 진행한다")
    void missingMarkerIsCreated(CapturedOutput output) {
        orphan();
        store.removeMarker();

        cleanUp(output);

        assertThat(store.marker()).contains(photos.fingerprint());
        assertThat(store.keys()).containsExactly(saved.key());
    }

    @Test
    @DisplayName("008/FR-023: 표식을 만든 직후 다른 데이터베이스의 것으로 바뀌면 삭제하지 않는다")
    void markerReplacedAfterCreationStopsCleanup(CapturedOutput output) {
        orphan();
        store.removeMarker();
        store.afterMarkerSave(() -> store.putMarker(VisitPhotos.OTHER_FINGERPRINT));

        cleanUp(output);

        assertThat(store.marker()).as("전제: 만든 뒤 바뀐 표식").contains(VisitPhotos.OTHER_FINGERPRINT);
        expectNothingDeleted();
    }

    @Test
    @DisplayName("008/FR-023: 표식을 읽지 못하면 삭제 호출이 없고 예외가 나오지 않으며 WARN 없이 INFO 한 줄만 남는다")
    void unreadableMarkerStopsCleanup(CapturedOutput output) {
        orphan();
        store.failMarkerReads();

        List<String> logged = cleanUp(output);

        assertThat(store.markerReads()).as("전제: 표식을 읽으려 함").isPositive();
        expectNothingDeleted();
        assertThat(logged).singleElement().asString().startsWith("INFO ");
    }

    @Test
    @DisplayName("008/FR-023: 이 데이터베이스의 fingerprint를 읽지 못한 짝 확인은 표식을 읽지 못한 때와 같은 StoreException이고, 표식이 없던 저장소에 아무것도 쓰지 않는다")
    void unreadableFingerprintWritesNothing() {
        store.removeMarker();

        assertThatThrownBy(VisitPhotos.pairWithoutDatabase(store)::requirePaired).isExactlyInstanceOf(StoreException.class);

        assertThat(store.marker()).isEmpty();
        assertThat(store.keys()).containsExactly(saved.key());
    }

    @Test
    @DisplayName("008/FR-023: 짝이 맞아 삭제한 실행 뒤에 표식이 다른 데이터베이스의 것으로 바뀌면 다음 실행은 삭제하지 않는다")
    void markerIsReadOnEveryRun(CapturedOutput output) {
        String first = orphan();
        cleanUp(output);
        assertThat(store.deleteCalls()).as("전제: 앞 실행의 삭제").containsExactly(List.of(first));
        String second = orphan();
        store.putMarker(VisitPhotos.OTHER_FINGERPRINT);

        cleanUp(output);

        assertThat(store.keys()).containsExactlyInAnyOrder(saved.key(), second);
        assertThat(store.deleteCalls()).as("늘지 않은 삭제 호출").hasSize(1);
    }

    @Test
    @DisplayName("008/FR-018 008/FR-023: 이틀 된 표식은 삭제되지 않고 삭제한 수에 들지 않는다")
    void oldMarkerIsNotATarget(CapturedOutput output) {
        clock.advance(DAY.multipliedBy(2));
        String old = orphan();

        List<String> logged = cleanUp(output);

        assertThat(store.marker()).contains(photos.fingerprint());
        assertThat(store.deleteCalls()).containsExactly(List.of(old));
        assertThat(logged).contains("INFO 사진 파일 정리: 삭제 1개, 실패 0개");
    }

    @Test
    @DisplayName("008/FR-019 008/FR-023 008/SC-007 008/US4-5: 삭제 대상이 상한을 하나 넘으면 아무것도 삭제하지 않고 대상 수만 적은 WARN 한 줄만 남긴다")
    void tooManyTargetsDeleteNothing(CapturedOutput output) {
        orphans(MAX_DELETE + 1);

        List<String> logged = cleanUp(output);

        expectNothingDeleted();
        assertThat(logged).containsExactly("WARN 삭제할 사진 파일이 1002개라 정리하지 않았습니다");
    }

    @Test
    @DisplayName("008/FR-019 008/FR-023 008/SC-007 008/US4-5: 삭제 대상이 상한과 같으면 모두 삭제하고 삭제한 수와 삭제하지 못한 수를 로그에 남긴다")
    void targetsAtTheLimitAreDeleted(CapturedOutput output) {
        orphans(MAX_DELETE);

        List<String> logged = cleanUp(output);

        assertThat(store.keys()).containsExactly(saved.key());
        assertThat(logged).containsExactly("INFO 사진 파일 정리: 삭제 1001개, 실패 0개");
    }

    @ParameterizedTest(name = "목록 한 페이지에 {0}개")
    @ValueSource(ints = {1, 1000})
    @DisplayName("011/US3-10 011/FR-016 011/SC-007: 사진과 축소본이 목록의 다른 페이지로 오든 같은 페이지로 오든, 행이 있는 이틀 된 사진의 이틀 된 축소본은 남고 행이 없는 이틀 된 축소본은 없어지며 행이 없는 24시간에서 1초 모자란 축소본은 남는다")
    void thumbnailFollowsTheRowOfItsPhoto(int pageSize, CapturedOutput output) {
        Instant twoDaysAgo = clock.instant().minus(DAY.multipliedBy(2));
        Photo photo = photos.insertWithThumbnail(log);
        photo.keys().forEach(key -> store.put(key, store.bytes(key), twoDaysAgo));
        String old = orphan(twoDaysAgo, "-thumbnail");
        String young = orphan(clock.instant().minus(DAY).plusSeconds(1), "-thumbnail");
        store.pageSize(pageSize);

        cleanUp(output);

        assertThat(store.keys()).containsExactlyInAnyOrder(saved.key(), photo.key(), photo.key() + "-thumbnail", young);
        assertThat(store.deleteCalls()).containsExactly(List.of(old));
    }

    @Test
    @DisplayName("011/US3-10 011/FR-017: 삭제 대상이 사진과 축소본의 쌍 500개와 파일 하나로 상한과 같은 1,001개면 모두 삭제하고 파일 수를 로그에 남긴다")
    void targetsAtTheLimitCountThumbnails(CapturedOutput output) {
        orphanPairs(500);
        orphan();

        List<String> logged = cleanUp(output);

        assertThat(store.keys()).containsExactly(saved.key());
        assertThat(logged).containsExactly("INFO 사진 파일 정리: 삭제 1001개, 실패 0개");
    }

    @Test
    @DisplayName("011/US3-10 011/FR-017: 삭제 대상이 사진과 축소본의 쌍 501개라 파일 수로 상한을 하나 넘으면 아무것도 삭제하지 않고 파일 수를 적은 WARN 한 줄만 남긴다")
    void tooManyFilesWithThumbnailsDeleteNothing(CapturedOutput output) {
        orphanPairs(501);
        Set<String> before = store.keys();

        List<String> logged = cleanUp(output);

        assertThat(store.deleteCalls()).as("저장소가 받은 삭제").isEmpty();
        assertThat(store.keys()).as("파일이 그대로").isEqualTo(before);
        assertThat(logged).containsExactly("WARN 삭제할 사진 파일이 1002개라 정리하지 않았습니다");
    }

    @Test
    @DisplayName("008/FR-018 008/FR-023: application.yml만으로 푼 정리 시각은 한국 시간으로 매일 04:00이고 한 실행의 상한은 100이다")
    void defaultScheduleIsFourInSeoulEveryDay() throws Exception {
        Scheduled scheduled = scheduledCleanUp();
        assertThat(scheduled.zone()).isEqualTo("Asia/Seoul");
        CronExpression cron = CronExpression.parse(ApplicationYml.resolve(scheduled.cron()));

        ZonedDateTime next = ZonedDateTime.of(LocalDate.of(2026, 10, 2), LocalTime.of(3, 59), ZoneId.of(scheduled.zone()));
        List<Instant> runs = new ArrayList<>();
        // 금요일부터 다음 주 금요일까지
        for (int day = 0; day < 8; day++) {
            next = cron.next(next);
            runs.add(next.toInstant());
        }

        // 한국 시간 2026-10-02 04:00
        Instant first = Instant.parse("2026-10-01T19:00:00Z");
        assertThat(runs).isEqualTo(IntStream.range(0, 8).mapToObj(day -> first.plus(Duration.ofDays(day))).toList());
        assertThat(ApplicationYml.resolve("${estate.photos.cleanup-max-delete}")).isEqualTo("100");
    }

    @Test
    @DisplayName("008/FR-023: cleanup-cron이 -이면 예약 처리기가 떠 있어도 정리의 예약이 등록되지 않는다")
    void dashTurnsCleanupOff() throws Exception {
        assertThat(context.getEnvironment().resolvePlaceholders(scheduledCleanUp().cron())).as("전제: 이 컨텍스트의 설정").isEqualTo("-");
        assertThat(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class)).as("전제: 예약 처리기").isNotEmpty();

        assertThat(context.getBeansOfType(ScheduledTaskHolder.class).values()).isNotEmpty()
                .flatExtracting(ScheduledTaskHolder::getScheduledTasks).extracting(Object::toString)
                .noneMatch(task -> task.contains("cleanUp"));
    }

    private static Scheduled scheduledCleanUp() throws NoSuchMethodException {
        Scheduled scheduled = VisitPhotoFiles.class.getMethod("cleanUp").getAnnotation(Scheduled.class);
        assertThat(scheduled).as("cleanUp의 예약").isNotNull();
        return scheduled;
    }

    /** 정확히 24시간 된 행 없는 파일을 넣고 키를 준다. */
    private String orphan() {
        return orphan(clock.instant().minus(DAY));
    }

    /** 행 없는 파일을 넣고 키를 준다. 키는 넣은 순서로 커지고 {@code saved}의 키보다 앞이라 목록에 먼저 나온다. */
    private String orphan(Instant uploadedAt) {
        return orphan(uploadedAt, "");
    }

    /** {@link #orphan(Instant)}의 키 뒤에 접미사를 붙인다. 접미사가 -thumbnail이면 행 없는 축소본이다. */
    private String orphan(Instant uploadedAt, String suffix) {
        String household = saved.key().substring(0, saved.key().indexOf('/') + 1);
        String key = household + new UUID(0, ++orphans) + suffix;
        store.put(key, new byte[] {1}, uploadedAt);
        return key;
    }

    private void orphans(int count) {
        IntStream.range(0, count).forEach(i -> orphan());
    }

    /** 정확히 24시간 된 행 없는 사진과 그 축소본을 count쌍 넣는다. */
    private void orphanPairs(int count) {
        IntStream.range(0, count).forEach(i -> store.put(orphan() + "-thumbnail", new byte[] {1}, clock.instant().minus(DAY)));
    }

    /** 정리를 실행해 예외가 나오지 않고 로그에 오브젝트 키와 fingerprint가 없음을 확인하고, 정리와 짝 확인이 남긴 줄을 "수준 문구"로 준다. */
    private List<String> cleanUp(CapturedOutput output) {
        // 축소본의 키도 접미사를 떼어, 접미사를 뗀 키가 로그에 남은 것까지 찾는다
        List<String> secrets = new ArrayList<>(store.keys().stream().map(key -> new Photo(0, key).uuid().replace("-thumbnail", "")).toList());
        for (String fingerprint : List.of(photos.fingerprint(), VisitPhotos.OTHER_FINGERPRINT)) {
            secrets.add(fingerprint.substring(0, fingerprint.indexOf('/')));
        }
        int logStart = output.getAll().length();

        assertThatCode(files::cleanUp).doesNotThrowAnyException();

        String log = LogCapture.logSince(logStart, output);
        assertThat(log).doesNotContain(secrets);
        return log.lines().map(LOG_LINE::matcher).filter(Matcher::matches).map(line -> line.group(1) + " " + line.group(2)).toList();
    }

    /** 저장소가 삭제 요청을 받지 않았고 넣은 파일이 모두 그대로다. */
    private void expectNothingDeleted() {
        assertThat(store.deleteCalls()).as("저장소가 받은 삭제").isEmpty();
        assertThat(store.keys()).as("파일이 그대로").hasSize(orphans + 1);
    }

    private static void expectNotCompared(List<String> logged) {
        assertThat(logged).singleElement().asString().startsWith("WARN 사진 파일 정리를 하지 못했습니다");
    }
}
