package estate.listing.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** 임장 기록의 사진(008 data-model `visit_photo`). 오브젝트 키는 응답, 로그, 오류 메시지에 쓰지 않는다. */
@Entity
@Table(name = "visit_photo")
public class VisitPhoto {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "visit_photo_id_seq")
    @SequenceGenerator(name = "visit_photo_id_seq", sequenceName = "visit_photo_id_seq", allocationSize = 1)
    private Long id;

    private long visitLogId;

    private String storageKey;

    protected VisitPhoto() {
    }

    public VisitPhoto(long visitLogId, String storageKey) {
        this.visitLogId = visitLogId;
        this.storageKey = storageKey;
    }

    public long getId() {
        return id;
    }

    public long getVisitLogId() {
        return visitLogId;
    }

    public String getStorageKey() {
        return storageKey;
    }
}
