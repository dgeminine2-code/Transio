package com.transio.ai;
public interface TranslationProvider {
 String name();
 String translate(String text, String sourceLanguage, String targetLanguage);
}
