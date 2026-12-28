package com.parking.web;

import com.parking.data.SessionRepository;
import com.parking.data.SqliteSessionRepository;
import com.parking.service.ParkingService;
import com.parking.service.ProgressiveTieredFee;
import com.parking.service.SimClock;
import com.parking.service.Stats;

import java.io.IOException;
import java.time.LocalDateTime;

/**
 * Điểm khởi chạy bản Web Localhost — Smart Parking Digital Twin & B2B ROI Configurator.
 * Mặc định mở tại http://localhost:8080 (có thể truyền port qua args[0] hoặc biến môi trường PORT).
 */
public class WebServerApp {

    public static void main(String[] args) throws IOException {
        int port = resolvePort(args);

        SessionRepository repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();

        LocalDateTime initialTime = LocalDateTime.now();
        LocalDateTime latestPersisted = repo.findLatestPersistedTimestamp().orElse(null);
        if (latestPersisted != null && latestPersisted.isAfter(initialTime)) {
            initialTime = latestPersisted;
        }
        repo.seedDefaultOperationalDataIfEmpty(initialTime);

        SimClock simClock = new SimClock(initialTime);
        ParkingService parkingService = new ParkingService(repo, new ProgressiveTieredFee());
        Stats stats = new Stats();
        parkingService.setStats(stats);
        parkingService.addListener(stats);
        parkingService.recordEvPowerSample(initialTime);

        WebSimulationEngine simEngine = new WebSimulationEngine(parkingService, simClock);
        ParkingApiServer apiServer = new ParkingApiServer(parkingService, simClock, simEngine, port);
        apiServer.start();

        int boundPort = apiServer.getBoundPort();
        System.out.println("Smart Parking Digital Twin Web Console running at: http://localhost:" + boundPort);
        System.out.flush();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            simEngine.shutdown();
            apiServer.stop();
        }, "parking-web-shutdown"));

        // Giữ tiến trình chính sống cho server daemon
        try {
            Thread.currentThread().join();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static int resolvePort(String[] args) {
        if (args != null && args.length > 0) {
            try { return Integer.parseInt(args[0].trim()); } catch (NumberFormatException ignored) {}
        }
        String env = System.getenv("PORT");
        if (env != null && !env.isBlank()) {
            try { return Integer.parseInt(env.trim()); } catch (NumberFormatException ignored) {}
        }
        return 8080;
    }
}
