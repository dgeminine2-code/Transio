package com.transio.storage;

import static com.transio.storage.StorageFailure.Code.*;

import java.io.*;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import javax.xml.stream.*;
import org.springframework.stereotype.Component;

@Component
class UploadInspector {
    private static final long MAX_EXPANDED = 64L * 1024 * 1024;
    private static final int MAX_ENTRIES = 2_048;
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
    private static final String CONTENT_TYPES = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final Set<String> WORD_NAMESPACES = Set.of(
            "http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "http://purl.oclc.org/ooxml/wordprocessingml/main");
    private static final Pattern WINDOWS_DEVICE = Pattern.compile("(?i)(con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³])(?:\\..*)?");
    private static final Pattern CUE_TIME =
            Pattern.compile("([0-9]{2}:[0-5][0-9]:[0-5][0-9],[0-9]{3})[ \\t]+-->[ \\t]+([0-9]{2}:[0-5][0-9]:[0-5][0-9],[0-9]{3})");

    private final StorageProperties settings;

    UploadInspector(StorageProperties settings) {
        this.settings = settings;
    }

    record Staged(Path path, String filename, String contentType, long size, byte[] checksum) implements AutoCloseable {
        public void close() {
            discard(path);
        }
    }

    Staged inspect(String originalName, InputStream source) {
        String filename = safeName(originalName);
        String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String mime = switch (extension) {
            case "docx" -> DOCX;
            case "srt" -> "application/x-subrip";
            case "txt" -> "text/plain";
            default -> throw new StorageFailure(UNSUPPORTED_TYPE);
        };

        Path staged = null;
        boolean passed = false;
        try {
            staged = Files.createTempFile("transio-upload-", ".tmp");
            var digest = MessageDigest.getInstance("SHA-256");
            long size = 0;
            try (var output = new DigestOutputStream(Files.newOutputStream(staged), digest)) {
                byte[] buffer = new byte[8192];
                for (int count; (count = source.read(buffer)) != -1;) {
                    size += count;
                    if (size > settings.maxBytes()) {
                        throw new StorageFailure(TOO_LARGE);
                    }
                    output.write(buffer, 0, count);
                }
            }
            if (size == 0) {
                throw new StorageFailure(INVALID_CONTENT);
            }
            if (extension.equals("docx")) {
                inspectDocx(staged);
            } else {
                inspectText(staged, extension.equals("srt"));
            }
            var result = new Staged(staged, filename, mime, size, digest.digest());
            passed = true;
            return result;
        } catch (java.nio.charset.CharacterCodingException | ZipException | XMLStreamException ex) {
            throw new StorageFailure(INVALID_CONTENT);
        } catch (IOException | NoSuchAlgorithmException ex) {
            throw new StorageFailure(UNAVAILABLE);
        } finally {
            if (!passed && staged != null) {
                discard(staged);
            }
        }
    }

    private static String safeName(String name) {
        if (name == null) {
            throw new StorageFailure(INVALID_NAME);
        }
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFC);
        if (normalized.codePointCount(0, normalized.length()) > 180 || !normalized.equals(normalized.strip())
                || normalized.endsWith(".") || normalized.codePoints().anyMatch(c ->
                        Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                        || Character.getType(c) == Character.SURROGATE || "/\\:<>\"|?*".indexOf(c) >= 0)
                || WINDOWS_DEVICE.matcher(normalized).matches()) {
            throw new StorageFailure(INVALID_NAME);
        }
        if (normalized.lastIndexOf('.') < 1) {
            throw new StorageFailure(UNSUPPORTED_TYPE);
        }
        return normalized;
    }

    private static void inspectText(Path path, boolean subtitles) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try (var reader = new BufferedReader(new InputStreamReader(Files.newInputStream(path), decoder))) {
            if (subtitles) {
                inspectSubtitles(reader);
                return;
            }
            char[] characters = new char[8192];
            for (int count; (count = reader.read(characters)) != -1;) {
                for (int index = 0; index < count; index++) {
                    char c = characters[index];
                    if (Character.isISOControl(c) && c != '\r' && c != '\n' && c != '\t') {
                        throw new StorageFailure(INVALID_CONTENT);
                    }
                }
            }
        }
    }

    private static void inspectSubtitles(BufferedReader reader) throws IOException {
        boolean hasCue = false;
        String index = reader.readLine();
        if (index != null && index.startsWith("\ufeff")) {
            index = index.substring(1);
        }
        while (index != null) {
            if (index.isBlank()) {
                index = reader.readLine();
                continue;
            }
            String timing = reader.readLine();
            if (!index.matches("[0-9]{1,9}") || timing == null) {
                throw new StorageFailure(INVALID_CONTENT);
            }
            var times = CUE_TIME.matcher(timing.strip());
            if (!times.matches() || times.group(1).compareTo(times.group(2)) >= 0) {
                throw new StorageFailure(INVALID_CONTENT);
            }
            String line = reader.readLine();
            if (line == null || line.isBlank()) {
                throw new StorageFailure(INVALID_CONTENT);
            }
            do {
                if (line.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\t')) {
                    throw new StorageFailure(INVALID_CONTENT);
                }
                line = reader.readLine();
            } while (line != null && !line.isBlank());
            hasCue = true;
            index = line;
        }
        if (!hasCue) {
            throw new StorageFailure(INVALID_CONTENT);
        }
    }

    private static void inspectDocx(Path path) throws IOException, XMLStreamException {
        try (var archive = new ZipFile(path.toFile())) {
            if (archive.size() > MAX_ENTRIES) {
                throw new StorageFailure(INVALID_CONTENT);
            }
            var seen = new HashSet<String>();
            long expanded = 0;
            byte[] buffer = new byte[8192];
            var entries = archive.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("/") || name.contains("\\") || name.contains(":")
                        || Arrays.stream(name.split("/")).anyMatch(part -> part.equals(".") || part.equals(".."))
                        || !seen.add(name) || name.endsWith("vbaproject.bin") || entry.getSize() < 0
                        || entry.getSize() > MAX_EXPANDED - expanded) {
                    throw new StorageFailure(INVALID_CONTENT);
                }
                long length = 0;
                var crc = new CRC32();
                try (var data = archive.getInputStream(entry)) {
                    for (int count; (count = data.read(buffer)) != -1;) {
                        length += count;
                        expanded += count;
                        if (expanded > MAX_EXPANDED || length > entry.getSize()) {
                            throw new StorageFailure(INVALID_CONTENT);
                        }
                        crc.update(buffer, 0, count);
                    }
                }
                if (length != entry.getSize() || crc.getValue() != entry.getCrc()) {
                    throw new StorageFailure(INVALID_CONTENT);
                }
            }
            checkWordXml(archive, "[Content_Types].xml", true);
            checkWordXml(archive, "word/document.xml", false);
        } catch (EOFException ex) {
            throw new StorageFailure(INVALID_CONTENT);
        }
    }

    private static void checkWordXml(ZipFile archive, String path, boolean types) throws IOException, XMLStreamException {
        var entry = archive.getEntry(path);
        if (entry == null || entry.isDirectory()) {
            throw new StorageFailure(INVALID_CONTENT);
        }
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (var data = archive.getInputStream(entry)) {
            var xml = factory.createXMLStreamReader(data);
            boolean root = false;
            boolean main = false;
            int depth = 0;
            try {
                while (xml.hasNext()) {
                    int event = xml.next();
                    if (event == XMLStreamConstants.DTD) {
                        throw new StorageFailure(INVALID_CONTENT);
                    }
                    if (event == XMLStreamConstants.END_ELEMENT) {
                        depth--;
                    }
                    if (event != XMLStreamConstants.START_ELEMENT) {
                        continue;
                    }
                    depth++;
                    if (!root) {
                        String namespace = xml.getNamespaceURI();
                        root = types
                                ? "Types".equals(xml.getLocalName()) && CONTENT_TYPES.equals(namespace)
                                : "document".equals(xml.getLocalName()) && namespace != null && WORD_NAMESPACES.contains(namespace);
                        if (!root) {
                            throw new StorageFailure(INVALID_CONTENT);
                        }
                    } else if (types && depth == 2 && "Override".equals(xml.getLocalName())
                            && CONTENT_TYPES.equals(xml.getNamespaceURI())
                            && "/word/document.xml".equals(xml.getAttributeValue(null, "PartName"))
                            && MAIN.equals(xml.getAttributeValue(null, "ContentType"))) {
                        main = true;
                    }
                }
                if (!root || (types && !main)) {
                    throw new StorageFailure(INVALID_CONTENT);
                }
            } finally {
                xml.close();
            }
        }
    }

    private static void discard(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            org.slf4j.LoggerFactory.getLogger(UploadInspector.class).warn("Unable to remove upload staging file");
        }
    }
}
