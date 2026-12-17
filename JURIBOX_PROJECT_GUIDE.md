# JuriBox — Court Case Scheduling Simulator (Complete Project Guide & Before/After Slides)

**JuriBox** is a console-based Java application that simulates automated court docket scheduling, conflict detection, case lifecycle management, concurrent courtroom execution, file/CSV/batch persistence, and MySQL JDBC synchronization.

### Contents
1. [Architecture & Package Structure](#1-architecture--package-structure)
2. [Core Domain Model & Business Rules](#2-core-domain-model--business-rules)
3. [Scheduling, Conflict Detection & Dynamic Dates](#3-scheduling-conflict-detection--dynamic-dates)
4. [Reporting, Search, Lifecycle & Concurrency](#4-reporting-search-lifecycle--concurrency)
5. [Persistence & Database Design](#5-persistence--database-design)
6. [Console Menu Options (`Main.java`)](#6-console-menu-options-mainjava)
7. [Course Syllabus Mapping (`25CSE0202`)](#7-course-syllabus-mapping-25cse0202)
8. [How to Run & Test](#8-how-to-run--test)
9. [Before & After Presentation Slides](#9-before--after-presentation-slides)

---

## 1. Architecture & Package Structure

```text
JuriBox_Simulator/
├── bin/                                      # Compiled .class bytecode (gitignored)
├── data/                                     # Runtime persistence & local config (gitignored)
│   ├── db.properties                         # MySQL connection URL, user, password
│   ├── cases.csv / judges.csv / courtrooms.csv / schedules.csv
│   └── schedule_export.txt                   # Formatted text schedule report
├── lib/
│   └── mysql-connector-j.jar                 # MySQL JDBC Driver
├── run.bat / run.sh                          # Build & launch scripts (supports --test)
└── src/juribox/
    ├── app/
    │   └── Main.java                         # Interactive 14-option ANSI console UI
    ├── exception/
    │   └── CourtSchedulingException.java     # Checked exception hierarchy (3 nested subtypes)
    ├── model/
    │   ├── Case.java                         # Abstract Comparable base entity + nested enums
    │   ├── CivilCase.java                    # Dispute amount + mediation urgency
    │   ├── CriminalCase.java                 # Custody + violent offense + high security
    │   ├── PropertyCase.java                 # Location + injunction urgency
    │   ├── Judge.java                        # Specialization + date/slot availability maps
    │   ├── Courtroom.java                    # High-security flag + date/slot availability maps
    │   ├── Schedule.java                     # Comparable hearing binding (case, judge, room, slots)
    │   └── PageResult.java                   # Generic paginated container + wildcard helper
    ├── service/
    │   ├── SchedulingStrategy.java           # Strategy interface (UrgencyFirst, ShortestDuration)
    │   ├── Scheduler.java                    # PriorityQueue-driven greedy slot allocator
    │   ├── ConflictChecker.java              # Overlap, hour, specialization & security validator
    │   ├── CourtManager.java                 # Central facade, Stream search, 2D grid, CSV/Tokenizer I/O
    │   ├── CourtSimulation.java              # Multithreaded producer-consumer + daemon monitor
    │   └── DatabaseManager.java              # MySQL JDBC persistence & ACID transactions
    └── test/
        └── SimulatorTest.java                # 19-case automated assertion test suite
```

### Component Flow

```mermaid
flowchart LR
    UI["Main (14-Option Console UI)"] --> CM["CourtManager (Facade)"]
    CM --> STRAT["SchedulingStrategy + Scheduler (PriorityQueue)"]
    STRAT --> CC["ConflictChecker"]
    CM --> SIM["CourtSimulation (Producer, Workers, Daemon)"]
    CM --> FILE["File I/O (TXT Streams, CSV, StreamTokenizer)"]
    CM --> DB["DatabaseManager (MySQL JDBC + db.properties)"]
```

---

## 2. Core Domain Model & Business Rules

### Polymorphic `Case` Hierarchy (`Comparable<Case>`)
All cases inherit from abstract `Case` (`caseId`, `title`, `caseType`, `priority`, `durationSlots`, `requiredSpecialization`, `status`, `assignedScheduleId`) and implement three abstract methods: `getCaseDetails()`, `calculateUrgencyScore()`, and `requiresHighSecurity()`.

| Subclass | Domain Attributes | Urgency Score Formula (`priority.getWeight()` + bonuses) | High Security Required? |
| :--- | :--- | :--- | :--- |
| **`CivilCase`** | `disputeAmount`, `mediationAttempted` | `+0.3` if `disputeAmount > 100,000`; `+0.2` if `mediationAttempted` | `false` |
| **`CriminalCase`** | `inCustody`, `violentOffense` | `+0.8` if `inCustody`; `+0.4` if `violentOffense` | `inCustody \|\| violentOffense` |
| **`PropertyCase`** | `propertyLocation`, `injunctionRequested` | `+0.6` if `injunctionRequested` | `false` |

- **Nested Enums in `Case`:**
  - `CaseType`: `CIVIL`, `CRIMINAL`, `PROPERTY`
  - `Priority`: `HIGH (3)`, `MEDIUM (2)`, `LOW (1)`
  - `CaseStatus`: `PENDING`, `SCHEDULED`, `RESCHEDULED`, `COMPLETED`, `CANCELLED`
- **Natural Ordering (`Comparable<Case>`):** Sorts by `priority` weight (descending) → `calculateUrgencyScore()` (descending) → `durationSlots` (ascending) → `caseId` (ascending).

### Resources & Scheduling (`Judge`, `Courtroom`, `Schedule`)
- **`Judge` & `Courtroom`:** Track daily working slots (`1..6` via `MAX_DAILY_SLOTS = 6`) and booked slots per `YYYY-MM-DD` date using `Map<String, Set<Integer>>` (`HashMap` + `TreeSet`).
- **`Schedule` (`Comparable<Schedule>`):** Binds `scheduleId` (`SCH-1001`, ...), `caseId`, `judgeId`, `courtroomId`, `date`, `startSlot`, and `durationSlots`; sorts chronologically by `date` → `startSlot` → `scheduleId`.
- **Custom Checked Exceptions (`CourtSchedulingException`):**
  - `DuplicateEntityException`
  - `EntityNotFoundException`
  - `SchedulingConflictException`

---

## 3. Scheduling, Conflict Detection & Dynamic Dates

1. **Dynamic Court Dates (`CourtManager`):** Initializes 3 upcoming non-Sunday dates from `LocalDate.now()`. `addCourtDate(String)` parses `YYYY-MM-DD`, rejects `DayOfWeek.SUNDAY`, sorts dates, and provisions default slots (`1..6`) for all judges and courtrooms.
2. **Pluggable Strategies (`SchedulingStrategy`):**
   - `UrgencyFirstStrategy`: Uses `Case` natural ordering (`Priority` + polymorphic urgency score).
   - `ShortestDurationStrategy`: Packs 1-slot hearings first to maximize daily courtroom throughput.
3. **`PriorityQueue<Case>` Allocation (`Scheduler`):** Polls pending cases from a strategy-ordered `PriorityQueue` and finds the earliest valid consecutive slots across eligible dates, specialization-matched judges, and security-compliant courtrooms.
4. **Conflict Validation (`ConflictChecker`):** Prevents out-of-hours slots (`1..6`), judge specialization mismatches, standard-room placement for high-security criminal cases, resource unavailability, and overlapping time slots.

---

## 4. Reporting, Search, Lifecycle & Concurrency

- **Full Case CRUD & `Iterator` Cleanup (`CourtManager`):** `updateCaseDetails()`, `completeCase()`, `cancelCase()`, and `deleteCase()`. Cancelling or deleting iterates `schedules` via an explicit `Iterator<Schedule>` (`it.remove()`), releases booked slots on both the `Judge` and `Courtroom`, and deletes linked MySQL rows.
- **Activity Audit Log:** Uses `ArrayDeque<String>` (latest 50 entries, newest first) and `LinkedHashMap<String, String>` (latest action per entity ID).
- **2D Timetable Grid:** `buildTimetableMatrix(String date)` populates a `String[numRooms][MAX_DAILY_SLOTS]` 2D array (`[FREE]` or `caseId`) rendered by `formatTimetableGrid(String date)`.
- **Stream Search & Generics (`PageResult<T>`):** `searchCases(keyword, type, priority, status, page, pageSize)` filters and sorts via Java Streams and slices results using `.skip()` and `.limit()`. `PageResult.averageUrgencyScore(List<? extends Case>)` demonstrates upper-bounded wildcards, and `getFormattedStatistics()` aggregates counts and utilization via Streams.
- **Multithreaded Simulation (`CourtSimulation`):**
  - Spawns one `Thread` per `Courtroom` (`CourtroomWorker implements Runnable`).
  - Spawns `Thread-Clerk-Producer` to push hearings into each courtroom's guarded `CaseDocketQueue<Schedule>` (`synchronized`, `wait()`, `notifyAll()`).
  - Spawns a `Daemon-Thread-Monitor` (`setDaemon(true)`) to report live `Thread.State` transitions (`NEW`, `RUNNABLE`, `TIMED_WAITING`, `TERMINATED`).
  - Supports non-blocking `Enter` key `interrupt()` for early adjournment and `join()` barrier completion.

---

## 5. Persistence & Database Design

### MySQL JDBC Schema (`DatabaseManager`)
- **Configuration Resolution Order:**
  1. Environment variables: `JURIBOX_DB_URL`, `JURIBOX_DB_USER`, `JURIBOX_DB_PASSWORD`
  2. Properties file: `data/db.properties` (`db.url`, `db.user`, `db.password`, auto-created template if missing)
  3. Safe defaults (`localhost:3306/juribox_db`)
- **Tables Auto-Created (`CREATE TABLE IF NOT EXISTS`):**
  - `cases` (`case_id PK`, `title`, `case_type`, `priority`, `duration_slots`, `required_specialization`, `status`, `assigned_schedule_id`, `dispute_amount`, `mediation_attempted`, `in_custody`, `violent_offense`, `property_location`, `injunction_requested`)
  - `judges` (`judge_id PK`, `name`, `specialization`)
  - `courtrooms` (`courtroom_id PK`, `room_name`, `high_security`)
  - `schedules` (`schedule_id PK`, `case_id`, `judge_id`, `courtroom_id`, `hearing_date`, `start_slot`, `duration_slots`)
- **ACID & Live Sync:** `saveAllToDatabase()` shares a single `Connection` with `setAutoCommit(false)`, `commit()`, and `rollback()`. Live mutations sync immediately when MySQL is reachable (`isConnected()`), and `deleteCase()` removes linked schedules + case in one transaction.

### File Streams, CSV & `StreamTokenizer`
- **TXT Schedule Report:** `exportSchedule()` (`FileOutputStream` + `PrintWriter`) and `readExportedSchedule()` (`FileInputStream` + `BufferedReader`) to `data/schedule_export.txt`.
- **CSV Round-Trip:** `exportToCsv()` (`FileWriter` + `BufferedWriter`) and `importFromCsv()` (`FileReader` + `BufferedReader`) for `judges.csv`, `courtrooms.csv`, `cases.csv`, and `schedules.csv` with quoted-field escaping/parsing.
- **Batch Docket Script (`StreamTokenizer`):** `importCasesWithTokenizer(String filePath)` parses `#` comments, quoted `"Title"` strings, words, and numbers (`[CASE_ID] <TYPE> "<Title>" <PRIORITY> <SLOTS> <ATTR1> <ATTR2>`).

---

## 6. Console Menu Options (`Main.java`)

At startup, choose `1. Load Demo Data`, `2. Load Saved (MySQL/CSV)`, or `3. Empty`.

| Option | Action | Option | Action |
| :---: | :--- | :---: | :--- |
| **1** | Add New Case (all subtype fields + validation) | **8** | Reschedule a Case (conflict-checked) |
| **2** | View All Cases (ANSI status/priority table) | **9** | Live Court Simulation (Threads + Daemon + Interrupt) |
| **3** | Add Judge | **10** | Search & Filter Cases (Stream + Paged `PageResult`) |
| **4** | Add Courtroom | **11** | Manage Case (Edit / Complete / Cancel / Delete) |
| **5** | View Judges & Courtrooms | **12** | CSV & Batch Import/Export (`FileReader`/`StreamTokenizer`) |
| **6** | Schedule Cases Automatically (Strategy select) | **13** | Activity Log & Court Dates (`Deque` + `addCourtDate`) |
| **7** | Daily Schedule & 2D Grid + Statistics | **14** | Save & Exit (TXT + CSV + MySQL sync) |

---

## 7. Course Syllabus Mapping (`25CSE0202`)

| Syllabus Unit / Topic | Where Implemented in JuriBox |
| :--- | :--- |
| **OOP, Inheritance, Polymorphism, Interfaces** | `Case` → `CivilCase`, `CriminalCase`, `PropertyCase`; `SchedulingStrategy` interface |
| **2D Arrays, `StringBuilder`, Wrappers** | `CourtManager.buildTimetableMatrix()` (`String[][]`), `formatDailySchedule()`, `Integer`/`Double`/`Boolean` parsing |
| **Checked & Custom Exceptions** | `CourtSchedulingException` + `DuplicateEntityException`, `EntityNotFoundException`, `SchedulingConflictException` |
| **Collections (`List`, `Set`, `Map`, `Queue`, `Deque`) & `Iterator`** | `ArrayList`, `HashMap`, `LinkedHashMap`, `TreeSet`, `PriorityQueue`, `ArrayDeque`, `Iterator.remove()` |
| **`Comparable` & `Comparator`** | `Case implements Comparable<Case>`, `Schedule implements Comparable<Schedule>`, `SchedulingStrategy` comparators |
| **Multithreading, States, Daemon, `wait/notifyAll`, `interrupt`** | `CourtSimulation`, `CourtroomWorker`, `Thread-Clerk-Producer`, `Daemon-Thread-Monitor`, `CaseDocketQueue` |
| **JDBC, `PreparedStatement`, `ResultSet`, CRUD, Transactions** | `DatabaseManager` (`REPLACE INTO`, `UPDATE`, `DELETE`, `SELECT`, `setAutoCommit`, `commit`, `rollback`) |
| **Lambdas, Stream API & Generics** | `CourtManager.searchCases()`, `getFormattedStatistics()`, `PageResult<T>`, `List<? extends Case>` |
| **Byte/Character Streams, CSV & `StreamTokenizer`** | `FileOutputStream`/`FileInputStream`, `FileWriter`/`FileReader` CSVs, `StreamTokenizer` batch import |

---

## 8. How to Run & Test

```powershell
# Run interactive app (Windows)
.\run.bat

# Run all 19 automated integration tests with assertions enabled (Windows)
.\run.bat --test
```

```bash
# macOS / Linux
./run.sh
./run.sh --test
```

`SimulatorTest` (`19/19` assertions) verifies demo seeding, greedy & shortest-duration scheduling, conflict & security enforcement, rescheduling, Stream stats, multithreaded simulation + `wait()`/`notifyAll()`, `Comparable` ordering, Sunday rejection, Case CRUD + `Iterator` cleanup, 2D grid, `PageResult<T>` search, CSV round-trip, and `StreamTokenizer` batch import.

---

## 9. Before & After Presentation Slides

### Slide 1: Transformation Overview

| Area | Before (`24c447e`) | After (`d6d4c15` — 13 Commits, +1,446 / -158 lines across 12 files) |
| :--- | :--- | :--- |
| **Menu & Startup** | 10 console options; Demo or Empty only | **14 console options**; Startup choice: Demo / MySQL-or-CSV / Empty |
| **Database** | Hardcoded password `"2601"`; synced only on Exit | **`db.properties` + env vars**; true single-connection ACID batch + **live MySQL sync** |
| **Scheduling** | Single hardcoded `Comparator`; fixed Nov 2026 dates | **`SchedulingStrategy` interface**, **`PriorityQueue<Case>`**, dynamic `LocalDate` |
| **Case Lifecycle** | Add & Reschedule only; missing subtype prompts | **Full CRUD** (Edit, Complete, Cancel, Delete) + **`Iterator`** slot cleanup |
| **Search & Analytics** | 1 Stream line; loop stats; list view only | **Stream Search + `PageResult<T>`**, **2D Timetable Grid**, **Activity Log** |
| **File I/O** | TXT export only (`FileOutputStream`/`FileInputStream`) | **CSV (`FileReader`/`FileWriter`)** + **`StreamTokenizer` batch docket loader** |
| **Concurrency & Tests** | Pre-filled queue; 13 integration tests | **Live Producer + Daemon Monitor + `interrupt()`**; **19/19 passing tests** |

---

### Slide 2: Database & Persistence Layer

#### Before (`DatabaseManager` & `CourtManager`)
- Hardcoded `DB_PASSWORD = "2601"` inside `DatabaseManager.java`
- `saveAllToDatabase()` opened separate connections per entity, bypassing `setAutoCommit(false)`
- Changes stayed in memory until Option `10` (`Save & Exit`)
- `deleteCase()` left orphaned rows in `schedules`
- `loadFromDatabase()` existed, but `Main.java` never called it at startup

#### After
- Reads `JURIBOX_DB_URL` / `JURIBOX_DB_USER` / `JURIBOX_DB_PASSWORD` env vars, falling back to `data/db.properties`
- `saveAllToDatabase()` shares one `Connection` inside a true ACID `commit()`/`rollback()` block
- Every add/schedule/reschedule/edit/complete/cancel/delete syncs immediately when MySQL is reachable (`isConnected()`)
- `deleteCase()` removes linked `schedules` + `cases` atomically; added `deleteSchedulesByCaseId()`
- Startup lets users choose **Demo Data**, **Load Saved (MySQL/CSV)**, or **Empty**

---

### Slide 3: Domain Model & Scheduling Engine

#### Before
- `Case` and `Schedule` had no `Comparable` natural ordering
- **0 interfaces** in `src/`; `Scheduler` sorted a `List` with one hardcoded `Comparator`
- `CourtManager` hardcoded 3 dates: `2026-11-10`, `2026-11-11`, `2026-11-12`
- `Main.java` defaulted daily schedule & simulation prompts to `"2026-11-10"`

#### After
- `Case implements Comparable<Case>` (priority → urgency score → duration → ID) and `Schedule implements Comparable<Schedule>` (date → slot → ID)
- Added `SchedulingStrategy` interface (`UrgencyFirstStrategy`, `ShortestDurationStrategy`) selectable in Option `6`
- `Scheduler` polls pending cases from a strategy-ordered **`PriorityQueue<Case>`**
- `CourtManager` generates 3 upcoming non-Sunday `LocalDate` dates + `addCourtDate(String)` (validates `YYYY-MM-DD`, rejects Sundays)

---

### Slide 4: Input Validation & Full Case Lifecycle (CRUD)

#### Before
- `handleAddCase()` hardcoded `mediationAttempted = false` (`CivilCase`), `injunctionRequested = false` (`PropertyCase`), and `violent = inCustody` (`CriminalCase`)
- Invalid type/priority menu numbers silently fell back to `PROPERTY` / `LOW`; slot duration wasn't range-checked
- `CaseStatus` only had `PENDING`, `SCHEDULED`, `RESCHEDULED`
- No UI or service support to edit, complete, cancel, or delete cases

#### After
- Prompts for all subtype fields (`mediationAttempted`, `violentOffense`, `injunctionRequested`) + validates `1..6` slots and `1..3` choices
- Added `COMPLETED` and `CANCELLED` statuses in `CaseStatus`
- Added **Option 11 (`Manage Case`)**: Update Title/Priority, Mark Completed, Cancel, Delete Permanently
- Cancel/Delete safely cleans up schedules via explicit **`Iterator<Schedule>`** (`it.remove()`), freeing Judge & Courtroom slots

---

### Slide 5: 2D Timetable Grid & Activity Audit Log

#### Before
- Daily schedule only printed a sequential list of scheduled rows (no visual room-by-slot overview)
- No multi-dimensional (`[][]`) arrays anywhere in `src/`
- No action history or audit trail for user operations

#### After
- Added **2D Array Courtroom Timetable Matrix** (`buildTimetableMatrix()` → `String[rooms][MAX_DAILY_SLOTS]` + `formatTimetableGrid()`) rendered in **Option 7** showing `[FREE]` vs booked case IDs
- Added **Recent Activity Log** (`ArrayDeque<String>` capped at 50 entries + `LinkedHashMap<String, String>` tracking latest action per entity) in **Option 13**

---

### Slide 6: Generics & Java Stream API

#### Before
- Only **1** `.stream()` call in the entire project (`Main.java` line 81)
- No `map()`, `sorted()`, `distinct()`, `skip()`, `limit()`, or bounded generics (`<? extends ...>`)
- No case search, filtering, or pagination
- `getFormattedStatistics()` used manual `for` loops

#### After
- Created generic **`PageResult<T>`** with Stream `skip()`/`limit()` pagination and `averageUrgencyScore(List<? extends Case>)`
- Added **Option 10 (`Search & Filter Cases`)**: multi-criteria Stream pipeline (keyword, type, priority, status) + `getDistinctActiveCaseTypes()`
- Rewrote `getFormattedStatistics()` using Stream `filter().count()`, `mapToInt()`, and `averageUrgencyScore()`, adding `Completed`, `Cancelled`, and `Avg Urgency`

---

### Slide 7: File I/O, CSV Persistence & `StreamTokenizer`

#### Before
- Only wrote/read `data/schedule_export.txt` via `FileOutputStream` / `FileInputStream`
- No `FileReader` / `FileWriter`, no CSV import/export, and no `StreamTokenizer` usage
- No way to persist added cases, judges, or courtrooms locally without MySQL

#### After
- Added **CSV export/import** (`FileWriter` / `FileReader` with quoted-field escaping/parsing) for `judges.csv`, `courtrooms.csv`, `cases.csv`, and `schedules.csv`
- `saveData()` writes TXT + CSV + MySQL; `loadData()` loads MySQL or falls back to CSV automatically
- Added **`StreamTokenizer` batch docket loader** (`importCasesWithTokenizer()`) supporting `#` comments and quoted titles via **Option 12**

---

### Slide 8: Concurrency Lifecycle & Automated Testing

#### Before
- `CourtroomWorker` pre-filled `CaseDocketQueue` in its constructor, so producer and consumer threads never coordinated via `wait()`/`notifyAll()` during live simulation
- No daemon monitor, no `Thread.State` tracing, and no `interrupt()` cancellation
- `SimulatorTest` had 13 tests; `run.bat`/`run.sh` lacked `--test` mode and `-encoding UTF-8`

#### After
- Live **`Thread-Clerk-Producer`** feeds hearings into `CaseDocketQueue` while **`CourtroomWorker`** consumers block on `wait()` and wake on `notifyAll()`
- **`Daemon-Thread-Monitor`** (`setDaemon(true)`) prints live `Thread.State` (`NEW`, `RUNNABLE`, `TIMED_WAITING`, `TERMINATED`)
- Non-blocking `Enter` key calls `interrupt()` on active threads for early adjournment
- **`SimulatorTest` expanded to 19/19 passing tests** (Tests 14–19 cover Strategy, CRUD, 2D Grid, Stream Pagination, CSV, and `StreamTokenizer`); `run.bat --test` and `./run.sh --test` added
