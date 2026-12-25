package estate.listing.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderBy;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** 매물의 임장 기록(007 data-model `visit_log`, `visit_log_check`). 메모는 로그에 쓰지 않는다. */
@Entity
@Table(name = "visit_log")
public class VisitLog {

    /** 저장한 때의 항목 이름과 순서를 복사한 체크 결과. */
    @Embeddable
    public record Check(String itemLabel, int sortOrder, boolean checked) {
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "visit_log_id_seq")
    @SequenceGenerator(name = "visit_log_id_seq", sequenceName = "visit_log_id_seq", allocationSize = 1)
    private Long id;

    private long listingId;

    private Long authorId;

    private LocalDate visitedOn;

    private Integer score;

    private String memo;

    private Instant createdAt;

    private Instant updatedAt;

    @ElementCollection
    @CollectionTable(name = "visit_log_check", joinColumns = @JoinColumn(name = "visit_log_id"))
    @OrderBy("sortOrder")
    private List<Check> checks = new ArrayList<>();

    protected VisitLog() {
    }

    public VisitLog(long listingId, long authorId, LocalDate visitedOn, Integer score, String memo, List<Check> checks,
            Instant createdAt) {
        this.listingId = listingId;
        this.authorId = authorId;
        this.visitedOn = visitedOn;
        this.score = score;
        this.memo = memo;
        this.checks.addAll(checks);
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    /** 저장된 항목의 이름과 순서는 두고 체크 여부만 바꾼다. */
    public void update(LocalDate visitedOn, Integer score, String memo, Set<String> checkedLabels, Instant updatedAt) {
        this.visitedOn = visitedOn;
        this.score = score;
        this.memo = memo;
        this.checks.replaceAll(check -> new Check(check.itemLabel(), check.sortOrder(),
                checkedLabels.contains(check.itemLabel())));
        this.updatedAt = updatedAt;
    }

    public long getId() {
        return id;
    }

    public long getListingId() {
        return listingId;
    }

    public Long getAuthorId() {
        return authorId;
    }

    public LocalDate getVisitedOn() {
        return visitedOn;
    }

    public Integer getScore() {
        return score;
    }

    public String getMemo() {
        return memo;
    }

    public List<Check> getChecks() {
        return checks;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
