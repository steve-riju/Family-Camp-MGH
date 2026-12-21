package com.family.camp.inventory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.allocation.RoomAllocation;
import com.family.camp.allocation.RoomAllocationRepository;
import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.inventory.AdminAccommodationDtos.BuildingView;
import com.family.camp.inventory.AdminAccommodationDtos.CreateBuildingRequest;
import com.family.camp.inventory.AdminAccommodationDtos.CreateFloorRequest;
import com.family.camp.inventory.AdminAccommodationDtos.CreateRoomRequest;
import com.family.camp.inventory.AdminAccommodationDtos.FloorView;
import com.family.camp.inventory.AdminAccommodationDtos.PoolChange;
import com.family.camp.inventory.AdminAccommodationDtos.RoomView;
import com.family.camp.inventory.AdminAccommodationDtos.UpdateBuildingRequest;
import com.family.camp.inventory.AdminAccommodationDtos.UpdateFloorRequest;
import com.family.camp.inventory.AdminAccommodationDtos.UpdateRoomRequest;
import com.family.camp.security.CurrentAdmin;

/**
 * Building → floor → room management (docs/06 §6, docs/10 §4.4). Nothing is hard-deleted; rooms are
 * deactivated. Room stock changes update the inventory pools for every night in the same
 * transaction. Lock order: building → floor → room → inventory_pool.
 *
 * <p>Invariant: an active room always has an active floor and building, so pool totals equal the
 * stock of active rooms.
 */
@Service
public class AccommodationService {

    private final BuildingRepository buildingRepository;
    private final FloorRepository floorRepository;
    private final RoomRepository roomRepository;
    private final RoomAllocationRepository allocationRepository;
    private final InventoryPoolService poolService;
    private final AuditService auditService;

    public AccommodationService(BuildingRepository buildingRepository, FloorRepository floorRepository,
            RoomRepository roomRepository, RoomAllocationRepository allocationRepository,
            InventoryPoolService poolService, AuditService auditService) {
        this.buildingRepository = buildingRepository;
        this.floorRepository = floorRepository;
        this.roomRepository = roomRepository;
        this.allocationRepository = allocationRepository;
        this.poolService = poolService;
        this.auditService = auditService;
    }

    // =================================================================== reads

    @Transactional(readOnly = true)
    public List<BuildingView> tree() {
        Map<Long, List<RoomView>> roomsByFloor = roomRepository.findAllByOrderByRoomCodeAsc().stream()
                .map(AccommodationService::toView)
                .collect(Collectors.groupingBy(RoomView::floorId, LinkedHashMap::new, Collectors.toList()));
        Map<Long, List<FloorView>> floorsByBuilding = floorRepository.findAllByOrderBySortOrderAscNameAsc().stream()
                .map(f -> toView(f, roomsByFloor.getOrDefault(f.getId(), List.of())))
                .collect(Collectors.groupingBy(FloorView::buildingId, LinkedHashMap::new, Collectors.toList()));
        return buildingRepository.findAllByOrderBySortOrderAscNameAsc().stream()
                .map(b -> toView(b, floorsByBuilding.getOrDefault(b.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<FloorView> floors(Long buildingId) {
        requireBuilding(buildingId);
        return floorRepository.findByBuildingIdOrderBySortOrderAscNameAsc(buildingId).stream()
                .map(f -> toView(f, null)).toList();
    }

    @Transactional(readOnly = true)
    public List<RoomView> rooms(Long floorId) {
        requireFloor(floorId);
        return roomRepository.findByFloorIdOrderByRoomCodeAsc(floorId).stream().map(AccommodationService::toView).toList();
    }

    @Transactional(readOnly = true)
    public RoomView room(Long roomId) {
        return toView(roomRepository.findById(roomId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND)));
    }

    // =================================================================== buildings

    @Transactional
    public BuildingView createBuilding(CreateBuildingRequest req) {
        CurrentAdmin.require();
        String name = req.name().trim();
        if (buildingRepository.existsByNameIgnoreCase(name)) {
            throw fieldError("name", "a building with this name already exists");
        }
        Building b = buildingRepository.saveAndFlush(new Building(name, blankToNull(req.notes()), orZero(req.sortOrder())));
        auditService.recordAdmin(AuditAction.BUILDING_CREATED, "building", b.getId(), null, null, b.auditSnapshot());
        return toView(b, List.of());
    }

    @Transactional
    public BuildingView updateBuilding(Long id, UpdateBuildingRequest req) {
        CurrentAdmin.require();
        Building b = buildingRepository.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        checkVersion(b.getVersion(), req.version());
        String name = req.name().trim();
        if (buildingRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw fieldError("name", "a building with this name already exists");
        }
        if (b.isActive() && !req.active() && roomRepository.countActiveInBuilding(id) > 0) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Deactivate all rooms in this building before deactivating it.");
        }
        Map<String, Object> before = b.auditSnapshot();
        b.update(name, blankToNull(req.notes()), req.sortOrder(), req.active());
        buildingRepository.saveAndFlush(b);
        auditService.recordAdmin(AuditAction.BUILDING_UPDATED, "building", id, null, before, b.auditSnapshot());
        return toView(b, null);
    }

    // =================================================================== floors

    @Transactional
    public FloorView createFloor(Long buildingId, CreateFloorRequest req) {
        CurrentAdmin.require();
        Building b = buildingRepository.findByIdForUpdate(buildingId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (!b.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "The building is inactive.");
        }
        String name = req.name().trim();
        if (floorRepository.existsByBuildingIdAndNameIgnoreCase(buildingId, name)) {
            throw fieldError("name", "a floor with this name already exists in the building");
        }
        Floor f = floorRepository.saveAndFlush(new Floor(b, name, orZero(req.sortOrder())));
        auditService.recordAdmin(AuditAction.FLOOR_CREATED, "floor", f.getId(), null, null, withParent(f.auditSnapshot(), "buildingId", buildingId));
        return toView(f, List.of());
    }

    @Transactional
    public FloorView updateFloor(Long id, UpdateFloorRequest req) {
        CurrentAdmin.require();
        Long buildingId = floorRepository.findBuildingIdById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Building b = buildingRepository.findByIdForUpdate(buildingId).orElseThrow();
        Floor f = floorRepository.findByIdForUpdate(id).orElseThrow();
        checkVersion(f.getVersion(), req.version());
        String name = req.name().trim();
        if (floorRepository.existsByBuildingIdAndNameIgnoreCaseAndIdNot(b.getId(), name, id)) {
            throw fieldError("name", "a floor with this name already exists in the building");
        }
        if (f.isActive() && !req.active() && roomRepository.countActiveOnFloor(id) > 0) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Deactivate all rooms on this floor before deactivating it.");
        }
        if (!f.isActive() && req.active() && !b.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "The building is inactive.");
        }
        Map<String, Object> before = f.auditSnapshot();
        f.update(name, req.sortOrder(), req.active());
        floorRepository.saveAndFlush(f);
        auditService.recordAdmin(AuditAction.FLOOR_UPDATED, "floor", id, null, before, f.auditSnapshot());
        return toView(f, null);
    }

    // =================================================================== rooms

    @Transactional
    public RoomView createRoom(Long floorId, CreateRoomRequest req) {
        CurrentAdmin.require();
        Long buildingId = floorRepository.findBuildingIdById(floorId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Building b = buildingRepository.findByIdForUpdate(buildingId).orElseThrow();
        Floor f = floorRepository.findByIdForUpdate(floorId).orElseThrow();
        if (!f.isActive() || !b.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "The floor or building is inactive.");
        }
        String code = req.roomCode().trim();
        validateRoom(req.genderPolicy(), req.physicalCapacity(), req.bedStock(), req.matStock());
        if (roomRepository.existsByFloorIdAndRoomCodeIgnoreCase(floorId, code)) {
            throw fieldError("roomCode", "a room with this code already exists on the floor");
        }
        Room r = roomRepository.saveAndFlush(new Room(f, code, req.genderPolicy(), req.physicalCapacity(), req.bedStock(),
                req.matStock(), blankToNull(req.notes())));
        List<PoolChange> changes = poolService.applyDelta(
                PoolKey.roomContribution(r.getGenderPolicy(), r.getBedStock(), r.getMatStock(), true));
        Map<String, Object> after = withParent(r.auditSnapshot(), "floorId", floorId);
        after.put("poolChanges", changes);
        auditService.recordAdmin(AuditAction.ROOM_CREATED, "room", r.getId(), null, null, after);
        return toView(r);
    }

    @Transactional
    public RoomView updateRoom(Long roomId, UpdateRoomRequest req) {
        CurrentAdmin.require();
        Long floorId = roomRepository.findFloorIdById(roomId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Long buildingId = floorRepository.findBuildingIdById(floorId).orElseThrow();
        Building b = buildingRepository.findByIdForUpdate(buildingId).orElseThrow();
        Floor f = floorRepository.findByIdForUpdate(floorId).orElseThrow();
        Room r = roomRepository.findByIdForUpdate(roomId).orElseThrow();
        checkVersion(r.getVersion(), req.version());

        String code = req.roomCode().trim();
        validateRoom(req.genderPolicy(), req.physicalCapacity(), req.bedStock(), req.matStock());
        if (roomRepository.existsByFloorIdAndRoomCodeIgnoreCaseAndIdNot(f.getId(), code, roomId)) {
            throw fieldError("roomCode", "a room with this code already exists on the floor");
        }
        boolean policyChanged = r.getGenderPolicy() != req.genderPolicy();
        boolean activeChanged = r.isActive() != req.active();
        boolean inventoryChanged = policyChanged || activeChanged || r.getPhysicalCapacity() != req.physicalCapacity()
                || r.getBedStock() != req.bedStock() || r.getMatStock() != req.matStock();
        if (inventoryChanged && (req.reason() == null || req.reason().isBlank())) {
            throw fieldError("reason", "a reason is required when capacity, stock, policy or status changes");
        }
        if (req.active() && activeChanged && (!f.isActive() || !b.isActive())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "The floor or building is inactive.");
        }
        if ((policyChanged || (activeChanged && !req.active()))
                && allocationRepository.existsByRoomIdAndStatus(roomId, RoomAllocation.Status.ACTIVE)) {
            throw new BusinessException(ErrorCode.ROOM_HAS_ALLOCATIONS,
                    "Release this room's active allocations before changing its gender policy or deactivating it.");
        }
        int newStock = req.bedStock() + req.matStock();
        int maxAllocated = allocationRepository.maxActivePerNight(roomId);
        if (newStock < maxAllocated) {
            throw new BusinessException(ErrorCode.ROOM_HAS_ALLOCATIONS,
                    "Stock cannot be below the " + maxAllocated + " places already allocated in this room on one night.");
        }

        Map<String, Object> before = r.auditSnapshot();
        Map<PoolKey, Integer> delta = PoolKey.delta(
                PoolKey.roomContribution(r.getGenderPolicy(), r.getBedStock(), r.getMatStock(), r.isActive()),
                PoolKey.roomContribution(req.genderPolicy(), req.bedStock(), req.matStock(), req.active()));
        List<PoolChange> changes = poolService.applyDelta(delta);
        r.update(code, req.genderPolicy(), req.physicalCapacity(), req.bedStock(), req.matStock(), req.active(),
                blankToNull(req.notes()));
        roomRepository.saveAndFlush(r);
        Map<String, Object> after = r.auditSnapshot();
        after.put("poolChanges", changes);
        auditService.recordAdmin(AuditAction.ROOM_UPDATED, "room", roomId, blankToNull(req.reason()), before, after);
        return toView(r);
    }

    // =================================================================== helpers

    /** Approved model: dorms (MALE/FEMALE) are mats only, family rooms beds only; beds + mats ≤ capacity. */
    static void validateRoom(AccommodationPool policy, int capacity, int beds, int mats) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (policy != AccommodationPool.FAMILY && beds > 0) {
            errors.put("bedStock", "men's and women's dormitories have mats only; set beds to 0");
        }
        if (policy == AccommodationPool.FAMILY && mats > 0) {
            errors.put("matStock", "family rooms have beds only; set mats to 0");
        }
        if (beds + mats > capacity) {
            errors.put("physicalCapacity", "must be at least beds + mats (" + (beds + mats) + ")");
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, errors);
        }
    }

    private Building requireBuilding(Long id) {
        return buildingRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private Floor requireFloor(Long id) {
        return floorRepository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private static void checkVersion(int current, Integer client) {
        if (client == null || current != client) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    private static BusinessException fieldError(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of(field, message));
    }

    private static Map<String, Object> withParent(Map<String, Object> snapshot, String key, Long id) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(key, id);
        m.putAll(snapshot);
        return m;
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static BuildingView toView(Building b, List<FloorView> floors) {
        return new BuildingView(b.getId(), b.getName(), b.getNotes(), b.getSortOrder(), b.isActive(), b.getVersion(), floors);
    }

    private static FloorView toView(Floor f, List<RoomView> rooms) {
        return new FloorView(f.getId(), f.getBuilding().getId(), f.getName(), f.getSortOrder(), f.isActive(), f.getVersion(), rooms);
    }

    static RoomView toView(Room r) {
        AccommodationType type = r.getGenderPolicy() == AccommodationPool.FAMILY ? AccommodationType.BED : AccommodationType.MAT;
        return new RoomView(r.getId(), r.getFloor().getId(), r.getRoomCode(), r.getGenderPolicy(), type,
                r.getPhysicalCapacity(), r.getBedStock(), r.getMatStock(), r.isActive(), r.getNotes(), r.getVersion());
    }

}
