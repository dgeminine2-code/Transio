package com.transio.ai;
public interface SpeechToTextProvider { String transcribe(byte[] audio, String language); }
