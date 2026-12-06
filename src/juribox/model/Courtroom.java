package juribox.model;

import java.util.Objects;

/*
  Module: Infrastructure & Courtroom Capacity Management
  Member: Yash
  Date: 14 November 2026
  Topic: Inheritance from SchedulableResource, High-Security & Bench Tier Modeling
 */
public class Courtroom extends SchedulableResource {
    private String courtroomId;
    private String roomName;
    private boolean highSecurity;
    private String jurisdictionZone;
    private boolean higherBench;

    public Courtroom(String courtroomId, String roomName, boolean highSecurity) {
        this(courtroomId, roomName, highSecurity, "Central", false);
    }

    public Courtroom(String courtroomId, String roomName, boolean highSecurity,
                     String jurisdictionZone, boolean higherBench) {
        super();
        if (courtroomId == null || courtroomId.trim().isEmpty()) {
            throw new IllegalArgumentException("Courtroom ID cannot be null or empty.");
        }
        if (roomName == null || roomName.trim().isEmpty()) {
            throw new IllegalArgumentException("Room name cannot be null or empty.");
        }
        this.courtroomId = courtroomId.trim().toUpperCase();
        this.roomName = roomName.trim();
        this.highSecurity = highSecurity;
        this.jurisdictionZone = (jurisdictionZone != null && !jurisdictionZone.trim().isEmpty())
                ? jurisdictionZone.trim() : "Central";
        this.higherBench = higherBench;
    }

    public String getCourtroomId() {
        return courtroomId;
    }

    public String getRoomName() {
        return roomName;
    }

    public void setRoomName(String roomName) {
        if (roomName != null && !roomName.trim().isEmpty()) {
            this.roomName = roomName.trim();
        }
    }

    public boolean isHighSecurity() {
        return highSecurity;
    }

    public void setHighSecurity(boolean highSecurity) {
        this.highSecurity = highSecurity;
    }

    public String getJurisdictionZone() {
        return jurisdictionZone;
    }

    public void setJurisdictionZone(String jurisdictionZone) {
        if (jurisdictionZone != null && !jurisdictionZone.trim().isEmpty()) {
            this.jurisdictionZone = jurisdictionZone.trim();
        }
    }

    public boolean isHigherBench() {
        return higherBench;
    }

    public void setHigherBench(boolean higherBench) {
        this.higherBench = higherBench;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Courtroom courtroom = (Courtroom) o;
        return Objects.equals(courtroomId, courtroom.courtroomId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(courtroomId);
    }

    @Override
    public String toString() {
        return String.format("[%s] %-20s | High Security: %-3s | Zone: %-8s | Active Cases: %d",
                courtroomId, roomName, (highSecurity ? "Yes" : "No"), jurisdictionZone, assignedScheduleIds.size());
    }
}
