package com.transio.ai;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import reactor.core.publisher.Mono;

@TestConfiguration(proxyBeanMethods = false)
public class CoreReviewProvider {
    @Bean
    TranslationProvider reviewProvider() {
        return new TranslationProvider() {
            @Override
            public String id() {
                return "core-review-fixture";
            }

            @Override
            public boolean mayBill() {
                return false;
            }

            @Override
            public Mono<Boolean> available(String model) {
                return Mono.just(true);
            }

            @Override
            public Mono<Reply<AiResponse.Translation>> invoke(String model, AiRequest.Translation request) {
                if (request.segments().getFirst().text().equals("error")) {
                    return Mono.error(new AiFailure(AiFailure.Code.REJECTED));
                }
                return Mono.just(new Reply<>(new AiResponse.Translation(request.segments())));
            }
        };
    }
}
