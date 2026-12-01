package estate.listing.domain;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

/** 가구의 관심 단지(data-model `interest_complex`). 기본 키는 (household_id, complex_id). */
@Entity
@Table(name = "interest_complex")
@IdClass(InterestComplex.Key.class)
public class InterestComplex {

    public record Key(long householdId, long complexId) {
    }

    @Id
    private long householdId;

    @Id
    private long complexId;

    private Instant addedAt;

    protected InterestComplex() {
    }

    public InterestComplex(long householdId, long complexId, Instant addedAt) {
        this.householdId = householdId;
        this.complexId = complexId;
        this.addedAt = addedAt;
    }

    public long getHouseholdId() {
        return householdId;
    }

    public long getComplexId() {
        return complexId;
    }

    public Instant getAddedAt() {
        return addedAt;
    }
}
