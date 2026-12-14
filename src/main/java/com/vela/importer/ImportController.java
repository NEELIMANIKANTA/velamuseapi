package com.vela.importer;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/** Import clients and appointments from a CSV file. commit=false checks the file; commit=true saves it. */
@RestController
@RequestMapping("/api/v1/import")
@RequiredArgsConstructor
public class ImportController {

    private final ImportService imports;

    @PostMapping(value = "/clients", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> clients(@RequestPart("file") MultipartFile file,
                                                                   @RequestParam(name = "commit", defaultValue = "false") boolean commit,
                                                                   @RequestParam(name = "salonId", required = false) Long salonId) throws IOException {
        return ResponseEntity.ok(ApiResponse.ok(imports.clients(file, commit, salonId), commit ? "Clients imported" : "File checked"));
    }

    @PostMapping(value = "/appointments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> appointments(@RequestPart("file") MultipartFile file,
                                                                        @RequestParam(name = "commit", defaultValue = "false") boolean commit,
                                                                        @RequestParam(name = "reminders", defaultValue = "false") boolean reminders,
                                                                        @RequestParam(name = "salonId", required = false) Long salonId) throws IOException {
        return ResponseEntity.ok(ApiResponse.ok(imports.appointments(file, commit, reminders, salonId),
                commit ? "Appointments imported" : "File checked"));
    }
}
