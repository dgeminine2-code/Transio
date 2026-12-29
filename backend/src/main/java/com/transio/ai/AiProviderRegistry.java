package com.transio.ai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class AiProviderRegistry {
    record Binding<P>(P provider, String id, String model, int priority, ProviderCircuit circuit) {}
    private record RouteKey(AiCapability capability, String provider, String model) {}

    final List<Binding<TranslationProvider>> translations;
    final List<Binding<SpeechToTextProvider>> speech;
    final List<Binding<OcrProvider>> ocr;

    AiProviderRegistry(AiGatewayProperties settings, List<TranslationProvider> translations,
            List<SpeechToTextProvider> speech, List<OcrProvider> ocr) {
        if (settings.routes().stream().anyMatch(route -> route.capability() == null)) {
            throw new IllegalArgumentException("Each AI route must specify a capability");
        }
        this.translations = bind(AiCapability.TRANSLATION, translations, settings);
        this.speech = bind(AiCapability.SPEECH_TO_TEXT, speech, settings);
        this.ocr = bind(AiCapability.OCR, ocr, settings);
    }

    private static <P extends AiProvider<?, ?>> List<Binding<P>> bind(AiCapability capability, List<P> providers,
            AiGatewayProperties settings) {
        var byId = new HashMap<String, P>();
        for (P provider : providers) {
            if (byId.putIfAbsent(provider.id(), provider) != null) {
                throw new IllegalArgumentException("Duplicate registered AI provider for " + capability);
            }
        }
        var bindings = new ArrayList<Binding<P>>();
        Set<RouteKey> seen = new HashSet<>();
        for (var route : settings.routes()) {
            if (route.capability() != capability) {
                continue;
            }
            P provider = byId.get(route.provider());
            if (provider == null || route.priority() < 0
                    || (route.enabled() && (route.model() == null || !route.model().matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")))
                    || !seen.add(new RouteKey(capability, route.provider(), route.model()))) {
                throw new IllegalArgumentException("Invalid, duplicate or unsupported AI route for " + capability);
            }
            if (route.enabled()) {
                bindings.add(new Binding<>(provider, provider.id(), route.model(), route.priority(),
                        new ProviderCircuit(settings.circuitFailureThreshold(), settings.circuitCooldown())));
            }
        }
        if (bindings.size() > 8) {
            throw new IllegalArgumentException("At most eight enabled AI routes are allowed per capability");
        }
        bindings.sort(Comparator.comparingInt(Binding<P>::priority).thenComparing(Binding::id)
                .thenComparing(Binding::model));
        return List.copyOf(bindings);
    }
}
