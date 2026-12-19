package com.parking.data;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Quản lý kết nối JDBC tới cơ sở dữ liệu SQLite (mặc định {@code jdbc:sqlite:parking.db}).
 */
public class DatabaseManager {

    private static final String DEFAULT_DATABASE_URL = "jdbc:sqlite:parking.db";
    private static volatile String databaseUrl = DEFAULT_DATABASE_URL;

    public static void setDatabaseUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("Database URL must not be blank");
        }
        databaseUrl = url;
    }

    public static void resetDatabaseUrl() {
        databaseUrl = DEFAULT_DATABASE_URL;
    }

    /** Tạo kết nối tới SQLite và bật kiểm tra khóa ngoại. */
    public static Connection getConnection() throws SQLException {
        Connection connection = DriverManager.getConnection(databaseUrl);

        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }

        return connection;
    }

    /** Bật chế độ Write-Ahead Logging (WAL) giúp đọc/ghi SQLite ổn định hơn. */
    public static void enableWAL() throws SQLException {
        try (Connection connection =
                     DriverManager.getConnection(databaseUrl);
             Statement statement = connection.createStatement()) {

            statement.execute("PRAGMA journal_mode = WAL");
        }
    }
}
