package estate.notification.port;

public enum AlertKind {
    TRADE_NEW("거래 신규"), TRADE_CANCELED("거래 해제"), VISIT("방문");

    private final String dbValue;

    AlertKind(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    public static AlertKind ofChange(String changeType) {
        return switch (changeType) {
            case "신규" -> TRADE_NEW;
            case "해제" -> TRADE_CANCELED;
            default -> throw new IllegalArgumentException("알림 대상이 아닌 이력 종류");
        };
    }

    public static AlertKind ofDbValue(String dbValue) {
        for (AlertKind kind : values()) {
            if (kind.dbValue.equals(dbValue)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("알 수 없는 알림 종류");
    }
}
