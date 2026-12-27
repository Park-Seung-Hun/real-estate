package estate.listing.web;

import java.io.IOException;
import java.io.InputStream;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.VisitPhotoService;

/**
 * 임장 기록의 사진 업로드, 보기, 삭제. 업로드의 본문은 Content-Type이 아니라 내용으로 판단하므로 consumes를 두지 않는다. produces를 두면
 * 그림 요청의 Accept 때문에 오류 응답이 406으로 바뀔 수 있다.
 */
@RestController
class VisitPhotoController {

    record Created(long visitPhotoId) {
    }

    private final VisitPhotoService photos;

    VisitPhotoController(VisitPhotoService photos) {
        this.photos = photos;
    }

    // 본문은 서비스가 기록과 작성자를 확인한 뒤에 읽는다(008 research R3)
    @PostMapping("/api/v1/household/visit-logs/{visitLogId}/photos")
    @Access(Permission.VISIT_LOG_WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    Created upload(@PathVariable String visitLogId, HouseholdMembership membership, InputStream body)
            throws IOException {
        return new Created(photos.upload(membership.householdId(), membership.userId(), PathIds.parse(visitLogId),
                body));
    }

    @GetMapping("/api/v1/household/visit-photos/{visitPhotoId}")
    @Access(Permission.HOUSEHOLD_READ)
    ResponseEntity<byte[]> view(@PathVariable String visitPhotoId, HouseholdMembership membership) {
        return jpeg(photos.read(membership.householdId(), PathIds.parse(visitPhotoId)));
    }

    @GetMapping("/api/v1/household/visit-photos/{visitPhotoId}/thumbnail")
    @Access(Permission.HOUSEHOLD_READ)
    ResponseEntity<byte[]> thumbnail(@PathVariable String visitPhotoId, HouseholdMembership membership) {
        return jpeg(photos.readThumbnail(membership.householdId(), PathIds.parse(visitPhotoId)));
    }

    @DeleteMapping("/api/v1/household/visit-photos/{visitPhotoId}")
    @Access(Permission.VISIT_LOG_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String visitPhotoId, HouseholdMembership membership) {
        photos.delete(membership.householdId(), membership.userId(), PathIds.parse(visitPhotoId));
    }

    private static ResponseEntity<byte[]> jpeg(byte[] body) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).header(HttpHeaders.CONTENT_DISPOSITION, "inline")
                .body(body);
    }
}
