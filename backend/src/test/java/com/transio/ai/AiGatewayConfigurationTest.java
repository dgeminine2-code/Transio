package com.transio.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.*;

class AiGatewayConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(AiProviderConfiguration.class, AiProviderRegistry.class, AiGateway.class,
                    LlamaCppTranslationProvider.class)
            .withBean(ObjectMapper.class)
            .withBean(com.transio.quota.QuotaService.class, TestQuota::stub);

    @Test
    void defaultsToExplicitNoProviderWithoutAMockOrAnUpstreamCall() {
        context.run(app -> {
            assertNull(app.getStartupFailure());
            var gateway = app.getBean(AiGateway.class);
            assertTrue(gateway.availability(AiCapability.TRANSLATION).collectList().block(Duration.ofSeconds(1)).isEmpty());
            var failure = assertThrows(AiFailure.class,
                    () -> gateway.translate(TestQuota.USER, AiGatewayTest.request()).block(Duration.ofSeconds(1)));
            assertEquals(AiFailure.Code.NO_PROVIDER, failure.code());
        });
    }

    @Test
    void rejectsAnUnknownProviderAnUnsupportedCapabilityAndAnInvalidModelAtStartup() {
        for (String[] properties : new String[][] {
                route("mock", "TRANSLATION", "test"),
                route("llama-cpp", "OCR", "ocr"),
                route("llama-cpp", "TRANSLATION", "bad model")
        }) {
            context.withPropertyValues(properties).run(app ->
                    assertTrue(root(app.getStartupFailure()).getMessage().contains("unsupported AI route")));
        }
    }

    @Test
    void rejectsDuplicateRoutesAndOutOfRangeRetryConfiguration() {
        context.withPropertyValues(route("llama-cpp", "TRANSLATION", "model"))
                .withPropertyValues("transio.ai.routes[1].provider=llama-cpp",
                        "transio.ai.routes[1].capability=TRANSLATION",
                        "transio.ai.routes[1].model=model", "transio.ai.routes[1].enabled=true")
                .run(app -> assertTrue(root(app.getStartupFailure()).getMessage().contains("duplicate")));
        context.withPropertyValues("transio.ai.max-retries=4")
                .run(app -> assertTrue(root(app.getStartupFailure()).getMessage().contains("Invalid AI retry")));
    }

    @Test
    void refusesRemoteHostsOrUrlCredentialsWithoutEchoingTheSecret() {
        context.withPropertyValues("transio.ai.llama-base-url=http://user:private-fixture@127.0.0.1:8081")
                .run(app -> {
                    String message = root(app.getStartupFailure()).getMessage();
                    assertTrue(message.contains("loopback origin"));
                    assertFalse(message.contains("private-fixture"));
                });
        context.withPropertyValues("transio.ai.llama-base-url=https://elsewhere.invalid:443")
                .run(app -> assertTrue(root(app.getStartupFailure()).getMessage().contains("loopback origin")));
    }

    private static String[] route(String provider, String capability, String model) {
        return new String[] {"transio.ai.routes[0].provider=" + provider,
                "transio.ai.routes[0].capability=" + capability, "transio.ai.routes[0].model=" + model,
                "transio.ai.routes[0].enabled=true"};
    }

    private static Throwable root(Throwable error) {
        assertNotNull(error);
        while (error.getCause() != null) {
            error = error.getCause();
        }
        return error;
    }
}
