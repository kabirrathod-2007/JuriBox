package juribox.service;

import juribox.exception.CourtSchedulingException.SchedulingConflictException;
import juribox.model.*;
import juribox.model.Case.*;

import java.util.*;

/*
  Module: Greedy First-Fit Scheduling Algorithm & Multi-Tier Priority Queuing
  Member: Tanish
  Date: 14 November 2026 - 15 November 2026
  Topic: Greedy Algorithm, Multi-Tier Comparator, Resource Allocation
 */
public class Scheduler {
    private final ConflictChecker conflictChecker;
    private int scheduleIdCounter = 1000;

    public Scheduler(ConflictChecker conflictChecker) {
        this.conflictChecker = Objects.requireNonNull(conflictChecker, "ConflictChecker cannot be null.");
    }

    /**
     * Automatically assigns pending cases to available judges and courtrooms.
     * Returns the list of newly created Schedule assignments.
     */
    public List<Schedule> schedulePendingCases(List<Case> cases,
                                              Map<String, Judge> judgeMap,
                                              Map<String, Courtroom> courtroomMap,
                                              List<Schedule> existingSchedules,
                                              List<String> courtDates,
                                              int maxDailySlots) {
        List<Schedule> newlyScheduled = new ArrayList<>();

        // 1. Collect pending cases
        List<Case> pendingCases = new ArrayList<>();
        for (Case c : cases) {
            if (c.getStatus() == CaseStatus.PENDING) {
                pendingCases.add(c);
            }
        }
        if (pendingCases.isEmpty()) return newlyScheduled;

        // 2. Sort by Dynamic Urgency Score (Polymorphism + Human Liberty), Priority Tier, SJF Duration, and ID
        Comparator<Case> priorityComparator = Comparator
                .comparingDouble(Case::calculateUrgencyScore).reversed()
                .thenComparing((Case c) -> c.getPriority().getWeight(), Comparator.reverseOrder())
                .thenComparingInt(Case::getDurationSlots)
                .thenComparing(Case::getCaseId);
        pendingCases.sort(priorityComparator);

        // 3. Search and allocate slots
        for (Case caseObj : pendingCases) {
            List<Judge> eligibleJudges = new ArrayList<>();
            for (Judge j : judgeMap.values()) {
                if (j.getSpecialization() == caseObj.getRequiredSpecialization()) {
                    eligibleJudges.add(j);
                }
            }
            // Balance workload fairly across judges with the same specialization
            eligibleJudges.sort(Comparator.comparingInt(Judge::getTotalBookedSlotsCount));

            List<Courtroom> eligibleRooms = new ArrayList<>();
            String caseZone = caseObj.getJurisdictionZone();
            for (Courtroom cr : courtroomMap.values()) {
                boolean secOk = !caseObj.requiresHighSecurity() || cr.isHighSecurity();
                boolean benchOk = !caseObj.requiresHigherBench() || cr.isHigherBench();
                boolean zoneOk = (caseZone == null || caseZone.equalsIgnoreCase("ANY")
                        || cr.getJurisdictionZone().equalsIgnoreCase("ANY")
                        || cr.getJurisdictionZone().equalsIgnoreCase(caseZone));
                if (secOk && benchOk && zoneOk) {
                    eligibleRooms.add(cr);
                }
            }
            // Prefer exact territorial/bench match first, then balance workload (fewest booked slots)
            eligibleRooms.sort(Comparator
                    .comparing((Courtroom cr) -> (caseZone != null && cr.getJurisdictionZone().equalsIgnoreCase(caseZone)) ? 0 : 1)
                    .thenComparingInt(Courtroom::getTotalBookedSlotsCount));

            // Optimize date order: try case's preferred hearing date first, then remaining courtDates
            List<String> datesToTry = new ArrayList<>();
            if (caseObj.getPreferredDate() != null && !caseObj.getPreferredDate().isEmpty()) {
                datesToTry.add(caseObj.getPreferredDate());
            }
            for (String d : courtDates) {
                if (!datesToTry.contains(d)) {
                    datesToTry.add(d);
                }
            }

            dateLoop:
            for (String date : datesToTry) {
                for (Judge judge : eligibleJudges) {
                    for (Courtroom room : eligibleRooms) {
                        int duration = caseObj.getDurationSlots();

                        for (int startSlot = 1; startSlot <= (maxDailySlots - duration + 1); startSlot++) {
                            try {
                                conflictChecker.validateAssignment(
                                        caseObj, judge, room, date, startSlot, duration,
                                        existingSchedules, null, maxDailySlots
                                );

                                String scheduleId = "SCH-" + (++scheduleIdCounter);
                                Schedule schedule = new Schedule(scheduleId, caseObj.getCaseId(),
                                        judge.getJudgeId(), room.getCourtroomId(), date, startSlot, duration);

                                judge.bookSlots(date, startSlot, duration, scheduleId);
                                room.bookSlots(date, startSlot, duration, scheduleId);
                                caseObj.setStatus(CaseStatus.SCHEDULED);
                                caseObj.setAssignedScheduleId(scheduleId);

                                existingSchedules.add(schedule);
                                newlyScheduled.add(schedule);
                                break dateLoop;
                            } catch (SchedulingConflictException ignored) {
                                // Try next slot
                            }
                        }
                    }
                }
            }
        }

        return newlyScheduled;
    }

    public void setScheduleIdCounter(int counter) {
        this.scheduleIdCounter = counter;
    }
}
