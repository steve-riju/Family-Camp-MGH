package com.family.camp.inventory;

/**
 * Inventory pool / room gender policy. MALE and FEMALE dormitories are mats only; FAMILY rooms
 * are beds only (A4). A room may only receive allocations from the pool equal to its policy (A5).
 */
public enum AccommodationPool { MALE, FEMALE, FAMILY }
