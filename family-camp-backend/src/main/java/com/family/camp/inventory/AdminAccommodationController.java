package com.family.camp.inventory;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.inventory.AdminAccommodationDtos.BuildingView;
import com.family.camp.inventory.AdminAccommodationDtos.CreateBuildingRequest;
import com.family.camp.inventory.AdminAccommodationDtos.CreateFloorRequest;
import com.family.camp.inventory.AdminAccommodationDtos.CreateRoomRequest;
import com.family.camp.inventory.AdminAccommodationDtos.FloorView;
import com.family.camp.inventory.AdminAccommodationDtos.InventorySummary;
import com.family.camp.inventory.AdminAccommodationDtos.RoomView;
import com.family.camp.inventory.AdminAccommodationDtos.UpdateBuildingRequest;
import com.family.camp.inventory.AdminAccommodationDtos.UpdateFloorRequest;
import com.family.camp.inventory.AdminAccommodationDtos.UpdateRoomRequest;

import jakarta.validation.Valid;

/** docs/10 §4.4 inventory and room hierarchy. */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminAccommodationController {

    private final AccommodationService service;
    private final InventoryPoolService inventoryService;

    public AdminAccommodationController(AccommodationService service, InventoryPoolService inventoryService) {
        this.service = service;
        this.inventoryService = inventoryService;
    }

    @GetMapping("/inventory/summary")
    public ApiResponse<InventorySummary> inventorySummary() {
        return ApiResponse.ok(inventoryService.summary());
    }

    /** Full building → floor → room tree (small data set). */
    @GetMapping("/buildings")
    public ApiResponse<List<BuildingView>> buildings() {
        return ApiResponse.ok(service.tree());
    }

    @PostMapping("/buildings")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<BuildingView> createBuilding(@Valid @RequestBody CreateBuildingRequest body) {
        return ApiResponse.ok(service.createBuilding(body));
    }

    @PatchMapping("/buildings/{id}")
    public ApiResponse<BuildingView> updateBuilding(@PathVariable Long id, @Valid @RequestBody UpdateBuildingRequest body) {
        return ApiResponse.ok(service.updateBuilding(id, body));
    }

    @GetMapping("/buildings/{id}/floors")
    public ApiResponse<List<FloorView>> floors(@PathVariable Long id) {
        return ApiResponse.ok(service.floors(id));
    }

    @PostMapping("/buildings/{id}/floors")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FloorView> createFloor(@PathVariable Long id, @Valid @RequestBody CreateFloorRequest body) {
        return ApiResponse.ok(service.createFloor(id, body));
    }

    @PatchMapping("/floors/{id}")
    public ApiResponse<FloorView> updateFloor(@PathVariable Long id, @Valid @RequestBody UpdateFloorRequest body) {
        return ApiResponse.ok(service.updateFloor(id, body));
    }

    @GetMapping("/floors/{id}/rooms")
    public ApiResponse<List<RoomView>> rooms(@PathVariable Long id) {
        return ApiResponse.ok(service.rooms(id));
    }

    @PostMapping("/floors/{id}/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RoomView> createRoom(@PathVariable Long id, @Valid @RequestBody CreateRoomRequest body) {
        return ApiResponse.ok(service.createRoom(id, body));
    }

    @GetMapping("/rooms/{id}")
    public ApiResponse<RoomView> room(@PathVariable Long id) {
        return ApiResponse.ok(service.room(id));
    }

    @PatchMapping("/rooms/{id}")
    public ApiResponse<RoomView> updateRoom(@PathVariable Long id, @Valid @RequestBody UpdateRoomRequest body) {
        return ApiResponse.ok(service.updateRoom(id, body));
    }
}
