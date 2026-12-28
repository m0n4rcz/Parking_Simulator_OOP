package com.parking;

import com.parking.web.WebServerApp;

import java.io.IOException;

/**
 * Điểm khởi chạy trung tâm (Composition Root) — chạy giao diện Web Localhost (mặc định http://localhost:8080).
 */
public class App {

    public static void main(String[] args) throws IOException {
        WebServerApp.main(args);
    }
}
