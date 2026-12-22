package com.family.camp.allocation;

import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.allocation.AllocationDtos.AllocateRequest;
import com.family.camp.allocation.AllocationDtos.AllocationView;
import com.family.camp.allocation.AllocationDtos.QueuePage;
import com.family.camp.allocation.AllocationDtos.ReassignRequest;
import com.family.camp.allocation.AllocationDtos.ReleaseRequest;
import com.family.camp.allocation.AllocationDtos.RoomOccupancy;
import com.family.camp.allocation.AllocationDtos.RoomOption;
import com.family.camp.common.response.ApiResponse;

import jakarta.validation.Valid;

/** docs/10 §4.5 manual room allocation. ROLE_ADMIN. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminAllocationController {

    private final AllocationService service;

    public AdminAllocationController(AllocationService service) {
        this.service = service;
    }

    @GetMapping("/accommodation/unallocated")
    public ApiResponse<QueuePage> queue(@RequestParam(required = false) String show,
            @RequestParam(required = false) String pool,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate night,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(service.queue(show, pool, night, q, page, size));
    }

    @GetMapping("/accommodation/rooms")
    public ApiResponse<List<RoomOption>> rooms(@RequestParam String pool) {
        return ApiResponse.ok(service.rooms(pool));
    }

    @GetMapping("/rooms/{id}/allocations")
    public ApiResponse<RoomOccupancy> roomAllocations(@PathVariable long id) {
        return ApiResponse.ok(service.roomOccupancy(id));
    }

    @PostMapping("/accommodation/allocations")
    public ApiResponse<List<AllocationView>> allocate(@Valid @RequestBody AllocateRequest req) {
        return ApiResponse.ok(service.allocate(req));
    }

    @PatchMapping("/accommodation/allocations/{id}")
    public ApiResponse<AllocationView> reassign(@PathVariable long id, @Valid @RequestBody ReassignRequest req) {
        return ApiResponse.ok(service.reassign(id, req));
    }

    @DeleteMapping("/accommodation/allocations/{id}")
    public ApiResponse<Void> release(@PathVariable long id, @Valid @RequestBody ReleaseRequest req) {
        service.release(id, req);
        return ApiResponse.ok(null);
    }
}
