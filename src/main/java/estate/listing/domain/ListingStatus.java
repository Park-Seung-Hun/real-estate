package estate.listing.domain;

/** 매물 상태(data-model `listing.status`). */
public enum ListingStatus {
    REVIEWING("검토 중"),
    ON_HOLD("보류"),
    DROPPED("포기"),
    CONTRACTED("계약");

    private final String dbValue;

    ListingStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    /** DB에 저장하는 문자열. */
    public String dbValue() {
        return dbValue;
    }
}
