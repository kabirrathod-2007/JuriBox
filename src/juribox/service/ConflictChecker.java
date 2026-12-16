package juribox.service;

import juribox.exception.CourtSchedulingException.SchedulingConflictException;
import juribox.model.*;

import java.util.*;

/**
 * Service responsible for comprehensive conflict detection across court schedules.
 * Returns simple, readable conflict messages.
 */
public class ConflictChecker {

    /**
     * Scans all schedules against registered cases, judges, and courtrooms.
     * Returns a list of clear conflict description strings.
     */
    public List<String> checkAllConflicts(Map<String, Case> caseMap,
                                         Map<String, Judge> judgeMap,
                                         Map<String, Courtroom> courtroomMap,
                                         List<Schedule> schedules,
                                         int maxDailySlots) {
        List<String> conflicts = new ArrayList<>();

        // 1. Check double bookings (same date and overlapping slots)
        for (int i = 0; i < schedules.size(); i++) {
            Schedule s1 = schedules.get(i);

            for (int j = i + 1; j < schedules.size(); j++) {
                Schedule s2 = schedules.get(j);
                if (s1.getDate().equalsIgnoreCase(s2.getDate()) && s1.overlapsWith(s2)) {
                    if (s1.getJudgeId().equalsIgnoreCase(s2.getJudgeId())) {
                        conflicts.add(String.format("Judge Double-Booking: Judge %s on %s between Case %s (%s) and Case %s (%s)",
                                s1.getJudgeId(), s1.getDate(), s1.getCaseId(), s1.getSlotRangeDescription(),
                                s2.getCaseId(), s2.getSlotRangeDescription()));
                    }
                    if (s1.getCourtroomId().equalsIgnoreCase(s2.getCourtroomId())) {
                        conflicts.add(String.format("Courtroom Double-Booking: Room %s on %s between Case %s (%s) and Case %s (%s)",
                                s1.getCourtroomId(), s1.getDate(), s1.getCaseId(), s1.getSlotRangeDescription(),
                                s2.getCaseId(), s2.getSlotRangeDescription()));
                    }
                }
            }

            // 2. Check individual schedule constraints
            Case c = caseMap.get(s1.getCaseId());
            Judge judge = judgeMap.get(s1.getJudgeId());
            Courtroom room = courtroomMap.get(s1.getCourtroomId());

            if (s1.getEndSlot() > maxDailySlots) {
                conflicts.add(String.format("Duration Conflict: Case %s runs until Slot %d (Max daily slots: %d)",
                        s1.getCaseId(), s1.getEndSlot(), maxDailySlots));
            }

            if (judge != null) {
                Set<Integer> available = judge.getAvailableSlotsForDate(s1.getDate());
                for (int slot = s1.getStartSlot(); slot <= s1.getEndSlot(); slot++) {
                    if (!available.contains(slot)) {
                        conflicts.add(String.format("Judge Unavailable: Judge %s is not working Slot %d on %s (Case %s)",
                                judge.getName(), slot, s1.getDate(), s1.getCaseId()));
                    }
                }
                if (c != null && judge.getSpecialization() != c.getRequiredSpecialization()) {
                    conflicts.add(String.format("Specialization Mismatch: Judge %s (%s) cannot hear Case %s (Requires %s)",
                            judge.getName(), judge.getSpecialization(), c.getCaseId(), c.getRequiredSpecialization()));
                }
            }

            if (room != null) {
                Set<Integer> available = room.getAvailableSlotsForDate(s1.getDate());
                for (int slot = s1.getStartSlot(); slot <= s1.getEndSlot(); slot++) {
                    if (!available.contains(slot)) {
                        conflicts.add(String.format("Courtroom Unavailable: Room %s is not open Slot %d on %s (Case %s)",
                                room.getRoomName(), slot, s1.getDate(), s1.getCaseId()));
                    }
                }
                if (c != null && c.requiresHighSecurity() && !room.isHighSecurity()) {
                    conflicts.add(String.format("Security Violation: Case %s requires High Security, but %s is standard",
                            c.getCaseId(), room.getRoomName()));
                }
            }
        }

        return conflicts;
    }

    /**
     * Checks if an assignment is valid without throwing an exception.
     */
    public boolean isAssignmentValid(Case c, Judge judge, Courtroom courtroom,
                                     String date, int startSlot, int duration,
                                     List<Schedule> existingSchedules, String ignoreScheduleId,
                                     int maxDailySlots) {
        return findConflictReason(c, judge, courtroom, date, startSlot, duration,
                existingSchedules, ignoreScheduleId, maxDailySlots) == null;
    }

    /**
     * Validates an assignment before confirming. Throws SchedulingConflictException if invalid.
     */
    public void validateAssignment(Case c, Judge judge, Courtroom courtroom,
                                   String date, int startSlot, int duration,
                                   List<Schedule> existingSchedules, String ignoreScheduleId,
                                   int maxDailySlots) throws SchedulingConflictException {
        String conflictReason = findConflictReason(c, judge, courtroom, date, startSlot, duration,
                existingSchedules, ignoreScheduleId, maxDailySlots);
        if (conflictReason != null) {
            throw new SchedulingConflictException(conflictReason);
        }
    }

    private String findConflictReason(Case c, Judge judge, Courtroom courtroom,
                                      String date, int startSlot, int duration,
                                      List<Schedule> existingSchedules, String ignoreScheduleId,
                                      int maxDailySlots) {
        if (c == null || judge == null || courtroom == null || date == null) {
            return "Case, judge, courtroom, and date must not be null.";
        }
        int endSlot = startSlot + duration - 1;

        try {
            if (java.time.LocalDate.parse(date.trim()).getDayOfWeek() == java.time.DayOfWeek.SUNDAY) {
                return "Court Holiday: Cannot schedule hearing on " + date + " (Sunday).";
            }
        } catch (java.time.format.DateTimeParseException e) {
            return "Invalid hearing date format '" + date + "'. Expected YYYY-MM-DD.";
        }

        if (startSlot < 1 || duration < 1 || endSlot > maxDailySlots) {
            return String.format(
                    "Requested slot range (%d - %d) is outside court hours (1 to %d).", startSlot, endSlot, maxDailySlots);
        }

        if (judge.getSpecialization() != c.getRequiredSpecialization()) {
            return String.format(
                    "Judge %s (%s) does not match required specialization %s for Case %s.",
                    judge.getName(), judge.getSpecialization().getDisplayName(),
                    c.getRequiredSpecialization().getDisplayName(), c.getCaseId());
        }

        if (c.requiresHighSecurity() && !courtroom.isHighSecurity()) {
            return String.format(
                    "Case %s requires a high-security courtroom, but %s (%s) is standard security.",
                    c.getCaseId(), courtroom.getCourtroomId(), courtroom.getRoomName());
        }

        if (c.requiresHigherBench() && !courtroom.isHigherBench()) {
            return String.format(
                    "Monetary/Subject-Matter Jurisdiction: Case %s requires a Designated Higher Bench, but %s (%s) is a local court.",
                    c.getCaseId(), courtroom.getCourtroomId(), courtroom.getRoomName());
        }

        String caseZone = c.getJurisdictionZone();
        String roomZone = courtroom.getJurisdictionZone();
        if (caseZone != null && !caseZone.equalsIgnoreCase("ANY")
                && roomZone != null && !roomZone.equalsIgnoreCase("ANY")
                && !caseZone.equalsIgnoreCase(roomZone)) {
            return String.format(
                    "Territorial Jurisdiction Mismatch: Case %s belongs to '%s' zone, but %s serves '%s'.",
                    c.getCaseId(), caseZone, courtroom.getRoomName(), roomZone);
        }

        Set<Integer> judgeWorking = judge.getAvailableSlotsForDate(date);
        for (int s = startSlot; s <= endSlot; s++) {
            if (!judgeWorking.contains(s)) {
                return String.format("Judge %s is not available on %s for Slot %d.", judge.getName(), date, s);
            }
        }

        Set<Integer> roomWorking = courtroom.getAvailableSlotsForDate(date);
        for (int s = startSlot; s <= endSlot; s++) {
            if (!roomWorking.contains(s)) {
                return String.format("Courtroom %s is not open on %s for Slot %d.", courtroom.getRoomName(), date, s);
            }
        }

        for (Schedule existing : existingSchedules) {
            if (ignoreScheduleId != null && existing.getScheduleId().equalsIgnoreCase(ignoreScheduleId)) {
                continue;
            }
            if (existing.getDate().equalsIgnoreCase(date)) {
                boolean slotOverlap = !(endSlot < existing.getStartSlot() || existing.getEndSlot() < startSlot);
                if (slotOverlap) {
                    if (existing.getJudgeId().equalsIgnoreCase(judge.getJudgeId())) {
                        return String.format(
                                "Judge conflict: Judge %s is already scheduled for Case %s during %s on %s.",
                                judge.getName(), existing.getCaseId(), existing.getSlotRangeDescription(), date);
                    }
                    if (existing.getCourtroomId().equalsIgnoreCase(courtroom.getCourtroomId())) {
                        return String.format(
                                "Courtroom conflict: Room %s is already booked for Case %s during %s on %s.",
                                courtroom.getCourtroomId(), existing.getCaseId(), existing.getSlotRangeDescription(), date);
                    }
                }
            }
        }
        return null;
    }
}
