package com.parking.model;

import java.time.LocalDateTime;

/**
 * Sự cố an ninh, vi phạm đỗ xe hoặc sai lệch đối soát trong Trung tâm Giám sát (Incident Center).
 */
public class Incident {
    public enum Severity {
        INFO("Thông tin"),
        WARNING("Cảnh báo"),
        CRITICAL("Khẩn cấp");

        private final String displayName;

        Severity(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }
    }

    private final long incidentId;
    private final LocalDateTime timestamp;
    private final String type;
    private final Severity severity;
    private final String spotId;
    private final String licensePlate;
    private final String description;
    private boolean resolved;
    private String resolutionNote;

    public Incident(long incidentId,
                    LocalDateTime timestamp,
                    String type,
                    Severity severity,
                    String spotId,
                    String licensePlate,
                    String description,
                    boolean resolved,
                    String resolutionNote) {
        this.incidentId = incidentId;
        this.timestamp = timestamp;
        this.type = type;
        this.severity = severity != null ? severity : Severity.WARNING;
        this.spotId = spotId;
        this.licensePlate = licensePlate;
        this.description = description;
        this.resolved = resolved;
        this.resolutionNote = resolutionNote;
    }

    public long getIncidentId() { return incidentId; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public String getType() { return type; }
    public Severity getSeverity() { return severity; }
    public String getSpotId() { return spotId; }
    public String getLicensePlate() { return licensePlate; }
    public String getDescription() { return description; }
    public boolean isResolved() { return resolved; }
    public String getResolutionNote() { return resolutionNote; }

    public void resolve(String note) {
        this.resolved = true;
        this.resolutionNote = note;
    }
}
