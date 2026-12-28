package com.parking.data;

import com.parking.model.AuditLogEntry;
import com.parking.model.BlacklistEntry;
import com.parking.model.CustomerType;
import com.parking.model.Incident;
import com.parking.model.OperatorRole;
import com.parking.model.ParkingSession;
import com.parking.model.ParkingSpot;
import com.parking.model.PaymentMethod;
import com.parking.model.Reservation;
import com.parking.model.SessionState;
import com.parking.model.SpotSize;
import com.parking.model.SpotStatus;
import com.parking.model.SpotZoneType;
import com.parking.model.Subscription;
import com.parking.model.Vehicle;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Cài đặt SQLite đầy đủ gồm 7 bảng nghiệp vụ (spots, sessions, subscriptions, reservations,
 * blacklist, incidents, audit_logs) kèm cơ chế tự động migrate từ DB phiên bản cũ.
 */
public class SqliteSessionRepository implements SessionRepository {

    @Override
    public void initDatabase() {
        try {
            DatabaseManager.enableWAL();

            try (Connection connection = DatabaseManager.getConnection();
                 Statement statement = connection.createStatement()) {

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS spots (
                        spot_id TEXT PRIMARY KEY,
                        floor INTEGER NOT NULL,
                        size TEXT NOT NULL,
                        zone_type TEXT NOT NULL DEFAULT 'STANDARD',
                        status TEXT NOT NULL DEFAULT 'AVAILABLE',
                        has_floor_lock INTEGER NOT NULL DEFAULT 0,
                        has_ev_charger INTEGER NOT NULL DEFAULT 0,
                        has_pgs_camera INTEGER NOT NULL DEFAULT 0,
                        ev_fast_dc INTEGER NOT NULL DEFAULT 0,
                        dedicated_plate TEXT
                    )
                """);

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS sessions (
                        session_id INTEGER PRIMARY KEY,
                        license_plate TEXT NOT NULL,
                        vehicle_type TEXT NOT NULL,
                        spot_id TEXT NOT NULL,
                        slot_index INTEGER NOT NULL DEFAULT 0,
                        entry_time TEXT NOT NULL,
                        exit_time TEXT,
                        fee INTEGER,
                        ticket_code TEXT,
                        customer_type TEXT DEFAULT 'TRANSIENT',
                        card_id TEXT,
                        is_electric INTEGER DEFAULT 0,
                        state TEXT DEFAULT 'PARKED',
                        suggested_spot_id TEXT,
                        floor_number INTEGER DEFAULT 1,
                        floor_only_resident INTEGER DEFAULT 0,
                        vehicle_locked INTEGER DEFAULT 0,
                        violation_type TEXT,
                        lost_ticket INTEGER DEFAULT 0,
                        voucher_code TEXT,
                        ev_card_swiped INTEGER DEFAULT 0,
                        ev_start_pct REAL DEFAULT 35.0,
                        ev_current_pct REAL DEFAULT 35.0,
                        ev_kwh REAL DEFAULT 0.0,
                        ev_full_since TEXT,
                        paid_at TEXT,
                        pay_on_foot_amount INTEGER DEFAULT 0,
                        prepaid_deposit INTEGER DEFAULT 0,
                        parking_fee INTEGER DEFAULT 0,
                        ev_fee INTEGER DEFAULT 0,
                        idle_fee INTEGER DEFAULT 0,
                        penalty_fee INTEGER DEFAULT 0,
                        discount_fee INTEGER DEFAULT 0,
                        fee_strategy TEXT,
                        entry_surge_multiplier REAL NOT NULL DEFAULT 1.0,
                        payment_method TEXT DEFAULT 'CASH',
                        fee_breakdown TEXT,
                        FOREIGN KEY (spot_id) REFERENCES spots(spot_id)
                    )
                """);

                // Migrate nếu đang mở lại file parking.db v1 cũ
                migrateLegacyColumns(connection);

                // Drop index v1 cũ nếu còn và dùng index hỗ trợ multi-slot (spot_id, slot_index) + chống trùng biển số active
                statement.execute("DROP INDEX IF EXISTS idx_active_spot");
                statement.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS idx_active_spot_slot
                    ON sessions(spot_id, slot_index)
                    WHERE exit_time IS NULL
                """);
                statement.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS idx_active_plate
                    ON sessions(license_plate)
                    WHERE exit_time IS NULL
                """);

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS subscriptions (
                        sub_id INTEGER PRIMARY KEY,
                        apartment_code TEXT NOT NULL,
                        holder_name TEXT NOT NULL,
                        card_id TEXT NOT NULL UNIQUE,
                        license_plate TEXT NOT NULL,
                        vehicle_type TEXT NOT NULL,
                        is_electric INTEGER NOT NULL DEFAULT 0,
                        customer_type TEXT NOT NULL DEFAULT 'RESIDENT',
                        vehicle_rank INTEGER NOT NULL DEFAULT 1,
                        monthly_fee INTEGER NOT NULL,
                        valid_until TEXT NOT NULL,
                        assigned_spot_id TEXT,
                        vehicle_locked INTEGER NOT NULL DEFAULT 0,
                        active INTEGER NOT NULL DEFAULT 1,
                        monthly_ev_bill INTEGER NOT NULL DEFAULT 0
                    )
                """);

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS reservations (
                        reservation_id INTEGER PRIMARY KEY,
                        booking_code TEXT NOT NULL UNIQUE,
                        license_plate TEXT NOT NULL,
                        vehicle_type TEXT NOT NULL,
                        is_electric INTEGER NOT NULL DEFAULT 0,
                        spot_id TEXT NOT NULL,
                        created_at TEXT NOT NULL,
                        expires_at TEXT NOT NULL,
                        deposit_fee INTEGER NOT NULL DEFAULT 20000,
                        status TEXT NOT NULL DEFAULT 'ACTIVE',
                        FOREIGN KEY (spot_id) REFERENCES spots(spot_id)
                    )
                """);

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS blacklist (
                        license_plate TEXT PRIMARY KEY,
                        reason TEXT NOT NULL,
                        created_at TEXT NOT NULL
                    )
                """);

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS incidents (
                        incident_id INTEGER PRIMARY KEY,
                        timestamp TEXT NOT NULL,
                        type TEXT NOT NULL,
                        severity TEXT NOT NULL,
                        spot_id TEXT,
                        license_plate TEXT,
                        description TEXT NOT NULL,
                        resolved INTEGER NOT NULL DEFAULT 0,
                        resolution_note TEXT
                    )
                """);

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS audit_logs (
                        log_id INTEGER PRIMARY KEY,
                        timestamp TEXT NOT NULL,
                        operator_role TEXT NOT NULL,
                        action TEXT NOT NULL,
                        target TEXT,
                        reason TEXT
                    )
                """);

                statement.execute("""
                    CREATE TABLE IF NOT EXISTS hardware_config (
                        config_key TEXT PRIMARY KEY,
                        config_value TEXT NOT NULL
                    )
                """);
            }

        } catch (SQLException e) {
            throw new IllegalStateException("Cannot initialize database", e);
        }
    }

    private void migrateLegacyColumns(Connection connection) throws SQLException {
        Set<String> spotCols = getTableColumns(connection, "spots");
        try (Statement st = connection.createStatement()) {
            if (!spotCols.contains("zone_type")) {
                st.execute("ALTER TABLE spots ADD COLUMN zone_type TEXT NOT NULL DEFAULT 'STANDARD'");
            }
            if (!spotCols.contains("status")) {
                st.execute("ALTER TABLE spots ADD COLUMN status TEXT NOT NULL DEFAULT 'AVAILABLE'");
            }
            if (!spotCols.contains("has_floor_lock")) {
                st.execute("ALTER TABLE spots ADD COLUMN has_floor_lock INTEGER NOT NULL DEFAULT 0");
            }
            if (!spotCols.contains("has_ev_charger")) {
                st.execute("ALTER TABLE spots ADD COLUMN has_ev_charger INTEGER NOT NULL DEFAULT 0");
            }
            if (!spotCols.contains("has_pgs_camera")) {
                st.execute("ALTER TABLE spots ADD COLUMN has_pgs_camera INTEGER NOT NULL DEFAULT 0");
                st.execute("UPDATE spots SET has_pgs_camera = 1 WHERE floor = 1");
            }
            if (!spotCols.contains("ev_fast_dc")) {
                st.execute("ALTER TABLE spots ADD COLUMN ev_fast_dc INTEGER NOT NULL DEFAULT 0");
            }
            if (!spotCols.contains("dedicated_plate")) {
                st.execute("ALTER TABLE spots ADD COLUMN dedicated_plate TEXT");
            }
        }

        Set<String> sessCols = getTableColumns(connection, "sessions");
        String[][] extraSessionCols = {
                {"slot_index", "INTEGER NOT NULL DEFAULT 0"},
                {"ticket_code", "TEXT"},
                {"customer_type", "TEXT DEFAULT 'TRANSIENT'"},
                {"card_id", "TEXT"},
                {"is_electric", "INTEGER DEFAULT 0"},
                {"state", "TEXT DEFAULT 'PARKED'"},
                {"suggested_spot_id", "TEXT"},
                {"floor_number", "INTEGER DEFAULT 1"},
                {"floor_only_resident", "INTEGER DEFAULT 0"},
                {"vehicle_locked", "INTEGER DEFAULT 0"},
                {"violation_type", "TEXT"},
                {"lost_ticket", "INTEGER DEFAULT 0"},
                {"voucher_code", "TEXT"},
                {"ev_card_swiped", "INTEGER DEFAULT 0"},
                {"ev_start_pct", "REAL DEFAULT 35.0"},
                {"ev_current_pct", "REAL DEFAULT 35.0"},
                {"ev_kwh", "REAL DEFAULT 0.0"},
                {"ev_full_since", "TEXT"},
                {"paid_at", "TEXT"},
                {"pay_on_foot_amount", "INTEGER DEFAULT 0"},
                {"prepaid_deposit", "INTEGER DEFAULT 0"},
                {"parking_fee", "INTEGER DEFAULT 0"},
                {"ev_fee", "INTEGER DEFAULT 0"},
                {"idle_fee", "INTEGER DEFAULT 0"},
                {"penalty_fee", "INTEGER DEFAULT 0"},
                {"discount_fee", "INTEGER DEFAULT 0"},
                {"fee_strategy", "TEXT"},
                {"entry_surge_multiplier", "REAL NOT NULL DEFAULT 1.0"},
                {"payment_method", "TEXT DEFAULT 'CASH'"},
                {"fee_breakdown", "TEXT"}
        };
        try (Statement st = connection.createStatement()) {
            for (String[] col : extraSessionCols) {
                if (!sessCols.contains(col[0])) {
                    st.execute("ALTER TABLE sessions ADD COLUMN " + col[0] + " " + col[1]);
                }
            }
        }
    }

    private Set<String> getTableColumns(Connection connection, String tableName) throws SQLException {
        Set<String> cols = new HashSet<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(" + tableName + ")")) {
            while (rs.next()) {
                cols.add(rs.getString("name"));
            }
        }
        return cols;
    }

    /**
     * Nạp sơ đồ 3 tầng – 60 ô theo kiến trúc Tòa nhà phức hợp (TTTM + Chung cư):
     * - Tầng 1 (20 ô): 12 SMALL (Vãng lai), 4 SMALL EV_CHARGING, 4 MEDIUM RESERVED_BAY (khóa gập)
     * - Tầng 2 (25 ô): 15 MEDIUM MIXED_QUOTA (Quota cư dân + Multi-slot), 5 MEDIUM VIP_DEDICATED (khóa gập), 5 MEDIUM EV_CHARGING
     * - Tầng 3 (15 ô): 10 LARGE STANDARD (Xe lớn & tràn tầng), 5 MEDIUM RESIDENT_ONLY (Riêng cư dân)
     * Nếu DB cũ vẫn là 60 ô STANDARD phẳng và không có phiên active vướng cỡ, tự động nâng cấp metadata phân khu.
     */
    @Override
    public void seedDefaultSpotsIfEmpty() {
        try (Connection connection = DatabaseManager.getConnection()) {
            int count = 0;
            int configuredZones = 0;
            try (Statement st = connection.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM spots")) {
                    if (rs.next()) count = rs.getInt(1);
                }
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM spots WHERE zone_type <> 'STANDARD'")) {
                    if (rs.next()) configuredZones = rs.getInt(1);
                }
            }

            if (count > 0 && configuredZones > 0) {
                return;
            }

            if (count > 0) {
                // Nâng cấp từ DB v1 (tất cả đều STANDARD) sang phân khu phức hợp v2
                upgradeLegacySpotsToComplexLayout(connection);
                return;
            }

            String insertSql = """
                INSERT INTO spots (spot_id, floor, size, zone_type, status, has_floor_lock, has_ev_charger, has_pgs_camera, ev_fast_dc, dedicated_plate)
                VALUES (?, ?, ?, ?, 'AVAILABLE', ?, ?, ?, ?, ?)
            """;

            try (PreparedStatement ps = connection.prepareStatement(insertSql)) {
                // Tầng 1: 20 ô (12 SMALL STANDARD, 4 SMALL EV, 4 MEDIUM RESERVED)
                for (int i = 1; i <= 12; i++) {
                    addSpotBatch(ps, String.format("F1-%02d", i), 1, SpotSize.SMALL, SpotZoneType.STANDARD, false, false, null);
                }
                for (int i = 13; i <= 16; i++) {
                    addSpotBatch(ps, String.format("F1-%02d", i), 1, SpotSize.SMALL, SpotZoneType.EV_CHARGING, false, true, null);
                }
                for (int i = 17; i <= 20; i++) {
                    addSpotBatch(ps, String.format("F1-%02d", i), 1, SpotSize.MEDIUM, SpotZoneType.RESERVED_BAY, true, false, null);
                }

                // Tầng 2: 25 ô (15 MEDIUM MIXED_QUOTA, 5 MEDIUM VIP_DEDICATED, 5 MEDIUM EV_CHARGING)
                for (int i = 1; i <= 15; i++) {
                    addSpotBatch(ps, String.format("F2-%02d", i), 2, SpotSize.MEDIUM, SpotZoneType.MIXED_QUOTA, false, false, null);
                }
                String[] defaultVipPlates = {"30A-888.88", "30E-999.99", "29A-666.66", "30G-777.77", "51G-555.55"};
                for (int i = 16; i <= 20; i++) {
                    addSpotBatch(ps, String.format("F2-%02d", i), 2, SpotSize.MEDIUM, SpotZoneType.VIP_DEDICATED,
                            true, false, defaultVipPlates[i - 16]);
                }
                for (int i = 21; i <= 25; i++) {
                    addSpotBatch(ps, String.format("F2-%02d", i), 2, SpotSize.MEDIUM, SpotZoneType.EV_CHARGING, false, true, null);
                }

                // Tầng 3: 15 ô (10 LARGE STANDARD, 5 MEDIUM RESIDENT_ONLY)
                for (int i = 1; i <= 10; i++) {
                    addSpotBatch(ps, String.format("F3-%02d", i), 3, SpotSize.LARGE, SpotZoneType.STANDARD, false, false, null);
                }
                for (int i = 11; i <= 15; i++) {
                    addSpotBatch(ps, String.format("F3-%02d", i), 3, SpotSize.MEDIUM, SpotZoneType.RESIDENT_ONLY, false, false, null);
                }

                ps.executeBatch();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot seed default parking spots", e);
        }
    }

    private void upgradeLegacySpotsToComplexLayout(Connection connection) throws SQLException {
        String updateSql = """
            UPDATE spots
            SET size = ?, zone_type = ?, has_floor_lock = ?, has_ev_charger = ?, dedicated_plate = ?
            WHERE spot_id = ?
              AND spot_id NOT IN (SELECT spot_id FROM sessions WHERE exit_time IS NULL)
        """;
        try (PreparedStatement ps = connection.prepareStatement(updateSql)) {
            for (int i = 13; i <= 16; i++) {
                addUpdateSpotBatch(ps, SpotSize.SMALL, SpotZoneType.EV_CHARGING, false, true, null, String.format("F1-%02d", i));
            }
            for (int i = 17; i <= 20; i++) {
                addUpdateSpotBatch(ps, SpotSize.MEDIUM, SpotZoneType.RESERVED_BAY, true, false, null, String.format("F1-%02d", i));
            }
            for (int i = 1; i <= 15; i++) {
                addUpdateSpotBatch(ps, SpotSize.MEDIUM, SpotZoneType.MIXED_QUOTA, false, false, null, String.format("F2-%02d", i));
            }
            String[] defaultVipPlates = {"30A-888.88", "30E-999.99", "29A-666.66", "30G-777.77", "51G-555.55"};
            for (int i = 16; i <= 20; i++) {
                addUpdateSpotBatch(ps, SpotSize.MEDIUM, SpotZoneType.VIP_DEDICATED, true, false,
                        defaultVipPlates[i - 16], String.format("F2-%02d", i));
            }
            for (int i = 21; i <= 25; i++) {
                addUpdateSpotBatch(ps, SpotSize.MEDIUM, SpotZoneType.EV_CHARGING, false, true, null, String.format("F2-%02d", i));
            }
            for (int i = 11; i <= 15; i++) {
                addUpdateSpotBatch(ps, SpotSize.MEDIUM, SpotZoneType.RESIDENT_ONLY, false, false, null, String.format("F3-%02d", i));
            }
            ps.executeBatch();
        }
    }

    private void addSpotBatch(PreparedStatement ps, String spotId, int floor, SpotSize size,
                              SpotZoneType zone, boolean lock, boolean ev, String dedicatedPlate) throws SQLException {
        boolean defaultPgsCamera = ev
                || zone == SpotZoneType.EV_CHARGING
                || zone == SpotZoneType.VIP_DEDICATED
                || zone == SpotZoneType.RESERVED_BAY
                || "F2-01".equals(spotId)
                || "F2-02".equals(spotId);
        ps.setString(1, spotId);
        ps.setInt(2, floor);
        ps.setString(3, size.name());
        ps.setString(4, zone.name());
        ps.setInt(5, lock ? 1 : 0);
        ps.setInt(6, ev ? 1 : 0);
        ps.setInt(7, defaultPgsCamera ? 1 : 0);
        ps.setInt(8, 0);
        ps.setString(9, dedicatedPlate);
        ps.addBatch();
    }

    private void addUpdateSpotBatch(PreparedStatement ps, SpotSize size, SpotZoneType zone,
                                    boolean lock, boolean ev, String dedicatedPlate, String spotId) throws SQLException {
        ps.setString(1, size.name());
        ps.setString(2, zone.name());
        ps.setInt(3, lock ? 1 : 0);
        ps.setInt(4, ev ? 1 : 0);
        ps.setString(5, dedicatedPlate);
        ps.setString(6, spotId);
        ps.addBatch();
    }

    @Override
    public void seedDefaultOperationalDataIfEmpty(LocalDateTime now) {
        LocalDateTime base = now != null ? now : LocalDateTime.now();
        try (Connection conn = DatabaseManager.getConnection()) {
            int subCount = 0;
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM subscriptions")) {
                if (rs.next()) subCount = rs.getInt(1);
            }
            if (subCount == 0) {
                List<Subscription> defaults = List.of(
                        // 5 Khách VIP cố định 24/7 gắn với F2-16..F2-20
                        new Subscription(1, "P-3001", "Nguyễn Minh Hoàng (VIP)", "VIP-001", "30A-888.88", "CAR", false, CustomerType.VIP, 1, 3_200_000L, base.plusDays(45), "F2-16", false, true, 0L),
                        new Subscription(2, "P-3002", "Trần Thảo Linh (VIP EV)", "VIP-002", "30E-999.99", "ELECTRIC_CAR", true, CustomerType.VIP, 1, 3_500_000L, base.plusDays(60), "F2-17", false, true, 0L),
                        new Subscription(3, "P-2905", "Lê Quốc Bảo (VIP)", "VIP-003", "29A-666.66", "CAR", false, CustomerType.VIP, 1, 3_200_000L, base.plusDays(30), "F2-18", false, true, 0L),
                        new Subscription(4, "P-2801", "Phạm Gia Huy (VIP)", "VIP-004", "30G-777.77", "CAR", false, CustomerType.VIP, 1, 3_200_000L, base.plusDays(90), "F2-19", false, true, 0L),
                        new Subscription(5, "P-2702", "Đặng Ngọc Anh (VIP)", "VIP-005", "51G-555.55", "CAR", false, CustomerType.VIP, 1, 3_200_000L, base.plusDays(25), "F2-20", false, true, 0L),
                        // Cư dân vé tháng (Ô tô xăng, Ô tô điện, Xe máy, Xe thứ 2 cùng căn hộ, và 1 hợp đồng hết hạn để test!)
                        new Subscription(6, "A-1205", "Vũ Đức Mạnh", "RES-A1205-1", "30A-120.51", "CAR", false, CustomerType.RESIDENT, 1, 1_400_000L, base.plusDays(20), null, false, true, 0L),
                        new Subscription(7, "A-1205", "Vũ Đức Mạnh (Xe 2)", "RES-A1205-2", "30F-120.52", "CAR", false, CustomerType.RESIDENT, 2, 2_000_000L, base.plusDays(20), null, false, true, 0L),
                        new Subscription(8, "A-1508", "Ngô Thanh Hà (EV)", "RES-A1508", "30E-150.88", "ELECTRIC_CAR", true, CustomerType.RESIDENT, 1, 1_400_000L, base.plusDays(35), null, false, true, 0L),
                        new Subscription(9, "B-0802", "Hoàng Tuấn Kiệt", "RES-B0802", "29A-802.19", "CAR", false, CustomerType.RESIDENT, 1, 1_400_000L, base.plusDays(15), null, false, true, 0L),
                        new Subscription(10, "B-1104", "Bùi Mai Phương (EV)", "RES-B1104", "30K-110.44", "ELECTRIC_CAR", true, CustomerType.RESIDENT, 1, 1_400_000L, base.plusDays(40), null, false, true, 0L),
                        new Subscription(11, "C-0603", "Đỗ Quang Vinh", "RES-C0603", "29B1-603.22", "MOTORCYCLE", false, CustomerType.RESIDENT, 1, 120_000L, base.plusDays(25), null, false, true, 0L),
                        new Subscription(12, "C-0901", "Lý Minh Thư (Xe máy EV)", "RES-C0901", "29M1-901.18", "ELECTRIC_MOTORCYCLE", true, CustomerType.RESIDENT, 1, 120_000L, base.plusDays(28), null, false, true, 0L),
                        new Subscription(13, "C-1402", "Trịnh Văn Sơn (Hết hạn)", "RES-C1402", "30A-402.99", "CAR", false, CustomerType.RESIDENT, 1, 1_400_000L, base.minusDays(5), null, false, true, 0L)
                );
                for (Subscription sub : defaults) {
                    saveSubscription(sub);
                }
            }

            int blCount = 0;
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM blacklist")) {
                if (rs.next()) blCount = rs.getInt(1);
            }
            if (blCount == 0) {
                addToBlacklist(new BlacklistEntry("30A-000.99", "Từng cố tình vượt barie & nợ phí gửi xe", base.minusDays(10)));
                addToBlacklist(new BlacklistEntry("29H-404.04", "Đỗ chắn lối thoát hiểm PCCC nhiều lần", base.minusDays(3)));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot seed default operational data", e);
        }
    }

    @Override
    public List<ParkingSpot> loadAllSpots() {
        List<ParkingSpot> spots = new ArrayList<>();
        String sql = """
            SELECT spot_id, floor, size, zone_type, status, has_floor_lock, has_ev_charger, has_pgs_camera, ev_fast_dc, dedicated_plate
            FROM spots
            ORDER BY floor, spot_id
        """;

        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                SpotZoneType zone = parseEnum(SpotZoneType.class, rs.getString("zone_type"), SpotZoneType.STANDARD);
                ParkingSpot spot = new ParkingSpot(
                        rs.getString("spot_id"),
                        rs.getInt("floor"),
                        SpotSize.valueOf(rs.getString("size")),
                        zone,
                        rs.getInt("has_floor_lock") == 1,
                        rs.getInt("has_ev_charger") == 1,
                        rs.getString("dedicated_plate"),
                        rs.getInt("has_pgs_camera") == 1,
                        rs.getInt("ev_fast_dc") == 1
                );
                SpotStatus savedStatus = parseEnum(SpotStatus.class, rs.getString("status"), SpotStatus.AVAILABLE);
                if (savedStatus == SpotStatus.MAINTENANCE) {
                    spot.setMaintenance(true);
                } else if (savedStatus == SpotStatus.ECO_SHUTDOWN) {
                    spot.setEcoShutdown(true);
                }
                spots.add(spot);
            }

        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load parking spots", e);
        }
        return spots;
    }

    @Override
    public void updateSpotState(ParkingSpot spot) {
        String sql = """
            UPDATE spots
            SET zone_type = ?, status = ?, has_floor_lock = ?, has_ev_charger = ?,
                has_pgs_camera = ?, ev_fast_dc = ?, dedicated_plate = ?
            WHERE spot_id = ?
        """;
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, spot.getZoneType().name());
            ps.setString(2, spot.getStatus().name());
            ps.setInt(3, spot.hasFloorLock() ? 1 : 0);
            ps.setInt(4, spot.hasEvCharger() ? 1 : 0);
            ps.setInt(5, spot.hasPgsCamera() ? 1 : 0);
            ps.setInt(6, spot.isEvFastDcCharger() ? 1 : 0);
            ps.setString(7, spot.getDedicatedPlate());
            ps.setString(8, spot.getSpotId());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot update spot state", e);
        }
    }

    @Override
    public void save(ParkingSession session) {
        save(session, 0);
    }

    @Override
    public void save(ParkingSession session, int slotIndex) {
        String sql = """
            INSERT INTO sessions (
                session_id, license_plate, vehicle_type, spot_id, slot_index,
                entry_time, exit_time, fee, ticket_code, customer_type,
                card_id, is_electric, state, suggested_spot_id, floor_number,
                floor_only_resident, vehicle_locked, violation_type, lost_ticket,
                voucher_code, ev_card_swiped, ev_start_pct, ev_current_pct,
                ev_kwh, ev_full_since, paid_at, pay_on_foot_amount, prepaid_deposit,
                parking_fee, ev_fee, idle_fee, penalty_fee, discount_fee,
                fee_strategy, entry_surge_multiplier, payment_method, fee_breakdown
            )
            VALUES (?,?,?,?,?, ?,?,?,?,?, ?,?,?,?,?, ?,?,?,?, ?,?,?,?, ?,?,?,?,?, ?,?,?,?,?, ?,?,?,?)
        """;

        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setLong(1, session.getSessionId());
            ps.setString(2, session.getLicensePlate());
            ps.setString(3, session.getVehicleType());
            ps.setString(4, session.getSpotId());
            ps.setInt(5, Math.max(0, slotIndex));
            ps.setString(6, session.getEntryTime().toString());
            ps.setString(7, session.getExitTime() != null ? session.getExitTime().toString() : null);
            ps.setObject(8, session.getFee());
            ps.setString(9, session.getTicketCode());
            ps.setString(10, session.getCustomerType().name());
            ps.setString(11, session.getCardId());
            ps.setInt(12, session.isElectric() ? 1 : 0);
            ps.setString(13, session.getState().name());
            ps.setString(14, session.getSuggestedSpotId());
            ps.setInt(15, session.getFloorNumber());
            ps.setInt(16, session.isFloorOnlyResident() ? 1 : 0);
            ps.setInt(17, session.isVehicleLocked() ? 1 : 0);
            ps.setString(18, session.getViolationType());
            ps.setInt(19, session.isLostTicket() ? 1 : 0);
            ps.setString(20, session.getVoucherCode());
            ps.setInt(21, session.isEvCardSwiped() ? 1 : 0);
            ps.setDouble(22, session.getEvStartBatteryPct());
            ps.setDouble(23, session.getEvCurrentBatteryPct());
            ps.setDouble(24, session.getEvKwhDelivered());
            ps.setString(25, session.getEvFullSince() != null ? session.getEvFullSince().toString() : null);
            ps.setString(26, session.getPaidAt() != null ? session.getPaidAt().toString() : null);
            ps.setLong(27, session.getPayOnFootPaidAmount());
            ps.setLong(28, session.getPrepaidDeposit());
            ps.setLong(29, session.getParkingFee());
            ps.setLong(30, session.getEvFee());
            ps.setLong(31, session.getIdleFee());
            ps.setLong(32, session.getPenaltyFee());
            ps.setLong(33, session.getDiscountFee());
            ps.setString(34, session.getFeeStrategyName());
            ps.setDouble(35, session.getEntrySurgeMultiplier());
            ps.setString(36, session.getPaymentMethod().name());
            ps.setString(37, session.getFeeBreakdown());

            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save parking session", e);
        }
    }

    @Override
    public void updateActiveSession(ParkingSession session) {
        String sql = """
            UPDATE sessions
            SET spot_id = ?, slot_index = ?, state = ?, floor_number = ?, vehicle_locked = ?,
                violation_type = ?, lost_ticket = ?, voucher_code = ?,
                ev_card_swiped = ?, ev_current_pct = ?, ev_kwh = ?, ev_full_since = ?,
                paid_at = ?, pay_on_foot_amount = ?, payment_method = ?
            WHERE session_id = ? AND exit_time IS NULL
        """;
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, session.getSpotId());
            ps.setInt(2, session.getSlotIndex());
            ps.setString(3, session.getState().name());
            ps.setInt(4, session.getFloorNumber());
            ps.setInt(5, session.isVehicleLocked() ? 1 : 0);
            ps.setString(6, session.getViolationType());
            ps.setInt(7, session.isLostTicket() ? 1 : 0);
            ps.setString(8, session.getVoucherCode());
            ps.setInt(9, session.isEvCardSwiped() ? 1 : 0);
            ps.setDouble(10, session.getEvCurrentBatteryPct());
            ps.setDouble(11, session.getEvKwhDelivered());
            ps.setString(12, session.getEvFullSince() != null ? session.getEvFullSince().toString() : null);
            ps.setString(13, session.getPaidAt() != null ? session.getPaidAt().toString() : null);
            ps.setLong(14, session.getPayOnFootPaidAmount());
            ps.setString(15, session.getPaymentMethod().name());
            ps.setLong(16, session.getSessionId());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot update active session", e);
        }
    }

    @Override
    public void update(ParkingSession session) {
        if (session.isActive() || session.getExitTime() == null || session.getFee() == null) {
            throw new IllegalArgumentException("Session must be completed before updating");
        }

        String sql = """
            UPDATE sessions
            SET exit_time = ?, fee = ?, state = 'COMPLETED',
                vehicle_locked = 0, violation_type = ?, lost_ticket = ?, voucher_code = ?,
                ev_card_swiped = ?, ev_current_pct = ?, ev_kwh = ?, ev_full_since = ?,
                paid_at = ?, pay_on_foot_amount = ?, parking_fee = ?, ev_fee = ?, idle_fee = ?, penalty_fee = ?,
                discount_fee = ?, fee_strategy = ?, payment_method = ?, fee_breakdown = ?
            WHERE session_id = ? AND exit_time IS NULL
        """;

        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {

            ps.setString(1, session.getExitTime().toString());
            ps.setLong(2, session.getFee());
            ps.setString(3, session.getViolationType());
            ps.setInt(4, session.isLostTicket() ? 1 : 0);
            ps.setString(5, session.getVoucherCode());
            ps.setInt(6, session.isEvCardSwiped() ? 1 : 0);
            ps.setDouble(7, session.getEvCurrentBatteryPct());
            ps.setDouble(8, session.getEvKwhDelivered());
            ps.setString(9, session.getEvFullSince() != null ? session.getEvFullSince().toString() : null);
            ps.setString(10, session.getPaidAt() != null ? session.getPaidAt().toString() : null);
            ps.setLong(11, session.getPayOnFootPaidAmount());
            ps.setLong(12, session.getParkingFee());
            ps.setLong(13, session.getEvFee());
            ps.setLong(14, session.getIdleFee());
            ps.setLong(15, session.getPenaltyFee());
            ps.setLong(16, session.getDiscountFee());
            ps.setString(17, session.getFeeStrategyName());
            ps.setString(18, session.getPaymentMethod().name());
            ps.setString(19, session.getFeeBreakdown());
            ps.setLong(20, session.getSessionId());

            int rows = ps.executeUpdate();
            if (rows == 0) {
                throw new IllegalStateException("No active session found with ID " + session.getSessionId());
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot update parking session", e);
        }
    }

    @Override
    public Optional<ParkingSession> findActiveSessionBySpotId(String spotId) {
        List<ParkingSession> list = findActiveSessionsBySpotId(spotId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    @Override
    public List<ParkingSession> findActiveSessionsBySpotId(String spotId) {
        List<ParkingSession> list = new ArrayList<>();
        String sql = """
            SELECT * FROM sessions
            WHERE spot_id = ? AND exit_time IS NULL
            ORDER BY slot_index, entry_time
        """;
        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, spotId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapSession(rs));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot find active sessions by spot ID", e);
        }
        return list;
    }

    @Override
    public Optional<ParkingSession> findActiveSessionByLicensePlate(String licensePlate) {
        if (licensePlate == null || licensePlate.isBlank()) {
            return Optional.empty();
        }
        String display = Vehicle.normalizeDisplayPlate(licensePlate);
        String sql = "SELECT * FROM sessions WHERE license_plate = ? AND exit_time IS NULL";
        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, display);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapSession(rs));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot find active session by license plate", e);
        }
        // Fallback so khớp theo canonicalPlate (bỏ dấu chấm/gạch ngang, VD: "30A12345" khớp "30A-123.45")
        String canonical = Vehicle.canonicalPlate(licensePlate);
        for (ParkingSession active : findAllActiveSessions()) {
            if (Vehicle.canonicalPlate(active.getLicensePlate()).equals(canonical)) {
                return Optional.of(active);
            }
        }
        return Optional.empty();
    }

    @Override
    public List<ParkingSession> findAllActiveSessions() {
        return executeSessionQuery("SELECT * FROM sessions WHERE exit_time IS NULL ORDER BY entry_time");
    }

    @Override
    public List<ParkingSession> findHistorySessions(int limit) {
        if (limit <= 0) {
            return new ArrayList<>();
        }
        String sql = "SELECT * FROM sessions WHERE exit_time IS NOT NULL ORDER BY exit_time DESC LIMIT ?";
        List<ParkingSession> sessions = new ArrayList<>();
        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    sessions.add(mapSession(rs));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load parking history", e);
        }
        return sessions;
    }

    @Override
    public long findMaxSessionId() {
        String sql = "SELECT COALESCE(MAX(session_id), 0) FROM sessions";
        try (Connection conn = DatabaseManager.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot query max session_id", e);
        }
    }

    @Override
    public Optional<LocalDateTime> findLatestPersistedTimestamp() {
        String sql = """
            SELECT ts FROM (
                SELECT entry_time AS ts FROM sessions
                UNION ALL SELECT exit_time FROM sessions WHERE exit_time IS NOT NULL
                UNION ALL SELECT paid_at FROM sessions WHERE paid_at IS NOT NULL
                UNION ALL SELECT ev_full_since FROM sessions WHERE ev_full_since IS NOT NULL
                UNION ALL SELECT created_at FROM reservations
            )
            WHERE ts IS NOT NULL
        """;
        LocalDateTime latest = null;
        try (Connection conn = DatabaseManager.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String raw = rs.getString(1);
                if (raw != null && !raw.isBlank()) {
                    try {
                        LocalDateTime parsed = LocalDateTime.parse(raw);
                        if (latest == null || parsed.isAfter(latest)) {
                            latest = parsed;
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot query latest persisted timestamp", e);
        }
        return Optional.ofNullable(latest);
    }

    @Override
    public HistoricalStatsSummary getHistoricalStatsSummary() {
        String sql = """
            SELECT customer_type, entry_time, exit_time, fee, ev_fee, idle_fee, penalty_fee, discount_fee, ev_kwh, payment_method
            FROM sessions
            WHERE exit_time IS NOT NULL
        """;
        long totalRevenue = 0L;
        long totalEvRev = 0L;
        long totalPenalty = 0L;
        long totalDiscount = 0L;
        long noShowDepositRev = 0L;
        int served = 0;
        long totalMinutes = 0L;
        double totalKwh = 0.0;
        long totalGateway = 0L;
        LocalDateTime earliestEntry = null;
        LocalDateTime latestExit = null;
        Map<CustomerType, Long> byType = new EnumMap<>(CustomerType.class);

        try (Connection conn = DatabaseManager.getConnection();
             Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery(sql)) {
                while (rs.next()) {
                    served++;
                    CustomerType ct = parseEnum(CustomerType.class, rs.getString("customer_type"), CustomerType.TRANSIENT);
                    long fee = rs.getLong("fee");
                    long evFee = rs.getLong("ev_fee");
                    long idleFee = rs.getLong("idle_fee");
                    long penalty = rs.getLong("penalty_fee");
                    long discount = rs.getLong("discount_fee");
                    double kwh = rs.getDouble("ev_kwh");
                    PaymentMethod pm = parseEnum(PaymentMethod.class, rs.getString("payment_method"), PaymentMethod.CASH);

                    totalRevenue += fee;
                    totalEvRev += (evFee + idleFee);
                    totalPenalty += penalty;
                    totalDiscount += discount;
                    totalKwh += kwh;
                    totalGateway += Math.round(fee * pm.getGatewayFeeRate());
                    byType.merge(ct, fee, Long::sum);

                    LocalDateTime entry = LocalDateTime.parse(rs.getString("entry_time"));
                    LocalDateTime exit = LocalDateTime.parse(rs.getString("exit_time"));
                    if (earliestEntry == null || entry.isBefore(earliestEntry)) {
                        earliestEntry = entry;
                    }
                    if (latestExit == null || exit.isAfter(latestExit)) {
                        latestExit = exit;
                    }
                    if (!exit.isBefore(entry)) {
                        totalMinutes += Duration.between(entry, exit).toMinutes();
                    }
                }
            }
            // Khôi phục luôn doanh thu cọc No-Show từ bảng reservations
            try (ResultSet rs = st.executeQuery(
                    "SELECT COALESCE(SUM(deposit_fee), 0) FROM reservations WHERE status = 'EXPIRED_NO_SHOW'")) {
                if (rs.next()) {
                    noShowDepositRev = rs.getLong(1);
                    if (noShowDepositRev > 0) {
                        totalRevenue += noShowDepositRev;
                        byType.merge(CustomerType.PRE_BOOKING, noShowDepositRev, Long::sum);
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot summarize historical stats", e);
        }
        double spanHours = 1.0;
        if (earliestEntry != null && latestExit != null && latestExit.isAfter(earliestEntry)) {
            spanHours = Math.max(1.0, Duration.between(earliestEntry, latestExit).toMinutes() / 60.0);
        }
        return new HistoricalStatsSummary(totalRevenue, totalEvRev, totalPenalty, totalDiscount,
                noShowDepositRev, served, totalMinutes, totalKwh, totalGateway, spanHours, byType);
    }

    // --------------------------------------------------- Subscriptions

    @Override
    public List<Subscription> loadAllSubscriptions() {
        List<Subscription> list = new ArrayList<>();
        String sql = "SELECT * FROM subscriptions ORDER BY customer_type DESC, apartment_code, sub_id";
        try (Connection conn = DatabaseManager.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                list.add(new Subscription(
                        rs.getLong("sub_id"),
                        rs.getString("apartment_code"),
                        rs.getString("holder_name"),
                        rs.getString("card_id"),
                        rs.getString("license_plate"),
                        rs.getString("vehicle_type"),
                        rs.getInt("is_electric") == 1,
                        parseEnum(CustomerType.class, rs.getString("customer_type"), CustomerType.RESIDENT),
                        rs.getInt("vehicle_rank"),
                        rs.getLong("monthly_fee"),
                        LocalDateTime.parse(rs.getString("valid_until")),
                        rs.getString("assigned_spot_id"),
                        rs.getInt("vehicle_locked") == 1,
                        rs.getInt("active") == 1,
                        rs.getLong("monthly_ev_bill")
                ));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load subscriptions", e);
        }
        return list;
    }

    @Override
    public void saveSubscription(Subscription sub) {
        String sql = """
            INSERT INTO subscriptions (
                sub_id, apartment_code, holder_name, card_id, license_plate, vehicle_type,
                is_electric, customer_type, vehicle_rank, monthly_fee, valid_until,
                assigned_spot_id, vehicle_locked, active, monthly_ev_bill
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """;
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, sub.getSubId());
            ps.setString(2, sub.getApartmentCode());
            ps.setString(3, sub.getHolderName());
            ps.setString(4, sub.getCardId());
            ps.setString(5, sub.getLicensePlate());
            ps.setString(6, sub.getVehicleType());
            ps.setInt(7, sub.isElectric() ? 1 : 0);
            ps.setString(8, sub.getCustomerType().name());
            ps.setInt(9, sub.getVehicleRank());
            ps.setLong(10, sub.getMonthlyFee());
            ps.setString(11, sub.getValidUntil().toString());
            ps.setString(12, sub.getAssignedSpotId());
            ps.setInt(13, sub.isVehicleLocked() ? 1 : 0);
            ps.setInt(14, sub.isActive() ? 1 : 0);
            ps.setLong(15, sub.getMonthlyEvBillVnd());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save subscription", e);
        }
    }

    @Override
    public void updateSubscription(Subscription sub) {
        String sql = """
            UPDATE subscriptions
            SET valid_until = ?, assigned_spot_id = ?, vehicle_locked = ?, active = ?, monthly_ev_bill = ?
            WHERE sub_id = ?
        """;
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, sub.getValidUntil().toString());
            ps.setString(2, sub.getAssignedSpotId());
            ps.setInt(3, sub.isVehicleLocked() ? 1 : 0);
            ps.setInt(4, sub.isActive() ? 1 : 0);
            ps.setLong(5, sub.getMonthlyEvBillVnd());
            ps.setLong(6, sub.getSubId());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot update subscription", e);
        }
    }

    @Override
    public void deleteSubscription(long subId) {
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM subscriptions WHERE sub_id = ?")) {
            ps.setLong(1, subId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot delete subscription", e);
        }
    }

    // --------------------------------------------------- Reservations

    @Override
    public List<Reservation> loadAllReservations() {
        List<Reservation> list = new ArrayList<>();
        String sql = "SELECT * FROM reservations ORDER BY created_at DESC";
        try (Connection conn = DatabaseManager.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                list.add(new Reservation(
                        rs.getLong("reservation_id"),
                        rs.getString("booking_code"),
                        rs.getString("license_plate"),
                        rs.getString("vehicle_type"),
                        rs.getInt("is_electric") == 1,
                        rs.getString("spot_id"),
                        LocalDateTime.parse(rs.getString("created_at")),
                        LocalDateTime.parse(rs.getString("expires_at")),
                        rs.getLong("deposit_fee"),
                        parseEnum(Reservation.Status.class, rs.getString("status"), Reservation.Status.ACTIVE)
                ));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load reservations", e);
        }
        return list;
    }

    @Override
    public void saveReservation(Reservation r) {
        String sql = """
            INSERT INTO reservations (
                reservation_id, booking_code, license_plate, vehicle_type, is_electric,
                spot_id, created_at, expires_at, deposit_fee, status
            ) VALUES (?,?,?,?,?,?,?,?,?,?)
        """;
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, r.getReservationId());
            ps.setString(2, r.getBookingCode());
            ps.setString(3, r.getLicensePlate());
            ps.setString(4, r.getVehicleType());
            ps.setInt(5, r.isElectric() ? 1 : 0);
            ps.setString(6, r.getSpotId());
            ps.setString(7, r.getCreatedAt().toString());
            ps.setString(8, r.getExpiresAt().toString());
            ps.setLong(9, r.getDepositFee());
            ps.setString(10, r.getStatus().name());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save reservation", e);
        }
    }

    @Override
    public void updateReservation(Reservation r) {
        String sql = "UPDATE reservations SET spot_id = ?, status = ? WHERE reservation_id = ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, r.getSpotId());
            ps.setString(2, r.getStatus().name());
            ps.setLong(3, r.getReservationId());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot update reservation", e);
        }
    }

    // --------------------------------------------------- Blacklist, Incidents, AuditLog

    @Override
    public List<BlacklistEntry> loadBlacklist() {
        List<BlacklistEntry> list = new ArrayList<>();
        String sql = "SELECT * FROM blacklist ORDER BY created_at DESC";
        try (Connection conn = DatabaseManager.getConnection();
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                list.add(new BlacklistEntry(
                        rs.getString("license_plate"),
                        rs.getString("reason"),
                        LocalDateTime.parse(rs.getString("created_at"))
                ));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load blacklist", e);
        }
        return list;
    }

    @Override
    public void addToBlacklist(BlacklistEntry entry) {
        String sql = "INSERT OR REPLACE INTO blacklist (license_plate, reason, created_at) VALUES (?, ?, ?)";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, entry.getLicensePlate());
            ps.setString(2, entry.getReason());
            ps.setString(3, entry.getCreatedAt().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save blacklist entry", e);
        }
    }

    @Override
    public void removeFromBlacklist(String licensePlate) {
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM blacklist WHERE license_plate = ?")) {
            ps.setString(1, Vehicle.normalizeDisplayPlate(licensePlate));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot remove blacklist entry", e);
        }
    }

    @Override
    public List<Incident> loadRecentIncidents(int limit) {
        List<Incident> list = new ArrayList<>();
        String sql = "SELECT * FROM incidents ORDER BY incident_id DESC LIMIT ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new Incident(
                            rs.getLong("incident_id"),
                            LocalDateTime.parse(rs.getString("timestamp")),
                            rs.getString("type"),
                            parseEnum(Incident.Severity.class, rs.getString("severity"), Incident.Severity.WARNING),
                            rs.getString("spot_id"),
                            rs.getString("license_plate"),
                            rs.getString("description"),
                            rs.getInt("resolved") == 1,
                            rs.getString("resolution_note")
                    ));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load incidents", e);
        }
        return list;
    }

    @Override
    public void saveIncident(Incident i) {
        String sql = """
            INSERT INTO incidents (incident_id, timestamp, type, severity, spot_id, license_plate, description, resolved, resolution_note)
            VALUES (?,?,?,?,?,?,?,?,?)
        """;
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, i.getIncidentId());
            ps.setString(2, i.getTimestamp().toString());
            ps.setString(3, i.getType());
            ps.setString(4, i.getSeverity().name());
            ps.setString(5, i.getSpotId());
            ps.setString(6, i.getLicensePlate());
            ps.setString(7, i.getDescription());
            ps.setInt(8, i.isResolved() ? 1 : 0);
            ps.setString(9, i.getResolutionNote());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save incident", e);
        }
    }

    @Override
    public void updateIncident(Incident i) {
        String sql = "UPDATE incidents SET resolved = ?, resolution_note = ? WHERE incident_id = ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, i.isResolved() ? 1 : 0);
            ps.setString(2, i.getResolutionNote());
            ps.setLong(3, i.getIncidentId());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot update incident", e);
        }
    }

    @Override
    public List<AuditLogEntry> loadRecentAuditLogs(int limit) {
        List<AuditLogEntry> list = new ArrayList<>();
        String sql = "SELECT * FROM audit_logs ORDER BY log_id DESC LIMIT ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new AuditLogEntry(
                            rs.getLong("log_id"),
                            LocalDateTime.parse(rs.getString("timestamp")),
                            parseEnum(OperatorRole.class, rs.getString("operator_role"), OperatorRole.OPERATOR),
                            rs.getString("action"),
                            rs.getString("target"),
                            rs.getString("reason")
                    ));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load audit logs", e);
        }
        return list;
    }

    @Override
    public void saveAuditLog(AuditLogEntry entry) {
        String sql = "INSERT INTO audit_logs (log_id, timestamp, operator_role, action, target, reason) VALUES (?,?,?,?,?,?)";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, entry.getLogId());
            ps.setString(2, entry.getTimestamp().toString());
            ps.setString(3, entry.getRole().name());
            ps.setString(4, entry.getAction());
            ps.setString(5, entry.getTarget());
            ps.setString(6, entry.getReason());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save audit log", e);
        }
    }

    // --------------------------------------------------- Helpers

    private List<ParkingSession> executeSessionQuery(String sql) {
        List<ParkingSession> sessions = new ArrayList<>();
        try (Connection connection = DatabaseManager.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                sessions.add(mapSession(rs));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot execute session query", e);
        }
        return sessions;
    }

    private ParkingSession mapSession(ResultSet rs) throws SQLException {
        String exitTimeValue = rs.getString("exit_time");
        LocalDateTime exitTime = exitTimeValue == null ? null : LocalDateTime.parse(exitTimeValue);
        long feeValue = rs.getLong("fee");
        Long fee = rs.wasNull() ? null : feeValue;

        ParkingSession s = new ParkingSession(
                rs.getLong("session_id"),
                rs.getString("license_plate"),
                rs.getString("vehicle_type"),
                rs.getString("spot_id"),
                LocalDateTime.parse(rs.getString("entry_time")),
                exitTime,
                fee
        );

        s.setSlotIndex(rs.getInt("slot_index"));
        String ticket = rs.getString("ticket_code");
        if (ticket != null && !ticket.isBlank()) s.setTicketCode(ticket);
        s.setCustomerType(parseEnum(CustomerType.class, rs.getString("customer_type"), CustomerType.TRANSIENT));
        s.setCardId(rs.getString("card_id"));
        s.setElectric(rs.getInt("is_electric") == 1);
        s.setState(parseEnum(SessionState.class, rs.getString("state"), exitTime != null ? SessionState.COMPLETED : SessionState.PARKED));
        String suggested = rs.getString("suggested_spot_id");
        if (suggested != null) s.setSuggestedSpotId(suggested);
        s.setFloorNumber(Math.max(1, rs.getInt("floor_number")));
        s.setFloorOnlyResident(rs.getInt("floor_only_resident") == 1);
        s.setVehicleLocked(rs.getInt("vehicle_locked") == 1);
        s.setViolationType(rs.getString("violation_type"));
        s.setLostTicket(rs.getInt("lost_ticket") == 1);
        s.setVoucherCode(rs.getString("voucher_code"));
        s.setEvCardSwiped(rs.getInt("ev_card_swiped") == 1);
        s.setEvStartBatteryPct(rs.getDouble("ev_start_pct"));
        s.setEvCurrentBatteryPct(rs.getDouble("ev_current_pct"));
        s.setEvKwhDelivered(rs.getDouble("ev_kwh"));
        String evFull = rs.getString("ev_full_since");
        if (evFull != null) s.setEvFullSince(LocalDateTime.parse(evFull));
        String paidAt = rs.getString("paid_at");
        if (paidAt != null) s.setPaidAt(LocalDateTime.parse(paidAt));
        s.setPayOnFootPaidAmount(rs.getLong("pay_on_foot_amount"));
        s.setPrepaidDeposit(rs.getLong("prepaid_deposit"));
        s.setParkingFee(rs.getLong("parking_fee"));
        s.setEvFee(rs.getLong("ev_fee"));
        s.setIdleFee(rs.getLong("idle_fee"));
        s.setPenaltyFee(rs.getLong("penalty_fee"));
        s.setDiscountFee(rs.getLong("discount_fee"));
        s.setFeeStrategyName(rs.getString("fee_strategy"));
        double surge = rs.getDouble("entry_surge_multiplier");
        s.setEntrySurgeMultiplier(rs.wasNull() || surge < 0.5 ? 1.0 : surge);
        s.setPaymentMethod(parseEnum(PaymentMethod.class, rs.getString("payment_method"), PaymentMethod.CASH));
        s.setFeeBreakdown(rs.getString("fee_breakdown"));
        return s;
    }

    @Override
    public java.util.Map<String, String> loadHardwareConfigProperties() {
        java.util.Map<String, String> props = new java.util.LinkedHashMap<>();
        String sql = "SELECT config_key, config_value FROM hardware_config";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                props.put(rs.getString("config_key"), rs.getString("config_value"));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load hardware config", e);
        }
        return props;
    }

    @Override
    public void saveHardwareConfigProperties(java.util.Map<String, String> props) {
        if (props == null) return;
        try (Connection conn = DatabaseManager.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (Statement st = conn.createStatement()) {
                    st.execute("DELETE FROM hardware_config");
                }
                String sql = "INSERT INTO hardware_config (config_key, config_value) VALUES (?, ?)";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    for (java.util.Map.Entry<String, String> entry : props.entrySet()) {
                        if (entry.getKey() == null || entry.getValue() == null) continue;
                        ps.setString(1, entry.getKey());
                        ps.setString(2, entry.getValue());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot save hardware config", e);
        }
    }

    @Override
    public void resetForCleanDemo(LocalDateTime now) {
        try (Connection conn = DatabaseManager.getConnection()) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                st.execute("DELETE FROM sessions");
                st.execute("DELETE FROM reservations");
                st.execute("DELETE FROM incidents");
                st.execute("DELETE FROM audit_logs");
                st.execute("DELETE FROM hardware_config");
                st.execute("DELETE FROM spots");
                st.execute("DELETE FROM subscriptions");
                st.execute("DELETE FROM blacklist");
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot reset database for clean demo", e);
        }
        seedDefaultSpotsIfEmpty();
        seedDefaultOperationalDataIfEmpty(now);
    }

    @Override
    public void replaceGarageSpots(List<ParkingSpot> newSpots) {
        if (newSpots == null || newSpots.isEmpty()) return;
        try (Connection conn = DatabaseManager.getConnection()) {
            try (Statement fk = conn.createStatement()) {
                fk.execute("PRAGMA foreign_keys = OFF");
            }
            conn.setAutoCommit(false);
            try {
                try (Statement st = conn.createStatement()) {
                    st.execute("DELETE FROM sessions WHERE exit_time IS NULL");
                    st.execute("DELETE FROM reservations WHERE status = 'ACTIVE'");
                    st.execute("DELETE FROM spots");
                }
                String insertSql = """
                    INSERT INTO spots (spot_id, floor, size, zone_type, status, has_floor_lock, has_ev_charger, has_pgs_camera, ev_fast_dc, dedicated_plate)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
                try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                    for (ParkingSpot s : newSpots) {
                        ps.setString(1, s.getSpotId());
                        ps.setInt(2, s.getFloor());
                        ps.setString(3, s.getSize().name());
                        ps.setString(4, s.getZoneType().name());
                        ps.setString(5, s.getStatus().name());
                        ps.setInt(6, s.hasFloorLock() ? 1 : 0);
                        ps.setInt(7, s.hasEvCharger() ? 1 : 0);
                        ps.setInt(8, s.hasPgsCamera() ? 1 : 0);
                        ps.setInt(9, s.isEvFastDcCharger() ? 1 : 0);
                        ps.setString(10, s.getDedicatedPlate());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                try (Statement fk = conn.createStatement()) {
                    fk.execute("PRAGMA foreign_keys = ON");
                } catch (SQLException ignored) {
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot replace garage spots", e);
        }
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, E fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
