package estate.trade.query;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 실거래 목록의 다음 페이지 위치. 앞 페이지 마지막 거래의 계약일과 번호다(research R4). */
record TradeCursor(LocalDate dealDate, long tradeId) {

    private static final Pattern RAW = Pattern.compile("([0-9]{4}-[0-9]{2}-[0-9]{2})_([0-9]{1,19})");

    String encode() {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((dealDate + "_" + tradeId).getBytes(StandardCharsets.UTF_8));
    }

    /** 형식이 틀리면 빈 값이다. */
    static Optional<TradeCursor> decode(String value) {
        try {
            Matcher raw = RAW.matcher(new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8));
            return raw.matches()
                    ? Optional.of(new TradeCursor(LocalDate.parse(raw.group(1)), Long.parseLong(raw.group(2))))
                    : Optional.empty();
        } catch (IllegalArgumentException | DateTimeException e) {
            // base64가 아니거나 없는 날짜이거나 번호가 long 범위를 넘음
            return Optional.empty();
        }
    }
}
