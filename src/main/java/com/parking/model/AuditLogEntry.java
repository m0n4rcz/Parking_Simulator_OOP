package com.parking.model;

import java.time.LocalDateTime;

/**
 * Bản ghi nhật ký kiểm toán bất biến (AuditLog) chống thất thoát nội bộ.
 * Mọi thao tác nhạy cảm (mở khóa Vehicle Lock cưỡng bức, miễn phí tay, bảo trì ô, đổi giá) đều phải ghi lại.
 */
public class AuditLogEntry {
    private final long logId;
    private final LocalDateTime timestamp;
    private final OperatorRole role;
    private final String action;
    private final String target;
    private final String reason;

    public AuditLogEntry(long logId,
                         LocalDateTime timestamp,
                         OperatorRole role,
                         String action,
                         String target,
                         String reason) {
        this.logId = logId;
        this.timestamp = timestamp;
        this.role = role != null ? role : OperatorRole.OPERATOR;
        this.action = action;
        this.target = target;
        this.reason = reason;
    }

    public long getLogId() { return logId; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public OperatorRole getRole() { return role; }
    public String getAction() { return action; }
    public String getTarget() { return target; }
    public String getReason() { return reason; }
}
