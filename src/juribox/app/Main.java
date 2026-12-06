package juribox.app;

import juribox.exception.CourtSchedulingException;
import juribox.exception.CourtSchedulingException.*;
import juribox.model.*;
import juribox.model.Case.*;
import juribox.service.*;

import java.util.*;

/*
  Module: Presentation Layer & Console Interactive Menu Interface
  Member: Lakshit
  Date: 21 November 2026 - 22 November 2026
  Topic: Console User Interface, Input Parsing, Exception Handling & Application Entry Point
 */
public class Main {
    private static final Scanner scanner = new Scanner(System.in);
    private static final CourtManager courtManager = new CourtManager("data");
    private static final String R = "\u001B[0m", B = "\u001B[1m", D = "\u001B[90m",
            C = "\u001B[94m", BC = "\u001B[93m", W = "\u001B[97m", G = "\u001B[92m", Y = "\u001B[93m", RD = "\u001B[91m";

    public static void main(String[] args) {
        String bar = C + "+============================================================+" + R;
        System.out.println("\n" + bar + "\n" + C + "| " + B + W + String.format("%10s%-48s", "", "JURIBOX  -  COURT CASE SCHEDULING SIMULATOR") + C + " |\n" + bar);
        System.out.println(BC + "Select Startup Data Source:" + R);
        System.out.println("  1. Load Pre-Configured Demo Data (3 Judges, 3 Courtrooms, 6 Cases)");
        System.out.println("  2. Load Saved Data from MySQL Database");
        System.out.println("  3. Start with Empty Workspace");
        System.out.print(BC + "> Enter choice (1-3, default 1): " + R);
        if (!scanner.hasNextLine()) return;
        String startupStr = scanner.nextLine().trim();
        int startupChoice = 1;
        if (!startupStr.isEmpty()) {
            try {
                int parsed = Integer.parseInt(startupStr);
                if (parsed >= 1 && parsed <= 3) startupChoice = parsed;
            } catch (NumberFormatException ignored) {
                startupChoice = 1;
            }
        }
        String initChoice = String.valueOf(startupChoice);
        if (initChoice.equals("2")) {
            try {
                courtManager.loadData();
                System.out.printf(G + "[OK] Loaded from MySQL (%d Judge(s), %d Room(s), %d Case(s))." + R + "\n",
                        courtManager.getAllJudges().size(), courtManager.getAllCourtrooms().size(), courtManager.getAllCases().size());
            } catch (Exception e) {
                System.out.println(RD + "[WARN] Could not load from MySQL: " + e.getMessage() + R);
            }
        } else if (initChoice.isEmpty() || initChoice.equals("1")) {
            courtManager.seedDemoData();
            System.out.println(G + "[OK] Demo dataset loaded (3 Judges, 3 Rooms, 6 Cases)." + R);
        } else {
            System.out.println(D + "[INFO] Starting with an empty workspace." + R);
        }

        // [Lakshit - 21 Nov 2026] Interactive 10-Option Command Dispatcher Loop
        boolean running = true;
        while (running) {
            printMenu();
            System.out.print(BC + "> Enter choice (1-10): " + R);
            if (!scanner.hasNextLine()) break;

            String choiceStr = scanner.nextLine().trim();
            try {
                int choice = Integer.parseInt(choiceStr);
                switch (choice) {
                    case 1: handleAddCase(); break;
                    case 2: handleViewCases(); break;
                    case 3: handleAddJudge(); break;
                    case 4: handleAddCourtroom(); break;
                    case 5: handleViewResources(); break;
                    case 6: handleAutoSchedule(); break;
                    case 7: handleDailySchedule(); break;
                    case 8: handleReschedule(); break;
                    case 9: handleSimulation(); break;
                    case 10:
                        courtManager.saveData();
                        System.out.println(G + "[SAVED] Schedule exported to file and synchronized with MySQL database. Exiting. Goodbye!" + R);
                        running = false;
                        break;
                    default:
                        System.out.println(RD + "[ERROR] Please enter a number between 1 and 10." + R);
                }
            } catch (NumberFormatException e) {
                System.out.println(RD + "[ERROR] Invalid input. Enter a valid number." + R);
            } catch (Exception e) {
                System.out.println(RD + "[ERROR] " + e.getMessage() + R);
            }

            if (running) {
                System.out.print(D + "\nPress ENTER to continue..." + R);
                if (scanner.hasNextLine()) scanner.nextLine();
                else break;
            }
        }
    }

    private static void printMenu() {
        List<Case> all = courtManager.getAllCases();
        int[] dbCounts = courtManager.getDatabaseMenuCounts();
        int totalCases = (dbCounts != null) ? dbCounts[0] : all.size();
        int pendingCases = (dbCounts != null) ? dbCounts[1] : courtManager.getPendingCases().size();
        long scheduled = (dbCounts != null) ? dbCounts[2] : all.stream().filter(Case::isScheduled).count();
        int totalJudges = (dbCounts != null) ? dbCounts[3] : courtManager.getAllJudges().size();
        int totalRooms = (dbCounts != null) ? dbCounts[4] : courtManager.getAllCourtrooms().size();
        String bar = C + "+==================================================================+" + R;
        String sep = C + "+------------------------------------------------------------------+" + R;
        String stats = String.format("Cases: %d | Pending: %d | Scheduled: %d | Judges: %d | Rooms: %d",
                totalCases, pendingCases, scheduled, totalJudges, totalRooms);
        System.out.printf("\n%s\n%s| %s%-64s%s |\n%s| %s%-64s%s |\n%s\n", bar, C, B + W, "COURT SCHEDULER MENU", C, C, D, stats, C, sep);
        String[][] rows = {
                {" 1.", "Add New Case", " 6.", "Schedule Cases Automatically"},
                {" 2.", "View All Cases", " 7.", "View Daily Schedule"},
                {" 3.", "Add Judge", " 8.", "Reschedule a Case"},
                {" 4.", "Add Courtroom", " 9.", "Live Court Simulation"},
                {" 5.", "View Judges & Courtrooms", "10.", "Save & Exit"}
        };
        for (String[] r : rows) {
            System.out.printf(C + "| " + BC + "%s " + W + "%-26s" + C + "| " + BC + "%s " + W + "%-29s" + C + "|" + R + "\n", r[0], r[1], r[2], r[3]);
        }
        System.out.println(bar);
    }

    private static void handleAddCase() throws DuplicateEntityException {
        System.out.print(BC + "> Enter Case ID (e.g. C107): " + R);
        String id = scanner.nextLine().trim().toUpperCase();
        System.out.print(BC + "> Enter Case Title: " + R);
        String title = scanner.nextLine().trim();
        System.out.print(BC + "> Case Type (1. Civil, 2. Criminal, 3. Property): " + R);
        int t = Integer.parseInt(scanner.nextLine().trim());
        CaseType type = (t == 1) ? CaseType.CIVIL : (t == 2) ? CaseType.CRIMINAL : CaseType.PROPERTY;

        System.out.print(BC + "> Priority (1. High, 2. Medium, 3. Low): " + R);
        int p = Integer.parseInt(scanner.nextLine().trim());
        Priority priority = (p == 1) ? Priority.HIGH : (p == 2) ? Priority.MEDIUM : Priority.LOW;

        System.out.print(BC + "> Duration in slots (1-6): " + R);
        int dur = Integer.parseInt(scanner.nextLine().trim());

        Case c;
        if (type == CaseType.CIVIL) {
            System.out.print(BC + "> Claim amount ($): " + R);
            double amount = Double.parseDouble(scanner.nextLine().trim());
            System.out.print(BC + "> Has mediation already been attempted? (Y/N): " + R);
            boolean medAttempted = scanner.nextLine().trim().equalsIgnoreCase("Y");
            c = new CivilCase(id, title, priority, dur, amount, medAttempted);
        } else if (type == CaseType.CRIMINAL) {
            System.out.print(BC + "> Is accused in custody? (Y/N): " + R);
            boolean inCustody = scanner.nextLine().trim().equalsIgnoreCase("Y");
            System.out.print(BC + "> Is this a violent/high-risk offense? (Y/N): " + R);
            boolean violent = scanner.nextLine().trim().equalsIgnoreCase("Y");
            c = new CriminalCase(id, title, priority, dur, inCustody, violent);
        } else {
            System.out.print(BC + "> Property location: " + R);
            String propLoc = scanner.nextLine().trim();
            System.out.print(BC + "> Is an emergency stay/injunction requested? (Y/N): " + R);
            boolean injunction = scanner.nextLine().trim().equalsIgnoreCase("Y");
            c = new PropertyCase(id, title, priority, dur, propLoc, injunction);
        }

        System.out.print(BC + "> Territorial Jurisdiction / Bench Zone (e.g. North, South, Central, or ENTER for ANY): " + R);
        String zone = scanner.nextLine().trim();
        if (!zone.isEmpty()) c.setJurisdictionZone(zone);

        System.out.print(BC + "> Preferred Hearing Date (YYYY-MM-DD, or ENTER for auto): " + R);
        String prefDate = scanner.nextLine().trim();
        if (!prefDate.isEmpty()) {
            courtManager.addCourtDate(prefDate);
            c.setPreferredDate(prefDate);
        }

        courtManager.addCase(c);
        System.out.println(G + "[OK] Case " + id + " registered as PENDING (Zone: " + c.getJurisdictionZone()
                + (c.requiresHigherBench() ? ", Higher Bench Required" : "") + ")." + R);
    }

    private static void handleViewCases() {
        System.out.println("\n" + B + BC + ">> ALL REGISTERED CASES (Ranked by Priority & Urgency)" + R);
        List<Case> cases = new ArrayList<>(courtManager.getAllCases());
        if (cases.isEmpty()) { System.out.println(D + "No cases registered." + R); return; }
        cases.sort(Comparator.comparingDouble(Case::calculateUrgencyScore).reversed()
                .thenComparing((Case c) -> c.getPriority().getWeight(), Comparator.reverseOrder())
                .thenComparing(Case::getCaseId));
        String line = C + "+--------+----------------------------+----------+----------+---------+-------+-------------+---------------+------------+----------------+" + R;
        System.out.println(line);
        System.out.printf(C + "| " + B + W + "%-6s " + C + "| " + B + W + "%-26s " + C + "| " + B + W + "%-8s " + C + "| " + B + W + "%-8s " + C + "| " + B + W + "%-7s " + C + "| " + B + W + "%-5s " + C + "| " + B + W + "%-11s " + C + "| " + B + W + "%-13s " + C + "| " + B + W + "%-10s " + C + "| " + B + W + "%-14s " + C + "|" + R + "\n",
                "ID", "Title", "Type", "Priority", "Urgency", "Slots", "Status", "Schedule", "Zone", "Hearing Date");
        System.out.println(line);
        for (Case c : cases) {
            String title = c.getTitle().length() > 26 ? c.getTitle().substring(0, 23) + "..." : c.getTitle();
            String pc = c.getPriority() == Priority.HIGH ? RD : c.getPriority() == Priority.MEDIUM ? Y : G;
            String sc = c.getStatus() == CaseStatus.PENDING ? Y : c.getStatus() == CaseStatus.SCHEDULED ? G : "\u001B[96m";
            String sched = c.getAssignedScheduleId() != null ? c.getAssignedScheduleId() : "-";
            Schedule sObj = courtManager.getScheduleForCase(c.getCaseId());
            String hearingDate = (sObj != null) ? sObj.getDate()
                    : (c.getPreferredDate() != null ? "Pref:" + c.getPreferredDate() : "-");
            if (hearingDate.length() > 14) hearingDate = hearingDate.substring(0, 14);
            String zone = c.getJurisdictionZone();
            if (zone.length() > 10) zone = zone.substring(0, 10);
            System.out.printf(C + "| " + B + W + "%-6s " + C + "| " + R + "%-26s " + C + "| " + R + "%-8s " + C + "| " + pc + "%-8s " + C + "| " + BC + "%-7.2f " + C + "| " + R + "%-5d " + C + "| " + sc + "%-11s " + C + "| " + (sched.equals("-") ? D : BC) + "%-13s " + C + "| " + R + "%-10s " + C + "| " + (hearingDate.equals("-") ? D : G) + "%-14s " + C + "|" + R + "\n",
                    c.getCaseId(), title, c.getCaseType().getDisplayName(), c.getPriority().getDisplayName(),
                    c.calculateUrgencyScore(), c.getDurationSlots(), c.getStatus().name(), sched, zone, hearingDate);
        }
        System.out.println(line);
    }

    private static void handleAddJudge() throws DuplicateEntityException {
        System.out.print(BC + "> Enter Judge ID (e.g. J04): " + R);
        String id = scanner.nextLine().trim().toUpperCase();
        System.out.print(BC + "> Enter Judge Full Name: " + R);
        String name = scanner.nextLine().trim();
        System.out.print(BC + "> Specialization (1. Civil, 2. Criminal, 3. Property): " + R);
        int s = Integer.parseInt(scanner.nextLine().trim());
        CaseType spec = (s == 1) ? CaseType.CIVIL : (s == 2) ? CaseType.CRIMINAL : CaseType.PROPERTY;
        courtManager.addJudge(new Judge(id, name, spec));
        System.out.println(G + "[OK] Judge " + name + " (" + id + ") registered in " + spec.getDisplayName() + "." + R);
    }

    private static void handleAddCourtroom() throws DuplicateEntityException {
        System.out.print(BC + "> Enter Courtroom ID (e.g. CR04): " + R);
        String id = scanner.nextLine().trim().toUpperCase();
        System.out.print(BC + "> Enter Room Name/Number: " + R);
        String name = scanner.nextLine().trim();
        System.out.print(BC + "> Is this a High-Security courtroom? (Y/N): " + R);
        boolean highSec = scanner.nextLine().trim().equalsIgnoreCase("Y");
        System.out.print(BC + "> Territorial Zone / Bench Location (e.g. North, South, Central): " + R);
        String zone = scanner.nextLine().trim();
        if (zone.isEmpty()) zone = "Central";
        System.out.print(BC + "> Is this a Designated Higher Bench (for high-value claims)? (Y/N): " + R);
        boolean higherBench = scanner.nextLine().trim().equalsIgnoreCase("Y");
        courtManager.addCourtroom(new Courtroom(id, name, highSec, zone, higherBench));
        System.out.println(G + "[OK] Courtroom " + id + " registered (Zone: " + zone + ")." + R);
    }

    private static void handleViewResources() {
        System.out.println("\n" + B + BC + ">> JUDGES" + R);
        String jLine = C + "+--------+--------------------------+----------------+--------------+" + R;
        System.out.println(jLine + "\n" + String.format(C + "| " + B + W + "%-6s " + C + "| " + B + W + "%-24s " + C + "| " + B + W + "%-14s " + C + "| " + B + W + "%-12s " + C + "|" + R, "ID", "Name", "Specialization", "Active Cases") + "\n" + jLine);
        for (Judge j : courtManager.getAllJudges()) {
            System.out.printf(C + "| " + B + W + "%-6s " + C + "| " + R + "%-24s " + C + "| " + R + "%-14s " + C + "| " + R + "%-12d " + C + "|" + R + "\n",
                    j.getJudgeId(), j.getName(), j.getSpecialization().getDisplayName(), j.getAssignedScheduleIds().size());
        }
        System.out.println(jLine + "\n\n" + B + BC + ">> COURTROOMS" + R);
        String rLine = C + "+--------+------------------------------+---------------+------------+--------+--------------+" + R;
        System.out.println(rLine + "\n" + String.format(C + "| " + B + W + "%-6s " + C + "| " + B + W + "%-28s " + C + "| " + B + W + "%-13s " + C + "| " + B + W + "%-10s " + C + "| " + B + W + "%-6s " + C + "| " + B + W + "%-12s " + C + "|" + R, "ID", "Room Name", "Security", "Zone", "Bench", "Active Cases") + "\n" + rLine);
        for (Courtroom cr : courtManager.getAllCourtrooms()) {
            System.out.printf(C + "| " + B + W + "%-6s " + C + "| " + R + "%-28s " + C + "| " + (cr.isHighSecurity() ? RD : G) + "%-13s " + C + "| " + R + "%-10s " + C + "| " + R + "%-6s " + C + "| " + R + "%-12d " + C + "|" + R + "\n",
                    cr.getCourtroomId(), cr.getRoomName(), cr.isHighSecurity() ? "High Security" : "Standard",
                    cr.getJurisdictionZone(), cr.isHigherBench() ? "Higher" : "Local", cr.getAssignedScheduleIds().size());
        }
        System.out.println(rLine);
    }

    private static void handleAutoSchedule() {
        System.out.println("\n" + B + BC + ">> AUTO-SCHEDULER" + R);
        System.out.println(D + "Active Hearing Dates: " + courtManager.getCourtDates() + R);
        System.out.print(BC + "> Add new hearing date? (YYYY-MM-DD, or ENTER to continue): " + R);
        String newDate = scanner.nextLine().trim();
        if (!newDate.isEmpty()) {
            courtManager.addCourtDate(newDate);
            System.out.println(G + "[OK] Added hearing date: " + newDate + R);
        }
        System.out.println(D + "Running auto-scheduler..." + R);
        List<Schedule> scheduled = courtManager.schedulePendingCases();
        System.out.printf(G + "[OK] Successfully scheduled %d case(s) (Ordered by Urgency Score -> Priority -> SJF)!" + R + "\n", scheduled.size());
        for (Schedule s : scheduled) {
            Case scheduledCase = courtManager.getAllCases().stream()
                    .filter(cs -> cs.getCaseId().equals(s.getCaseId())).findFirst().orElse(null);
            double score = (scheduledCase != null) ? scheduledCase.calculateUrgencyScore() : 0.0;
            System.out.printf("  " + BC + "[Urgency %.2f] %s" + R + "\n", score, s);
        }

        List<Case> stillPending = courtManager.getPendingCases();
        if (!stillPending.isEmpty()) {
            System.out.println(Y + "\n[NOTICE] " + stillPending.size() + " case(s) could not be scheduled:" + R);
            for (Case pendingCase : stillPending) {
                String reason = courtManager.diagnoseUnscheduledCase(pendingCase);
                System.out.println(Y + "  - " + pendingCase.getCaseId() + ": "
                        + (reason != null ? reason : "All available calendar days are full.") + R);
            }
        }

        List<String> conflicts = courtManager.detectConflicts();
        if (conflicts.isEmpty()) {
            System.out.println(G + "[OK] [Internal Check] 0 scheduling conflicts detected. All assignments are verified safe." + R);
        } else {
            System.out.printf(RD + "[WARN] [Internal Check] %d conflict(s) detected:\n" + R, conflicts.size());
            for (String err : conflicts) System.out.println(RD + "  - " + err + R);
        }
        System.out.print(courtManager.getFormattedStatistics());
    }

    private static void handleDailySchedule() {
        String defaultDate = courtManager.getCourtDates().get(0);
        System.out.print(BC + "> Enter Date (YYYY-MM-DD, default " + defaultDate + "): " + R);
        String date = scanner.nextLine().trim();
        if (date.isEmpty()) date = defaultDate;
        System.out.print(courtManager.formatDailySchedule(date));
        System.out.print(courtManager.getFormattedStatistics());
        System.out.print(courtManager.getStreamAnalyticsReport());
    }

    private static void handleReschedule() throws EntityNotFoundException, CourtSchedulingException {
        String caseId = readNonEmpty("> Enter Case ID to reschedule: ").toUpperCase();
        String date = readNonEmpty("> Enter Target Date (YYYY-MM-DD): ");
        courtManager.addCourtDate(date);
        int slot = readIntInRange("> Enter New Start Slot (1-" + CourtManager.MAX_DAILY_SLOTS + "): ", 1, CourtManager.MAX_DAILY_SLOTS);
        Schedule updated = courtManager.rescheduleCase(caseId, date, slot, null, null);
        System.out.println(G + "[OK] Case rescheduled: " + updated + R);
    }

    private static void handleSimulation() {
        String defaultDate = courtManager.getCourtDates().get(0);
        System.out.print(BC + "> Enter date to simulate (default " + defaultDate + "): " + R);
        String date = scanner.nextLine().trim();
        if (date.isEmpty()) date = defaultDate;
        courtManager.simulateCourtDay(date, 400);
    }

    // --- Input Validation Helpers ---

    private static String readNonEmpty(String prompt) {
        while (true) {
            System.out.print(BC + prompt + R);
            String val = scanner.nextLine().trim();
            if (!val.isEmpty()) return val;
            System.out.println(RD + "[WARN] Input cannot be empty. Please try again." + R);
        }
    }

    private static int readIntInRange(String prompt, int min, int max) {
        while (true) {
            System.out.print(BC + prompt + R);
            try {
                int val = Integer.parseInt(scanner.nextLine().trim());
                if (val >= min && val <= max) return val;
                System.out.printf(RD + "[WARN] Please enter a value between %d and %d.\n" + R, min, max);
            } catch (NumberFormatException e) {
                System.out.println(RD + "[WARN] Invalid number format. Please enter an integer." + R);
            }
        }
    }

    private static double readPositiveDouble(String prompt) {
        while (true) {
            System.out.print(BC + prompt + R);
            try {
                double val = Double.parseDouble(scanner.nextLine().trim());
                if (val >= 0) return val;
                System.out.println(RD + "[WARN] Value cannot be negative." + R);
            } catch (NumberFormatException e) {
                System.out.println(RD + "[WARN] Invalid decimal value." + R);
            }
        }
    }

    private static boolean readYesNo(String prompt) {
        while (true) {
            System.out.print(BC + prompt + R);
            String ans = scanner.nextLine().trim().toUpperCase();
            if (ans.equals("Y") || ans.equals("YES")) return true;
            if (ans.equals("N") || ans.equals("NO")) return false;
            System.out.println(RD + "[WARN] Please enter Y or N." + R);
        }
    }
}
