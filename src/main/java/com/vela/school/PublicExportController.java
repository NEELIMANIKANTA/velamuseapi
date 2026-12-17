package com.vela.school;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/** Serves a school export from a signed ten-minute link (made by POST /school/export/{kind}/link). */
@RestController
@RequestMapping("/api/v1/public/school-export")
@RequiredArgsConstructor
public class PublicExportController {

    private final SchoolService school;
    private final ExportLinkSigner signer;
    private final ExportFiles files;

    /** A finished file from POST /school/students/export/link. */
    @GetMapping("/file/{token}")
    public ResponseEntity<byte[]> file(@PathVariable("token") String token) {
        ExportFiles.File f = files.get(token);
        if (f == null) {
            return ResponseEntity.status(HttpStatus.GONE).header("Cache-Control", "no-store")
                    .contentType(new org.springframework.http.MediaType("text", "plain", StandardCharsets.UTF_8))
                    .body("This download link has expired. Go back to the app and tap Export again.".getBytes(StandardCharsets.UTF_8));
        }
        return SchoolController.file(f.bytes(), f.name(), f.contentType());
    }

    @GetMapping("/{kind}")
    public ResponseEntity<byte[]> export(@PathVariable("kind") String kind,
                                         @RequestParam("s") Long salon,
                                         @RequestParam(name = "c", required = false) Long classId,
                                         @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam("exp") Long exp,
                                         @RequestParam("sig") String sig) {
        if (!signer.valid(SchoolController.payload(kind, salon, classId, from, to), exp, sig)) {
            return ResponseEntity.status(HttpStatus.GONE).header("Cache-Control", "no-store")
                    .contentType(new org.springframework.http.MediaType("text", "plain", StandardCharsets.UTF_8))
                    .body("This download link has expired. Go back to the app and tap Export again.".getBytes(StandardCharsets.UTF_8));
        }
        return SchoolController.csv(kind, school.exportCsv(salon, kind, classId, from, to));
    }
}
