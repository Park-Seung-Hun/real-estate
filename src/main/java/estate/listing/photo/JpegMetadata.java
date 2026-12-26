package estate.listing.photo;

import java.io.ByteArrayOutputStream;
import java.util.Optional;

/** 그림을 풀지 않고 JPEG의 구간만 차례로 읽어 메타데이터를 삭제하고 구조를 확인한다(008 research R4). */
public final class JpegMetadata {

    private static final int MAX_PIXELS = 2048;
    private static final int SOI = 0xD8;
    private static final int EOI = 0xD9;
    private static final int SOS = 0xDA;

    private JpegMetadata() {}

    /** 허용한 구간만 옮긴 JPEG. 사용할 수 없는 사진이면 빈 값. 어떤 바이트에도 예외를 던지지 않는다. */
    public static Optional<byte[]> strip(byte[] jpeg) {
        if (jpeg.length < 2 || unsigned(jpeg, 0) != 0xFF || unsigned(jpeg, 1) != SOI) {
            return Optional.empty();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(jpeg.length);
        writeMarker(out, SOI);
        boolean sized = false;
        boolean scanned = false;
        int at = 2;
        while (at < jpeg.length && unsigned(jpeg, at) == 0xFF) {
            at = skipFill(jpeg, at);
            if (at == jpeg.length) {
                return Optional.empty();
            }
            int marker = unsigned(jpeg, at++);
            if (marker == EOI) {
                writeMarker(out, EOI);
                return scanned ? Optional.of(out.toByteArray()) : Optional.empty();
            }
            boolean kept = isKept(marker);
            if (!kept && !isMetadata(marker)) {
                return Optional.empty();
            }
            // 길이는 자기 두 바이트를 포함한다
            if (jpeg.length - at < 2) {
                return Optional.empty();
            }
            int length = unsignedShort(jpeg, at);
            if (length < 2 || length > jpeg.length - at) {
                return Optional.empty();
            }
            if (isSize(marker)) {
                if (sized || !hasAllowedSize(jpeg, at, length)) {
                    return Optional.empty();
                }
                sized = true;
            }
            if (kept) {
                writeMarker(out, marker);
                out.write(jpeg, at, length);
            }
            at += length;
            if (marker == SOS) {
                if (!sized) {
                    return Optional.empty();
                }
                scanned = true;
                at = copyScanData(jpeg, at, out);
            }
        }
        return Optional.empty();
    }

    /** 그림 자료를 옮기고, 그림 자료를 끝낸 표식의 자리(없으면 파일 끝)를 돌려준다. */
    private static int copyScanData(byte[] jpeg, int from, ByteArrayOutputStream out) {
        int at = from;
        while (at < jpeg.length) {
            int value = unsigned(jpeg, at);
            if (value != 0xFF) {
                out.write(value);
                at++;
                continue;
            }
            int next = skipFill(jpeg, at);
            // 0xFF00(채움)과 RST0~RST7만 그림 자료다
            if (next == jpeg.length || (unsigned(jpeg, next) != 0 && (unsigned(jpeg, next) & 0xF8) != 0xD0)) {
                return at;
            }
            writeMarker(out, unsigned(jpeg, next));
            at = next + 1;
        }
        return at;
    }

    /** SOF0~SOF2, DHT, SOS, DQT, DRI. */
    private static boolean isKept(int marker) {
        return isSize(marker) || marker == 0xC4 || marker == SOS || marker == 0xDB || marker == 0xDD;
    }

    /** APP0~APP15, COM. */
    private static boolean isMetadata(int marker) {
        return (marker & 0xF0) == 0xE0 || marker == 0xFE;
    }

    private static boolean isSize(int marker) {
        return marker >= 0xC0 && marker <= 0xC2;
    }

    /** 길이 2바이트와 정밀도 1바이트 뒤에 세로, 가로, 색 성분 수가 있다. */
    private static boolean hasAllowedSize(byte[] jpeg, int at, int length) {
        if (length < 8) {
            return false;
        }
        int height = unsignedShort(jpeg, at + 3);
        int width = unsignedShort(jpeg, at + 5);
        int components = unsigned(jpeg, at + 7);
        return width >= 1 && width <= MAX_PIXELS && height >= 1 && height <= MAX_PIXELS
                && (components == 1 || components == 3);
    }

    /** 이어진 0xFF가 끝난 자리. */
    private static int skipFill(byte[] jpeg, int from) {
        int at = from;
        while (at < jpeg.length && unsigned(jpeg, at) == 0xFF) {
            at++;
        }
        return at;
    }

    private static void writeMarker(ByteArrayOutputStream out, int marker) {
        out.write(0xFF);
        out.write(marker);
    }

    private static int unsignedShort(byte[] bytes, int at) {
        return unsigned(bytes, at) << 8 | unsigned(bytes, at + 1);
    }

    private static int unsigned(byte[] bytes, int at) {
        return bytes[at] & 0xFF;
    }
}
