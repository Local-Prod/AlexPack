package com.alexxxander.alexpack.server;

import com.alexxxander.alexpack.AlexPack;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PackWebServer {
    private final AlexPack plugin;
    private HttpServer server;
    private int port;
    private ExecutorService executor;

    public PackWebServer(AlexPack plugin) {
        this.plugin = plugin;
    }

    public void start() {
        int initialPort = this.plugin.getConfigManager().getHttpPort();
        int maxAttempts = 20;
        this.server = null;

        for (int i = 0; i < maxAttempts; i++) {
            int candidatePort = initialPort + i;
            try {
                this.server = HttpServer.create(new InetSocketAddress(candidatePort), 0);
                this.port = candidatePort;
                break;
            } catch (IOException e) {
                if (i == maxAttempts - 1) {
                    this.plugin.getPluginLogger().error("Failed to start embedded HTTP server (tried ports " + initialPort + " to " + candidatePort + "): " + e.getMessage());
                    return;
                }
            }
        }

        if (this.server != null) {
            try {
                this.server.createContext("/pack.zip", new FileHandler());
                this.executor = Executors.newCachedThreadPool();
                this.server.setExecutor(this.executor);
                this.server.start();
                if (this.port != initialPort) {
                    this.plugin.getPluginLogger().warn("Port " + initialPort + " was in use! Embedded HTTP server automatically started on port " + this.port + " (path: /pack.zip)");
                } else {
                    this.plugin.getPluginLogger().info("Embedded multi-threaded HTTP server started successfully on port " + this.port + " (path: /pack.zip)");
                }
            } catch (Exception e) {
                this.plugin.getPluginLogger().error("Error initializing HTTP context: " + e.getMessage());
            }
        }
    }

    public void stop() {
        if (this.server != null) {
            this.server.stop(0);
            this.plugin.getPluginLogger().info("Embedded HTTP server stopped.");
        }
        if (this.executor != null) {
            this.executor.shutdown();
        }
    }

    public int getPort() {
        return this.port;
    }

    private class FileHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            File file = PackWebServer.this.plugin.getPackMerger().getFinalJavaPack();
            if (!file.exists()) {
                String response = "Resource pack not found on server.";
                exchange.sendResponseHeaders(404, response.length());
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(response.getBytes(StandardCharsets.UTF_8));
                }
                return;
            }

            exchange.getResponseHeaders().set("Content-Type", "application/zip");
            exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"pack.zip\"");
            exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
            exchange.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
            exchange.getResponseHeaders().set("Pragma", "no-cache");
            exchange.getResponseHeaders().set("Expires", "0");

            if ("HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(200, file.length());
                exchange.close();
                return;
            }

            exchange.sendResponseHeaders(200, file.length());
            try (OutputStream os = exchange.getResponseBody();
                 FileInputStream fis = new FileInputStream(file)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = fis.read(buffer)) > 0) {
                    os.write(buffer, 0, count);
                }
            }
        }
    }
}
