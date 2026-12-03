package estate.listing.domain;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 매물(data-model `listing`). 기본 키는 암호화 AAD에 쓰므로 시퀀스에서 먼저 받아 넣는다. dong, ho, address는 암호문이다. */
@Entity
@Table(name = "listing")
public class Listing {

    @Converter
    static class StatusConverter implements AttributeConverter<ListingStatus, String> {
        @Override
        public String convertToDatabaseColumn(ListingStatus status) {
            return status == null ? null : status.dbValue();
        }

        @Override
        public ListingStatus convertToEntityAttribute(String dbValue) {
            for (ListingStatus status : ListingStatus.values()) {
                if (status.dbValue().equals(dbValue)) {
                    return status;
                }
            }
            return null;
        }
    }

    @Id
    private Long id;

    private long householdId;

    private long complexId;

    private byte[] dong;

    private byte[] ho;

    private BigDecimal exclusiveArea;

    private byte[] address;

    private Instant visitAt;

    @Convert(converter = StatusConverter.class)
    private ListingStatus status;

    // 화면이 앞선 요청에서 읽은 값과 비교해야 하므로 @Version을 쓰지 않는다(research R5)
    private int version;

    protected Listing() {
    }

    public Listing(long id, long householdId, long complexId, byte[] dong, byte[] ho, BigDecimal exclusiveArea,
            byte[] address, Instant visitAt) {
        this.id = id;
        this.householdId = householdId;
        this.complexId = complexId;
        this.dong = dong;
        this.ho = ho;
        this.exclusiveArea = exclusiveArea;
        this.address = address;
        this.visitAt = visitAt;
        this.status = ListingStatus.REVIEWING;
    }

    /** 값을 바꾸고 버전을 올린다. 호출하는 쪽이 행을 잠그고 버전을 확인한다(research R5). */
    public void update(byte[] dong, byte[] ho, BigDecimal exclusiveArea, byte[] address, Instant visitAt) {
        this.dong = dong;
        this.ho = ho;
        this.exclusiveArea = exclusiveArea;
        this.address = address;
        this.visitAt = visitAt;
        version++;
    }

    public void changeStatus(ListingStatus status) {
        this.status = status;
        version++;
    }

    public long getId() {
        return id;
    }

    public long getComplexId() {
        return complexId;
    }

    public byte[] getDong() {
        return dong;
    }

    public byte[] getHo() {
        return ho;
    }

    public BigDecimal getExclusiveArea() {
        return exclusiveArea;
    }

    public byte[] getAddress() {
        return address;
    }

    public Instant getVisitAt() {
        return visitAt;
    }

    public ListingStatus getStatus() {
        return status;
    }

    public int getVersion() {
        return version;
    }
}
