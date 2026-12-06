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

