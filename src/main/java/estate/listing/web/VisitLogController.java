package estate.listing.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.PathIds;
import estate.household.authz.Access;
import estate.household.authz.HouseholdMembership;
import estate.household.authz.Permission;
import estate.listing.application.ChecklistService;
import estate.listing.application.VisitLogService;

/** 임장 기록 쓰기와 체크리스트. 기록 목록은 작성자 표시 이름을 합치는 화면 API가 맡는다. */
@RestController
class VisitLogController {

    record Created(long visitLogId) {
    }

    private final VisitLogService visitLogs;
    private final ChecklistService checklists;

    VisitLogController(VisitLogService visitLogs, ChecklistService checklists) {
        this.visitLogs = visitLogs;
        this.checklists = checklists;
    }

    @GetMapping("/api/v1/household/checklist-items")
    @Access(Permission.HOUSEHOLD_READ)
    ChecklistService.Checklist checklist(HouseholdMembership membership) {
        return checklists.find(membership.householdId());
    }

    // 본문은 서비스가 잠금 뒤에 읽는다(007 research R7)
    @PutMapping("/api/v1/household/checklist-items")
    @Access(Permission.CHECKLIST_ITEM_WRITE)
    ChecklistService.Checklist saveChecklist(HouseholdMembership membership,
            @RequestBody(required = false) String body) {
        return checklists.save(membership.householdId(), membership.userId(), body);
    }

    // 본문은 서비스가 잠금 뒤에 읽는다(007 research R6)
    @PostMapping("/api/v1/household/listings/{listingId}/visit-logs")
    @Access(Permission.VISIT_LOG_WRITE)
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@PathVariable String listingId, HouseholdMembership membership,
            @RequestBody(required = false) String body) {
        return new Created(visitLogs.create(membership.householdId(), membership.userId(), PathIds.parse(listingId),
                body));
    }

    @PutMapping("/api/v1/household/visit-logs/{visitLogId}")
    @Access(Permission.VISIT_LOG_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@PathVariable String visitLogId, HouseholdMembership membership,
            @RequestBody(required = false) String body) {
        visitLogs.update(membership.householdId(), membership.userId(), PathIds.parse(visitLogId), body);
    }

    @DeleteMapping("/api/v1/household/visit-logs/{visitLogId}")
    @Access(Permission.VISIT_LOG_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String visitLogId, HouseholdMembership membership) {
        visitLogs.delete(membership.householdId(), membership.userId(), PathIds.parse(visitLogId));
    }
}
