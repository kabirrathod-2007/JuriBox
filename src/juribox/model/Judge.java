package juribox.model;

import juribox.model.Case.CaseType;

import java.util.Objects;

/*
  Module: Judicial Resource Modeling & Availability Management
  Member: Yash
  Date: 14 November 2026
  Topic: Inheritance from SchedulableResource, Domain Specialization & Encapsulation
 */
public class Judge extends SchedulableResource {
    private String judgeId;
    private String name;
    private CaseType specialization;

    public Judge(String judgeId, String name, CaseType specialization) {
        super();
        if (judgeId == null || judgeId.trim().isEmpty()) {
            throw new IllegalArgumentException("Judge ID cannot be null or empty.");
        }
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("Judge name cannot be null or empty.");
        }
        this.judgeId = judgeId.trim().toUpperCase();
        this.name = name.trim();
        this.specialization = Objects.requireNonNull(specialization, "Specialization cannot be null.");
    }

    public String getJudgeId() {
        return judgeId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        if (name != null && !name.trim().isEmpty()) {
            this.name = name.trim();
        }
    }

    public CaseType getSpecialization() {
        return specialization;
    }

    public void setSpecialization(CaseType specialization) {
        this.specialization = Objects.requireNonNull(specialization, "Specialization cannot be null.");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Judge judge = (Judge) o;
        return Objects.equals(judgeId, judge.judgeId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(judgeId);
    }

    @Override
    public String toString() {
        return String.format("[%s] %-24s | Specialization: %-9s | Active Cases: %d",
                judgeId, name, specialization.getDisplayName(), assignedScheduleIds.size());
    }
}
