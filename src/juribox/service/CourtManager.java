package juribox.service;

import juribox.exception.CourtSchedulingException.*;
import juribox.model.*;
import juribox.model.Case.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

/*
  Module: Central CourtManager Orchestration Service & File Stream Persistence
  Member: Tanish
  Date: 16 November 2026 - 18 November 2026
  Topic: Facade Pattern, Resource Coordination, Byte and Character Streams (FileOutputStream/FileInputStream)
 */
public class CourtManager {
    public static final int MAX_DAILY_SLOTS = 6;

    private final List<Case> cases;
    private final Map<String, Case> caseMap;
    private final Map<String, Judge> judgeMap;
    private final Map<String, Courtroom> courtroomMap;
    private final List<Schedule> schedules;
    private final List<String> courtDates;
    private final Deque<String> recentActivityLog;
    private final Map<String, String> lastActionByEntity;
    private boolean autoSyncDb = true;

    private final Scheduler scheduler;
    private final ConflictChecker conflictChecker;
    private final String dataDirectory;
    private final String exportFilePath;
    private final DatabaseManager databaseManager;
    private final CourtSimulation courtSimulation;

    public CourtManager(String dataDirectory) {
        this.cases = new ArrayList<>();
        this.caseMap = new HashMap<>();
        this.judgeMap = new LinkedHashMap<>();
        this.courtroomMap = new LinkedHashMap<>();
        this.schedules = new ArrayList<>();
        this.courtDates = new ArrayList<>();
        this.recentActivityLog = new ArrayDeque<>();
        this.lastActionByEntity = new LinkedHashMap<>();

        this.conflictChecker = new ConflictChecker();
        this.scheduler = new Scheduler(conflictChecker);
        File dir = new File(dataDirectory);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        this.dataDirectory = dataDirectory;
        this.exportFilePath = dataDirectory + "/schedule_export.txt";
        this.databaseManager = new DatabaseManager(dataDirectory);
        this.courtSimulation = new CourtSimulation();

        initializeDefaultCourtDates(3);
    }

    private void initializeDefaultCourtDates(int count) {
        LocalDate cursor = LocalDate.now().plusDays(3);
        while (courtDates.size() < count) {
            if (cursor.getDayOfWeek() != DayOfWeek.SUNDAY) {
                courtDates.add(cursor.toString());
            }
            cursor = cursor.plusDays(1);
        }
    }

    public boolean addCourtDate(String dateStr) {
        if (dateStr == null || dateStr.trim().isEmpty()) {
            throw new IllegalArgumentException("Court date cannot be empty (expected YYYY-MM-DD).");
        }
        LocalDate parsed;
        try {
            parsed = LocalDate.parse(dateStr.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid date format '" + dateStr + "'. Expected YYYY-MM-DD.");
        }
        if (parsed.getDayOfWeek() == DayOfWeek.SUNDAY) {
            throw new IllegalArgumentException("Court is closed on Sundays (" + parsed + ").");
        }
        String normalized = parsed.toString();
        if (courtDates.contains(normalized)) {
            return false;
        }
        courtDates.add(normalized);
        Collections.sort(courtDates);
        for (Judge j : judgeMap.values()) {
            ensureJudgeAvailability(j, normalized);
        }
        for (Courtroom cr : courtroomMap.values()) {
            ensureCourtroomAvailability(cr, normalized);
        }
        return true;
    }

    private void ensureJudgeAvailability(Judge j, String date) {
        if (j.getAvailableSlotsForDate(date).isEmpty()) {
            j.setDefaultAvailability(date, MAX_DAILY_SLOTS);
        }
    }

    private void ensureCourtroomAvailability(Courtroom cr, String date) {
        if (cr.getAvailableSlotsForDate(date).isEmpty()) {
            cr.setDefaultAvailability(date, MAX_DAILY_SLOTS);
        }
    }

    private void clearInMemoryState() {
        cases.clear();
        caseMap.clear();
        judgeMap.clear();
        courtroomMap.clear();
        schedules.clear();
    }

    public String getDefaultCourtDate() {
        if (!courtDates.isEmpty()) {
            return courtDates.get(0);
        }
        LocalDate fallback = LocalDate.now().plusDays(3);
        while (fallback.getDayOfWeek() == DayOfWeek.SUNDAY) {
            fallback = fallback.plusDays(1);
        }
        return fallback.toString();
    }

    // --- Case Management ---

    public void addCase(Case caseObj) throws DuplicateEntityException {
        Objects.requireNonNull(caseObj, "Case cannot be null.");
        if (caseMap.containsKey(caseObj.getCaseId())) {
            throw new DuplicateEntityException("Case with ID '" + caseObj.getCaseId() + "' already exists.");
        }
        cases.add(caseObj);
        caseMap.put(caseObj.getCaseId(), caseObj);
        trySyncCase(caseObj);
        recordActivity(caseObj.getCaseId(), "Registered " + caseObj.getCaseType().getDisplayName()
                + " case (" + caseObj.getPriority().getDisplayName() + ")");
    }

    public void updateCaseDetails(String caseId, String newTitle, Priority newPriority) throws EntityNotFoundException {
        Case c = searchCase(caseId);
        if (newTitle != null && !newTitle.trim().isEmpty()) {
            c.setTitle(newTitle.trim());
        }
        if (newPriority != null) {
            c.setPriority(newPriority);
        }
        trySyncCase(c);
        recordActivity(c.getCaseId(), "Updated details -> Priority: " + c.getPriority().getDisplayName());
    }

    public void completeCase(String caseId) throws EntityNotFoundException {
        Case c = searchCase(caseId);
        if (c.getStatus() == CaseStatus.CANCELLED) {
            throw new IllegalStateException("Cancelled case " + c.getCaseId() + " cannot be marked completed.");
        }
        c.setStatus(CaseStatus.COMPLETED);
        trySyncCase(c);
        recordActivity(c.getCaseId(), "Marked hearing COMPLETED");
    }

    public void cancelCase(String caseId) throws EntityNotFoundException {
        Case c = searchCase(caseId);
        if (c.getStatus() == CaseStatus.COMPLETED) {
            throw new IllegalStateException("Completed case " + c.getCaseId() + " cannot be cancelled.");
        }
        int released = releaseAndRemoveSchedulesForCase(c.getCaseId());
        c.setAssignedScheduleId(null);
        c.setStatus(CaseStatus.CANCELLED);
        trySyncCase(c);
        recordActivity(c.getCaseId(), "Cancelled case (released " + released + " schedule(s))");
    }

    public void deleteCase(String caseId) throws EntityNotFoundException {
        Case c = searchCase(caseId);
        releaseAndRemoveSchedulesForCase(c.getCaseId());

        Iterator<Case> caseIt = cases.iterator();
        while (caseIt.hasNext()) {
            if (caseIt.next().getCaseId().equalsIgnoreCase(c.getCaseId())) {
                caseIt.remove();
                break;
            }
        }
        caseMap.remove(c.getCaseId());
        if (autoSyncDb) {
            try {
                databaseManager.deleteCase(c.getCaseId());
            } catch (SQLException ignored) {
            }
        }
        recordActivity(c.getCaseId(), "Deleted case permanently");
    }

    private int releaseAndRemoveSchedulesForCase(String normalizedCaseId) {
        int removed = 0;
        Iterator<Schedule> it = schedules.iterator();
        while (it.hasNext()) {
            Schedule s = it.next();
            if (s.getCaseId().equalsIgnoreCase(normalizedCaseId)) {
                Judge j = judgeMap.get(s.getJudgeId());
                if (j != null) {
                    j.releaseSlots(s.getDate(), s.getStartSlot(), s.getDurationSlots(), s.getScheduleId());
                }
                Courtroom cr = courtroomMap.get(s.getCourtroomId());
                if (cr != null) {
                    cr.releaseSlots(s.getDate(), s.getStartSlot(), s.getDurationSlots(), s.getScheduleId());
                }
                it.remove();
                removed++;
            }
        }
        if (removed > 0 && autoSyncDb) {
            try {
                databaseManager.deleteSchedulesByCaseId(normalizedCaseId);
            } catch (SQLException ignored) {
            }
        }
        return removed;
    }

    public List<Case> getAllCases() {
        return Collections.unmodifiableList(cases);
    }

    public List<Case> getPendingCases() {
        List<Case> pending = new ArrayList<>();
        for (Case c : cases) {
            if (c.getStatus() == CaseStatus.PENDING) {
                pending.add(c);
            }
        }
        return pending;
    }

    public Case searchCase(String caseId) throws EntityNotFoundException {
        if (caseId == null || caseId.trim().isEmpty()) {
            throw new EntityNotFoundException("Case ID cannot be empty.");
        }
        Case c = caseMap.get(caseId.trim().toUpperCase());
        if (c == null) {
            throw new EntityNotFoundException("Case with ID '" + caseId + "' not found.");
        }
        return c;
    }

    // --- Judge & Courtroom Management ---

    public void addJudge(Judge judge) throws DuplicateEntityException {
        Objects.requireNonNull(judge, "Judge cannot be null.");
        if (judgeMap.containsKey(judge.getJudgeId())) {
            throw new DuplicateEntityException("Judge with ID '" + judge.getJudgeId() + "' already exists.");
        }
        judgeMap.put(judge.getJudgeId(), judge);
        for (String date : courtDates) {
            ensureJudgeAvailability(judge, date);
        }
        trySyncJudge(judge);
        recordActivity(judge.getJudgeId(), "Registered Judge " + judge.getName());
    }

    public List<Judge> getAllJudges() {
        return new ArrayList<>(judgeMap.values());
    }

    public Judge searchJudge(String judgeId) throws EntityNotFoundException {
        if (judgeId == null || judgeId.trim().isEmpty()) {
            throw new EntityNotFoundException("Judge ID cannot be empty.");
        }
        Judge j = judgeMap.get(judgeId.trim().toUpperCase());
        if (j == null) {
            throw new EntityNotFoundException("Judge with ID '" + judgeId + "' not found.");
        }
        return j;
    }

    public void addCourtroom(Courtroom courtroom) throws DuplicateEntityException {
        Objects.requireNonNull(courtroom, "Courtroom cannot be null.");
        if (courtroomMap.containsKey(courtroom.getCourtroomId())) {
            throw new DuplicateEntityException(
                    "Courtroom with ID '" + courtroom.getCourtroomId() + "' already exists.");
        }
        courtroomMap.put(courtroom.getCourtroomId(), courtroom);
        for (String date : courtDates) {
            ensureCourtroomAvailability(courtroom, date);
        }
        trySyncCourtroom(courtroom);
        recordActivity(courtroom.getCourtroomId(), "Registered Courtroom " + courtroom.getRoomName());
    }

    public List<Courtroom> getAllCourtrooms() {
        return new ArrayList<>(courtroomMap.values());
    }

    public Courtroom searchCourtroom(String courtroomId) throws EntityNotFoundException {
        if (courtroomId == null || courtroomId.trim().isEmpty()) {
            throw new EntityNotFoundException("Courtroom ID cannot be empty.");
        }
        Courtroom cr = courtroomMap.get(courtroomId.trim().toUpperCase());
        if (cr == null) {
            throw new EntityNotFoundException("Courtroom with ID '" + courtroomId + "' not found.");
        }
        return cr;
    }

    public Schedule getScheduleForCase(String caseId) {
        if (caseId == null || caseId.trim().isEmpty()) {
            return null;
        }
        String normalized = caseId.trim().toUpperCase();
        for (Schedule s : schedules) {
            if (s.getCaseId().equalsIgnoreCase(normalized)) {
                return s;
            }
        }
        return null;
    }

    // --- Scheduling Operations ---

    public List<Schedule> schedulePendingCases() {
        return schedulePendingCases(new SchedulingStrategy.UrgencyFirstStrategy());
    }

    public List<Schedule> schedulePendingCases(SchedulingStrategy strategy) {
        if (!hasSchedulablePendingCase()) {
            return Collections.emptyList();
        }

        // Skip any date that already has a schedule; advance +1 working day until an unscheduled day is available
        List<String> openDates = new ArrayList<>();
        for (String d : courtDates) {
            if (!hasScheduleOnDate(d)) {
                openDates.add(d);
            }
        }
        while (openDates.isEmpty()) {
            String nextDate = extendNextWorkingDate();
            if (!hasScheduleOnDate(nextDate)) {
                openDates.add(nextDate);
            }
        }

        List<Schedule> totalNewlyScheduled = new ArrayList<>(scheduler.schedulePendingCases(
                cases, judgeMap, courtroomMap, schedules, openDates, MAX_DAILY_SLOTS, strategy));

        int overflowDaysAdded = 0;
        while (overflowDaysAdded < 14 && hasSchedulablePendingCase()) {
            String nextDate = extendNextWorkingDate();
            overflowDaysAdded++;
            List<Schedule> batch = scheduler.schedulePendingCases(
                    cases, judgeMap, courtroomMap, schedules, Collections.singletonList(nextDate), MAX_DAILY_SLOTS, strategy);
            if (batch.isEmpty()) {
                break;
            }
            totalNewlyScheduled.addAll(batch);
        }

        for (Schedule s : totalNewlyScheduled) {
            Case c = caseMap.get(s.getCaseId());
            if (c != null) {
                trySyncCase(c);
            }
            trySyncSchedule(s);
            recordActivity(s.getCaseId(), "Scheduled " + s.getScheduleId() + " on " + s.getDate() + " (" + s.getSlotRangeDescription() + ")");
        }
        return totalNewlyScheduled;
    }

    private boolean hasSchedulablePendingCase() {
        for (Case c : cases) {
            if (c.getStatus() == CaseStatus.PENDING && diagnoseUnscheduledCase(c) == null) {
                return true;
            }
        }
        return false;
    }

    private boolean hasScheduleOnDate(String date) {
        for (Schedule s : schedules) {
            if (s.getDate().equals(date)) {
                return true;
            }
        }
        return false;
    }

    private String extendNextWorkingDate() {
        LocalDate next = courtDates.isEmpty()
                ? LocalDate.now().plusDays(3)
                : LocalDate.parse(courtDates.get(courtDates.size() - 1)).plusDays(1);
        while (next.getDayOfWeek() == DayOfWeek.SUNDAY) {
            next = next.plusDays(1);
        }
        String nextStr = next.toString();
        addCourtDate(nextStr);
        return nextStr;
    }

    /**
     * Checks structural eligibility for a pending case; returns null if eligible resources exist,
     * or a clear diagnostic reason explaining why the case cannot be scheduled.
     */
    public String diagnoseUnscheduledCase(Case c) {
        if (c.getDurationSlots() > MAX_DAILY_SLOTS) {
            return "Duration (" + c.getDurationSlots() + " slots) exceeds max daily court hours (" + MAX_DAILY_SLOTS + ").";
        }
        boolean hasJudge = false;
        for (Judge j : judgeMap.values()) {
            if (j.getSpecialization() == c.getRequiredSpecialization()) {
                hasJudge = true;
                break;
            }
        }
        if (!hasJudge) {
            return "No Judge registered with " + c.getRequiredSpecialization().getDisplayName() + " specialization.";
        }
        boolean hasRoom = false;
        for (Courtroom cr : courtroomMap.values()) {
            boolean secOk = !c.requiresHighSecurity() || cr.isHighSecurity();
            boolean benchOk = !c.requiresHigherBench() || cr.isHigherBench();
            String cZone = c.getJurisdictionZone();
            boolean zoneOk = (cZone == null || cZone.equalsIgnoreCase("ANY")
                    || cr.getJurisdictionZone().equalsIgnoreCase("ANY")
                    || cr.getJurisdictionZone().equalsIgnoreCase(cZone));
            if (secOk && benchOk && zoneOk) {
                hasRoom = true;
                break;
            }
        }
        if (!hasRoom) {
            List<String> reqs = new ArrayList<>();
            if (c.requiresHighSecurity()) reqs.add("High Security");
            if (c.requiresHigherBench()) reqs.add("Designated Higher Bench");
            if (c.getJurisdictionZone() != null && !c.getJurisdictionZone().equalsIgnoreCase("ANY")) {
                reqs.add("Zone '" + c.getJurisdictionZone() + "'");
            }
            return "No Courtroom satisfies constraints: " + String.join(", ", reqs) + ".";
        }
        return null;
    }

    public Schedule rescheduleCase(String caseId, String newDate, int newStartSlot,
            String targetJudgeId, String targetCourtroomId)
            throws EntityNotFoundException, SchedulingConflictException {
        Case c = searchCase(caseId);
        if (c.getStatus() == CaseStatus.COMPLETED || c.getStatus() == CaseStatus.CANCELLED) {
            throw new SchedulingConflictException(
                    "Cannot reschedule closed case " + c.getCaseId() + " (status: " + c.getStatus() + ").");
        }
        Schedule oldSchedule = getScheduleForCase(c.getCaseId());

        if (oldSchedule == null) {
            throw new EntityNotFoundException("Cannot reschedule: No existing schedule found for Case " + caseId);
        }

        Judge oldJudge = judgeMap.get(oldSchedule.getJudgeId());
        Courtroom oldRoom = courtroomMap.get(oldSchedule.getCourtroomId());

        Judge judge = (targetJudgeId != null && !targetJudgeId.trim().isEmpty())
                ? searchJudge(targetJudgeId)
                : oldJudge;
        Courtroom room = (targetCourtroomId != null && !targetCourtroomId.trim().isEmpty())
                ? searchCourtroom(targetCourtroomId)
                : oldRoom;
        if (judge == null) {
            throw new EntityNotFoundException("Assigned judge '" + oldSchedule.getJudgeId() + "' not found.");
        }
        if (room == null) {
            throw new EntityNotFoundException("Assigned courtroom '" + oldSchedule.getCourtroomId() + "' not found.");
        }

        int duration = c.getDurationSlots();
        boolean dateAdded = addCourtDate(newDate);
        String normalizedDate = LocalDate.parse(newDate.trim()).toString();

        try {
            conflictChecker.validateAssignment(
                    c, judge, room, normalizedDate, newStartSlot, duration,
                    schedules, oldSchedule.getScheduleId(), MAX_DAILY_SLOTS);
        } catch (SchedulingConflictException e) {
            if (dateAdded) {
                courtDates.remove(normalizedDate);
            }
            throw e;
        }

        if (oldJudge != null) {
            oldJudge.releaseSlots(oldSchedule.getDate(), oldSchedule.getStartSlot(), oldSchedule.getDurationSlots(),
                    oldSchedule.getScheduleId());
        }
        if (oldRoom != null) {
            oldRoom.releaseSlots(oldSchedule.getDate(), oldSchedule.getStartSlot(), oldSchedule.getDurationSlots(),
                    oldSchedule.getScheduleId());
        }

        oldSchedule.setDate(normalizedDate);
        oldSchedule.setStartSlot(newStartSlot);
        oldSchedule.setJudgeId(judge.getJudgeId());
        oldSchedule.setCourtroomId(room.getCourtroomId());

        judge.bookSlots(normalizedDate, newStartSlot, duration, oldSchedule.getScheduleId());
        room.bookSlots(normalizedDate, newStartSlot, duration, oldSchedule.getScheduleId());

        c.setStatus(CaseStatus.RESCHEDULED);
        trySyncCase(c);
        trySyncSchedule(oldSchedule);
        recordActivity(c.getCaseId(), "Rescheduled to " + normalizedDate + " " + oldSchedule.getSlotRangeDescription());

        return oldSchedule;
    }

    // --- Daily Schedule & Reporting ---

    public List<Schedule> getDailySchedule(String date) {
        if (date == null || date.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String normalizedDate = date.trim();
        List<Schedule> daily = new ArrayList<>();
        for (Schedule s : schedules) {
            if (s.getDate().equals(normalizedDate)) {
                daily.add(s);
            }
        }
        daily.sort(Comparator.comparingInt(Schedule::getStartSlot));
        return daily;
    }

    private static final String R = "\u001B[0m", B = "\u001B[1m", D = "\u001B[90m",
            C = "\u001B[94m", BC = "\u001B[93m", W = "\u001B[97m", G = "\u001B[92m", Y = "\u001B[93m",
            RD = "\u001B[91m";

    public String formatDailySchedule(String date) {
        List<Schedule> daily = getDailySchedule(date);
        String line = C
                + "+--------------------+----------+------------+----------------------+-----------------------------+----------+"
                + R + "\n";
        StringBuilder sb = new StringBuilder("\n" + B + BC + ">> COURT DAILY SCHEDULE: " + date + R + "\n")
                .append(line);
        sb.append(String.format(
                C + "| " + B + W + "%-18s " + C + "| " + B + W + "%-8s " + C + "| " + B + W + "%-10s " + C + "| " + B
                        + W + "%-20s " + C + "| " + B + W + "%-27s " + C + "| " + B + W + "%-8s " + C + "|" + R + "\n",
                "Time Slot", "Case ID", "Case Type", "Judge", "Courtroom", "Priority")).append(line);
        if (daily.isEmpty()) {
            sb.append(C + "| " + D + String.format("%-106s", "No hearings scheduled for this date.") + C + " |" + R
                    + "\n");
        } else {
            for (Schedule s : daily) {
                Case c = caseMap.get(s.getCaseId());
                Judge j = judgeMap.get(s.getJudgeId());
                Courtroom cr = courtroomMap.get(s.getCourtroomId());
                String type = (c != null) ? c.getCaseType().getDisplayName() : "N/A";
                String pri = (c != null) ? c.getPriority().getDisplayName() : "N/A";
                String pc = "High".equals(pri) ? RD : "Medium".equals(pri) ? Y : "Low".equals(pri) ? G : "";
                String jName = (j != null) ? j.getName() : s.getJudgeId();
                String rName = (cr != null) ? cr.getRoomName() : s.getCourtroomId();
                if (jName.length() > 20)
                    jName = jName.substring(0, 17) + "...";
                if (rName.length() > 27)
                    rName = rName.substring(0, 24) + "...";
                sb.append(String.format(
                        C + "| " + R + "%-18s " + C + "| " + B + W + "%-8s " + C + "| " + R + "%-10s " + C + "| " + R
                                + "%-20s " + C + "| " + R + "%-27s " + C + "| " + pc + "%-8s " + C + "|" + R + "\n",
                        s.getSlotRangeDescription(), s.getCaseId(), type, jName, rName, pri));
            }
        }
        return sb.append(line).toString();
    }

    public List<String> detectConflicts() {
        return conflictChecker.checkAllConflicts(caseMap, judgeMap, courtroomMap, schedules, MAX_DAILY_SLOTS);
    }

    public String getFormattedStatistics() {
        long totalCases = cases.size();
        long scheduled = 0;
        long pending = 0;
        long rescheduled = 0;
        long completed = 0;
        long cancelled = 0;
        long urgentTotal = 0;
        long urgentDone = 0;
        double urgencySum = 0.0;

        for (Case c : cases) {
            CaseStatus st = c.getStatus();
            if (st == CaseStatus.SCHEDULED) scheduled++;
            else if (st == CaseStatus.PENDING) pending++;
            else if (st == CaseStatus.RESCHEDULED) rescheduled++;
            else if (st == CaseStatus.COMPLETED) completed++;
            else if (st == CaseStatus.CANCELLED) cancelled++;

            if (c.isUrgent()) {
                urgentTotal++;
                if (c.isScheduled()) {
                    urgentDone++;
                }
            }
            urgencySum += c.calculateUrgencyScore();
        }
        double avgUrgency = totalCases > 0 ? (urgencySum / totalCases) : 0.0;

        int totalPossibleJudgeSlots = judgeMap.size() * courtDates.size() * MAX_DAILY_SLOTS;
        int totalBookedJudgeSlots = 0;
        for (Judge j : judgeMap.values()) {
            for (String d : courtDates) {
                totalBookedJudgeSlots += j.getBookedSlotsForDate(d).size();
            }
        }
        double jUtil = totalPossibleJudgeSlots > 0 ? (totalBookedJudgeSlots * 100.0 / totalPossibleJudgeSlots) : 0.0;

        int totalPossibleRoomSlots = courtroomMap.size() * courtDates.size() * MAX_DAILY_SLOTS;
        int totalBookedRoomSlots = 0;
        for (Courtroom cr : courtroomMap.values()) {
            for (String d : courtDates) {
                totalBookedRoomSlots += cr.getBookedSlotsForDate(d).size();
            }
        }
        double crUtil = totalPossibleRoomSlots > 0 ? (totalBookedRoomSlots * 100.0 / totalPossibleRoomSlots) : 0.0;

        List<String> conflicts = detectConflicts();
        String bar = C + "+====================================================================+" + R + "\n";
        String sep = C + "+--------------------------------------------------------------------+" + R + "\n";
        String countsLine = String.format("Total Cases        : %d (Scheduled: %d, Pending: %d, Rescheduled: %d)",
                totalCases, scheduled, pending, rescheduled);
        String closedLine = String.format("Closed / Avg Score : Completed: %d, Cancelled: %d | Avg Urgency: %.2f",
                completed, cancelled, avgUrgency);

        return new StringBuilder("\n" + bar)
                .append(C + "| " + B + W + String.format("%-66s", "COURT SCHEDULING STATISTICS") + C + " |" + R + "\n")
                .append(sep)
                .append(C + "| " + W
                        + String.format("Total Cases        : %d %s(Scheduled: %d, Pending: %d, Rescheduled: %d)",
                                totalCases, D, scheduled, pending, rescheduled)
                        + " ".repeat(Math.max(0, 66 - countsLine.length()))
                        + C + " |" + R + "\n")
                .append(C + "| " + D + closedLine + " ".repeat(Math.max(0, 66 - closedLine.length()))
                        + C + " |" + R + "\n")
                .append(C + "| " + R
                        + String.format("High Priority Cases: %s%d / %d%s scheduled%s", BC, urgentDone, urgentTotal, R,
                                " ".repeat(Math.max(0, 32 - String.valueOf(urgentDone).length() - String.valueOf(urgentTotal).length())))
                        + C + " |" + R + "\n")
                .append(C + "| " + R
                        + String.format("Detected Conflicts : %s%-45d", (conflicts.isEmpty() ? G : RD),
                                conflicts.size())
                        + C + " |" + R + "\n")
                .append(C + "| " + R
                        + String.format("Judge Utilization  : %s  %s%5.1f%%%s%-15s", bar(jUtil), W, jUtil, R, "") + C
                        + " |" + R + "\n")
                .append(C + "| " + R
                        + String.format("Courtroom Util.    : %s  %s%5.1f%%%s%-15s", bar(crUtil), W, crUtil, R, "") + C
                        + " |" + R + "\n")
                .append(bar).toString();
    }

    /**
     * Generates a Java Stream API analytics report demonstrating functional pipelines:
     * groupingBy, averagingDouble, filter, sorted, distinct, limit, and map.
     */
    public String getStreamAnalyticsReport() {
        Map<CaseType, Long> byType = cases.stream()
                .collect(Collectors.groupingBy(Case::getCaseType, Collectors.counting()));

        Map<String, Long> byZone = cases.stream()
                .collect(Collectors.groupingBy(Case::getJurisdictionZone, TreeMap::new, Collectors.counting()));

        double avgUrgency = cases.stream()
                .mapToDouble(Case::calculateUrgencyScore)
                .average()
                .orElse(0.0);

        List<String> topUrgent = cases.stream()
                .sorted(Comparator.comparingDouble(Case::calculateUrgencyScore).reversed())
                .limit(3)
                .map(c -> String.format("%s (%.2f - %s)", c.getCaseId(), c.calculateUrgencyScore(), c.getCaseType().getDisplayName()))
                .collect(Collectors.toList());

        List<String> activeDates = schedules.stream()
                .map(Schedule::getDate)
                .distinct()
                .sorted()
                .collect(Collectors.toList());

        String topUrgentStr = topUrgent.isEmpty() ? "None" : String.join(" | ", topUrgent);
        if (topUrgentStr.length() > 45) topUrgentStr = topUrgentStr.substring(0, 42) + "...";

        StringBuilder sb = new StringBuilder();
        sb.append(C + "+--------------------------------------------------------------------+" + R + "\n");
        sb.append(C + "| " + B + W + String.format("%-66s", "STREAM API DOCKET ANALYTICS") + C + " |" + R + "\n");
        sb.append(C + "+--------------------------------------------------------------------+" + R + "\n");
        sb.append(String.format(C + "| " + W + "%-66s" + C + " |" + R + "\n",
                String.format("Avg Urgency Score  : %.2f", avgUrgency)));
        sb.append(String.format(C + "| " + W + "%-66s" + C + " |" + R + "\n",
                String.format("Cases By Domain    : Civil=%d, Criminal=%d, Property=%d",
                        byType.getOrDefault(CaseType.CIVIL, 0L),
                        byType.getOrDefault(CaseType.CRIMINAL, 0L),
                        byType.getOrDefault(CaseType.PROPERTY, 0L))));
        sb.append(String.format(C + "| " + W + "%-66s" + C + " |" + R + "\n",
                "Cases By Zone      : " + byZone));
        sb.append(String.format(C + "| " + W + "%-66s" + C + " |" + R + "\n",
                "Active Court Dates : " + (activeDates.isEmpty() ? "None" : String.join(", ", activeDates))));
        sb.append(String.format(C + "| " + W + "%-66s" + C + " |" + R + "\n",
                "Top Urgent Dockets : " + topUrgentStr));
        sb.append(C + "+====================================================================+" + R + "\n");
        return sb.toString();
    }

    // --- 2D Array Courtroom x Time-Slot Timetable Grid ---

    public String[][] buildTimetableMatrix(String date) {
        List<Courtroom> rooms = getAllCourtrooms();
        String[][] matrix = new String[rooms.size()][MAX_DAILY_SLOTS];
        for (int r = 0; r < rooms.size(); r++) {
            Arrays.fill(matrix[r], "[FREE]");
        }

        Map<String, Integer> roomRowIndex = new HashMap<>();
        for (int r = 0; r < rooms.size(); r++) {
            roomRowIndex.put(rooms.get(r).getCourtroomId(), r);
        }

        for (Schedule s : getDailySchedule(date)) {
            Integer row = roomRowIndex.get(s.getCourtroomId());
            if (row == null) continue;
            for (int slot = s.getStartSlot(); slot <= s.getEndSlot(); slot++) {
                int col = slot - 1;
                if (col >= 0 && col < MAX_DAILY_SLOTS) {
                    matrix[row][col] = s.getCaseId();
                }
            }
        }
        return matrix;
    }

    public String formatTimetableGrid(String date) {
        List<Courtroom> rooms = getAllCourtrooms();
        if (rooms.isEmpty()) {
            return D + "No courtrooms registered." + R + "\n";
        }
        String[][] matrix = buildTimetableMatrix(date);
        String line = C + "+------------+----------+----------+----------+----------+----------+----------+" + R + "\n";
        StringBuilder sb = new StringBuilder("\n" + B + BC + ">> 2D TIMETABLE MATRIX (" + date + ")" + R + "\n")
                .append(line);
        sb.append(String.format(
                C + "| " + B + W + "%-10s " + C + "| " + B + W + "%-8s " + C + "| " + B + W + "%-8s " + C + "| "
                        + B + W + "%-8s " + C + "| " + B + W + "%-8s " + C + "| " + B + W + "%-8s " + C + "| "
                        + B + W + "%-8s " + C + "|" + R + "\n",
                "Room ID", "Slot 1", "Slot 2", "Slot 3", "Slot 4", "Slot 5", "Slot 6")).append(line);

        for (int r = 0; r < rooms.size(); r++) {
            sb.append(String.format(C + "| " + B + W + "%-10s " + C, rooms.get(r).getCourtroomId()));
            for (int c = 0; c < MAX_DAILY_SLOTS; c++) {
                String cell = matrix[r][c];
                String color = "[FREE]".equals(cell) ? D : G;
                sb.append(String.format("| " + color + "%-8s " + C, cell));
            }
            sb.append("|" + R + "\n");
        }
        return sb.append(line).toString();
    }

    // --- Stream Search, Filter & Paginated Explorer ---

    public PageResult<Case> searchCases(String keyword, CaseType typeFilter, Priority priorityFilter,
                                        CaseStatus statusFilter, int page, int pageSize) {
        String kw = (keyword == null) ? "" : keyword.trim().toLowerCase();
        List<Case> filtered = cases.stream()
                .filter(c -> kw.isEmpty()
                        || c.getCaseId().toLowerCase().contains(kw)
                        || c.getTitle().toLowerCase().contains(kw)
                        || c.getCaseDetails().toLowerCase().contains(kw))
                .filter(c -> typeFilter == null || c.getCaseType() == typeFilter)
                .filter(c -> priorityFilter == null || c.getPriority() == priorityFilter)
                .filter(c -> statusFilter == null || c.getStatus() == statusFilter)
                .sorted()
                .collect(Collectors.toList());
        return PageResult.fromList(filtered, page, pageSize);
    }

    public List<CaseType> getDistinctActiveCaseTypes() {
        return cases.stream()
                .map(Case::getCaseType)
                .distinct()
                .collect(Collectors.toList());
    }

    // --- Recent Activity Log (Deque + LinkedHashMap) ---

    private void recordActivity(String entityId, String description) {
        String timestamp = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        String entry = String.format("[%s] %-5s -> %s", timestamp, entityId, description);
        recentActivityLog.addFirst(entry);
        while (recentActivityLog.size() > 50) {
            recentActivityLog.removeLast();
        }
        lastActionByEntity.put(entityId, entry);
    }

    public List<String> getRecentActivityLog() {
        return Collections.unmodifiableList(new ArrayList<>(recentActivityLog));
    }

    public String formatRecentActivityLog() {
        String bar = C + "+====================================================================+" + R + "\n";
        StringBuilder sb = new StringBuilder("\n" + bar)
                .append(C + "| " + B + W + String.format("%-66s", "RECENT ACTIVITY LOG (LATEST FIRST)") + C + " |" + R + "\n")
                .append(bar);
        if (recentActivityLog.isEmpty()) {
            sb.append(D + "  No actions recorded yet.\n" + R);
        } else {
            recentActivityLog.stream().limit(15).forEach(line -> sb.append("  ").append(line).append("\n"));
            sb.append(D + "  Tracked entities (LinkedHashMap): " + lastActionByEntity.size() + R + "\n");
        }
        return sb.toString();
    }

    private static String bar(double pct) {
        int f = (int) Math.round(Math.max(0, Math.min(100, pct)) / 5.0);
        return D + "[" + (pct >= 90 ? RD : pct >= 70 ? Y : G) + "#".repeat(f) + D + "-".repeat(20 - f) + "]" + R;
    }

    // --- Multithreaded Court Session Simulation ---

    public void simulateCourtDay(String date, int delayMs) {
        String targetDate = (date == null || date.trim().isEmpty()) ? getDefaultCourtDate() : date.trim();
        recordActivity("SIM", "Started live simulation for " + targetDate);
        courtSimulation.simulateDaySessions(
                targetDate, getAllCourtrooms(), new ArrayList<>(schedules),
                new HashMap<>(caseMap), new HashMap<>(judgeMap), delayMs);
    }

    // --- Persistence (File Streams, CSV FileReader/FileWriter, StreamTokenizer & JDBC) ---

    public synchronized void saveData() throws IOException {
        exportSchedule(new ArrayList<>(schedules));
        exportToCsv();
        try {
            saveToDatabase();
        } catch (SQLException e) {
            System.err.println("[JDBC WARNING] Database sync skipped: " + e.getMessage());
        }
    }

    public synchronized void loadData() throws IOException {
        try {
            loadFromDatabase();
            if (!cases.isEmpty() || !judgeMap.isEmpty() || !courtroomMap.isEmpty()) {
                return;
            }
        } catch (SQLException e) {
            System.err.println("[DATABASE LOAD WARNING] " + e.getMessage());
        }
        importFromCsv();
    }

    public void exportToCsv() throws IOException {
        writeJudgesCsv(new File(dataDirectory, "judges.csv"));
        writeCourtroomsCsv(new File(dataDirectory, "courtrooms.csv"));
        writeCasesCsv(new File(dataDirectory, "cases.csv"));
        writeSchedulesCsv(new File(dataDirectory, "schedules.csv"));
    }

    private void writeJudgesCsv(File file) throws IOException {
        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(file, StandardCharsets.UTF_8)))) {
            pw.println("judge_id,name,specialization");
            for (Judge j : judgeMap.values()) {
                pw.printf("%s,%s,%s%n", escapeCsv(j.getJudgeId()), escapeCsv(j.getName()), j.getSpecialization().name());
            }
        }
    }

    private void writeCourtroomsCsv(File file) throws IOException {
        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(file, StandardCharsets.UTF_8)))) {
            pw.println("courtroom_id,room_name,high_security");
            for (Courtroom cr : courtroomMap.values()) {
                pw.printf("%s,%s,%b%n", escapeCsv(cr.getCourtroomId()), escapeCsv(cr.getRoomName()), cr.isHighSecurity());
            }
        }
    }

    private void writeCasesCsv(File file) throws IOException {
        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(file, StandardCharsets.UTF_8)))) {
            pw.println("case_id,title,case_type,priority,duration_slots,required_specialization,status,assigned_schedule_id,attr1,attr2");
            for (Case c : cases) {
                String attr1 = "";
                String attr2 = "";
                if (c instanceof CivilCase) {
                    CivilCase civil = (CivilCase) c;
                    attr1 = String.valueOf(civil.getDisputeAmount());
                    attr2 = String.valueOf(civil.isMediationAttempted());
                } else if (c instanceof CriminalCase) {
                    CriminalCase crim = (CriminalCase) c;
                    attr1 = String.valueOf(crim.isInCustody());
                    attr2 = String.valueOf(crim.isViolentOffense());
                } else if (c instanceof PropertyCase) {
                    PropertyCase prop = (PropertyCase) c;
                    attr1 = prop.getPropertyLocation();
                    attr2 = String.valueOf(prop.isInjunctionRequested());
                }
                pw.printf("%s,%s,%s,%s,%d,%s,%s,%s,%s,%s%n",
                        escapeCsv(c.getCaseId()), escapeCsv(c.getTitle()), c.getCaseType().name(),
                        c.getPriority().name(), c.getDurationSlots(), c.getRequiredSpecialization().name(),
                        c.getStatus().name(), escapeCsv(c.getAssignedScheduleId() == null ? "" : c.getAssignedScheduleId()),
                        escapeCsv(attr1), escapeCsv(attr2));
            }
        }
    }

    private void writeSchedulesCsv(File file) throws IOException {
        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(file, StandardCharsets.UTF_8)))) {
            pw.println("schedule_id,case_id,judge_id,courtroom_id,date,start_slot,duration_slots");
            for (Schedule s : schedules) {
                pw.printf("%s,%s,%s,%s,%s,%d,%d%n",
                        escapeCsv(s.getScheduleId()), escapeCsv(s.getCaseId()), escapeCsv(s.getJudgeId()),
                        escapeCsv(s.getCourtroomId()), escapeCsv(s.getDate()), s.getStartSlot(), s.getDurationSlots());
            }
        }
    }

    public synchronized int importFromCsv() throws IOException {
        File judgesFile = new File(dataDirectory, "judges.csv");
        File roomsFile = new File(dataDirectory, "courtrooms.csv");
        File casesFile = new File(dataDirectory, "cases.csv");
        File schedulesFile = new File(dataDirectory, "schedules.csv");
        if (!judgesFile.exists() && !roomsFile.exists() && !casesFile.exists()) {
            return 0;
        }

        clearInMemoryState();

        int loadedCount = 0;
        if (judgesFile.exists()) {
            for (List<String> row : readCsvRows(judgesFile)) {
                if (row.size() < 3) continue;
                try {
                    Judge j = new Judge(row.get(0), row.get(1), CaseType.fromString(row.get(2)));
                    judgeMap.put(j.getJudgeId(), j);
                    for (String d : courtDates) ensureJudgeAvailability(j, d);
                    loadedCount++;
                } catch (RuntimeException e) {
                    System.err.println("[CSV WARNING] Skipped judge row: " + e.getMessage());
                }
            }
        }

        if (roomsFile.exists()) {
            for (List<String> row : readCsvRows(roomsFile)) {
                if (row.size() < 3) continue;
                try {
                    Courtroom cr = new Courtroom(row.get(0), row.get(1), Boolean.parseBoolean(row.get(2)));
                    courtroomMap.put(cr.getCourtroomId(), cr);
                    for (String d : courtDates) ensureCourtroomAvailability(cr, d);
                    loadedCount++;
                } catch (RuntimeException e) {
                    System.err.println("[CSV WARNING] Skipped courtroom row: " + e.getMessage());
                }
            }
        }

        if (casesFile.exists()) {
            for (List<String> row : readCsvRows(casesFile)) {
                if (row.size() < 10) continue;
                try {
                    String id = row.get(0);
                    String title = row.get(1);
                    CaseType type = CaseType.fromString(row.get(2));
                    Priority priority = Priority.fromString(row.get(3));
                    int duration = Integer.parseInt(row.get(4));
                    CaseType spec = CaseType.fromString(row.get(5));
                    CaseStatus status = CaseStatus.fromString(row.get(6));
                    String schedId = row.get(7).isEmpty() ? null : row.get(7);

                    Case c;
                    if (type == CaseType.CIVIL) {
                        c = new CivilCase(id, title, priority, duration, Double.parseDouble(row.get(8)), Boolean.parseBoolean(row.get(9)));
                    } else if (type == CaseType.CRIMINAL) {
                        c = new CriminalCase(id, title, priority, duration, Boolean.parseBoolean(row.get(8)), Boolean.parseBoolean(row.get(9)));
                    } else {
                        c = new PropertyCase(id, title, priority, duration, row.get(8), Boolean.parseBoolean(row.get(9)));
                    }
                    c.setRequiredSpecialization(spec);
                    c.setStatus(status);
                    c.setAssignedScheduleId(schedId);
                    cases.add(c);
                    caseMap.put(c.getCaseId(), c);
                    loadedCount++;
                } catch (RuntimeException e) {
                    System.err.println("[CSV WARNING] Skipped case row: " + e.getMessage());
                }
            }
        }

        if (schedulesFile.exists()) {
            for (List<String> row : readCsvRows(schedulesFile)) {
                if (row.size() < 7) continue;
                try {
                    Schedule s = new Schedule(row.get(0), row.get(1), row.get(2), row.get(3),
                            row.get(4), Integer.parseInt(row.get(5)), Integer.parseInt(row.get(6)));
                    registerLoadedSchedule(s);
                    loadedCount++;
                } catch (RuntimeException e) {
                    System.err.println("[CSV WARNING] Skipped schedule row: " + e.getMessage());
                }
            }
        }
        syncScheduleIdCounter();
        recordActivity("CSV", "Loaded " + loadedCount + " record(s) from CSV files");
        return loadedCount;
    }

    /**
     * Parses bulk case definitions using StreamTokenizer.
     * Line format: [CASE_ID] <CIVIL|CRIMINAL|PROPERTY> "<Title>" <HIGH|MEDIUM|LOW> <Slots> <Attr1> <Attr2>
     */
    public int importCasesWithTokenizer(String filePath) throws IOException {
        File file = new File(filePath);
        if (!file.exists()) {
            throw new FileNotFoundException("Batch docket file not found: " + filePath);
        }

        int imported = 0;
        int nextSeq = cases.size() + 200;
        try (BufferedReader reader = new BufferedReader(new FileReader(file, StandardCharsets.UTF_8))) {
            StreamTokenizer st = new StreamTokenizer(reader);
            st.commentChar('#');
            st.quoteChar('"');
            st.eolIsSignificant(true);
            st.wordChars('_', '_');
            st.wordChars('-', '-');

            List<String> lineTokens = new ArrayList<>();
            int token;
            while ((token = st.nextToken()) != StreamTokenizer.TT_EOF) {
                if (token == StreamTokenizer.TT_EOL) {
                    if (!lineTokens.isEmpty()) {
                        if (tryCreateCaseFromTokens(lineTokens, nextSeq)) {
                            imported++;
                            nextSeq++;
                        }
                        lineTokens.clear();
                    }
                } else if (token == StreamTokenizer.TT_NUMBER) {
                    if (st.nval == Math.floor(st.nval)) {
                        lineTokens.add(String.valueOf((long) st.nval));
                    } else {
                        lineTokens.add(String.valueOf(st.nval));
                    }
                } else if (token == StreamTokenizer.TT_WORD || token == '"') {
                    lineTokens.add(st.sval);
                }
            }
            if (!lineTokens.isEmpty() && tryCreateCaseFromTokens(lineTokens, nextSeq)) {
                imported++;
            }
        }
        recordActivity("BATCH", "Imported " + imported + " case(s) via StreamTokenizer");
        return imported;
    }

    private boolean tryCreateCaseFromTokens(List<String> tokens, int fallbackSeq) {
        try {
            int idx = 0;
            String caseId;
            CaseType type;
            try {
                type = CaseType.fromString(tokens.get(0));
                caseId = "C" + fallbackSeq;
                while (caseMap.containsKey(caseId)) {
                    caseId = "C" + (++fallbackSeq);
                }
                idx = 1;
            } catch (IllegalArgumentException notType) {
                if (tokens.size() < 7) return false;
                caseId = tokens.get(0).toUpperCase();
                type = CaseType.fromString(tokens.get(1));
                idx = 2;
            }

            if (tokens.size() < idx + 5) return false;
            String title = tokens.get(idx);
            Priority priority = Priority.fromString(tokens.get(idx + 1));
            int slots = Integer.parseInt(tokens.get(idx + 2));
            String attr1 = tokens.get(idx + 3);
            String attr2 = tokens.get(idx + 4);

            Case c;
            if (type == CaseType.CIVIL) {
                c = new CivilCase(caseId, title, priority, slots, Double.parseDouble(attr1), Boolean.parseBoolean(attr2));
            } else if (type == CaseType.CRIMINAL) {
                c = new CriminalCase(caseId, title, priority, slots, Boolean.parseBoolean(attr1), Boolean.parseBoolean(attr2));
            } else {
                c = new PropertyCase(caseId, title, priority, slots, attr1, Boolean.parseBoolean(attr2));
            }
            addCase(c);
            return true;
        } catch (Exception e) {
            System.err.println("[TOKENIZER WARNING] Skipped line " + tokens + ": " + e.getMessage());
            return false;
        }
    }

    private List<List<String>> readCsvRows(File file) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(file, StandardCharsets.UTF_8))) {
            String line;
            boolean header = true;
            while ((line = reader.readLine()) != null) {
                if (header) {
                    header = false;
                    continue;
                }
                if (!line.trim().isEmpty()) {
                    rows.add(parseCsvLine(line));
                }
            }
        }
        return rows;
    }

    private static String escapeCsv(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else if (ch == '"') {
                    inQuotes = false;
                } else {
                    current.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    private void registerLoadedSchedule(Schedule s) {
        schedules.add(s);
        if (!courtDates.contains(s.getDate())) {
            courtDates.add(s.getDate());
            Collections.sort(courtDates);
        }
        Judge j = judgeMap.get(s.getJudgeId());
        if (j != null) {
            ensureJudgeAvailability(j, s.getDate());
            j.bookSlots(s.getDate(), s.getStartSlot(), s.getDurationSlots(), s.getScheduleId());
        }
        Courtroom cr = courtroomMap.get(s.getCourtroomId());
        if (cr != null) {
            ensureCourtroomAvailability(cr, s.getDate());
            cr.bookSlots(s.getDate(), s.getStartSlot(), s.getDurationSlots(), s.getScheduleId());
        }
    }

    private void syncScheduleIdCounter() {
        int maxId = 1000;
        for (Schedule s : schedules) {
            String id = s.getScheduleId();
            if (id.startsWith("SCH-")) {
                try {
                    maxId = Math.max(maxId, Integer.parseInt(id.substring(4)));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        scheduler.setScheduleIdCounter(maxId);
    }

    public boolean isMySqlConnected() {
        return databaseManager.isConnected();
    }

    public void setAutoSyncDb(boolean autoSyncDb) {
        this.autoSyncDb = autoSyncDb;
    }

    private void trySyncCase(Case c) {
        if (!autoSyncDb || !databaseManager.isConnected()) return;
        try {
            databaseManager.saveCase(c);
        } catch (SQLException ignored) {
        }
    }

    private void trySyncJudge(Judge j) {
        if (!autoSyncDb || !databaseManager.isConnected()) return;
        try {
            databaseManager.saveJudge(j);
        } catch (SQLException ignored) {
        }
    }

    private void trySyncCourtroom(Courtroom cr) {
        if (!autoSyncDb || !databaseManager.isConnected()) return;
        try {
            databaseManager.saveCourtroom(cr);
        } catch (SQLException ignored) {
        }
    }

    private void trySyncSchedule(Schedule s) {
        if (!autoSyncDb || !databaseManager.isConnected()) return;
        try {
            databaseManager.saveSchedule(s);
        } catch (SQLException ignored) {
        }
    }

    /**
     * Exports confirmed schedules using FileOutputStream and PrintWriter (Byte +
     * Character stream).
     */
    public void exportSchedule(List<Schedule> scheduleList) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(exportFilePath);
                PrintWriter writer = new PrintWriter(new OutputStreamWriter(fos, StandardCharsets.UTF_8))) {
            writer.println("================================================================================");
            writer.println("                          OFFICIAL COURT SCHEDULE EXPORT                        ");
            writer.println("================================================================================");
            for (Schedule s : scheduleList) {
                writer.printf("[%s] Date: %s | %-18s | Case: %-6s | Judge: %-5s | Room: %-5s%n",
                        s.getScheduleId(), s.getDate(), s.getSlotRangeDescription(),
                        s.getCaseId(), s.getJudgeId(), s.getCourtroomId());
            }
            writer.println("================================================================================");
        }
    }

    /**
     * Reads exported schedule using FileInputStream and BufferedReader.
     */
    public String readExportedSchedule() throws IOException {
        File file = new File(exportFilePath);
        if (!file.exists()) {
            return "No export file found at " + exportFilePath;
        }

        StringBuilder sb = new StringBuilder();
        try (FileInputStream fis = new FileInputStream(file);
                BufferedReader reader = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append(System.lineSeparator());
            }
        }
        return sb.toString();
    }

    public synchronized void saveToDatabase() throws SQLException {
        databaseManager.saveAllToDatabase(cases, judgeMap.values(), courtroomMap.values(), schedules);
    }

    public synchronized void loadFromDatabase() throws SQLException {
        List<Case> loadedCases = databaseManager.loadCases();
        List<Judge> loadedJudges = databaseManager.loadJudges();
        List<Courtroom> loadedCourtrooms = databaseManager.loadCourtrooms();
        List<Schedule> loadedSchedules = databaseManager.loadSchedules();

        clearInMemoryState();

        for (Case c : loadedCases) {
            cases.add(c);
            caseMap.put(c.getCaseId(), c);
        }
        for (Judge j : loadedJudges) {
            judgeMap.put(j.getJudgeId(), j);
            for (String d : courtDates) {
                ensureJudgeAvailability(j, d);
            }
        }
        for (Courtroom cr : loadedCourtrooms) {
            courtroomMap.put(cr.getCourtroomId(), cr);
            for (String d : courtDates) {
                ensureCourtroomAvailability(cr, d);
            }
        }
        for (Schedule s : loadedSchedules) {
            registerLoadedSchedule(s);
        }
        syncScheduleIdCounter();
    }

    // --- Demo Data Seeder ---

    public void seedDemoData() {
        try {
            addJudge(new Judge("J01", "Hon. Justice Miller", CaseType.CIVIL));
            addJudge(new Judge("J02", "Hon. Justice Vance", CaseType.CRIMINAL));
            addJudge(new Judge("J03", "Hon. Justice Thorne", CaseType.PROPERTY));

            addCourtroom(new Courtroom("CR01", "Tis Hazari Courtroom 1 (Civil)", false, "Central", false));
            addCourtroom(new Courtroom("CR02", "Patiala House High-Security Hall", true, "Central", true));
            addCourtroom(new Courtroom("CR03", "Saket District Annex Bench", false, "South", true));

            Case c101 = new CivilCase("C101", "Mehta Textiles vs Kapoor Exports", Priority.MEDIUM, 1, 150_000, true);
            c101.setJurisdictionZone("Central");
            Case c102 = new CivilCase("C102", "NCDRC Consumer Refund Claim", Priority.LOW, 1, 8_500, false);
            c102.setJurisdictionZone("South");
            Case c103 = new CriminalCase("C103", "State of Delhi vs Vikram Rathore", Priority.HIGH, 2, true, true);
            c103.setJurisdictionZone("Central");
            Case c104 = new CriminalCase("C104", "CBI vs Corporate Fraud Case", Priority.MEDIUM, 1, false, false);
            c104.setJurisdictionZone("Central");
            Case c105 = new PropertyCase("C105", "DDA Demolition Stay Petition", Priority.HIGH, 1, "Dwarka Sector 12", true);
            c105.setJurisdictionZone("South");
            Case c106 = new PropertyCase("C106", "Ancestral Haveli Partition Suit", Priority.LOW, 2, "Jaipur Civil Lines", false);
            c106.setJurisdictionZone("Central");

            addCase(c101);
            addCase(c102);
            addCase(c103);
            addCase(c104);
            addCase(c105);
            addCase(c106);
        } catch (DuplicateEntityException ignored) {
        }
    }

    public List<String> getCourtDates() {
        return Collections.unmodifiableList(courtDates);
    }

    public int[] getDatabaseMenuCounts() {
        if (!databaseManager.isConnected()) {
            return null;
        }
        return databaseManager.getMenuCounts();
    }

    /**
     * Returns [totalCases, pendingCases, scheduledCases, totalJudges, totalCourtrooms]
     * from MySQL when reachable, or from in-memory state in a single pass without copying lists.
     */
    public int[] getMenuCounts() {
        int[] dbCounts = getDatabaseMenuCounts();
        if (dbCounts != null) {
            return dbCounts;
        }
        int pending = 0;
        int scheduled = 0;
        for (Case c : cases) {
            if (c.getStatus() == CaseStatus.PENDING) {
                pending++;
            } else if (c.isScheduled()) {
                scheduled++;
            }
        }
        return new int[]{cases.size(), pending, scheduled, judgeMap.size(), courtroomMap.size()};
    }
}
