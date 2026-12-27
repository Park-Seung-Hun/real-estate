package estate.listing.photo;

import static estate.support.Jpegs.MARKER;
import static estate.support.Jpegs.insertAfterSoi;
import static estate.support.Jpegs.pixels;
import static estate.support.Jpegs.segment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import estate.support.Jpegs;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 신뢰할 수 없는 사진 바이트의 메타데이터 삭제와 구조 확인(008 research R4의 두 표), 사진 뒤에 이어 붙인 축소본(011 research R5). */
class JpegMetadataTest {

    private static final int SOF0 = 0xC0;
    private static final int DQT = 0xDB;
    private static final int SOS = 0xDA;
    private static final int EOI = 0xD9;
    private static final int COM = 0xFE;
    /** SOS 뒤의 그림 자료. 구간이 아니라 종류가 없다. */
    private static final int DATA = -1;

    private static final byte[] BASELINE = Jpegs.baseline(40, 24);
    private static final byte[] PROGRESSIVE = Jpegs.progressive(40, 24);
    private static final byte[] GRAY = Jpegs.gray(40, 24);
    // 재시작 표식 여덟 가지(RST0~RST7)가 모두 나오는 크기
    private static final byte[] RESTARTS = Jpegs.withRestarts(96, 48);
    /** 메타데이터가 있는 사진. 정리한 결과가 입력보다 짧아 끝난 자리를 결과의 길이로 구하면 틀린다. */
    private static final byte[] PHOTO = Jpegs.withFakeMetadata(BASELINE);
    /** 축소본의 긴 변 상한. */
    private static final int THUMBNAIL_SIDE = 384;

    // ---- 메타데이터 삭제

    static Stream<Arguments> metadataSegments() {
        List<Arguments> cases = new ArrayList<>();
        for (int n = 0; n <= 15; n++) {
            cases.add(Arguments.of("APP" + n, segment(0xE0 + n, ascii(MARKER))));
        }
        cases.add(Arguments.of("EXIF", segment(0xE1, ascii("Exif\0\0" + MARKER))));
        cases.add(Arguments.of("XMP", segment(0xE1, ascii("http://ns.adobe.com/xap/1.0/\0" + MARKER))));
        cases.add(Arguments.of("색 프로필", segment(0xE2, ascii("ICC_PROFILE\0\1\1" + MARKER))));
        cases.add(Arguments.of("COM", segment(COM, ascii(MARKER))));
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("metadataSegments")
    @DisplayName("008/FR-004 008/SC-002 008/US1-5: 메타데이터 구간은 종류마다 없어지고 푼 그림의 모든 픽셀이 원본과 같다")
    void removesMetadataSegment(String name, byte[] metadata) {
        for (byte[] original : List.of(BASELINE, PROGRESSIVE, GRAY)) {
            assertMetadataRemoved(insertAfterSoi(original, metadata), original);
        }
    }

    @Test
    @DisplayName("008/FR-004 008/SC-002: 스캔 사이와 마지막 스캔 뒤에 낀 메타데이터 구간도 없어지고 픽셀이 원본과 같다")
    void removesMetadataBetweenScans() {
        List<Part> scans = parts(PROGRESSIVE).stream().filter(part -> part.marker() == DATA).toList();
        assertThat(scans).hasSizeGreaterThan(1);
        byte[] dirty = PROGRESSIVE;
        for (Part scan : scans.reversed()) {
            dirty = insert(dirty, scan.end(), segment(0xED, ascii(MARKER)));
            dirty = insert(dirty, scan.end(), segment(COM, ascii(MARKER)));
        }

        assertMetadataRemoved(dirty, PROGRESSIVE);
    }

    @Test
    @DisplayName("008/FR-004 008/SC-002: 끝 표시 뒤의 바이트는 없어지고 픽셀이 원본과 같다")
    void removesBytesAfterEnd() {
        assertMetadataRemoved(insert(BASELINE, BASELINE.length, ascii(MARKER)), BASELINE);
    }

    // ---- 그대로 통과

    @Test
    @DisplayName("008/FR-004: 메타데이터가 없는 사진은 바이트가 그대로다")
    void keepsPhotoWithoutMetadata() {
        for (byte[] photo : List.of(BASELINE, PROGRESSIVE, GRAY, RESTARTS)) {
            byte[] clean = without(photo, 0xE0);

            byte[] result = stripped(clean);

            assertThat(result).isEqualTo(clean);
            assertThat(pixels(result)).isEqualTo(pixels(photo));
        }
    }

    @Test
    @DisplayName("008/FR-004: 재시작 간격이 있는 사진은 통과하고 픽셀이 같다")
    void keepsRestartIntervals() {
        assertThat(parts(RESTARTS)).extracting(Part::marker).contains(0xDD);
        assertThat(restartMarkers(RESTARTS)).contains(0xD0, 0xD1, 0xD2, 0xD3, 0xD4, 0xD5, 0xD6, 0xD7);

        byte[] result = stripped(RESTARTS);

        assertThat(restartMarkers(result)).isEqualTo(restartMarkers(RESTARTS));
        assertThat(pixels(result)).isEqualTo(pixels(RESTARTS));
    }

    @Test
    @DisplayName("008/FR-004: 구간 표시 앞에 채움 바이트가 있는 사진은 통과하고 픽셀이 같다")
    void acceptsFillBytesBeforeMarkers() {
        byte[] filled = PROGRESSIVE;
        for (Part part : parts(PROGRESSIVE).reversed()) {
            if (part.marker() != DATA) {
                filled = insert(filled, part.start(), bytes(0xFF, 0xFF, 0xFF));
            }
        }

        assertThat(pixels(stripped(filled))).isEqualTo(pixels(PROGRESSIVE));
    }

    @Test
    @DisplayName("008/FR-004: 그림 자료 안의 재시작 표식 앞에 0xFF가 이어진 사진은 통과하고 픽셀이 같다")
    void acceptsFillBytesBeforeRestartMarkers() {
        Part data = first(RESTARTS, DATA);
        byte[] filled = RESTARTS;
        int inserted = 0;
        for (int i = data.end() - 2; i >= data.start(); i--) {
            if (isRestart(RESTARTS, i)) {
                filled = insert(filled, i, bytes(0xFF, 0xFF));
                inserted++;
            }
        }
        assertThat(inserted).isPositive();

        assertThat(pixels(stripped(filled))).isEqualTo(pixels(RESTARTS));
    }

    // ---- 그림 크기 구간

    @ParameterizedTest(name = "가로 {0}, 세로 {1}")
    @CsvSource({"1, 24", "2048, 24", "40, 1", "40, 2048"})
    @DisplayName("008/FR-006: 가로와 세로는 1과 2,048픽셀까지 통과한다")
    void acceptsSizeAtLimits(int width, int height) {
        assertThat(strip(withSize(BASELINE, width, height))).isPresent();
    }

    @ParameterizedTest(name = "가로 {0}, 세로 {1}")
    @CsvSource({"0, 24", "2049, 24", "40, 0", "40, 2049"})
    @DisplayName("008/FR-006: 가로나 세로가 0이거나 2,048픽셀을 넘으면 거절된다")
    void rejectsSizeOutsideLimits(int width, int height) {
        assertRejected(BASELINE, withSize(BASELINE, width, height));
    }

    @ParameterizedTest(name = "{0}개")
    @ValueSource(ints = {2, 4})
    @DisplayName("008/FR-006: 색 성분이 1개나 3개가 아니면 거절된다")
    void rejectsOtherComponentCounts(int count) {
        assertThat(strip(GRAY)).isPresent();
        Part size = first(BASELINE, SOF0);
        // 구간의 머리(표시와 길이 4바이트) 뒤에 정밀도, 세로, 가로가 5바이트다
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        content.write(BASELINE, size.start() + 4, 5);
        content.write(count);
        for (int id = 1; id <= count; id++) {
            content.writeBytes(bytes(id, 0x11, 0));
        }

        assertRejected(BASELINE, replace(BASELINE, size, segment(SOF0, content.toByteArray())));
    }

    @Test
    @DisplayName("008/FR-006: 그림 크기 구간이 없거나 둘이거나 SOS보다 뒤에 있으면 거절된다")
    void rejectsMissingRepeatedOrLateSizeSegment() {
        Part size = first(BASELINE, SOF0);
        byte[] sizeBytes = Arrays.copyOfRange(BASELINE, size.start(), size.end());
        byte[] withoutSize = without(BASELINE, SOF0);

        assertRejected(BASELINE, withoutSize);
        assertRejected(BASELINE, insert(BASELINE, size.start(), sizeBytes));
        assertRejected(BASELINE, insert(BASELINE, first(BASELINE, EOI).start(), sizeBytes));
        assertRejected(BASELINE, insert(withoutSize, first(withoutSize, EOI).start(), sizeBytes));
    }

    // ---- 구조가 깨진 사진

    @Test
    @DisplayName("008/FR-006: 구간 사이에 잡음 바이트가 있으면 거절된다")
    void rejectsNoiseBetweenSegments() {
        assertRejected(BASELINE, insert(BASELINE, first(BASELINE, DQT).start(), bytes(0x00)));
    }

    @ParameterizedTest(name = "길이 {0}")
    @ValueSource(ints = {0, 1, 0xFFFF})
    @DisplayName("008/FR-006: 구간의 길이가 2보다 작거나 파일 끝을 넘으면 옮기는 구간과 버리는 구간 모두 거절된다")
    void rejectsFalseLength(int length) {
        byte[] valid = insertAfterSoi(BASELINE, segment(0xE1, ascii(MARKER)));
        assertThat(valid.length).isLessThan(0xFFFF);

        assertRejected(valid, withLength(valid, first(valid, DQT), length));
        assertRejected(valid, withLength(valid, first(valid, 0xE1), length));
        // 짧은 길이를 받아들이면 남은 머리가 그림 자료로 읽혀 통과하는 구간이다
        assertRejected(valid, withLength(valid, first(valid, SOS), length));
    }

    @Test
    @DisplayName("008/FR-006: SOS가 없으면 거절된다")
    void rejectsPhotoWithoutScan() {
        assertRejected(BASELINE, without(without(BASELINE, DATA), SOS));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF})
    @DisplayName("008/FR-006: 무손실과 계층식과 산술 부호화의 그림 크기 구간은 거절된다")
    void rejectsOtherFrameTypes(int marker) {
        byte[] broken = BASELINE.clone();
        broken[first(BASELINE, SOF0).start() + 1] = (byte) marker;

        assertRejected(BASELINE, broken);
    }

    @Test
    @DisplayName("008/FR-006: 확장 순차 부호화(SOF1)의 그림 크기 구간은 거절하지 않고 그대로 옮기며 메타데이터만 없앤다")
    void keepsExtendedSequentialFrame() {
        byte[] extended = BASELINE.clone();
        extended[first(BASELINE, SOF0).start() + 1] = (byte) 0xC1;

        byte[] result = stripped(insertAfterSoi(extended, segment(COM, ascii(MARKER))));

        assertThat(parts(result)).extracting(Part::marker).contains(0xC1).doesNotContain(SOF0);
        assertThat(result).isEqualTo(without(extended, 0xE0));
    }

    static Stream<Arguments> forbiddenMarkers() {
        return Stream.of(
                Arguments.of("DAC", segment(0xCC, bytes(0x00, 0x10))),
                Arguments.of("DNL", segment(0xDC, bytes(0x00, 0x18))),
                Arguments.of("DHP", segment(0xDE, bytes(8, 0, 24, 0, 40, 1, 1, 0x11, 0))),
                Arguments.of("EXP", segment(0xDF, bytes(0x11))),
                Arguments.of("표에 없는 종류", segment(0xF0, ascii(MARKER))),
                Arguments.of("두 번째 SOI", bytes(0xFF, 0xD8)),
                Arguments.of("그림 자료 밖의 RST0", bytes(0xFF, 0xD0)),
                Arguments.of("그림 자료 밖의 0xFF00", bytes(0xFF, 0x00)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbiddenMarkers")
    @DisplayName("008/FR-006: 허용하지 않은 구간과 자리가 틀린 표식이 있으면 거절된다")
    void rejectsForbiddenMarker(String name, byte[] marker) {
        assertRejected(BASELINE, insert(BASELINE, first(BASELINE, DQT).start(), marker));
    }

    @Test
    @DisplayName("008/FR-006: 구간이나 그림 자료 가운데에서 잘렸거나 끝 표시가 없거나 비었으면 거절된다")
    void rejectsEveryTruncation() {
        for (byte[] photo : List.of(BASELINE, PROGRESSIVE)) {
            assertThat(strip(photo)).isPresent();
            for (int length = 0; length < photo.length; length++) {
                assertThat(strip(Arrays.copyOf(photo, length))).as("앞의 %d바이트", length).isEmpty();
            }
        }
    }

    @Test
    @DisplayName("008/FR-006: 크기를 담지 않은 그림 크기 구간으로 끝나는 파일은 예외 없이 거절된다")
    void rejectsSizeSegmentWithoutSize() {
        assertThat(strip(bytes(0xFF, 0xD8, 0xFF, SOF0, 0, 2))).isEmpty();
    }

    @Test
    @DisplayName("008/FR-006: 가로와 세로와 색 성분 수를 다 담지 못하는 짧은 그림 크기 구간은 뒤가 온전해도 거절된다")
    void rejectsShortSizeSegmentInCompletePhoto() {
        // 길이 7: 정밀도, 세로, 가로까지만 있고 색 성분 수가 없다
        byte[] shortSize = segment(SOF0, bytes(8, 0, 24, 0, 40));

        assertRejected(BASELINE, replace(BASELINE, first(BASELINE, SOF0), shortSize));
    }

    @Test
    @DisplayName("008/FR-004 008/FR-006: 내용이 없는 메타데이터 구간(길이 2)은 거절하지 않고 없애며 결과가 메타데이터 없는 사진과 같다")
    void removesEmptyMetadataSegment() {
        assertThat(stripped(insertAfterSoi(BASELINE, segment(COM, new byte[0])))).isEqualTo(stripped(BASELINE));
    }

    @Test
    @DisplayName("008/FR-006: PNG와 글자는 거절된다")
    void rejectsOtherFormats() {
        assertThat(strip(png())).isEmpty();
        assertThat(strip(ascii("not a photo"))).isEmpty();
    }

    @Test
    @DisplayName("008/FR-006: 바이트를 무작위로 바꾼 만 개에서 예외가 나지 않는다")
    void neverThrowsOnMutatedBytes() {
        List<byte[]> photos = List.of(Jpegs.withFakeMetadata(BASELINE), PROGRESSIVE, RESTARTS);
        Random random = new Random(8);
        for (int i = 0; i < 10_000; i++) {
            byte[] mutated = photos.get(i % photos.size()).clone();
            for (int changes = 1 + random.nextInt(8); changes > 0; changes--) {
                mutated[random.nextInt(mutated.length)] = (byte) random.nextInt(256);
            }

            assertThatCode(() -> strip(mutated)).as("%d번째", i).doesNotThrowAnyException();
        }
    }

    @Test
    @DisplayName("008/FR-006: 같은 압축 구간을 수천 번 반복한 파일도 1초 안에 끝난다")
    void finishesRepeatedScansWithinOneSecond() {
        int scanStart = first(BASELINE, SOS).start();
        byte[] scan = Arrays.copyOfRange(BASELINE, scanStart, first(BASELINE, DATA).end());
        ByteArrayOutputStream repeated = new ByteArrayOutputStream();
        repeated.write(BASELINE, 0, scanStart);
        for (int i = 0; i < 4_000; i++) {
            repeated.writeBytes(scan);
        }
        repeated.writeBytes(bytes(0xFF, EOI));
        byte[] photo = repeated.toByteArray();

        Optional<byte[]> result = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> strip(photo));

        assertThat(result).isPresent();
    }

    // ---- 사진 뒤에 이어 붙인 축소본

    @Test
    @DisplayName("011/US3-4 011/FR-010: 이어 붙인 본문에서 사진의 끝난 자리는 사진 바이트의 길이이고, 그 자리에서 읽은 축소본은 메타데이터가 없고 픽셀이 같으며 끝난 자리가 본문의 끝이다")
    void readsThumbnailFromPhotoEnd() {
        for (byte[] original : List.of(Jpegs.baseline(24, 16), Jpegs.progressive(24, 16))) {
            byte[] thumbnail = Jpegs.withFakeMetadata(original);
            byte[] body = Jpegs.withThumbnail(PHOTO, thumbnail);

            JpegMetadata.Stripped photo = photoOf(body);
            JpegMetadata.Stripped read = JpegMetadata.strip(body, photo.end(), THUMBNAIL_SIDE).orElseThrow();

            assertThat(photo.end()).isEqualTo(PHOTO.length);
            assertThat(photo.jpeg()).as("사진에 축소본이 남지 않는다").isEqualTo(stripped(PHOTO));
            assertThat(Jpegs.text(read.jpeg())).doesNotContain(MARKER);
            assertThat(parts(read.jpeg())).extracting(Part::marker).noneMatch(marker -> marker >= 0xE0);
            assertThat(pixels(read.jpeg())).isEqualTo(pixels(original));
            assertThat(read.end()).isEqualTo(body.length);
        }
    }

    @Test
    @DisplayName("011/US3-4 011/FR-010: 축소본의 끝 표시 뒤에 붙은 바이트는 결과에 없고 축소본의 끝난 자리는 그 바이트의 앞이다")
    void dropsBytesAfterThumbnail() {
        byte[] withoutTail = Jpegs.withThumbnail(PHOTO, BASELINE);
        byte[] body = insert(withoutTail, withoutTail.length, ascii(MARKER));

        JpegMetadata.Stripped read = JpegMetadata.strip(body, photoOf(body).end(), THUMBNAIL_SIDE).orElseThrow();

        assertThat(read.jpeg()).isEqualTo(stripped(BASELINE));
        assertThat(read.end()).isEqualTo(withoutTail.length);
    }

    @ParameterizedTest(name = "가로 {0}, 세로 {1}: {2}")
    @CsvSource({"384, 384, true", "385, 384, false", "384, 385, false"})
    @DisplayName("011/US3-5 011/FR-012: 축소본은 가로와 세로가 모두 384픽셀이면 받고 어느 하나라도 385픽셀이면 받지 않는다")
    void limitsThumbnailSize(int width, int height, boolean accepted) {
        byte[] body = Jpegs.withThumbnail(PHOTO, withSize(BASELINE, width, height));

        assertThat(JpegMetadata.strip(body, photoOf(body).end(), THUMBNAIL_SIDE).isPresent()).isEqualTo(accepted);
    }

    static Stream<Arguments> unusableThumbnails() {
        return Stream.of(
                Arguments.of("이어 붙인 것이 없음", new byte[0]),
                Arguments.of("1바이트만 있음", bytes(0xFF)),
                Arguments.of("사이에 1바이트가 낌", insert(BASELINE, 0, bytes(0x00))),
                Arguments.of("잘린 JPEG", Arrays.copyOf(BASELINE, BASELINE.length - 2)),
                Arguments.of("PNG", png()),
                Arguments.of("글자", ascii("not a photo")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unusableThumbnails")
    @DisplayName("011/US3-5 011/FR-012: 정상인 사진 뒤에 이어 붙인 것이 없거나 축소본으로 사용할 수 없으면 예외 없이 빈 값이다")
    void ignoresUnusableThumbnail(String name, byte[] appended) {
        byte[] body = Jpegs.withThumbnail(PHOTO, appended);
        int end = photoOf(body).end();
        assertThat(end).isEqualTo(PHOTO.length);

        assertThat(JpegMetadata.strip(body, end, THUMBNAIL_SIDE)).isEmpty();
    }

    @Test
    @DisplayName("011/FR-012: 이어 붙인 본문의 바이트를 무작위로 바꾼 만 개에서 사진과 축소본을 읽어도 예외가 나지 않는다")
    void neverThrowsOnMutatedBodies() {
        List<byte[]> bodies = List.of(Jpegs.withThumbnail(PHOTO, PHOTO), Jpegs.withThumbnail(PROGRESSIVE, RESTARTS));
        Random random = new Random(11);
        int thumbnailReads = 0;
        for (int i = 0; i < 10_000; i++) {
            byte[] mutated = bodies.get(i % bodies.size()).clone();
            for (int changes = 1 + random.nextInt(8); changes > 0; changes--) {
                mutated[random.nextInt(mutated.length)] = (byte) random.nextInt(256);
            }
            AtomicReference<Optional<JpegMetadata.Stripped>> photo = new AtomicReference<>();

            assertThatCode(() -> photo.set(JpegMetadata.strip(mutated, 0, 2048))).as("%d번째 사진", i).doesNotThrowAnyException();
            if (photo.get().isPresent()) {
                int end = photo.get().get().end();
                assertThatCode(() -> JpegMetadata.strip(mutated, end, THUMBNAIL_SIDE)).as("%d번째 축소본", i).doesNotThrowAnyException();
                thumbnailReads++;
            }
        }
        assertThat(thumbnailReads).as("전제: 사진이 정상으로 읽혀 축소본까지 읽은 본문이 있다").isPositive();
    }

    @Test
    @DisplayName("011/FR-012: 사진과 축소본을 합쳐 5MB인 본문을 1초 안에 모두 읽는다")
    void readsFiveMegabytesWithinOneSecond() {
        int half = 5 * 1024 * 1024 / 2;
        byte[] body = Jpegs.withThumbnail(repeatedScans(half), repeatedScans(half));
        assertThat(body).hasSize(5 * 1024 * 1024);

        Optional<JpegMetadata.Stripped> thumbnail = assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> JpegMetadata.strip(body, photoOf(body).end(), THUMBNAIL_SIDE));

        assertThat(thumbnail).isPresent();
    }

    /** 압축 구간을 되풀이하고 남는 자리를 설명 구간으로 채워 정확히 size바이트인 올바른 사진. */
    private static byte[] repeatedScans(int size) {
        int scanStart = first(BASELINE, SOS).start();
        byte[] scan = Arrays.copyOfRange(BASELINE, scanStart, first(BASELINE, DATA).end());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(BASELINE, 0, scanStart);
        // 끝 표시 2바이트와 설명 구간의 머리 4바이트를 남긴다
        while (out.size() + scan.length + 6 <= size) {
            out.writeBytes(scan);
        }
        out.writeBytes(segment(COM, new byte[size - out.size() - 6]));
        out.writeBytes(bytes(0xFF, EOI));
        return out.toByteArray();
    }

    /** 본문 앞의 사진. 사진이 정상으로 읽혀야 뒤의 축소본을 볼 수 있다. */
    private static JpegMetadata.Stripped photoOf(byte[] body) {
        return JpegMetadata.strip(body, 0, 2048).orElseThrow(() -> new AssertionError("올바른 사진이 거절되었습니다"));
    }

    // ---- 확인

    /** 사진만 있는 본문을 업로드와 같은 시작과 상한으로 읽는다. */
    private static Optional<byte[]> strip(byte[] jpeg) {
        return JpegMetadata.strip(jpeg, 0, 2048).map(JpegMetadata.Stripped::jpeg);
    }

    private static void assertMetadataRemoved(byte[] dirty, byte[] original) {
        assertThat(Jpegs.text(dirty)).contains(MARKER);

        byte[] result = stripped(dirty);

        assertThat(Jpegs.text(result)).doesNotContain(MARKER);
        assertThat(parts(result)).extracting(Part::marker).noneMatch(marker -> marker >= 0xE0);
        assertThat(pixels(result)).isEqualTo(pixels(original));
    }

    /** 바꾸기 전의 사진은 통과하고 한 군데를 바꾼 사진은 거절된다. */
    private static void assertRejected(byte[] valid, byte[] broken) {
        assertThat(strip(valid)).isPresent();
        assertThat(strip(broken)).isEmpty();
    }

    private static byte[] stripped(byte[] photo) {
        return strip(photo).orElseThrow(() -> new AssertionError("올바른 사진이 거절되었습니다"));
    }

    // ---- 구간의 자리. 구조가 올바른 사진만 받는다

    /** 구간 하나나 그림 자료 하나의 자리. end는 다음 바이트의 자리다. */
    private record Part(int marker, int start, int end) {
    }

    private static List<Part> parts(byte[] jpeg) {
        List<Part> parts = new ArrayList<>();
        int at = 2;
        while (unsigned(jpeg, at + 1) != EOI) {
            int marker = unsigned(jpeg, at + 1);
            int end = at + 2 + (unsigned(jpeg, at + 2) << 8 | unsigned(jpeg, at + 3));
            parts.add(new Part(marker, at, end));
            at = end;
            if (marker == SOS) {
                while (unsigned(jpeg, at) != 0xFF || unsigned(jpeg, at + 1) == 0 || isRestart(jpeg, at)) {
                    at++;
                }
                parts.add(new Part(DATA, end, at));
            }
        }
        parts.add(new Part(EOI, at, at + 2));
        return parts;
    }

    private static Part first(byte[] jpeg, int marker) {
        return parts(jpeg).stream().filter(part -> part.marker() == marker).findFirst().orElseThrow();
    }

    private static List<Integer> restartMarkers(byte[] jpeg) {
        Part data = first(jpeg, DATA);
        List<Integer> markers = new ArrayList<>();
        for (int i = data.start(); i < data.end() - 1; i++) {
            if (isRestart(jpeg, i)) {
                markers.add(unsigned(jpeg, i + 1));
            }
        }
        return markers;
    }

    private static boolean isRestart(byte[] jpeg, int at) {
        return unsigned(jpeg, at) == 0xFF && (unsigned(jpeg, at + 1) & 0xF8) == 0xD0;
    }

    // ---- 한 군데 바꾸기

    private static byte[] insert(byte[] jpeg, int at, byte[] inserted) {
        return replace(jpeg, new Part(DATA, at, at), inserted);
    }

    private static byte[] without(byte[] jpeg, int marker) {
        return replace(jpeg, first(jpeg, marker), new byte[0]);
    }

    private static byte[] replace(byte[] jpeg, Part part, byte[] replacement) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, part.start());
        out.writeBytes(replacement);
        out.write(jpeg, part.end(), jpeg.length - part.end());
        return out.toByteArray();
    }

    private static byte[] withLength(byte[] jpeg, Part part, int length) {
        byte[] changed = jpeg.clone();
        changed[part.start() + 2] = (byte) (length >> 8);
        changed[part.start() + 3] = (byte) length;
        return changed;
    }

    /** 그림 자료는 그대로 두고 그림 크기 구간의 숫자만 바꾼다. */
    private static byte[] withSize(byte[] jpeg, int width, int height) {
        int start = first(jpeg, SOF0).start();
        byte[] changed = jpeg.clone();
        changed[start + 5] = (byte) (height >> 8);
        changed[start + 6] = (byte) height;
        changed[start + 7] = (byte) (width >> 8);
        changed[start + 8] = (byte) width;
        return changed;
    }

    private static int unsigned(byte[] bytes, int at) {
        return bytes[at] & 0xFF;
    }

    private static byte[] bytes(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            bytes[i] = (byte) values[i];
        }
        return bytes;
    }

    private static byte[] png() {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        try {
            assertThat(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", png)).isTrue();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return png.toByteArray();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
