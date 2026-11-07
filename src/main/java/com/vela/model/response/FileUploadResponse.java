package com.vela.model.response;

import com.vela.entity.FileCategory;
import com.vela.entity.StoredFile;
import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FileUploadResponse {

    private String fileId;
    private String url;
    private String originalFilename;
    private String contentType;
    private Long fileSize;
    private FileCategory fileCategory;
    private boolean isPublic;
    private LocalDateTime createdAt;

    public static FileUploadResponse fromEntity(StoredFile file) {
        if (file == null) return null;
        String storageUrl = "/api/v1/storage/" + file.getFileId();
        return FileUploadResponse.builder()
                .fileId(file.getFileId())
                .url(storageUrl)
                .originalFilename(file.getOriginalFilename())
                .contentType(file.getContentType())
                .fileSize(file.getFileSize())
                .fileCategory(file.getFileCategory())
                .isPublic(Boolean.TRUE.equals(file.getIsPublic()))
                .createdAt(file.getCreatedAt())
                .build();
    }
}
