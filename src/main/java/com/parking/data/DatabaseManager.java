
package com.parking.data;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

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

    // Tao ket noi den SQLite
    public static Connection getConnection() throws SQLException {
        Connection connection = DriverManager.getConnection(databaseUrl);

        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }

        return connection;
    }

    // Bat che do WAL
    public static void enableWAL() throws SQLException {
        try (Connection connection =
                     DriverManager.getConnection(databaseUrl);
             Statement statement = connection.createStatement()) {

            statement.execute("PRAGMA journal_mode = WAL");
        }
    }
}
