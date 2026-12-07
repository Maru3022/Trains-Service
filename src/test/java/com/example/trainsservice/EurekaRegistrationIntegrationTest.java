package com.example.trainsservice;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        classes = TrainsServiceApplication.class,
        properties = {
                "eureka.client.enabled=true",
                "eureka.client.register-with-eureka=true",
                "eureka.client.fetch-registry=false",
                "eureka.client.initial-instance-info-replication-interval-seconds=1",
                "eureka.client.eureka-server-connect-timeout-seconds=1",
                "eureka.client.eureka-server-read-timeout-seconds=1"
        })
@ActiveProfiles("test")
class EurekaRegistrationIntegrationTest {

    private static final AtomicBoolean registryAvailable = new AtomicBoolean(false);
    private static final AtomicInteger registrationAttempts = new AtomicInteger();
    private static final AtomicInteger successfulRegistrations = new AtomicInteger();
    private static final HttpServer eureka = startEureka();

    @DynamicPropertySource
    static void configureEureka(DynamicPropertyRegistry registry) {
        registry.add("eureka.client.service-url.defaultZone",
                () -> "http://127.0.0.1:" + eureka.getAddress().getPort() + "/eureka/");
    }

    @AfterAll
    static void stopEureka() {
        eureka.stop(0);
    }

    @Test
    void registersAfterTemporaryRegistryFailure() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (registrationAttempts.get() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertTrue(registrationAttempts.get() > 0, "Eureka client never attempted registration");

        registryAvailable.set(true);
        deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (successfulRegistrations.get() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertTrue(successfulRegistrations.get() > 0,
                "Eureka client did not retry registration after the registry recovered");
    }

    private static HttpServer startEureka() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/eureka/", exchange -> {
                if ("POST".equals(exchange.getRequestMethod())
                        && exchange.getRequestURI().getPath().matches("/eureka/apps/[^/]+")) {
                    registrationAttempts.incrementAndGet();
                    if (registryAvailable.get()) {
                        successfulRegistrations.incrementAndGet();
                        exchange.sendResponseHeaders(204, -1);
                    } else {
                        exchange.sendResponseHeaders(503, -1);
                    }
                } else {
                    exchange.sendResponseHeaders(200, -1);
                }
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
