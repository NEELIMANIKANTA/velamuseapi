package com.vela.controller.impl;

import com.vela.controller.StorageController;
import com.vela.entity.FileCategory;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.FileUploadResponse;
import com.vela.security.UserPrincipal;
import com.vela.service.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@RestController
@RequiredArgsConstructor
public class StorageControllerImpl implements StorageController {

    private final StorageService storageService;

    @Override
    public ResponseEntity<Resource> getFile(String fileId, UserPrincipal principal) {
        return storageService.serveFile(fileId, false, principal);
    }

    @Override
    public ResponseEntity<Resource> downloadFile(String fileId, UserPrincipal principal) {
        return storageService.serveFile(fileId, true, principal);
    }

    @Override
    public ResponseEntity<ApiResponse<FileUploadResponse>> uploadFile(
            MultipartFile file,
            FileCategory category,
            boolean isPublic,
            UserPrincipal principal) {
        FileUploadResponse response = storageService.uploadFile(file, category, isPublic, principal);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(response, "File uploaded successfully"));
    }

    @Override
    public ResponseEntity<ApiResponse<String>> deleteFile(String fileId, UserPrincipal principal) {
        storageService.deleteFile(fileId, principal);
        return ResponseEntity.ok(ApiResponse.ok("File deleted successfully", "Success"));
    }
}
