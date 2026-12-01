package estate.listing.domain;

/** 호가 출처(data-model `asking_price.source`). */
public enum PriceSource {
    NAVER_REAL_ESTATE("네이버 부동산"),
    HOGANGNONO("호갱노노"),
    KB_REAL_ESTATE("KB부동산"),
    ZIGBANG("직방"),
    AGENCY("중개사무소"),
    OTHER("기타");

    private final String dbValue;

    PriceSource(String dbValue) {
        this.dbValue = dbValue;
    }

    /** DB에 저장하는 문자열. */
    public String dbValue() {
        return dbValue;
    }
}
