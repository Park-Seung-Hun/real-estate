package estate.common;

/** 입력 문자열의 앞뒤 공백 제거. */
public final class Strings {

    private Strings() {
    }

    // String.strip()은 NBSP 같은 유니코드 공백(Zs)을 남기므로 직접 지운다
    public static String strip(String s) {
        int[] cps = s.codePoints().toArray();
        int start = 0;
        int end = cps.length;
        while (start < end && isSpace(cps[start])) {
            start++;
        }
        while (end > start && isSpace(cps[end - 1])) {
            end--;
        }
        return new String(cps, start, end - start);
    }

    private static boolean isSpace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }
}
