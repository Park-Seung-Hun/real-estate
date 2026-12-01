package estate.user.domain;

import java.util.Optional;
import java.util.stream.IntStream;

import estate.common.Strings;

/** 표시 이름 규칙(research R11). */
public final class DisplayName {

    private static final int MAX_CODE_POINTS = 20;

    private DisplayName() {
    }

    /** 구글 이름에서 금지 문자와 앞뒤 공백을 지우고 20자(코드 포인트)로 자른다. 남는 것이 없으면 빈 값. */
    public static Optional<String> fromGoogle(String googleName) {
        if (googleName == null) {
            return Optional.empty();
        }
        String cleaned = Strings.strip(text(googleName.codePoints().filter(cp -> !isForbidden(cp))));
        // 자른 끝에 공백이 오면 사용자 입력 규칙(앞뒤 공백 없음)을 어기므로 한 번 더 지운다
        String name = Strings.strip(text(cleaned.codePoints().limit(MAX_CODE_POINTS)));
        return name.isEmpty() ? Optional.empty() : Optional.of(name);
    }

    /** 사용자가 직접 입력한 이름. 규칙에 맞으면 앞뒤 공백을 지운 값, 어기면 빈 값(호출부가 400으로 응답). */
    public static Optional<String> fromUser(String input) {
        // 구글 이름(fromGoogle)과 달리 고쳐 주지 않고 거절만 한다(research R11)
        if (input == null) {
            return Optional.empty();
        }
        String name = Strings.strip(input);
        // 코드 포인트로 센다: length()는 이모지 하나를 2로 센다
        long length = name.codePoints().count();
        if (length == 0 || length > MAX_CODE_POINTS || name.codePoints().anyMatch(DisplayName::isForbidden)) {
            return Optional.empty();
        }
        return Optional.of(name);
    }

    private static boolean isForbidden(int cp) {
        int type = Character.getType(cp);
        return type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                || (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069);
    }

    private static String text(IntStream codePoints) {
        return codePoints.collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
