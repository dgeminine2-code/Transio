package com.transio.ai;
import org.junit.jupiter.api.Test;
import com.transio.ai.provider.MockTranslationProvider;
import static org.junit.jupiter.api.Assertions.*;
class MockProviderTest { @Test void deterministic(){assertEquals("[MOCK vi] hello",new MockTranslationProvider().translate("hello","en","vi"));} }
