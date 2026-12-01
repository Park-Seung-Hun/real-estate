package estate.listing.domain;

import java.time.LocalDate;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** 매물의 호가(data-model `asking_price`). 금액 단위는 만원이다. */
@Entity
@Table(name = "asking_price")
public class AskingPrice {

    @Converter
    static class SourceConverter implements AttributeConverter<PriceSource, String> {
        @Override
        public String convertToDatabaseColumn(PriceSource source) {
            return source == null ? null : source.dbValue();
        }

        @Override
        public PriceSource convertToEntityAttribute(String dbValue) {
            for (PriceSource source : PriceSource.values()) {
                if (source.dbValue().equals(dbValue)) {
                    return source;
                }
            }
            return null;
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "asking_price_id_seq")
    @SequenceGenerator(name = "asking_price_id_seq", sequenceName = "asking_price_id_seq", allocationSize = 1)
    private Long id;

    private long listingId;

    private long amount;

    @Convert(converter = SourceConverter.class)
    private PriceSource source;

    private LocalDate checkedOn;

    protected AskingPrice() {
    }

    public AskingPrice(long listingId, long amount, PriceSource source, LocalDate checkedOn) {
        this.listingId = listingId;
        this.amount = amount;
        this.source = source;
        this.checkedOn = checkedOn;
    }

    public Long getId() {
        return id;
    }

    public long getListingId() {
        return listingId;
    }

    public long getAmount() {
        return amount;
    }

    public PriceSource getSource() {
        return source;
    }

    public LocalDate getCheckedOn() {
        return checkedOn;
    }
}
