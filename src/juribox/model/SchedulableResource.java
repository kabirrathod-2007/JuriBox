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
        availableSlots.put(date, new TreeSet<>(slots));
        bookedSlots.putIfAbsent(date, new TreeSet<>());
    }

    public void setDefaultAvailability(String date, int maxSlots) {
        Set<Integer> slots = new TreeSet<>();
        for (int i = 1; i <= maxSlots; i++) {
            slots.add(i);
        }
        setAvailability(date, slots);
    }

    public Set<Integer> getAvailableSlotsForDate(String date) {
        return availableSlots.getOrDefault(date, Collections.emptySet());
    }

    public Set<Integer> getBookedSlotsForDate(String date) {
        return bookedSlots.getOrDefault(date, Collections.emptySet());
    }

    public boolean isAvailable(String date, int startSlot, int duration) {
        Set<Integer> workingSlots = availableSlots.get(date);
        if (workingSlots == null) {
            return false;
        }
        Set<Integer> booked = bookedSlots.getOrDefault(date, Collections.emptySet());

        for (int s = startSlot; s < startSlot + duration; s++) {
            if (!workingSlots.contains(s) || booked.contains(s)) {
                return false;
            }
        }
        return true;
    }

    public void bookSlots(String date, int startSlot, int duration, String scheduleId) {
        bookedSlots.putIfAbsent(date, new TreeSet<>());
        Set<Integer> booked = bookedSlots.get(date);
        for (int s = startSlot; s < startSlot + duration; s++) {
            booked.add(s);
        }
        if (!assignedScheduleIds.contains(scheduleId)) {
            assignedScheduleIds.add(scheduleId);
        }
    }

    public void releaseSlots(String date, int startSlot, int duration, String scheduleId) {
        Set<Integer> booked = bookedSlots.get(date);
        if (booked != null) {
            for (int s = startSlot; s < startSlot + duration; s++) {
                booked.remove(s);
            }
        }
        assignedScheduleIds.remove(scheduleId);
    }

    public int getTotalBookedSlotsCount() {
        return bookedSlots.values().stream().mapToInt(Set::size).sum();
    }

    public int getTotalAvailableSlotsCount() {
        return availableSlots.values().stream().mapToInt(Set::size).sum();
    }

    public Map<String, Set<Integer>> getAllAvailableSlots() {
        return availableSlots;
    }

    public Map<String, Set<Integer>> getAllBookedSlots() {
        return bookedSlots;
    }
}
