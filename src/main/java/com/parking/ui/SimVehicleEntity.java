package com.parking.ui;

import com.parking.model.CustomerType;
import com.parking.model.SpotSize;
import com.parking.model.Vehicle;

import java.awt.geom.Point2D;
import java.util.ArrayDeque;
import java.util.Queue;

/**
 * Thực thể phương tiện vật lý di chuyển trên màn hình mô phỏng Digital Twin 2D.
 * Thể hiện trọn vẹn vòng đời trực quan: Xếp hàng cổng vào -> Quét LPR/Thẻ -> Lái vào ô -> Hạ khóa/Quẹt sạc -> Rời bãi -> Ra cổng.
 */
public class SimVehicleEntity {
    public enum Phase {
        APPROACHING_ENTRY,
        AT_ENTRY_SCAN,
        DRIVING_TO_SPOT,
        AT_SPOT_ACTION,
        DONE_PARKED,
        DRIVING_TO_EXIT,
        AT_EXIT_SCAN,
        EXITING_OUT,
        REJECTED_UTURN,
        FINISHED
    }

    private final long entityId;
    private final Vehicle vehicle;
    private final CustomerType customerType;
    private final String cardId;
    private final String bookingCode;
    private final boolean entering;
    private final boolean useResidentLane;
    private final boolean simulateRogue;
    private boolean forceLockTest;

    private Phase phase;
    private double x;
    private double y;
    private double angleRad;
    private double speedPxPerFrame = 5.2;
    private int pauseFramesRemaining = 0;

    private int targetFloor = 1;
    private String targetSpotId;
    private String actionBubble;
    private boolean bubbleAlert;
    private boolean gateApproved;

    private final Queue<Point2D.Double> waypoints = new ArrayDeque<>();

    public SimVehicleEntity(long entityId,
                            Vehicle vehicle,
                            CustomerType customerType,
                            String cardId,
                            String bookingCode,
                            boolean entering,
                            boolean useResidentLane,
                            boolean simulateRogue,
                            double startX,
                            double startY) {
        this.entityId = entityId;
        this.vehicle = vehicle;
        this.customerType = customerType != null ? customerType : CustomerType.TRANSIENT;
        this.cardId = cardId;
        this.bookingCode = bookingCode;
        this.entering = entering;
        this.useResidentLane = useResidentLane;
        this.simulateRogue = simulateRogue;
        this.x = startX;
        this.y = startY;
        this.phase = entering ? Phase.APPROACHING_ENTRY : Phase.DRIVING_TO_EXIT;
    }

    public long getEntityId() { return entityId; }
    public Vehicle getVehicle() { return vehicle; }
    public CustomerType getCustomerType() { return customerType; }
    public String getCardId() { return cardId; }
    public String getBookingCode() { return bookingCode; }
    public boolean isEntering() { return entering; }
    public boolean isUseResidentLane() { return useResidentLane; }
    public boolean isSimulateRogue() { return simulateRogue; }
    public boolean isForceLockTest() { return forceLockTest; }
    public void setForceLockTest(boolean forceLockTest) { this.forceLockTest = forceLockTest; }

    public Phase getPhase() { return phase; }
    public void setPhase(Phase phase) { this.phase = phase; }

    public double getX() { return x; }
    public double getY() { return y; }
    public void setPosition(double x, double y) { this.x = x; this.y = y; }
    public double getAngleRad() { return angleRad; }
    public void setAngleRad(double angleRad) { this.angleRad = angleRad; }
    public double getSpeedPxPerFrame() { return speedPxPerFrame; }
    public void setSpeedPxPerFrame(double speed) { this.speedPxPerFrame = speed; }

    public int getPauseFramesRemaining() { return pauseFramesRemaining; }
    public void setPauseFramesRemaining(int frames) { this.pauseFramesRemaining = Math.max(0, frames); }

    public int getTargetFloor() { return targetFloor; }
    public void setTargetFloor(int targetFloor) { this.targetFloor = targetFloor; }

    public String getTargetSpotId() { return targetSpotId; }
    public void setTargetSpotId(String targetSpotId) { this.targetSpotId = targetSpotId; }

    public String getActionBubble() { return actionBubble; }
    public boolean isBubbleAlert() { return bubbleAlert; }
    public void setActionBubble(String text, boolean alert) {
        this.actionBubble = text;
        this.bubbleAlert = alert;
    }

    public boolean isGateApproved() { return gateApproved; }
    public void setGateApproved(boolean gateApproved) { this.gateApproved = gateApproved; }

    public void clearWaypoints() {
        waypoints.clear();
    }

    public void addWaypoint(double wx, double wy) {
        waypoints.add(new Point2D.Double(wx, wy));
    }

    public boolean hasWaypoints() {
        return !waypoints.isEmpty();
    }

    public SpotSize getSize() {
        return vehicle.requiredSize();
    }

    /**
     * Di chuyển xe 1 bước hướng tới waypoint kế tiếp; trả true nếu đã đi hết đường.
     */
    public boolean stepMovement(double speedMultiplier) {
        if (pauseFramesRemaining > 0) {
            pauseFramesRemaining--;
            return false;
        }
        Point2D.Double next = waypoints.peek();
        if (next == null) {
            return true;
        }
        double dx = next.x - x;
        double dy = next.y - y;
        double dist = Math.hypot(dx, dy);
        double step = speedPxPerFrame * Math.max(0.8, speedMultiplier);
        if (dist <= step) {
            x = next.x;
            y = next.y;
            waypoints.poll();
            return waypoints.isEmpty();
        }
        angleRad = Math.atan2(dy, dx);
        x += (dx / dist) * step;
        y += (dy / dist) * step;
        return false;
    }
}
