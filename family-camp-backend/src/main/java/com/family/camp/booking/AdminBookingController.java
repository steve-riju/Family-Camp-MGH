package com.family.camp.booking;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.booking.AdminBookingDtos.BookingDetail;
import com.family.camp.booking.AdminBookingDtos.BookingPage;
import com.family.camp.booking.AdminBookingDtos.ContactDetails;
import com.family.camp.common.response.ApiResponse;

import jakarta.validation.Valid;

/** docs/10 §4.2 admin bookings: search, detail, audited contact reveal and XLSX export. ROLE_ADMIN. */
@RestController
@RequestMapping("/api/v1/admin/bookings")
public class AdminBookingController {

    private final BookingChangeService changes;
    private final DuplicateService duplicates;

    static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final AdminBookingService service;
    private final BookingExportService exports;

    public AdminBookingController(AdminBookingService service, BookingExportService exports, BookingChangeService changes,
            DuplicateService duplicates) {
        this.changes = changes;
        this.duplicates = duplicates;
        this.service = service;
        this.exports = exports;
    }

    @GetMapping
    public ApiResponse<BookingPage> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) String paymentStatus,
            @RequestParam(defaultValue = "false") boolean includeUnpaid,
            @RequestParam(required = false) String accommodation,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate night,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort) {
        BookingSearch search = new BookingSearch(q, status, paymentStatus, includeUnpaid, accommodation, night, createdFrom, createdTo);
        return ApiResponse.ok(service.search(search, page, size, sort));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) String paymentStatus,
            @RequestParam(defaultValue = "false") boolean includeUnpaid,
            @RequestParam(required = false) String accommodation,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate night,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "false") boolean includeContact) {
        BookingSearch search = new BookingSearch(q, status, paymentStatus, includeUnpaid, accommodation, night, createdFrom, createdTo);
        BookingExportService.Export file = exports.export(search, sort, includeContact);
        return ResponseEntity.ok()
                .contentType(XLSX)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .body(file.content());
    }

    @GetMapping("/{reference}")
    public ApiResponse<BookingDetail> detail(@PathVariable String reference) {
        return ApiResponse.ok(service.detail(reference));
    }

    // ---- D9 edits and cancellations: preview, then apply with the version read

    @PostMapping("/{reference}/changes/preview")
    public ApiResponse<BookingChangeDtos.ChangePreview> previewEdit(@PathVariable String reference,
            @Valid @RequestBody BookingChangeDtos.EditRequest req) {
        return ApiResponse.ok(changes.previewEdit(reference, req));
    }

    @PatchMapping("/{reference}")
    public ApiResponse<BookingChangeDtos.ChangeResult> edit(@PathVariable String reference,
            @Valid @RequestBody BookingChangeDtos.EditRequest req) {
        return ApiResponse.ok(changes.applyEdit(reference, req));
    }

    @PostMapping("/{reference}/cancel/preview")
    public ApiResponse<BookingChangeDtos.ChangePreview> previewCancel(@PathVariable String reference,
            @Valid @RequestBody BookingChangeDtos.CancelRequest req) {
        return ApiResponse.ok(changes.previewCancel(reference, req));
    }

    @PostMapping("/{reference}/cancel")
    public ApiResponse<BookingChangeDtos.ChangeResult> cancel(@PathVariable String reference,
            @Valid @RequestBody BookingChangeDtos.CancelRequest req) {
        return ApiResponse.ok(changes.applyCancel(reference, req));
    }

    /** D6: the two participants are different people; stops the warning. Audited on both bookings. */
    @PostMapping("/duplicates/dismiss")
    public ApiResponse<Void> dismissDuplicate(@Valid @RequestBody AdminBookingDtos.DismissDuplicateRequest req) {
        duplicates.dismiss(req.participantId(), req.otherParticipantId(), req.reason());
        return ApiResponse.ok(null);
    }

    @PostMapping("/modifications/{id}/waive")
    public ApiResponse<BookingChangeDtos.ModificationView> waive(@PathVariable long id,
            @Valid @RequestBody BookingChangeDtos.WaiveRequest req) {
        return ApiResponse.ok(changes.waive(id, req));
    }

    @PostMapping("/{reference}/emails/{emailId}/retry")
    public ApiResponse<Void> retryEmail(@PathVariable String reference, @PathVariable long emailId) {
        service.retryEmail(reference, emailId);
        return ApiResponse.ok(null);
    }

    /** POST (not GET) so it needs CSRF and is never cached or prefetched; audited. */
    @PostMapping("/{reference}/contact")
    public ResponseEntity<ApiResponse<ContactDetails>> contact(@PathVariable String reference) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(service.revealContact(reference)));
    }
}
