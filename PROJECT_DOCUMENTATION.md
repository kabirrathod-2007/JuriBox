# JuriBox — Project Documentation & CA-3 Viva Guide

**Project Title:** JuriBox: Automated Court Case Scheduling & Trial Simulation Engine  
**Course:** Object-Oriented Programming with Java (Unit VI — Guided Java Project)  
**Team Members:** Kabir, Yash, Tanish, Lakshit

---

## 1. Problem Definition & Use Cases

### Problem Statement
Judicial courts handle high volumes of pending litigation across limited judges, courtrooms, and daily operating hours. Manual listing leads to:
1. Double-booking of judges or courtrooms across overlapping time slots.
2. Specialization mismatches (assigning a civil/property dispute to a criminal magistrate).
3. Security risks (placing violent criminal undertrials in standard rooms).
4. Territorial and monetary jurisdiction errors (local courts hearing high-value or out-of-zone disputes).
5. Unfair delays for urgent custody cases and lack of durable, auditable records.

### Key Use Cases
| Use Case ID | Actor | Action & Outcome |
| :--- | :--- | :--- |
| **UC-1** | Court Registrar | Register `CivilCase`, `CriminalCase`, or `PropertyCase` with domain metrics, territorial zone, and optional preferred hearing date. |
| **UC-2** | Court Registrar | Register `Judge` (with domain specialization) and `Courtroom` (with security level, bench tier, and zone). |
| **UC-3** | Scheduler Engine | Automatically rank `PENDING` cases by dynamic urgency score, priority weight, and SJF duration, assigning conflict-free slots starting tomorrow (excluding Sundays). |
| **UC-4** | Court Registrar | Reschedule an existing hearing safely by releasing old slots and re-validating all constraints via `ConflictChecker`. |
| **UC-5** | Simulator | Execute parallel courtroom sessions (`Thread` per courtroom + `join()` barrier + `wait()`/`notifyAll()` queue). |
| **UC-6** | Analytics & DB | View Stream API docket analytics, export UTF-8 causelists (`FileOutputStream`), and persist atomically to MySQL (`commit()`/`rollback()`). |

---

## 2. Package Structure & Class Design

```text
src/juribox/
├── app/
│   └── Main.java                      # Console UI, validated input helpers, 10-option menu
├── exception/
│   └── CourtSchedulingException.java  # Checked exception hierarchy (Duplicate, NotFound, Conflict)
├── model/
│   ├── Case.java                      # Abstract base class + nested enums (CaseType, Priority, CaseStatus)
│   ├── CivilCase.java                 # Financial claim & mediation urgency + requiresHigherBench()
│   ├── CriminalCase.java              # Custody/violent offense urgency + requiresHighSecurity()
│   ├── PropertyCase.java              # Property location & injunction stay urgency
│   ├── SchedulableResource.java       # Shared abstract base class for slot tracking (Refactoring)
│   ├── Judge.java                     # Inherits SchedulableResource + specialization
│   ├── Courtroom.java                 # Inherits SchedulableResource + security, zone, higherBench
│   └── Schedule.java                  # Composite hearing booking tuple & overlap arithmetic
├── service/
│   ├── ConflictChecker.java           # Validates hours, Sundays, specialization, security, jurisdiction, overlaps
│   ├── Scheduler.java                 # Dynamic urgency comparator + load-balanced greedy first-fit allocation
│   ├── CourtManager.java              # Central facade, overflow working dates, Stream analytics, File I/O
│   ├── CourtSimulation.java           # Multithreaded courtroom simulation & CaseDocketQueue (wait/notifyAll)
│   └── DatabaseManager.java           # MySQL JDBC 4.2, schema migration, PreparedStatement, ACID transactions
└── test/
    └── SimulatorTest.java             # 12-assertion end-to-end integration test suite
```

---

## 3. System Architecture & Data-Flow Diagram

```mermaid
flowchart LR
    User([Registrar / User]) --> Main[Main.java<br/>Validated CLI Input]
    Main --> CM[CourtManager Facade]
    CM --> Sched[Scheduler.java<br/>Urgency Sort + First-Fit]
    Sched --> CC[ConflictChecker.java<br/>6 Constraint Checks]
    CM --> Sim[CourtSimulation.java<br/>Parallel Room Threads]
    CM --> FileIO[FileOutputStream / PrintWriter<br/>schedule_export.txt]
    CM --> DB[DatabaseManager.java<br/>PreparedStatement + ACID]
    DB <--> MySQL[(MySQL 8.0: juribox_db)]
```

---

## 4. Collection, Concurrency, Stream & Persistence Choices

* **Collections (`TreeSet`, `LinkedHashMap`, `ArrayList`):**
  * `TreeSet<Integer>` in `SchedulableResource` stores time slots (`1–6`) in sorted order with $O(\log n)$ lookup and zero duplicates.
  * `LinkedHashMap<String, Judge>` and `LinkedHashMap<String, Courtroom>` preserve registration order while giving $O(1)$ ID lookups.
* **Java Stream API Reporting (`CourtManager.getStreamAnalyticsReport`):**
  * Uses `.stream()`, `Collectors.groupingBy(...)`, `.mapToDouble(...).average()`, `.sorted()`, `.limit(3)`, `.distinct()`, and `.collect(Collectors.toList())`.
* **Concurrency (`CourtSimulation.java`):**
  * Parallel `CourtroomWorker` `Runnable` threads coordinated with a `.join()` barrier.
  * Producer-Consumer `CaseDocketQueue<T>` guarded by `synchronized`, `while` condition loops, `wait()`, and `notifyAll()`.
* **Code Refactoring & Duplication Removal:**
  * Extracted `SchedulableResource` so `Judge` and `Courtroom` share all slot availability, booking, and release logic without code duplication.
  * Centralized input validation (`readNonEmpty`, `readIntInRange`, `readPositiveDouble`, `readYesNo`) in `Main.java`.

---

## 5. Relational Database Design (`juribox_db`)

| Table | Primary Key | Key Columns |
| :--- | :--- | :--- |
| **`cases`** | `case_id` | `title`, `case_type`, `priority`, `duration_slots`, `required_specialization`, `status`, `assigned_schedule_id`, `jurisdiction_zone`, `preferred_date`, `dispute_amount`, `mediation_attempted`, `in_custody`, `violent_offense`, `property_location`, `injunction_requested` |
| **`judges`** | `judge_id` | `name`, `specialization` |
| **`courtrooms`** | `courtroom_id` | `room_name`, `high_security`, `jurisdiction_zone`, `higher_bench` |
| **`schedules`** | `schedule_id` | `case_id`, `judge_id`, `courtroom_id`, `hearing_date`, `start_slot`, `duration_slots` |

* **Security:** 100% parameterized `PreparedStatement` queries prevent SQL injection.
* **ACID Integrity:** `saveAllToDatabase(...)` disables `autoCommit`, saves all 4 tables in sequence, calls `conn.commit()`, and executes `conn.rollback()` on any `SQLException`.
* **Schema Migration:** `ensureColumnExists(...)` inspects `DatabaseMetaData` at startup and automatically adds missing columns to pre-existing tables.

---

## 6. Test Evidence (`SimulatorTest.java`)

All **12 automated integration assertions** pass (`javac -Xlint:all` compiles with 0 warnings):
1. Demo dataset seeding (3 Judges, 3 Courtrooms, 6 Cases).
2. Auto-scheduling all 6 cases with dynamic urgency and territorial zones.
3. Zero-conflict audit across all assignments.
4. Daily schedule table formatting on next non-Sunday working date.
5. Valid case rescheduling (`RESCHEDULED` status + slot release).
6. Prevention of specialization mismatch (`SchedulingConflictException`).
7. Prevention of high-security violation (`SchedulingConflictException`).
8. Utilization statistics & **Stream API Analytics** (`Civil=2, Criminal=2, Property=2`).
9. Concurrent multithreaded courtroom session simulation + `.join()` barrier.
10. UTF-8 byte/character file stream export & read-back (`FileOutputStream` / `FileInputStream`).
11. MySQL JDBC batch sync & polymorphic ORM reload (`PreparedStatement` / `ResultSet`).
12. Guarded `wait()` / `notifyAll()` Producer-Consumer coordination (`CaseDocketQueue`).
