package com.transio;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
class ArchitectureTest {
 @Test void verifiesModules(){ ApplicationModules.of(TransioApplication.class).verify(); }
}
