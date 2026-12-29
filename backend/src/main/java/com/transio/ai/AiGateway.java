package com.transio.ai;

import com.transio.ai.AiProviderRegistry.Binding;
import com.transio.quota.QuotaException;
import com.transio.quota.QuotaService;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
public class AiGateway {
    public record Result<R extends AiResponse>(R response, List<AiUsage> attempts) {}
    public record Availability(String provider, String model, AiCapability capability, int priority, boolean available) {}

    private static final Logger log = LoggerFactory.getLogger(AiGateway.class);
    private final AiProviderRegistry registry;
    private final AiGatewayProperties settings;
    private final ApplicationEventPublisher events;
    private final QuotaService quota;

    AiGateway(AiProviderRegistry registry, AiGatewayProperties settings, ApplicationEventPublisher events,
            QuotaService quota) {
        this.registry = registry;
        this.settings = settings;
        this.events = events;
        this.quota = quota;
    }

    public Mono<Result<AiResponse.Translation>> translate(UUID userId, AiRequest.Translation request) {
        return execute(userId, request, AiCapability.TRANSLATION, registry.translations, response -> validate(request, response));
    }

    public Mono<Result<AiResponse.Transcript>> transcribe(UUID userId, AiRequest.Speech request) {
        return execute(userId, request, AiCapability.SPEECH_TO_TEXT, registry.speech, Function.identity());
    }

    public Mono<Result<AiResponse.ExtractedText>> extract(UUID userId, AiRequest.Ocr request) {
        return execute(userId, request, AiCapability.OCR, registry.ocr, Function.identity());
    }

    public Flux<Availability> availability(AiCapability capability) {
        return switch (capability) {
            case TRANSLATION -> probe(capability, registry.translations);
            case SPEECH_TO_TEXT -> probe(capability, registry.speech);
            case OCR -> probe(capability, registry.ocr);
        };
    }

    private <P extends AiProvider<?, ?>> Flux<Availability> probe(AiCapability capability, List<Binding<P>> routes) {
        return Flux.fromIterable(routes).flatMapSequential(route -> Mono.defer(() ->
                        route.circuit().unavailable() ? Mono.just(false) : route.provider().available(route.model()))
                .timeout(settings.requestTimeout()).onErrorReturn(false).defaultIfEmpty(false)
                .map(available -> new Availability(route.id(), route.model(), capability, route.priority(), available)),
                4);
    }

    private <Q extends AiRequest, R extends AiResponse, P extends AiProvider<Q, R>> Mono<Result<R>> execute(
            UUID userId, Q request, AiCapability capability, List<Binding<P>> routes, Function<R, R> validate) {
        return Mono.defer(() -> {
            if (routes.isEmpty()) {
                return Mono.error(new AiFailure(AiFailure.Code.NO_PROVIDER));
            }
            var run = new Run<>(request, capability, routes, validate);
            return Mono.usingWhen(accounting(() -> quota.startRequest(userId, request.requestId(), demand(request, null))),
                            ticket -> dispatch(run, ticket, 0),
                            ticket -> accounting(() -> quota.finishRequest(ticket, true)),
                            (ticket, failure) -> accounting(() -> {
                                if (normalize(failure).code() == AiFailure.Code.ACCOUNTING_UNAVAILABLE) {
                                    quota.markUncertain(ticket);
                                } else {
                                    quota.finishRequest(ticket, run.succeeded);
                                }
                            }),
                            ticket -> accounting(() -> quota.finishRequest(ticket, run.succeeded)))
                    .map(response -> new Result<>(response, List.copyOf(run.attempts)))
                    .onErrorMap(this::normalize)
                    .onErrorMap(AiFailure.class,
                            failure -> new AiFailure(failure.code(), failure.retryAfter(), run.attempts));
        });
    }

    private <Q extends AiRequest, R extends AiResponse, P extends AiProvider<Q, R>> Mono<R> dispatch(
            Run<Q, R, P> run, QuotaService.Ticket requestTicket, int index) {
        return Mono.defer(() -> {
            var route = run.routes.get(index);
            var permit = route.circuit().acquire();
            if (permit == null) {
                return fallback(run, requestTicket, index, new AiFailure(AiFailure.Code.UNAVAILABLE));
            }
            var attempt = new Attempt(run.request, run.capability, route, permit, ++run.sequence, run.attempts);
            var provider = new QuotaService.Provider(route.id(), route.model(), run.capability.name(),
                    route.provider().mayBill());
            var reservation = accounting(() -> quota.startDispatch(requestTicket, attempt.id, provider,
                    demand(run.request, route.provider().tokenBounds(route.model(), run.request))));
            return Mono.usingWhen(reservation, ticket -> {
                        attempt.started = System.nanoTime();
                        return Mono.defer(() -> route.provider().invoke(route.model(), run.request))
                                .timeout(settings.requestTimeout())
                                .switchIfEmpty(Mono.error(new AiFailure(AiFailure.Code.INVALID_RESPONSE)))
                                .map(reply -> {
                                    if (reply.response() == null) {
                                        throw new AiFailure(AiFailure.Code.INVALID_RESPONSE);
                                    }
                                    var validated = run.validate.apply(reply.response());
                                    attempt.reply = reply;
                                    run.succeeded = true;
                                    return validated;
                                }).onErrorMap(this::normalize);
                    },
                    ticket -> finish(attempt, ticket, AiUsage.Status.SUCCEEDED, null),
                    (ticket, error) -> finish(attempt, ticket, AiUsage.Status.FAILED, normalize(error)),
                    ticket -> finish(attempt, ticket, AiUsage.Status.CANCELLED, null))
                    .onErrorMap(this::normalize)
                    .doFinally(signal -> {
                        if (attempt.started == 0) {
                            route.circuit().cancelled(permit);
                        }
                    })
                    .onErrorResume(AiFailure.class, error -> {
                        if (provider.mayBill() || !route.provider().safeToRepeat()) {
                            return Mono.error(error);
                        }
                        if (error.transientFailure() && run.retries < settings.maxRetries()) {
                            Duration delay = retryDelay(run.retries, error.retryAfter());
                            if (delay.compareTo(settings.maxBackoff()) <= 0) {
                                run.retries++;
                                return Mono.delay(delay).then(dispatch(run, requestTicket, index));
                            }
                        }
                        return fallback(run, requestTicket, index, error);
                    });
        });
    }

    private Duration retryDelay(int retries, Duration retryAfter) {
        Duration delay = settings.retryBackoff().multipliedBy(1L << retries);
        if (delay.compareTo(settings.maxBackoff()) > 0) {
            delay = settings.maxBackoff();
        }
        return retryAfter != null && retryAfter.compareTo(delay) > 0 ? retryAfter : delay;
    }

    private <Q extends AiRequest, R extends AiResponse, P extends AiProvider<Q, R>> Mono<R> fallback(
            Run<Q, R, P> run, QuotaService.Ticket ticket, int index, AiFailure error) {
        boolean allowed = settings.fallback() != AiGatewayProperties.Fallback.NONE
                && (error.transientFailure() || (error.code() == AiFailure.Code.INVALID_RESPONSE
                && settings.fallback() == AiGatewayProperties.Fallback.TRANSIENT_OR_INVALID_RESPONSE));
        return allowed && index + 1 < run.routes.size() ? dispatch(run, ticket, index + 1) : Mono.error(error);
    }

    private AiFailure normalize(Throwable error) {
        if (error instanceof AiFailure failure) {
            return failure;
        }
        if (error.getCause() instanceof AiFailure failure && failure.code() == AiFailure.Code.ACCOUNTING_UNAVAILABLE) {
            return failure;
        }
        return new AiFailure(error instanceof TimeoutException ? AiFailure.Code.TIMEOUT : AiFailure.Code.INTERNAL);
    }

    private <T> Mono<T> accounting(Callable<T> action) {
        return Mono.fromCallable(action).subscribeOn(Schedulers.boundedElastic())
                .onErrorMap(QuotaException.class, error -> new AiFailure(switch (error.code()) {
                    case QUOTA_EXCEEDED -> AiFailure.Code.QUOTA_EXCEEDED;
                    case BUDGET_EXCEEDED -> AiFailure.Code.BUDGET_EXCEEDED;
                    case PAID_DISABLED -> AiFailure.Code.PAID_DISABLED;
                    case UNKNOWN_PRICING -> AiFailure.Code.UNKNOWN_PRICING;
                    case UNKNOWN_USAGE -> AiFailure.Code.UNKNOWN_USAGE;
                    case DUPLICATE_OPERATION -> AiFailure.Code.DUPLICATE_OPERATION;
                    case INVALID_RESERVATION -> AiFailure.Code.ACCOUNTING_UNAVAILABLE;
                }))
                .onErrorMap(error -> !(error instanceof AiFailure), error -> new AiFailure(AiFailure.Code.ACCOUNTING_UNAVAILABLE));
    }

    private Mono<Void> accounting(Runnable action) {
        return accounting(() -> {
            action.run();
            return Boolean.TRUE;
        }).then();
    }

    private Mono<Void> finish(Attempt attempt, QuotaService.Ticket ticket, AiUsage.Status status, AiFailure error) {
        var usage = attempt.finish(status, error);
        return accounting(() -> quota.finishDispatch(ticket, new QuotaService.Usage(
                QuotaService.Status.valueOf(usage.status().name()), usage.failure() == null ? null : usage.failure().name(),
                count(usage.inputTokens()), count(usage.outputTokens()),
                usage.processedCharacters() == null ? null : usage.processedCharacters().value(),
                usage.processedPages() == null ? null : usage.processedPages().value(),
                usage.audioDuration() == null ? null : millis(usage.audioDuration()), usage.latency().toMillis(),
                usage.estimatedCost() != null && usage.estimatedCost().currency().getCurrencyCode().equals("VND")
                        ? usage.estimatedCost().amount() : null)))
                .doOnSuccess(ignored -> attempt.publish(usage));
    }

    private static QuotaService.Count count(AiUsage.Count count) {
        return count == null ? null : new QuotaService.Count(count.value(), QuotaService.Source.valueOf(count.source().name()));
    }

    private static QuotaService.Demand demand(AiRequest request, AiProvider.TokenBounds bounds) {
        return new QuotaService.Demand(request instanceof AiRequest.Translation translation ? translation.characterCount() : 0,
                request instanceof AiRequest.Ocr ? 1 : 0,
                request instanceof AiRequest.Speech speech ? millis(speech.duration()) : 0,
                bounds == null ? null : bounds.input(), bounds == null ? null : bounds.output());
    }

    private static long millis(Duration audio) {
        return Math.ceilDiv(audio.toNanos(), 1_000_000);
    }

    private static AiResponse.Translation validate(AiRequest.Translation request, AiResponse.Translation response) {
        if (request.segments().size() != response.segments().size()) {
            throw new AiFailure(AiFailure.Code.INVALID_RESPONSE);
        }
        var translated = response.segments().stream().collect(Collectors.toMap(AiSegment::id, Function.identity(),
                (left, right) -> { throw new AiFailure(AiFailure.Code.INVALID_RESPONSE); }));
        return new AiResponse.Translation(request.segments().stream().map(segment -> {
            var match = translated.get(segment.id());
            if (match == null) {
                throw new AiFailure(AiFailure.Code.INVALID_RESPONSE);
            }
            return match;
        }).toList());
    }

    private static final class Run<Q extends AiRequest, R extends AiResponse, P extends AiProvider<Q, R>> {
        final Q request;
        final AiCapability capability;
        final List<Binding<P>> routes;
        final Function<R, R> validate;
        final List<AiUsage> attempts = new CopyOnWriteArrayList<>();
        int sequence;
        int retries;
        volatile boolean succeeded;

        Run(Q request, AiCapability capability, List<Binding<P>> routes, Function<R, R> validate) {
            this.request = request;
            this.capability = capability;
            this.routes = routes;
            this.validate = validate;
        }
    }

    private final class Attempt {
        private final AiRequest request;
        private final AiCapability capability;
        private final Binding<?> route;
        private final ProviderCircuit.Permit permit;
        private final int number;
        private final List<AiUsage> attempts;
        private final UUID id = UUID.randomUUID();
        private volatile long started;
        private volatile AiProvider.Reply<?> reply;

        Attempt(AiRequest request, AiCapability capability, Binding<?> route, ProviderCircuit.Permit permit,
                int number, List<AiUsage> attempts) {
            this.request = request;
            this.capability = capability;
            this.route = route;
            this.permit = permit;
            this.number = number;
            this.attempts = attempts;
        }

        AiUsage finish(AiUsage.Status status, AiFailure error) {
            if (status == AiUsage.Status.CANCELLED) {
                route.circuit().cancelled(permit);
            } else {
                route.circuit().complete(permit, error);
            }
            Duration latency = Duration.ofNanos(System.nanoTime() - started);
            var completed = status == AiUsage.Status.SUCCEEDED ? reply : null;
            Duration audio = request instanceof AiRequest.Speech speech ? speech.duration() : null;
            var characters = completed != null && request instanceof AiRequest.Translation translation
                    ? new AiUsage.Count(translation.characterCount(), AiUsage.Source.MEASURED) : null;
            var pages = completed != null && request instanceof AiRequest.Ocr
                    ? new AiUsage.Count(1, AiUsage.Source.MEASURED) : null;
            return new AiUsage(request.requestId(), id, route.id(), route.model(), capability, number,
                    completed == null ? null : completed.inputTokens(), completed == null ? null : completed.outputTokens(),
                    audio, characters, pages, latency, status, error == null ? null : error.code(),
                    completed == null ? null : completed.estimatedCost());
        }

        void publish(AiUsage usage) {
            attempts.add(usage);
            try {
                events.publishEvent(usage);
            } catch (RuntimeException observerError) {
                log.warn("AI usage observer failed for dispatch {}", id);
            }
        }
    }
}
