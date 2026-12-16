package juribox.model;

import java.util.*;

/*
  Module: Shared Schedulable Resource Abstraction (Refactoring / Duplication Removal)
  Member: Yash
  Date: 14 November 2026
  Topic: Inheritance, TreeSet Collections, Slot Availability & Defensive Encapsulation
 */
public abstract class SchedulableResource {
    // Map: Date (YYYY-MM-DD) -> Set of available time slots (sorted via TreeSet)
    protected final Map<String, Set<Integer>> availableSlots;
    // Map: Date -> Set of booked time slots
    protected final Map<String, Set<Integer>> bookedSlots;
    // List of schedule IDs currently assigned to this resource
    protected final List<String> assignedScheduleIds;

    protected SchedulableResource() {
        this.availableSlots = new HashMap<>();
        this.bookedSlots = new HashMap<>();
        this.assignedScheduleIds = new ArrayList<>();
    }

    public List<String> getAssignedScheduleIds() {
        return Collections.unmodifiableList(assignedScheduleIds);
    }

    public void setAvailability(String date, Set<Integer> slots) {
        if (date == null || date.trim().isEmpty()) {
            throw new IllegalArgumentException("Date cannot be null or empty.");
        }
        Objects.requireNonNull(slots, "Slots cannot be null.");
        String normalizedDate = date.trim();
        availableSlots.put(normalizedDate, new TreeSet<>(slots));
        bookedSlots.putIfAbsent(normalizedDate, new TreeSet<>());
    }

    public void setDefaultAvailability(String date, int maxSlots) {
        Set<Integer> slots = new TreeSet<>();
        for (int i = 1; i <= maxSlots; i++) {
            slots.add(i);
        }
        setAvailability(date, slots);
    }

    public Set<Integer> getAvailableSlotsForDate(String date) {
        if (date == null) return Collections.emptySet();
        Set<Integer> slots = availableSlots.get(date.trim());
        return slots != null ? Collections.unmodifiableSet(slots) : Collections.emptySet();
    }

    public Set<Integer> getBookedSlotsForDate(String date) {
        if (date == null) return Collections.emptySet();
        Set<Integer> slots = bookedSlots.get(date.trim());
        return slots != null ? Collections.unmodifiableSet(slots) : Collections.emptySet();
    }

    public boolean isAvailable(String date, int startSlot, int duration) {
        if (date == null || startSlot < 1 || duration <= 0) {
            return false;
        }
        String normalizedDate = date.trim();
        Set<Integer> workingSlots = availableSlots.get(normalizedDate);
        if (workingSlots == null) {
            return false;
        }
        Set<Integer> booked = bookedSlots.getOrDefault(normalizedDate, Collections.emptySet());

        for (int s = startSlot; s < startSlot + duration; s++) {
            if (!workingSlots.contains(s) || booked.contains(s)) {
                return false;
            }
        }
        return true;
    }

    public void bookSlots(String date, int startSlot, int duration, String scheduleId) {
        if (date == null || date.trim().isEmpty() || startSlot < 1 || duration <= 0) {
            throw new IllegalArgumentException("Invalid booking slot parameters.");
        }
        String normalizedDate = date.trim();
        bookedSlots.putIfAbsent(normalizedDate, new TreeSet<>());
        Set<Integer> booked = bookedSlots.get(normalizedDate);
        for (int s = startSlot; s < startSlot + duration; s++) {
            booked.add(s);
        }
        if (scheduleId != null && !scheduleId.trim().isEmpty() && !assignedScheduleIds.contains(scheduleId)) {
            assignedScheduleIds.add(scheduleId);
        }
    }

    public void releaseSlots(String date, int startSlot, int duration, String scheduleId) {
        if (date == null || startSlot < 1 || duration <= 0) {
            return;
        }
        Set<Integer> booked = bookedSlots.get(date.trim());
        if (booked != null) {
            for (int s = startSlot; s < startSlot + duration; s++) {
                booked.remove(s);
            }
        }
        if (scheduleId != null) {
            assignedScheduleIds.remove(scheduleId);
        }
    }

    public int getTotalBookedSlotsCount() {
        return bookedSlots.values().stream().mapToInt(Set::size).sum();
    }

    public int getTotalAvailableSlotsCount() {
        return availableSlots.values().stream().mapToInt(Set::size).sum();
    }

    public Map<String, Set<Integer>> getAllAvailableSlots() {
        return Collections.unmodifiableMap(availableSlots);
    }

    public Map<String, Set<Integer>> getAllBookedSlots() {
        return Collections.unmodifiableMap(bookedSlots);
    }
}
