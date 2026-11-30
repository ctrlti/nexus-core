package com.tsimafei.nexus_core.finance.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NbpExchangeRateServiceTest {

    private HttpServer server;
    private final AtomicBoolean hang = new AtomicBoolean(false);
    private NbpExchangeRateService service;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            if (hang.get()) {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException ignored) {
                }
            }
            byte[] body = "{\"rates\":[{\"mid\":4.0123}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();

        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/{code}";
        service = new NbpExchangeRateService(url, Duration.ofMillis(500), Duration.ofMillis(300));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void getRate_shouldReadMidRate() {
        assertEquals(new BigDecimal("4.0123"), service.getRate("USD"));
    }

    @Test
    void getRate_pln_shouldBeOne() {
        assertEquals(BigDecimal.ONE, service.getRate("PLN"));
    }

    @Test
    void getRate_whenNbpHangs_shouldTimeOutAndUseLastKnownRate() {
        service.getRate("USD");
        hang.set(true);

        long start = System.nanoTime();
        BigDecimal rate = service.getRate("USD");
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(new BigDecimal("4.0123"), rate);
        assertTrue(elapsedMs < 1200, "took " + elapsedMs + " ms");
    }

    @Test
    void getRate_whenNbpHangsAndNoRateYet_shouldReturnZero() {
        hang.set(true);

        assertEquals(BigDecimal.ZERO, service.getRate("EUR"));
    }
}
