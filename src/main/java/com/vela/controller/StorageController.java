package com.vela.controller;

import com.vela.entity.FileCategory;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.FileUploadResponse;
import com.vela.security.UserPrincipal;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RequestMapping("/api/v1/storage")
public interface StorageController {

    @GetMapping("/{fileId}")
    ResponseEntity<Resource> getFile(
            @PathVariable("fileId") String fileId,
            @AuthenticationPrincipal UserPrincipal principal
    );

    @GetMapping("/{fileId}/download")
    ResponseEntity<Resource> downloadFile(
            @PathVariable("fileId") String fileId,
            @AuthenticationPrincipal UserPrincipal principal
    );

    @PostMapping("/upload")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<FileUploadResponse>> uploadFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "category", defaultValue = "DOCUMENT") FileCategory category,
            @RequestParam(name = "isPublic", defaultValue = "false") boolean isPublic,
            @AuthenticationPrincipal UserPrincipal principal
    );

    @DeleteMapping("/{fileId}")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<String>> deleteFile(
            @PathVariable("fileId") String fileId,
            @AuthenticationPrincipal UserPrincipal principal
    );
}
