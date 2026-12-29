package com.transio.storage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/files")
@Tag(name = "Private files")
@SecurityRequirement(name = "transioBearer")
class StorageController {
    private final StorageService files;
    private final StorageProperties settings;

    StorageController(StorageService files, StorageProperties settings) {
        this.files = files;
        this.settings = settings;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a private DOCX, SRT or UTF-8 TXT source; send one part named file")
    ResponseEntity<StorageService.FileMetadata> upload(Principal principal, @RequestPart("file") MultipartFile file)
            throws IOException {
        if (file.getSize() > settings.maxBytes()) {
            throw new StorageFailure(StorageFailure.Code.TOO_LARGE);
        }
        try (var input = file.getInputStream()) {
            var metadata = files.upload(owner(principal), StorageService.Purpose.SOURCE, file.getOriginalFilename(), input);
            return ResponseEntity.created(URI.create("/api/v1/files/" + metadata.id()))
                    .cacheControl(CacheControl.noStore()).body(metadata);
        }
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read metadata for an owned private file")
    ResponseEntity<StorageService.FileMetadata> metadata(Principal principal, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(files.metadata(owner(principal), id));
    }

    @GetMapping("/{id}/content")
    @Operation(summary = "Download an owned private file as an attachment")
    ResponseEntity<InputStreamResource> download(Principal principal, @PathVariable UUID id) {
        var download = files.download(owner(principal), id);
        var metadata = download.metadata();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(metadata.filename(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(metadata.contentType())).contentLength(metadata.sizeBytes())
                .body(new InputStreamResource(download.data()));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Remove an unattached private file; 202 indicates queued storage cleanup")
    ResponseEntity<Void> delete(Principal principal, @PathVariable UUID id) {
        return files.delete(owner(principal), id) == StorageService.Deletion.DELETED
                ? ResponseEntity.noContent().build() : ResponseEntity.accepted().build();
    }

    private static UUID owner(Principal principal) {
        return UUID.fromString(principal.getName());
    }
}
