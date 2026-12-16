package juribox.service;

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
        return schedulePendingCases(cases, judgeMap, courtroomMap, existingSchedules, courtDates,
                maxDailySlots, new SchedulingStrategy.UrgencyFirstStrategy());
    }

    public List<Schedule> schedulePendingCases(List<Case> cases,
                                              Map<String, Judge> judgeMap,
                                              Map<String, Courtroom> courtroomMap,
                                              List<Schedule> existingSchedules,
                                              List<String> courtDates,
                                              int maxDailySlots,
                                              SchedulingStrategy strategy) {
        SchedulingStrategy activeStrategy = (strategy != null)
                ? strategy
                : new SchedulingStrategy.UrgencyFirstStrategy();
        List<Schedule> newlyScheduled = new ArrayList<>();

        // 1. Enqueue pending cases into a PriorityQueue ordered by the active SchedulingStrategy
        PriorityQueue<Case> pendingQueue = new PriorityQueue<>(activeStrategy.getCaseComparator());
        for (Case c : cases) {
            if (c.getStatus() == CaseStatus.PENDING) {
                pendingQueue.offer(c);
            }
        }
        if (pendingQueue.isEmpty()) return newlyScheduled;

        // 2. Poll cases in priority order and allocate earliest conflict-free slots
        while (!pendingQueue.isEmpty()) {
            Case caseObj = pendingQueue.poll();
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
            // Prefer exact zone match -> preserve high-security rooms for high-risk cases -> balance workload
            Comparator<Courtroom> roomComparator = Comparator
                    .comparing((Courtroom cr) -> (caseZone != null && !caseZone.equalsIgnoreCase("ANY")
                            && cr.getJurisdictionZone().equalsIgnoreCase(caseZone)) ? 0 : 1);
            if (!caseObj.requiresHighSecurity()) {
                roomComparator = roomComparator.thenComparing(Courtroom::isHighSecurity);
            }
            roomComparator = roomComparator.thenComparingInt(Courtroom::getTotalBookedSlotsCount);
            eligibleRooms.sort(roomComparator);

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

            int duration = caseObj.getDurationSlots();
            dateLoop:
            for (String date : datesToTry) {
                for (Judge judge : eligibleJudges) {
                    for (Courtroom room : eligibleRooms) {
                        for (int startSlot = 1; startSlot <= (maxDailySlots - duration + 1); startSlot++) {
                            if (conflictChecker.isAssignmentValid(
                                    caseObj, judge, room, date, startSlot, duration,
                                    existingSchedules, null, maxDailySlots)) {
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
