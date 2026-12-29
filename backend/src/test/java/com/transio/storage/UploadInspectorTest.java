package com.transio.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class UploadInspectorTest {
    private static final String CONTENT_TYPES = """
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
            <Override PartName="/word/document.xml"
            ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
            """;
    private static final String DOCUMENT = """
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>Transio</w:t></w:r></w:p></w:body>
            </w:document>
            """;
    private final UploadInspector inspector = new UploadInspector(new StorageProperties("test-files", 4096,
            Duration.ofHours(24), Duration.ofMinutes(15), Duration.ofMinutes(1)));

    @Test
    void acceptsConformingDocxAndCleansStagedCopy() throws Exception {
        var staged = inspector.inspect("Bản dịch.DOCX", new ByteArrayInputStream(
                zip(Map.of("[Content_Types].xml", CONTENT_TYPES, "word/document.xml", DOCUMENT))));
        try (staged) {
            assertEquals("Bản dịch.DOCX", staged.filename());
            assertTrue(staged.contentType().endsWith("wordprocessingml.document"));
            assertEquals(32, staged.checksum().length);
            assertTrue(Files.exists(staged.path()));
        }
        assertFalse(Files.exists(staged.path()));
    }

    @Test
    void rejectsIncompleteDocxAndDocumentWithDtd() throws Exception {
        assertEquals(StorageFailure.Code.INVALID_CONTENT, assertThrows(StorageFailure.class,
                () -> inspector.inspect("file.docx", new ByteArrayInputStream(zip(Map.of("word/document.xml", DOCUMENT)))))
                .code());
        assertEquals(StorageFailure.Code.INVALID_CONTENT, assertThrows(StorageFailure.class,
                () -> inspector.inspect("file.docx", new ByteArrayInputStream(zip(Map.of("[Content_Types].xml", CONTENT_TYPES,
                        "word/document.xml", "<!DOCTYPE document>" + DOCUMENT))))).code());
    }

    @Test
    void acceptsUtf8SubtitlesWithMultipleCuesAndRejectsReversedTime() throws Exception {
        String subtitles = "\ufeff1\r\n00:00:01,000 --> 00:00:02,000\r\nXin chào\r\n\r\n"
                + "2\n00:00:02,250 --> 00:00:03,000\nTransio";
        try (var staged = inspector.inspect("subtitle.srt", utf8(subtitles))) {
            assertEquals("application/x-subrip", staged.contentType());
        }
        assertEquals(StorageFailure.Code.INVALID_CONTENT, assertThrows(StorageFailure.class,
                () -> inspector.inspect("subtitle.srt", utf8("1\n00:00:02,000 --> 00:00:01,000\nText"))).code());
    }

    @Test
    void enforcesLimitForInternalStreamsWithoutContentLength() {
        assertEquals(StorageFailure.Code.TOO_LARGE, assertThrows(StorageFailure.class,
                () -> inspector.inspect("file.txt", new ByteArrayInputStream(new byte[4097]))).code());
        assertEquals(StorageFailure.Code.INVALID_NAME, assertThrows(StorageFailure.class,
                () -> inspector.inspect("NUL.txt", utf8("Text"))).code());
        assertEquals(StorageFailure.Code.INVALID_NAME, assertThrows(StorageFailure.class,
                () -> inspector.inspect("line\nbreak.txt", utf8("Text"))).code());
    }

    private static ByteArrayInputStream utf8(String data) {
        return new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] zip(Map<String, String> entries) throws IOException {
        var data = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(data)) {
            for (var entry : entries.entrySet()) {
                archive.putNextEntry(new ZipEntry(entry.getKey()));
                archive.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                archive.closeEntry();
            }
        }
        return data.toByteArray();
    }
}
