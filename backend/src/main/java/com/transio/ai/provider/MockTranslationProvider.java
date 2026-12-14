package com.transio.ai.provider;
import com.transio.ai.TranslationProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
@Component
@Profile("test")
public class MockTranslationProvider implements TranslationProvider {
 public String name(){return "mock";}
 public String translate(String text,String sourceLanguage,String targetLanguage){return "[MOCK "+targetLanguage+"] "+text;}
}
