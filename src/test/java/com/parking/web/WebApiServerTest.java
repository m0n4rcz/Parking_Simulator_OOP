package com.parking.web;

import com.parking.data.DatabaseManager;
import com.parking.data.SqliteSessionRepository;
import com.parking.service.ParkingService;
import com.parking.service.ProgressiveTieredFee;
import com.parking.service.SimClock;
import com.parking.service.Stats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Kiểm thử REST API Web Server & Endpoint Xuất Proposal")
class WebApiServerTest {

    @TempDir
    Path tempDir;

    private WebSimulationEngine simEngine;
    private ParkingApiServer apiServer;
    private HttpClient client;
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        Path dbFile = tempDir.resolve("web_api_test.db");
        DatabaseManager.setDatabaseUrl("jdbc:sqlite:" + dbFile.toAbsolutePath());
        SqliteSessionRepository repo = new SqliteSessionRepository();
        repo.initDatabase();
        repo.seedDefaultSpotsIfEmpty();
        LocalDateTime now = LocalDateTime.of(2026, 12, 25, 10, 0);
        repo.seedDefaultOperationalDataIfEmpty(now);

        SimClock clock = new SimClock(now);
        ParkingService service = new ParkingService(repo, new ProgressiveTieredFee());
        Stats stats = new Stats();
        service.setStats(stats);
        service.addListener(stats);

        simEngine = new WebSimulationEngine(service, clock);
        apiServer = new ParkingApiServer(service, clock, simEngine, 0);
        apiServer.start();
        baseUrl = "http://127.0.0.1:" + apiServer.getBoundPort();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() {
        if (simEngine != null) simEngine.shutdown();
        if (apiServer != null) apiServer.stop();
        DatabaseManager.resetDatabaseUrl();
    }

    @Test
    @DisplayName("Static HTML & GET /api/state trả về dữ liệu đầy đủ 60 ô, BOM & P&L")
    void servesIndexAndState() throws Exception {
        HttpResponse<String> indexRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, indexRes.statusCode());
        assertTrue(indexRes.body().contains("ParkSim"));
        assertTrue(indexRes.body().contains("twinCanvas"));

        HttpResponse<String> stateRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/state")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, stateRes.statusCode());
        assertTrue(stateRes.body().contains("\"hardwareConfig\""));
        assertTrue(stateRes.body().contains("\"pnl\""));
        assertTrue(stateRes.body().contains("\"F1-01\""));
        assertTrue(stateRes.body().contains("\"F2-25\""));
        assertTrue(stateRes.body().contains("\"EV_CHARGER_DC_FAST\""));
    }

    @Test
    @DisplayName("POST /api/spot/hardware chặn OPERATOR (403), cho phép ADMIN lắp DC 60kW + PGS lên F2-01")
    void configureSpotHardwareOverHttp() throws Exception {
        String payload = "{\"spotId\":\"F2-01\",\"evCharger\":true,\"fastDc\":true,\"floorLock\":true,\"pgsCamera\":true}";
        HttpResponse<String> denied = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/spot/hardware"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(403, denied.statusCode());

        client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/policy"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"operatorRole\":\"ADMIN\"}", StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        HttpResponse<String> res = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/spot/hardware"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, res.statusCode());
        assertTrue(res.body().contains("\"evFastDc\":true"));
        assertTrue(res.body().contains("\"hasPgsCamera\":true"));
    }

    @Test
    @DisplayName("POST /api/roi/compare, /api/roi/marginal & /api/proposal/html hoạt động chính xác")
    void roiEndpointsAndHtmlProposal() throws Exception {
        String roiBody = "{\"params\":{\"scenario\":\"MALL_WEEKEND\",\"totalSpots\":120,\"floorCount\":4,\"entryLanes\":2,\"exitLanes\":2,\"evSharePct\":30,\"residentQuotaPct\":25},\"deviceType\":\"EV_CHARGER_DC_FAST\",\"deltaQty\":2}";
        HttpResponse<String> cmpRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/roi/compare"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(roiBody, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, cmpRes.statusCode());
        assertTrue(cmpRes.body().contains("\"cashflow36m\""));

        HttpResponse<String> margRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/roi/marginal"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(roiBody, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, margRes.statusCode());
        assertTrue(margRes.body().contains("\"verdict\""));
        assertTrue(margRes.body().contains("\"recommendations\""));

        HttpResponse<String> htmlRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/proposal/html"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(roiBody, StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, htmlRes.statusCode());
        assertTrue(htmlRes.body().contains("<svg"));
        assertTrue(htmlRes.body().contains("Danh mục Thiết bị &amp; Dự toán Chi phí"));
    }

    @Test
    @DisplayName("POST /api/sim/reset-demo & /api/hardware/quick-add-ev (quyền ADMIN) + zoneSummary/lastDecision")
    void resetDemoAndQuickAddEvEndpoints() throws Exception {
        client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/policy"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"operatorRole\":\"ADMIN\"}", StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        HttpResponse<String> resetRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/sim/reset-demo"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}", StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, resetRes.statusCode());
        assertTrue(resetRes.body().contains("\"zoneSummary\""));
        assertTrue(resetRes.body().contains("\"lastDecision\""));

        HttpResponse<String> addEvRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/hardware/quick-add-ev"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"fastDc\":true}", StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, addEvRes.statusCode());
        assertTrue(addEvRes.body().contains("60kW"));

        HttpResponse<String> stateRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/state")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, stateRes.statusCode());
        assertTrue(stateRes.body().contains("\"evCarTotal\":6"));
        assertTrue(stateRes.body().contains("\"unbilledAccruedRevenue\""));
    }
}
